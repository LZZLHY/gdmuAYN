package main

import (
	"bytes"
	"compress/gzip"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestImmutableAssetsOnly(t *testing.T) {
	a, _ := fixture()
	for _, site := range []string{"none", "same-origin", "same-site", "cross-site", ""} {
		r := req("GET", "/", nil)
		r.Header.Set("Sec-Fetch-Site", site)
		w := check(t, a, r, 200)
		if strings.Contains(w.Body.String(), "data-guest") != (site == "none" || site == "same-origin") || len(w.Header().Values("Link")) < 2 {
			t.Fatal("entry hints or cookie-free marker")
		}
		r.AddCookie(&http.Cookie{Name: rememberCookie, Value: "present"})
		if strings.Contains(check(t, a, r, 200).Body.String(), "data-guest") {
			t.Fatal("skipped session recovery")
		}
	}
	if len(compressed) < 2 {
		t.Fatal("production bundle not compressed")
	}
	for name := range compressed {
		r := req("GET", "/"+name, nil)
		r.Header.Set("Accept-Encoding", "br, gzip")
		w := httptest.NewRecorder()
		a.ServeHTTP(w, r)
		if w.Code != 200 || w.Header().Get("Content-Encoding") != "gzip" || w.Header().Get("Vary") != "Accept-Encoding" || !strings.Contains(w.Header().Get("Cache-Control"), "immutable") {
			t.Fatal("bad static caching")
		}
		z, e := gzip.NewReader(w.Body)
		if e != nil {
			t.Fatal(e)
		}
		raw, e := io.ReadAll(z)
		if e != nil {
			t.Fatal(e)
		}
		_ = z.Close()
		want, _ := ui.ReadFile("ui/" + name)
		if !bytes.Equal(raw, want) {
			t.Fatal("bundle content changed")
		}
		r.Header.Set("Accept-Encoding", "gzip;q=0")
		w = httptest.NewRecorder()
		a.ServeHTTP(w, r)
		if w.Header().Get("Content-Encoding") != "" || !bytes.Equal(w.Body.Bytes(), want) {
			t.Fatal("fallback")
		}
	}
	for _, path := range []string{"/", "/assets/missing.js"} {
		r := req("GET", path, nil)
		r.Header.Set("Accept-Encoding", "gzip")
		code := 200
		if path != "/" {
			code = 404
		}
		w := check(t, a, r, code)
		if w.Header().Get("Content-Encoding") != "" {
			t.Fatal("not an immutable asset")
		}
	}
	r := req("POST", "/api/bootstrap", struct{}{})
	r.Header.Set("Accept-Encoding", "gzip")
	w := check(t, a, r, 200)
	if w.Header().Get("Content-Encoding") != "" || w.Header().Get("Set-Cookie") != "" || !strings.Contains(w.Body.String(), `"authenticated":false`) {
		t.Fatal("guest bootstrap")
	}
	for _, path := range []string{"/api/bootstrap", "/api/forget", "/api/browsers/revoke"} {
		r := req("POST", path, struct{}{})
		r.Header.Set("Origin", "https://gdmu.naiwa.org.cn")
		check(t, a, r, 403)
		r.Header.Del("Origin")
		check(t, a, r, 403)
	}
}

type browserView struct {
	Auth     bool           `json:"authenticated"`
	CSRF     string         `json:"csrf"`
	Expiry   time.Time      `json:"rememberUntil"`
	Snapshot map[string]any `json:"snapshot"`
}

func readView(t *testing.T, w *httptest.ResponseRecorder, auth bool) browserView {
	t.Helper()
	var view browserView
	if json.Unmarshal(w.Body.Bytes(), &view) != nil || view.Auth != auth {
		t.Fatalf("unexpected bootstrap auth, wanted %t", auth)
	}
	if auth && (view.CSRF == "" || view.Snapshot == nil || !strings.Contains(w.Header().Get("Server-Timing"), "overview;dur=")) {
		t.Fatal("missing single-response bootstrap data")
	}
	if !auth && (view.CSRF != "" || view.Snapshot != nil) {
		t.Fatal("anonymous data exposure")
	}
	return view
}
func getCookie(t *testing.T, w *httptest.ResponseRecorder, name string) *http.Cookie {
	t.Helper()
	for _, c := range w.Result().Cookies() {
		if c.Name == name {
			if !c.HttpOnly || !c.Secure || c.SameSite != http.SameSiteStrictMode || c.Domain != "" || c.Path != "/" || len(c.Value) == 0 || strings.Contains(w.Body.String(), c.Value) {
				t.Fatal("cookie policy")
			}
			return c
		}
	}
	t.Fatalf("no %s", name)
	return nil
}
func verifyBrowserLifecycle(t *testing.T, a *app, now *time.Time, input credentials, next func() string) {
	login := func(trust bool) *httptest.ResponseRecorder {
		*now = now.Add(90 * time.Second)
		input.Remember = trust
		input.Code = next()
		r := req("POST", "/api/login", input)
		r.Header.Set("X-Console-Start", "1")
		r.Header.Set("User-Agent", "Windows Chrome/130.0")
		start := time.Now()
		w := check(t, a, r, 200)
		view := readView(t, w, true)
		t.Logf("isolated login+overview took %s, %s", time.Since(start).Round(time.Millisecond), w.Header().Get("Server-Timing"))
		if trust != !view.Expiry.IsZero() {
			t.Fatal("trust not opt-in")
		}
		return w
	}
	boot := func(c *http.Cookie, status int) *httptest.ResponseRecorder {
		r := req("POST", "/api/bootstrap", struct{}{})
		r.AddCookie(c)
		return check(t, a, r, status)
	}
	normal := login(false)
	if len(normal.Result().Cookies()) != 1 {
		t.Fatal("unrequested credential")
	}
	ordinary := getCookie(t, normal, sessionCookie)
	*now = now.Add(idleAge)
	readView(t, boot(ordinary, 200), false)
	initial := login(true)
	start := *now
	short := getCookie(t, initial, sessionCookie)
	first := getCookie(t, initial, rememberCookie)
	if first.MaxAge != 604800 || short.MaxAge != 3600 {
		t.Fatal("incorrect trust lifetime")
	}
	readView(t, boot(short, 200), true)
	// A grant itself is never an API session, and a server restart must not lose it.
	for _, path := range []string{"/api/overview", "/api/browsers", "/api/transition", "/api/password", "/api/drafts", "/api/devices/add"} {
		r := req("POST", path, struct{}{})
		r.AddCookie(first)
		check(t, a, r, 401)
	}
	restarted := newApp(a.db, a.config)
	restarted.now = a.now
	a = restarted
	*now = now.Add(24 * time.Hour)
	started := time.Now()
	resumed := boot(first, 200)
	s := readView(t, resumed, true)
	t.Logf("isolated restart+restore+overview took %s, %s", time.Since(started).Round(time.Millisecond), resumed.Header().Get("Server-Timing"))
	rotated := getCookie(t, resumed, rememberCookie)
	if rotated.Value == first.Value || rotated.MaxAge != 6*86400 || !s.Expiry.Equal(start.Add(rememberAge)) {
		t.Fatal("rotation or absolute expiry")
	}
	stale := boot(first, 409)
	if stale.Header().Get("Set-Cookie") != "" {
		t.Fatal("concurrent restore overwrote session")
	}
	readView(t, boot(getCookie(t, resumed, sessionCookie), 200), true)
	*now = now.Add(6 * time.Second)
	readView(t, boot(first, 200), false)
	readView(t, boot(rotated, 200), false)
	readView(t, boot(getCookie(t, resumed, sessionCookie), 200), false)
	initial = login(true)
	first = getCookie(t, initial, rememberCookie)
	*now = now.Add(rememberAge - 5*time.Second)
	w := boot(first, 200)
	if getCookie(t, w, sessionCookie).MaxAge > 5 || getCookie(t, w, rememberCookie).MaxAge > 5 {
		t.Fatal("extended past day seven")
	}
	*now = now.Add(5 * time.Second)
	readView(t, boot(getCookie(t, w, sessionCookie), 200), false)
	readView(t, boot(getCookie(t, w, rememberCookie), 200), false)
	initial = login(true)
	first = getCookie(t, initial, rememberCookie)
	short = getCookie(t, initial, sessionCookie)
	r := req("POST", "/api/logout", struct{}{})
	r.AddCookie(short)
	r.Header.Set("X-CSRF-Token", readView(t, initial, true).CSRF)
	w = check(t, a, r, 200)
	if len(w.Result().Cookies()) != 2 {
		t.Fatal("did not clear both cookies")
	}
	readView(t, boot(first, 200), false)
	initial = login(true)
	first = getCookie(t, initial, rememberCookie)
	*now = now.Add(idleAge)
	r = req("POST", "/api/forget", struct{}{})
	r.AddCookie(first)
	check(t, a, r, 200)
	readView(t, boot(first, 200), false)
	victim := login(true)
	admin := login(true)
	owner := getCookie(t, admin, sessionCookie)
	csrf := readView(t, admin, true).CSRF
	authenticated := func(r *http.Request) *http.Request { r.AddCookie(owner); r.Header.Set("X-CSRF-Token", csrf); return r }
	list := check(t, a, authenticated(req("GET", "/api/browsers", nil)), 200)
	id := strings.Split(getCookie(t, victim, rememberCookie).Value, ".")[0]
	if !strings.Contains(list.Body.String(), id) {
		t.Fatal("missing trusted browser")
	}
	*now = now.Add(time.Minute)
	revoke := map[string]string{"id": id, "code": next()}
	check(t, a, authenticated(req("POST", "/api/browsers/revoke", revoke)), 200)
	readView(t, boot(getCookie(t, victim, rememberCookie), 200), false)
	readView(t, boot(getCookie(t, victim, sessionCookie), 200), false)
	readView(t, boot(owner, 200), true)
	*now = now.Add(time.Minute)
	change := map[string]string{"current": input.Password, "next": random(), "code": next()}
	check(t, a, authenticated(req("POST", "/api/password", change)), 200)
	readView(t, boot(getCookie(t, admin, rememberCookie), 200), false)
	readView(t, boot(owner, 200), false)
}
