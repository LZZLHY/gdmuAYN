package main

import (
	"context"
	"encoding/json"
	"fmt"
	"github.com/jackc/pgx/v5/pgxpool"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

func TestUtilityBoundary(t *testing.T) {
	h := routes(Postgres{})
	for _, tc := range []struct {
		path, body string
		status     int
	}{
		{"read", `{"room":"1"}`, 400}, {"read", `{"binding":"bad"}`, 400},
		{"bind", `{"room":"1","token":"fixture"}`, 400}, {"bind", `{"room":"-1"}`, 400},
		{"directory", `{}{}`, 400}, {"directory?x=1", `{}`, 400}, {"all", `{}`, 400},
	} {
		r := httptest.NewRequest("POST", "/v1/utilities/"+tc.path, strings.NewReader(tc.body))
		r.Header.Set("Content-Type", "application/json")
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		if w.Code != tc.status {
			t.Fatal(tc.path, w.Code)
		}
	}
	a := newUtilityAPI(Postgres{})
	r := httptest.NewRequest("POST", "/v1/utilities/directory", nil)
	for i := 0; i < 121; i++ {
		if a.allow(r) != (i < 120) {
			t.Fatal("rate budget")
		}
	}
}
func TestUtilityPublicPostgres(t *testing.T) {
	if os.Getenv("GDMU_UTILITY_ISOLATED") != "yes" {
		t.Skip("isolated database only")
	}
	ctx := context.Background()
	pool, e := pgxpool.New(ctx, "")
	if e != nil {
		t.Fatal(e)
	}
	defer pool.Close()
	h := routes(Postgres{pool})
	call := func(path, body string, dst any, want int) {
		t.Helper()
		r := httptest.NewRequest("POST", "/v1/utilities/"+path, strings.NewReader(body))
		r.Header.Set("Content-Type", "application/json")
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		if w.Code != want || w.Header().Get("Cache-Control") != "no-store" || json.Unmarshal(w.Body.Bytes(), dst) != nil {
			t.Fatal(path, w.Code)
		}
	}
	var list []map[string]string
	call("directory", "{}", &list, 200)
	if len(list) != 1 || list[0]["id"] != "2" || len(list[0]) != 4 {
		t.Fatal("directory")
	}
	list = nil
	call("directory", `{"building":"2"}`, &list, 200)
	if len(list) != 2 || len(list[0]) != 2 {
		t.Fatal("rooms")
	}
	for i, item := range list {
		var binding map[string]string
		call("bind", `{"room":"`+item["id"]+`"}`, &binding, 200)
		var data struct {
			Label       string
			Pending     bool
			ActivatedAt int64
			History     []struct {
				Power, Water string
				At           int64
			}
		}
		call("read", `{"binding":"`+binding["binding"]+`"}`, &data, 200)
		if data.ActivatedAt <= 0 || data.Pending != (i == 1) {
			t.Fatal("activation or pending state")
		}
		if !strings.Contains(data.Label, item["name"]) || len(data.History) != 2-2*i {
			t.Fatal("cross room leak")
		}
		if i == 0 && (data.History[0].Power != "-1.5" || data.History[0].Water != "2.5" || data.History[0].At <= data.History[1].At) {
			t.Fatal("reading")
		}
	}
	call("bind", `{"room":"9999"}`, &map[string]string{}, 404)
	if os.Getenv("GDMU_UTILITY_DEVICE") == "yes" {
		// Reproduce the short gap between selecting a room and the first
		// worker result. Subsequent reads go through the real public handler.
		var initial atomic.Int64
		var polls atomic.Int32
		srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			if r.URL.Path == "/v1/utilities/read" {
				polls.Add(1)
				initial.CompareAndSwap(0, time.Now().UnixMilli())
			}
			if r.URL.Path == "/v1/utilities/read" && time.Now().UnixMilli()-initial.Load() < 1600 {
				w.Header().Set("Content-Type", "application/json")
				_, _ = w.Write([]byte(`{"label":"样例校区 · 一栋 · 301 · 水电","project":"水电","serverTime":1,"history":[],"pending":true}`))
				return
			}
			h.ServeHTTP(w, r)
		}))
		defer srv.Close()
		adb := func(args ...string) string {
			out, err := exec.Command("adb", append([]string{"-s", "emulator-5582"}, args...)...).CombinedOutput()
			if err != nil {
				t.Fatal("QA device command failed")
			}
			return string(out)
		}
		if !strings.HasPrefix(adb("emu", "avd", "name"), "GdmuQA") || !strings.Contains(adb("reverse", "--list"), "tcp:18781 tcp:18781") {
			t.Fatal("expected dedicated QA reverse mapping")
		}
		u, _ := url.Parse(srv.URL)
		adb("reverse", "tcp:18781", "tcp:"+u.Port())
		defer adb("reverse", "tcp:18781", "tcp:18781")
		preview := "no"
		dir := os.Getenv("UTILITY_PREVIEW_DIR")
		if dir != "" {
			preview = "yes"
		}
		out := adb("shell", "am", "instrument", "-w", "-e", "class", "cn.gdmuayn.campus.UtilityDeviceTest", "-e", "utilityDevice", "yes", "-e", "utilityPreview", preview, "cn.gdmuayn.campus.debug.test/androidx.test.runner.AndroidJUnitRunner")
		t.Logf("pending test observed %d cache requests", polls.Load())
		if initial.Load() == 0 {
			t.Fatal("the pending response was not exercised")
		}
		if !strings.Contains(out, "OK (1 test)") {
			t.Fatalf("utility instrumentation: %.1700s", out)
		}
		if preview == "yes" {
			b := adb("exec-out", "run-as", "cn.gdmuayn.campus.debug", "cat", "cache/utility-qa.png")
			if !strings.HasPrefix(b, "\x89PNG") || os.WriteFile(filepath.Join(dir, "android.png"), []byte(b), 0600) != nil {
				t.Fatal("could not save QA preview")
			}
			adb("shell", "run-as", "cn.gdmuayn.campus.debug", "rm", "cache/utility-qa.png")
		}
		t.Log("GdmuQA bound, queried PostgreSQL, delivered and deduplicated a notice, changed room and unbound")
	}
	if _, e = pool.Exec(ctx, "SELECT * FROM utility.points"); e == nil {
		t.Fatal("public SQL role can read ledger")
	}
}

