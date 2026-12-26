package main

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"embed"
	"encoding/json"
	"errors"
	"fmt"
	"github.com/jackc/pgx/v5"
	"io"
	"io/fs"
	"log"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"
)

//go:embed dashboard
var panel embed.FS

const debugApp = "cn.gdmuayn.campus.debug"
const productionApp = "cn.gdmuayn.campus"
const adminHost = "127.0.0.1:18783"
const maxPackage = 80 << 20

type Release struct {
	ID        int64     `json:"id"`
	App       string    `json:"package"`
	Channel   string    `json:"channel"`
	Code      int64     `json:"code"`
	Version   string    `json:"version"`
	Notes     string    `json:"notes"`
	SHA       string    `json:"sha256"`
	Bytes     int64     `json:"bytes"`
	State     string    `json:"state"`
	Created   time.Time `json:"created"`
	Available bool      `json:"available"`
}

const columns = "id,app,channel,code,version,notes,sha,octet_length(apk),state,created"

func (m *Release) scan(row pgx.Row) error {
	e := row.Scan(&m.ID, &m.App, &m.Channel, &m.Code, &m.Version, &m.Notes, &m.SHA, &m.Bytes, &m.State, &m.Created)
	m.Available = m.State == "live"
	return e
}
func validTrack(pkg, ch string) bool {
	return (pkg == debugApp || pkg == productionApp) && (ch == "stable" || ch == "beta")
}
func jsonResponse(w http.ResponseWriter, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	_ = json.NewEncoder(w).Encode(v)
}
func publicUpdates(mux *http.ServeMux, db Postgres) {
	mux.HandleFunc("GET /v1/android/{package}/{channel}", func(w http.ResponseWriter, r *http.Request) {
		app, ch := r.PathValue("package"), r.PathValue("channel")
		if !validTrack(app, ch) {
			http.NotFound(w, r)
			return
		}
		w.Header().Set("Cache-Control", "no-store")
		var m Release
		err := m.scan(db.QueryRow(r.Context(), "SELECT "+columns+" FROM campus_releases WHERE app=$1 AND channel=$2 AND state='live'", app, ch))
		if errors.Is(err, pgx.ErrNoRows) {
			jsonResponse(w, map[string]bool{"available": false})
			return
		}
		if err != nil {
			http.Error(w, "unavailable", 503)
			return
		}
		jsonResponse(w, m)
	})
	mux.HandleFunc("GET /v1/apk/{hash}", func(w http.ResponseWriter, r *http.Request) {
		sha := r.PathValue("hash")
		if !shaPattern.MatchString(sha) {
			http.NotFound(w, r)
			return
		}
		var b []byte
		e := db.QueryRow(r.Context(), "SELECT apk FROM campus_releases WHERE sha=$1 AND state='live' LIMIT 1", sha).Scan(&b)
		if e != nil {
			http.NotFound(w, r)
			return
		}
		w.Header().Set("Content-Type", "application/vnd.android.package-archive")
		w.Header().Set("Content-Disposition", "attachment; filename=gdmu-campus.apk")
		w.Header().Set("Cache-Control", "no-store")
		w.Header().Set("Content-Length", strconv.Itoa(len(b)))
		_, _ = w.Write(b)
	})
}

var shaPattern = regexp.MustCompile("^[0-9a-f]{64}$")
var packageHeader = regexp.MustCompile(`(?m)^package: name='([^']+)' versionCode='([1-9][0-9]{0,9})' versionName='([a-zA-Z0-9._+-]{1,64})'`)
var certPattern = regexp.MustCompile(`(?m)^Signer #[0-9]+ certificate SHA-256 digest: ([a-fA-F0-9]{64})\s*$`)

func inspect(ctx context.Context, apk []byte, ch string) (Release, string, error) {
	var m Release
	fail := errors.New("安装包、包名或签名不符合项目配置")
	dir := os.Getenv("CAMPUS_ANDROID_TOOLS")
	if !filepath.IsAbs(dir) {
		return m, "", errors.New("尚未配置本机安卓验包工具")
	}
	file, e := os.CreateTemp("", "gdmu-*.apk")
	if e != nil {
		return m, "", fail
	}
	defer os.Remove(file.Name())
	_, e = file.Write(apk)
	closeErr := file.Close()
	if e != nil || closeErr != nil {
		return m, "", fail
	}
	ctx, cancel := context.WithTimeout(ctx, 35*time.Second)
	defer cancel()
	info, e := exec.CommandContext(ctx, filepath.Join(dir, "aapt"), "dump", "badging", file.Name()).Output()
	head := packageHeader.FindSubmatch(info)
	if e != nil || len(head) != 4 || !validTrack(string(head[1]), ch) {
		return m, "", fail
	}
	m.App = string(head[1])
	m.Channel = ch
	m.Version = string(head[3])
	m.Code, _ = strconv.ParseInt(string(head[2]), 10, 64)
	if m.Code > 2100000000 {
		return m, "", fail
	}
	cert := os.Getenv("CAMPUS_RELEASE_CERT")
	if m.App == debugApp {
		cert = os.Getenv("CAMPUS_DEBUG_CERT")
		if ch != "beta" {
			return m, "", errors.New("调试包只能进入测试通道")
		}
	}
	if !shaPattern.MatchString(cert) {
		return m, "", errors.New("该包名尚未固定受信任的签名证书")
	}
	sign, e := exec.CommandContext(ctx, "java", "-jar", filepath.Join(dir, "lib", "apksigner.jar"), "verify", "--print-certs", file.Name()).Output()
	matches := certPattern.FindAllSubmatch(sign, -1)
	if e != nil || len(matches) != 1 || !strings.EqualFold(string(matches[0][1]), cert) {
		return m, "", fail
	}
	m.SHA = fmt.Sprintf("%x", sha256.Sum256(apk))
	return m, cert, nil
}

