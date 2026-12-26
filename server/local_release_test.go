package main

import (
	"bytes"
	"context"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"mime/multipart"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"
)

// The test never uses the regular update channel. All writes are isolated in a fresh SQL schema.
func TestLocalReleaseLifecycle(t *testing.T) {
	if os.Getenv("CAMPUS_QA_APK") == "" {
		t.Skip("Requires a signed test APK and the isolated GdmuQA emulator")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 120*time.Second)
	defer cancel()
	salt := make([]byte, 8)
	if _, e := rand.Read(salt); e != nil {
		t.Fatal(e)
	}
	prefix := "qa_" + hex.EncodeToString(salt)
	config, err := pgxpool.ParseConfig(os.Getenv("DATABASE_URL"))
	if err != nil {
		t.Fatal("config")
	}
	owner, err := pgxpool.NewWithConfig(ctx, config)
	if err != nil {
		t.Fatal("pool")
	}
	defer owner.Close()
	if _, err = owner.Exec(ctx, "CREATE SCHEMA "+prefix); err != nil {
		t.Fatal(err)
	}
	defer func() {
		_, e := owner.Exec(context.Background(), "DROP SCHEMA "+prefix+" CASCADE")
		if e != nil {
			t.Error(e)
		}
	}()
	cfg := config.Copy()
	cfg.ConnConfig.RuntimeParams["search_path"] = prefix
	pool, err := pgxpool.NewWithConfig(ctx, cfg)
	if err != nil {
		t.Fatal("test pool")
	}
	defer pool.Close()
	if _, err = pool.Exec(ctx, schema); err != nil {
		t.Fatal(err)
	}
	db := Postgres{pool}
	key := strings.Repeat("K", 64)
	admin := adminRoutes(db, key)
	public := routes(db)
	srv := httptest.NewServer(public)
	defer srv.Close()
	request := func(h http.Handler, method, path string, body *bytes.Buffer, header string, want int) []byte {
		t.Helper()
		if body == nil {
			body = new(bytes.Buffer)
		}
		r := httptest.NewRequest(method, "http://"+adminHost+path, body)
		if method == "POST" {
			r.Header.Set("Authorization", "Bearer "+key)
			r.Header.Set("Content-Type", header)
		}
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		if w.Code != want {
			t.Fatalf("%s %s returned %d, expected %d (%.100s)", method, path, w.Code, want, w.Body.String())
		}
		return w.Body.Bytes()
	}
	apk, err := os.ReadFile(os.Getenv("CAMPUS_QA_APK"))
	if err != nil {
		t.Fatal(err)
	}
	upload := func(artifact []byte, ch string, want int) int64 {
		var body bytes.Buffer
		form := multipart.NewWriter(&body)
		part, _ := form.CreateFormFile("apk", "fixture.apk")
		_, _ = part.Write(artifact)
		_ = form.WriteField("channel", ch)
		_ = form.WriteField("notes", "打开应用就能看到新版本提醒。\n更新说明支持滚动，稍后也能继续查看。\n记住你选择的稳定版或测试版。")
		_ = form.Close()
		data := request(admin, "POST", "/manage/versions", &body, form.FormDataContentType(), want)
		var result struct{ ID int64 }
		_ = json.Unmarshal(data, &result)
		return result.ID
	}
	upload([]byte("invalid"), "beta", 400)
	upload(apk, "stable", 400)
	cert := os.Getenv("CAMPUS_DEBUG_CERT")
	t.Setenv("CAMPUS_DEBUG_CERT", strings.Repeat("0", 64))
	upload(apk, "beta", 400)
	t.Setenv("CAMPUS_DEBUG_CERT", cert)
	id := upload(apk, "beta", 200)
	if id == 0 {
		t.Fatal("draft not created")
	}
	t.Log("Malformed APK, debug-to-stable, wrong signer rejected. Valid draft saved.")
	urlBase := "/manage/versions/" + fmt.Sprint(id)
	feed := func(live bool) Release {
		data := request(public, "GET", "/v1/android/"+debugApp+"/beta", nil, "", 200)
		var m Release
		if json.Unmarshal(data, &m) != nil || m.Available != live {
			t.Fatal("feed visibility")
		}
		return m
	}
	feed(false)
	request(admin, "POST", urlBase+"/publish", nil, "", 200)
	m := feed(true)
	if !bytes.Equal(request(public, "GET", "/v1/apk/"+m.SHA, nil, "", 200), apk) {
		t.Fatal("wrong file")
	}
	t.Log("Isolated beta feed served the signed package. Starting Android verification.")
	adb := func(args ...string) string {
		out, err := exec.CommandContext(ctx, filepath.Join(os.Getenv("ANDROID_HOME"), "platform-tools", "adb.exe"), append([]string{"-s", "emulator-5582"}, args...)...).CombinedOutput()
		if err != nil {
			t.Errorf("ADB command failed: %.140s", out)
		}
		return string(out)
	}
	if !strings.HasPrefix(adb("emu", "avd", "name"), "GdmuQA") {
		t.Fatal("expected QA AVD")
	}
	u, _ := url.Parse(srv.URL)
	adb("reverse", "tcp:18781", "tcp:"+u.Port())
	defer adb("reverse", "tcp:18781", "tcp:18781")
	out := adb("shell", "am", "instrument", "-w", "-e", "class", "cn.gdmuayn.campus.CompanionTest#updateDownloadAndCorruptionCheck", "-e", "testUpdate", "yes", "cn.gdmuayn.campus.debug.test/androidx.test.runner.AndroidJUnitRunner")
	if !strings.Contains(out, "OK (1 test)") {
		t.Fatalf("Android update check %.600s", out)
	}
	t.Log("Android verified APK, package/version/signer and refused checksum, length and version mismatches.")
	if os.Getenv("CAMPUS_TEST_STARTUP") == "yes" {
		out = adb("shell", "am", "instrument", "-w", "-e", "class", "cn.gdmuayn.campus.StartupUpdateFeedTest#startupFromIsolatedFeed", "-e", "startupUpdate", "yes", "cn.gdmuayn.campus.debug.test/androidx.test.runner.AndroidJUnitRunner")
		if !strings.Contains(out, "OK (1 test)") {
			t.Fatalf("Android startup update check %.1400s", out)
		}
		t.Log("Verified startup dialog, recreation, dismissal, channel preference and explicit download. No installer launched.")
	}
	request(admin, "POST", urlBase+"/retire", nil, "", 200)
	feed(false)
	request(public, "GET", "/v1/apk/"+m.SHA, nil, "", 404)
	request(admin, "POST", urlBase+"/publish", nil, "", 409)
	t.Log("Retired APK inaccessible, repeated publish refused.")
}