// A burst of phone reads must neither create payment requests nor exhaust
// connections needed by the public catalog.
func TestUtilityConcurrentClients(t *testing.T) {
	if os.Getenv("GDMU_UTILITY_ISOLATED") != "yes" {
		t.Skip("isolated database only")
	}
	ctx := context.Background()
	pool, e := pgxpool.New(ctx, "")
	if e != nil {
		t.Fatal(e)
	}
	defer pool.Close()
	var k string
	if e = pool.QueryRow(ctx, "SELECT utility.bind_room((utility.directory(2)->0->>'id')::bigint)->>'binding'").Scan(&k); e != nil {
		t.Fatal(e)
	}
	h := routes(Postgres{pool})
	var wg sync.WaitGroup
	for i := 0; i < 96; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			req := httptest.NewRequest("POST", "/v1/utilities/read", strings.NewReader(fmt.Sprintf(`{"binding":%q}`, k)))
			req.Header.Set("Content-Type", "application/json")
			w := httptest.NewRecorder()
			h.ServeHTTP(w, req)
			if w.Code != 200 || !strings.Contains(w.Body.String(), "-1.5") {
				t.Error("concurrent read", w.Code)
			}
		}()
	}
	wg.Wait()
	if pool.Stat().TotalConns() > 3 {
		t.Fatal("utility exceeded pool budget")
	}
}
