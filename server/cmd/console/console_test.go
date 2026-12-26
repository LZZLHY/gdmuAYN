package main

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"mime/multipart"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/pquerna/otp/totp"
)

func fixture() (*app, *time.Time) {
	now := time.Date(2026, 12, 26, 6, 17, 0, 0, time.UTC)
	a := newApp(nil, settings{VaultKey: random(), DebugSigner: random()})
	a.now = func() time.Time { return now }
	return a, &now
}
func req(method, path string, body any) *http.Request {
	var reader io.Reader
	if body != nil {
		buf, _ := json.Marshal(body)
		reader = bytes.NewReader(buf)
	}
	r := httptest.NewRequest(method, origin+path, reader)
	r.Header.Set("X-Console-Client", "1")
	r.Header.Set("Content-Type", "application/json")
	if method == "POST" {
		r.Header.Set("Origin", origin)
	}
	return r
}
func check(t *testing.T, a *app, r *http.Request, want int) *httptest.ResponseRecorder {
	t.Helper()
	w := httptest.NewRecorder()
	a.ServeHTTP(w, r)
	if w.Code != want {
		t.Fatalf("%s %s expected %d, got %d", r.Method, r.URL.Path, want, w.Code)
	}
	if w.Header().Get("Cache-Control") != "no-store" || !strings.Contains(w.Header().Get("Content-Security-Policy"), "frame-ancestors 'none'") || w.Header().Get("Access-Control-Allow-Origin") != "" {
		t.Fatal("protection headers")
	}
	return w
}
func TestOnlyOperatorOrigin(t *testing.T) {
	a, _ := fixture()
	check(t, a, req("GET", "/", nil), 200)
	for _, p := range []string{"/v1/campus", "/admin/", "/manage/session", "/readyz", "/assets/", "/?token=none", "/api/%73ession"} {
		check(t, a, req("GET", p, nil), 404)
	}
	for _, p := range []string{"/api/session", "/api/overview", "/api/drafts", "/api/transition", "/api/logout"} {
		r := req("POST", p, nil)
		check(t, a, r, 401)
	}
	for _, h := range []string{"gdmu.naiwa.org.cn", "127.0.0.1:18783", "admin.example.test.test"} {
		r := req("GET", "/", nil)
		r.Host = h
		check(t, a, r, 404)
	}
	for _, source := range []string{"https://gdmu.naiwa.org.cn", "null", "", "http://" + host} {
		r := req("POST", "/api/login", nil)
		r.Header.Set("Origin", source)
		check(t, a, r, 403)
	}
	r := req("GET", "/api/overview", nil)
	r.Header.Set("Sec-Fetch-Site", "same-site")
	check(t, a, r, 403)
	r = req("POST", "/api/login", nil)
	r.Header.Del("X-Console-Client")
	check(t, a, r, 403)
	check(t, a, req("POST", "/api/login", map[string]string{"extra": "value"}), 400)
	check(t, a, req("POST", "/api/login", credentials{Password: strings.Repeat("a", 5000)}), 400)
}
func TestLoginLimitAndTimeout(t *testing.T) {
	a, now := fixture()
	for i := 0; i < 8; i++ {
		check(t, a, req("POST", "/api/login", credentials{}), 401)
	}
	check(t, a, req("POST", "/api/login", credentials{}), 429)
	*now = now.Add(time.Minute)
	check(t, a, req("POST", "/api/login", credentials{}), 401)
	for _, age := range []time.Duration{idleAge, maxAge} {
		a.establish(httptest.NewRecorder())

		r := req("GET", "/api/session", nil)
		token := random()
		a.session.hash = hashed(token)
		r.AddCookie(&http.Cookie{Name: sessionCookie, Value: token})
		*now = now.Add(age)
		if age == maxAge {
			a.session.last = *now
		}
		check(t, a, r, 401)
	}
}
func TestSessionIsolation(t *testing.T) {
	a, _ := fixture()
	issue := func() *http.Cookie {
		w := httptest.NewRecorder()
		a.establish(w)
		c := w.Result().Cookies()[0]
		if !c.HttpOnly || !c.Secure || c.SameSite != http.SameSiteStrictMode || c.Domain != "" || c.Path != "/" || !strings.HasPrefix(c.Name, "__Host-") || strings.Contains(w.Body.String(), c.Value) {
			t.Fatal("cookie scope")
		}
		return c
	}
	old := issue()
	cookie := issue()
	r := req("GET", "/api/session", nil)
	r.AddCookie(old)
	check(t, a, r, 401)
	r = req("GET", "/api/session", nil)
	r.AddCookie(cookie)
	check(t, a, r, 200)
	r.AddCookie(cookie)
	check(t, a, r, 401)
	for _, op := range []string{"logout", "transition", "drafts"} {
		r = req("POST", "/api/"+op, struct{}{})
		r.AddCookie(cookie)
		check(t, a, r, 403)
		r.Header.Set("X-CSRF-Token", random())
		check(t, a, r, 403)
	}
	r = req("POST", "/api/logout", struct{}{})
	r.AddCookie(cookie)
	r.Header.Set("X-CSRF-Token", a.session.csrf)
	if check(t, a, r, 200).Result().Cookies()[0].MaxAge >= 0 {
		t.Fatal("cookie not cleared")
	}
	check(t, a, r, 401)
}
func TestSigningPolicy(t *testing.T) {
	a, _ := fixture()
	b := build{App: debugID, Channel: "beta", Signer: a.config.DebugSigner}
	if !a.trusted(b) {
		t.Fatal("trusted debug")
	}
	b.Channel = "stable"
	if a.trusted(b) {
		t.Fatal("stable accepts debug")
	}
	b.App = prodID
	if a.trusted(b) {
		t.Fatal("unconfigured release signer")
	}
	a.config.ReleaseSigner = random()
	b.Signer = a.config.ReleaseSigner
	if !a.trusted(b) {
		t.Fatal("release")
	}
	b.App = "invalid"
	if a.trusted(b) {
		t.Fatal("unrelated app")
	}
}
func TestConsolePostgres(t *testing.T) {
	if os.Getenv("GDMU_CONSOLE_ISOLATED") != "yes" {
		t.Skip("isolated PostgreSQL only")
	}
	ctx := context.Background()
	cfg, e := pgxpool.ParseConfig("")
	if e != nil || cfg.ConnConfig.Host != "127.0.0.1" || cfg.ConnConfig.Port != 29841 || cfg.ConnConfig.Database != "campus" || cfg.ConnConfig.User != "gdmu_console" {
		t.Fatal("unexpected test database")
	}
	pool, e := pgxpool.NewWithConfig(ctx, cfg)
	if e != nil {
		t.Fatal("test pool")
	}
	defer pool.Close()
	a, now := fixture()
	a.db = pool
	activate := random()
	a.activationFile = t.TempDir() + "/activation.hash"
	if os.WriteFile(a.activationFile, []byte(hashed(activate)), 0600) != nil || os.Chtimes(a.activationFile, *now, *now) != nil {
		t.Fatal("activation file")
	}
	sr := func() *httptest.ResponseRecorder {
		return check(t, a, req("POST", "/api/enroll/start", map[string]string{"activation": activate}), 200)
	}
	var payload struct{ Ticket, QR string }
	_ = json.Unmarshal(sr().Body.Bytes(), &payload)
	if len(payload.Ticket) != 64 || !strings.HasPrefix(payload.QR, "data:image/png;base64,") {
		t.Fatal("enrollment")
	}
	secret := a.pending.secret
	next := func() string {
		c, e := totp.GenerateCode(secret, *now)
		if e != nil {
			t.Fatal("TOTP generation")
		}
		return c
	}
	input := credentials{Account: "admin", Password: random(), Ticket: payload.Ticket, Code: next()}
	w := check(t, a, req("POST", "/api/enroll/finish", input), 200)
	first := w.Result().Cookies()[0]
	input.Ticket = ""
	check(t, a, req("POST", "/api/login", input), 401)
	check(t, a, req("POST", "/api/enroll/start", map[string]string{"activation": activate}), 401)
	*now = now.Add(90 * time.Second)
	input.Code = next()
	bad := input
	bad.Password = random()
	check(t, a, req("POST", "/api/login", bad), 401)
	w = check(t, a, req("POST", "/api/login", input), 200)
	cookie := w.Result().Cookies()[0]
	r := req("GET", "/api/overview", nil)
	r.AddCookie(first)
	check(t, a, r, 401)
	r = req("GET", "/api/overview", nil)
	r.AddCookie(cookie)
	check(t, a, r, 200)
	auth := func(r *http.Request) *http.Request {
		r.AddCookie(cookie)
		r.Header.Set("X-CSRF-Token", a.session.csrf)
		return r
	}
	if path := os.Getenv("CONSOLE_TEST_APK"); path != "" {
		a.config.DebugSigner = os.Getenv("CONSOLE_TEST_SIGNER")
		apk, e := os.ReadFile(path)
		if e != nil {
			t.Fatal("test fixture")
		}
		var body bytes.Buffer
		m := multipart.NewWriter(&body)
		_ = m.WriteField("channel", "beta")
		_ = m.WriteField("notes", "隔离测试")
		f, _ := m.CreateFormFile("apk", "internal.apk")
		_, _ = f.Write(apk)
		_ = m.Close()
		up := httptest.NewRequest("POST", origin+"/api/drafts", &body)
		up.Header.Set("Content-Type", m.FormDataContentType())
		up.Header.Set("Origin", origin)
		up.Header.Set("X-Console-Client", "1")
		check(t, a, auth(up), 201)
		t.Log("signed APK inspected and stored as an isolated draft")
	}
	for i := 1; i <= 2; i++ {
		raw := fmt.Sprintf("synthetic-%d", i)
		b := build{App: debugID, Channel: "beta", Version: fmt.Sprint(i), Code: int64(i), Signer: a.config.DebugSigner, Hash: hashed(raw), Note: "synthetic"}
		if e := a.saveDraft(ctx, &b, []byte(raw)); e != nil {
			t.Fatal(e)
		}
		var live int64
		if e := pool.QueryRow(ctx, "SELECT coalesce(max(id),0) FROM campus_releases WHERE state='live'").Scan(&live); e != nil {
			t.Fatal(e)
		}
		v := change{ID: b.ID, Action: "publish", Code: b.Code, Hash: b.Hash, Current: live, OTP: next()}
		put := func(code int) { check(t, a, auth(req("POST", "/api/transition", v)), code) }
		put(403)
		*now = now.Add(90 * time.Second)
		v.OTP = next()
		v.Current = -1
		put(409)
		v.Current = live
		put(200)
		if i == 2 {
			*now = now.Add(90 * time.Second)
			v.Current = b.ID
			v.OTP = next()
			v.Action = "retire"
			put(200)
		}
	}
	w = check(t, a, auth(req("GET", "/api/overview", nil)), 200)
	for _, s := range []string{activate, secret, input.Password, cookie.Value, a.session.csrf} {
		if strings.Contains(w.Body.String(), s) {
			t.Fatal("sensitive data in dashboard")
		}
	}
	var count int
	if e := pool.QueryRow(ctx, "SELECT count(*) FROM campus_releases WHERE state='live'").Scan(&count); e != nil || count != 0 {
		t.Fatal("retire failed")
	}
	if _, e = pool.Exec(ctx, "DELETE FROM control.audit"); e == nil {
		t.Fatal("can delete audit")
	}
	check(t, a, auth(req("POST", "/api/logout", struct{}{})), 200)
	check(t, a, auth(req("GET", "/api/session", nil)), 401)
	*now = now.Add(90 * time.Second)
	input.Code = next()
	cookie = check(t, a, req("POST", "/api/login", input), 200).Result().Cookies()[0]
	*now = now.Add(90 * time.Second)
	replacement := random()
	change := map[string]string{"current": input.Password, "next": replacement, "code": next()}
	check(t, a, auth(req("POST", "/api/password", change)), 200)
	check(t, a, auth(req("GET", "/api/session", nil)), 401)
	*now = now.Add(90 * time.Second)
	input.Code = next()
	check(t, a, req("POST", "/api/login", input), 401)
	input.Password = replacement
	cookie = check(t, a, req("POST", "/api/login", input), 200).Result().Cookies()[0]
	verifyDevice(t, a, now, auth, next)
	verifyBrowserLifecycle(t, a, now, input, next)
}

func TestActivationDeadline(t *testing.T) {
	a, now := fixture()
	a.activationFile = t.TempDir() + "/activation.hash"
	if a.activeCode() != "" {
		t.Fatal("missing file")
	}
	v := hashed(random())
	if os.WriteFile(a.activationFile, []byte(v), 0600) != nil || os.Chtimes(a.activationFile, *now, *now) != nil {
		t.Fatal("test activation file")
	}
	if a.activeCode() != v {
		t.Fatal("valid code")
	}
	*now = now.Add(10 * time.Minute)
	if a.activeCode() != "" {
		t.Fatal("expired code")
	}
}