func adminRoutes(db Postgres, key string) http.Handler {
	mux := http.NewServeMux()
	registerCatalogAdmin(mux, db)
	var mu sync.Mutex
	sessions := make(map[string]time.Time)
	mux.HandleFunc("POST /manage/session", func(w http.ResponseWriter, r *http.Request) {
		token := fmt.Sprintf("%x", randBytes())
		mu.Lock()
		for k, expiry := range sessions {
			if time.Now().After(expiry) {
				delete(sessions, k)
			}
		}
		sessions["Bearer "+token] = time.Now().Add(30 * time.Minute)
		mu.Unlock()
		jsonResponse(w, map[string]string{"access": token})
	})
	mux.HandleFunc("POST /manage/lock", func(w http.ResponseWriter, r *http.Request) {
		mu.Lock()
		delete(sessions, r.Header.Get("Authorization"))
		mu.Unlock()
		jsonResponse(w, map[string]bool{"ok": true})
	})
	files, _ := fs.Sub(panel, "dashboard")
	mux.Handle("GET /admin/", http.StripPrefix("/admin/", http.FileServer(http.FS(files))))
	mux.HandleFunc("GET /manage/versions", func(w http.ResponseWriter, r *http.Request) {
		rows, e := db.Query(r.Context(), "SELECT "+columns+" FROM campus_releases ORDER BY created DESC LIMIT 250")
		if e != nil {
			http.Error(w, "数据库暂时不可用", 503)
			return
		}
		defer rows.Close()
		list := []Release{}
		for rows.Next() {
			var m Release
			if e = m.scan(rows); e != nil {
				http.Error(w, "数据异常", 500)
				return
			}
			list = append(list, m)
		}
		if rows.Err() != nil {
			http.Error(w, "数据库读取中断", 503)
			return
		}
		jsonResponse(w, list)
	})
	mux.HandleFunc("GET /manage/events", func(w http.ResponseWriter, r *http.Request) {
		rows, e := db.Query(r.Context(), `SELECT v.version,v.app,v.channel,l.action,l.happened FROM campus_release_events l JOIN campus_releases v ON v.id=l.release_id ORDER BY l.id DESC LIMIT 250`)
		if e != nil {
			http.Error(w, "无法读取记录", 503)
			return
		}
		defer rows.Close()
		events := []map[string]any{}
		for rows.Next() {
			var version, app, ch, action string
			var at time.Time
			if rows.Scan(&version, &app, &ch, &action, &at) != nil {
				http.Error(w, "记录异常", 500)
				return
			}
			events = append(events, map[string]any{"version": version, "app": app, "channel": ch, "action": action, "at": at})
		}
		jsonResponse(w, events)
	})
	mux.HandleFunc("POST /manage/versions", func(w http.ResponseWriter, r *http.Request) {
		r.Body = http.MaxBytesReader(w, r.Body, maxPackage+65536)
		if err := r.ParseMultipartForm(2 << 20); err != nil {
			http.Error(w, "需要上传小于 80 MiB 的 APK", 400)
			return
		}
		defer r.MultipartForm.RemoveAll()
		file, _, err := r.FormFile("apk")
		notes := strings.TrimSpace(r.PostFormValue("notes"))
		if err != nil {
			http.Error(w, "请选择 APK 文件", 400)
			return
		}
		defer file.Close()
		data, err := io.ReadAll(io.LimitReader(file, maxPackage+1))
		if err != nil || len(data) == 0 || len(data) > maxPackage || len([]rune(notes)) > 4000 || notes == "" {
			http.Error(w, "检查文件大小和更新说明", 400)
			return
		}
		m, signer, err := inspect(r.Context(), data, r.PostFormValue("channel"))
		if err != nil {
			http.Error(w, err.Error(), 400)
			return
		}
		tx, e := db.Begin(r.Context())
		if e != nil {
			http.Error(w, "保存失败", 503)
			return
		}
		defer tx.Rollback(r.Context())
		e = tx.QueryRow(r.Context(), `INSERT INTO campus_releases(app,channel,code,version,notes,sha,signer,apk)
     VALUES ($1,$2,$3,$4,$5,$6,$7,$8) RETURNING id`, m.App, m.Channel, m.Code, m.Version, notes, m.SHA, signer, data).Scan(&m.ID)
		if e != nil {
			http.Error(w, "该通道已存在相同版本号，或文件保存失败", 409)
			return
		}
		if _, e = tx.Exec(r.Context(), "INSERT INTO campus_release_events(release_id,action) VALUES($1,'draft')", m.ID); e != nil || tx.Commit(r.Context()) != nil {
			http.Error(w, "草稿未提交", 500)
			return
		}
		jsonResponse(w, map[string]int64{"id": m.ID})
	})
	mux.HandleFunc("POST /manage/versions/{id}/{action}", func(w http.ResponseWriter, r *http.Request) {
		id, err := strconv.ParseInt(r.PathValue("id"), 10, 64)
		action := r.PathValue("action")
		if err != nil || id <= 0 || (action != "publish" && action != "retire") {
			http.Error(w, "无效操作", 400)
			return
		}
		if err = transition(r.Context(), db, id, action); err != nil {
			http.Error(w, "状态已变化、版本号不递增或签名配置无效，请刷新核对", 409)
			return
		}
		jsonResponse(w, map[string]bool{"ok": true})
	})
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Cache-Control", "no-store")
		w.Header().Set("Content-Security-Policy", "default-src 'self'; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'; object-src 'none'; form-action 'self'")
		w.Header().Set("Referrer-Policy", "no-referrer")
		w.Header().Set("X-Content-Type-Options", "nosniff")
		if r.Host != adminHost || r.URL.RawQuery != "" || r.Header.Get("Origin") != "" && r.Header.Get("Origin") != "http://"+adminHost {
			http.Error(w, "Forbidden", 403)
			return
		}
		if !strings.HasPrefix(r.URL.Path, "/admin/") || r.Method != http.MethodGet {
			token := r.Header.Get("Authorization")
			mu.Lock()
			until := sessions[token]
			mu.Unlock()
			isRoot := len(key) >= 32 && subtle.ConstantTimeCompare([]byte(token), []byte("Bearer "+key)) == 1
			if !isRoot && (r.URL.Path == "/manage/session" || !time.Now().Before(until)) {
				http.Error(w, "管理凭据无效", 401)
				return
			}
		}
		mux.ServeHTTP(w, r)
	})
}
func randBytes() []byte { b := make([]byte, 32); _, _ = rand.Read(b); return b }

