// Command console runs the operator origin. It never mounts the public Go mux.
package main

import (
	"bytes"
	"context"
	"crypto/rand"
	"crypto/sha256"
	"embed"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"io/fs"
	"log"
	"mime"
	"net"
	"net/http"
	"os"
	"os/signal"
	"path"
	"strings"
	"sync"
	"syscall"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"
)

const origin = "https://admin.example.test"
const host = "admin.example.test"
const sessionCookie = "__Host-gdmu-console"
const maxAge = time.Hour
const idleAge = 15 * time.Minute

//go:embed ui
var ui embed.FS

type settings struct {
	Password      string `json:"dbPassword"`
	VaultKey      string `json:"vaultKey"`
	DebugSigner   string `json:"debugSigner"`
	ReleaseSigner string `json:"releaseSigner"`
}

type app struct {
	db              *pgxpool.Pool
	config          settings
	now             func() time.Time
	mu              sync.Mutex
	lifecycle       sync.Mutex
	session         session
	browserSessions map[string]session
	pending         enrollment
	activationFile  string
	budget          map[string]limit
	nonces          map[string]time.Time
	expensive       chan struct{}
	upload          chan struct{}
}

func main() {
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	raw, e := os.ReadFile("/run/secrets/console.json")
	var cfg settings
	if e != nil || json.Unmarshal(raw, &cfg) != nil || len(cfg.Password) < 32 || !digest.MatchString(cfg.VaultKey) {
		log.Fatal("missing console secrets")
	}
	poolcfg, e := pgxpool.ParseConfig("host=console-db port=5432 user=gdmu_console dbname=campus sslmode=disable connect_timeout=4")
	if e != nil {
		log.Fatal("invalid database configuration")
	}
	poolcfg.ConnConfig.Password = cfg.Password
	poolcfg.MaxConns = 4
	db, e := pgxpool.NewWithConfig(ctx, poolcfg)
	if e != nil {
		log.Fatal("database unavailable")
	}
	defer db.Close()
	a := newApp(db, cfg)
	a.activationFile = "/run/secrets/activation.hash"
	srv := http.Server{Addr: ":18784", Handler: a, MaxHeaderBytes: 16384, ReadHeaderTimeout: 5 * time.Second, ReadTimeout: 100 * time.Second, WriteTimeout: 160 * time.Second, IdleTimeout: 45 * time.Second}
	go func() {
		<-ctx.Done()
		c, cancel := context.WithTimeout(context.Background(), 10*time.Second)
		defer cancel()
		_ = srv.Shutdown(c)
	}()
	log.Print("operator service ready")
	if err := srv.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
		log.Fatal("operator listener failed")
	}
}
func newApp(db *pgxpool.Pool, cfg settings) *app {
	return &app{db: db, config: cfg, now: time.Now, budget: make(map[string]limit), expensive: make(chan struct{}, 2), upload: make(chan struct{}, 1)}
}
func random() string         { var b [32]byte; rand.Read(b[:]); return hex.EncodeToString(b[:]) }
func hashed(v string) string { h := sha256.Sum256([]byte(v)); return hex.EncodeToString(h[:]) }
func send(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(v)
}
func fail(w http.ResponseWriter, status int, reason string) {
	send(w, status, map[string]string{"error": reason})
}
func invalid(w http.ResponseWriter)     { fail(w, 400, "请核对输入内容。") }
func unavailable(w http.ResponseWriter) { fail(w, 503, "服务暂时不可用，请稍后重试。") }
func read(w http.ResponseWriter, r *http.Request, dst any) bool {
	media, _, err := mime.ParseMediaType(r.Header.Get("Content-Type"))
	if err != nil || media != "application/json" {
		return false
	}
	d := json.NewDecoder(http.MaxBytesReader(w, r.Body, 4096))
	d.DisallowUnknownFields()
	return d.Decode(dst) == nil && d.Decode(&struct{}{}) == io.EOF
}
func (a *app) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	h := w.Header()
	h.Set("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'self'; font-src 'self'; img-src 'self' data: blob:; media-src blob:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'; object-src 'none'")
	h.Set("X-Content-Type-Options", "nosniff")
	h.Set("X-Frame-Options", "DENY")
	h.Set("Cross-Origin-Resource-Policy", "same-origin")
	h.Set("Cross-Origin-Opener-Policy", "same-origin")
	h.Set("Referrer-Policy", "no-referrer")
	h.Set("Permissions-Policy", "camera=(), microphone=(), geolocation=()")
	h.Set("Cache-Control", "no-store")
	h.Set("X-Robots-Tag", "noindex, nofollow, noarchive")
	if r.Host != host || r.URL.RawQuery != "" || r.URL.ForceQuery || r.URL.RawPath != "" || r.URL.Path != path.Clean(r.URL.Path) || r.Header.Get("Authorization") != "" {
		http.NotFound(w, r)
		return
	}
	if r.Method != "GET" && r.Method != "POST" && r.Method != "HEAD" {
		fail(w, 405, "不支持此操作。")
		return
	}
	if !strings.HasPrefix(r.URL.Path, "/api/") {
		if r.Method == "POST" {
			http.NotFound(w, r)
			return
		}
		name := strings.TrimPrefix(r.URL.Path, "/")
		if name == "" {
			name = "index.html"
		} else if !strings.HasPrefix(name, "assets/") || !fs.ValidPath(name) {
			http.NotFound(w, r)
			return
		}
		asset, e := ui.ReadFile("ui/" + name)
		if e != nil {
			http.NotFound(w, r)
			return
		}
		if name == "index.html" {
			// On a direct navigation a cookie-free request can render the form
			// immediately. External links still bootstrap since Strict cookies
			// may have been withheld from that navigation by the browser.
			site := r.Header.Get("Sec-Fetch-Site")
			if (site == "none" || site == "same-origin") && len(r.CookiesNamed(sessionCookie)) == 0 && len(r.CookiesNamed(rememberCookie)) == 0 {
				asset = bytes.Replace(asset, []byte(`<div id="app"`), []byte(`<div id="app" data-guest="true"`), 1)
			}
			for _, hint := range preloadLinks {
				h.Add("Link", hint)
			}
		} else {
			h.Set("Cache-Control", "public, max-age=31536000, immutable")
			if gzip, ok := compressed[name]; ok {
				h.Set("Vary", "Accept-Encoding")
				if acceptsGzip(r.Header.Get("Accept-Encoding")) {
					h.Set("Content-Encoding", "gzip")
					asset = gzip
				}
			}
		}
		http.ServeContent(w, r, name, time.Time{}, bytes.NewReader(asset))
		return
	}
	if strings.HasPrefix(r.URL.Path, devicePrefix) {
		a.machine(w, r)
		return
	}
	if hasProof(r) {
		fail(w, 403, "设备授权不能执行管理员操作。")
		return
	}
	// Fetch metadata and the explicit client header must agree with the admin origin.
	if r.Header.Get("X-Console-Client") != "1" || (r.Header.Get("Sec-Fetch-Site") != "" && r.Header.Get("Sec-Fetch-Site") != "same-origin") || len(r.Header.Values("Origin")) > 1 || (r.Header.Get("Origin") != "" && r.Header.Get("Origin") != origin) || (r.Method == "POST" && r.Header.Get("Origin") != origin) {
		fail(w, 403, "请从管理工作台操作。")
		return
	}
	if r.Method == "GET" && (r.ContentLength != 0 || len(r.TransferEncoding) > 0) {
		invalid(w)
		return
	}
	switch r.Method + " " + r.URL.Path {
	case "POST /api/bootstrap":
		a.bootstrap(w, r)
		return
	case "POST /api/forget":
		a.forget(w, r)
		return
	case "POST /api/login", "POST /api/enroll/start", "POST /api/enroll/finish":
		a.authenticate(w, r)
		return
	}
	s, ok := a.authorize(r)
	if !ok {
		fail(w, 401, "请重新登录管理工作台。")
		return
	}
	if r.Method == "POST" && (len(r.Header.Values("X-CSRF-Token")) != 1 || !equal(s.csrf, r.Header.Get("X-CSRF-Token"))) {
		fail(w, 403, "页面已过期，请重新加载。")
		return
	}
	switch r.Method + " " + r.URL.Path {
	case "POST /api/logout":
		a.lock(w, r, s)
	case "POST /api/password":
		a.changePassword(w, r, s)
	case "GET /api/browsers":
		a.listBrowsers(w, r, s)
	case "POST /api/browsers/revoke":
		a.revokeBrowser(w, r, s)
	case "GET /api/session":
		send(w, 200, a.sessionInfo(s))
	case "GET /api/overview":
		a.overview(w, r)
	case "POST /api/utilities/chart":
		a.utilityChart(w, r)
	case "POST /api/utilities/list":
		a.utilityList(w, r)
	case "POST /api/feedback/list":
		a.listFeedback(w, r)
	case "POST /api/feedback/update", "POST /api/feedback/delete":
		a.changeFeedback(w, r)
	case "POST /api/feedback/media":
		a.feedbackFile(w, r)
	case "POST /api/drafts":
		a.draft(w, r, s, nil)
	case "POST /api/devices/add", "POST /api/devices/revoke":
		a.editDevice(w, r, s)
	case "POST /api/transition":
		a.transition(w, r, s)
	default:
		http.NotFound(w, r)
	}
}
func clientID(r *http.Request) string {
	raw := r.Header.Get("X-Console-IP")
	if net.ParseIP(raw) == nil {
		raw, _, _ = net.SplitHostPort(r.RemoteAddr)
	}
	return hashed(raw)
}

func (a *app) activeCode() string {
	f, e := os.Open(a.activationFile)
	if e != nil {
		return ""
	}
	defer f.Close()
	info, e := f.Stat()
	if e != nil || info.Size() > 128 || !info.Mode().IsRegular() {
		return ""
	}
	age := a.now().Sub(info.ModTime())
	if age < 0 || age >= 10*time.Minute {
		return ""
	}
	b, e := io.ReadAll(f)
	if e != nil {
		return ""
	}
	v := strings.TrimSpace(string(b))
	if !digest.MatchString(v) {
		return ""
	}
	return v
}