func transition(ctx context.Context, db Postgres, id int64, action string) error {
	tx, err := db.Begin(ctx)
	if err != nil {
		return err
	}
	defer tx.Rollback(ctx)
	if _, err = tx.Exec(ctx, "LOCK TABLE campus_releases IN SHARE ROW EXCLUSIVE MODE"); err != nil {
		return err
	}
	var app, ch, state, signer string
	var code int64
	if err = tx.QueryRow(ctx, "SELECT app,channel,state,signer,code FROM campus_releases WHERE id=$1", id).Scan(&app, &ch, &state, &signer, &code); err != nil {
		return err
	}
	next := "retired"
	if action == "publish" && state == "draft" {
		pinned := os.Getenv("CAMPUS_RELEASE_CERT")
		if app == debugApp {
			pinned = os.Getenv("CAMPUS_DEBUG_CERT")
		}
		if !shaPattern.MatchString(pinned) || signer != pinned {
			return errors.New("certificate")
		}
		var highest int64
		if err = tx.QueryRow(ctx, "SELECT COALESCE(MAX(code),0) FROM campus_releases WHERE app=$1 AND channel=$2 AND state!='draft'", app, ch).Scan(&highest); err != nil || code <= highest {
			return errors.New("stale")
		}
		_, err = tx.Exec(ctx, `WITH old AS (UPDATE campus_releases SET state='retired',changed=NOW() WHERE app=$1 AND channel=$2 AND state='live' RETURNING id)
    INSERT INTO campus_release_events (release_id,action) SELECT id,'superseded' FROM old`, app, ch)
		if err != nil {
			return err
		}
		next = "live"
	} else if action != "retire" || state != "live" {
		return errors.New("state")
	}
	if _, err = tx.Exec(ctx, "UPDATE campus_releases SET state=$1,changed=NOW() WHERE id=$2", next, id); err != nil {
		return err
	}
	if _, err = tx.Exec(ctx, "INSERT INTO campus_release_events(release_id,action) VALUES ($1,$2)", id, action); err != nil {
		return err
	}
	return tx.Commit(ctx)
}
func serveAdmin(ctx context.Context, db Postgres, key string) {
	srv := http.Server{Addr: adminHost, Handler: adminRoutes(db, key), ReadHeaderTimeout: 5 * time.Second, ReadTimeout: 120 * time.Second, WriteTimeout: 135 * time.Second, IdleTimeout: 60 * time.Second}
	go func() { <-ctx.Done(); _ = srv.Close() }()
	if e := srv.ListenAndServe(); e != nil && e != http.ErrServerClosed {
		log.Printf("local release manager unavailable: %v", e)
	}
}
