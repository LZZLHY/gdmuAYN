package main

import (
	"bytes"
	"context"
	"crypto/aes"
	"crypto/cipher"
	"crypto/subtle"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"image/png"
	"net/http"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/jackc/pgx/v5"
	"github.com/pquerna/otp"
	"github.com/pquerna/otp/totp"
	"golang.org/x/crypto/bcrypt"
)

type session struct {
	hash, csrf    string
	created, last time.Time
	browser       string
	until         time.Time
}
type enrollment struct {
	activation   string
	hash, secret string
	until        time.Time
	tries        int
}
type limit struct {
	since time.Time
	count int
}
type credentials struct {
	Remember bool   `json:"remember"`
	Account  string `json:"account"`
	Password string `json:"password"`
	Code     string `json:"code"`
	Ticket   string `json:"ticket"`
}

func equal(a, b string) bool {
	return len(a) > 0 && subtle.ConstantTimeCompare([]byte(a), []byte(b)) == 1
}
func (a *app) allow(key string, max int) bool {
	a.mu.Lock()
	defer a.mu.Unlock()
	now := a.now()
	if len(a.budget) >= 512 {
		for k, v := range a.budget {
			if now.Sub(v.since) >= time.Minute {
				delete(a.budget, k)
			}
		}
		if _, exists := a.budget[key]; !exists && len(a.budget) >= 512 {
			return false
		}
	}
	b := a.budget[key]
	if now.Sub(b.since) >= time.Minute {
		b = limit{since: now}
	}
	if b.count >= max {
		return false
	}
	b.count++
	a.budget[key] = b
	return true
}
func (a *app) vault() (cipher.AEAD, error) {
	key, e := hex.DecodeString(a.config.VaultKey)
	if e != nil {
		return nil, e
	}
	block, e := aes.NewCipher(key)
	if e != nil {
		return nil, e
	}
	return cipher.NewGCMWithRandomNonce(block)
}
func step(code, secret string, now time.Time) int64 {
	if len(code) != 6 {
		return -1
	}
	for _, shift := range []int{0, -1, 1} {
		at := now.Add(time.Duration(shift) * 30 * time.Second)
		ok, e := totp.ValidateCustom(code, secret, at, totp.ValidateOpts{Period: 30, Skew: 0, Digits: otp.DigitsSix, Algorithm: otp.AlgorithmSHA1})
		if e == nil && ok {
			return at.Unix() / 30
		}
	}
	return -1
}
func (a *app) sessionInfo(s session) map[string]any {
	info := map[string]any{"account": "admin", "csrf": s.csrf, "expires": s.end(), "idleSeconds": int(idleAge.Seconds()), "idleUntil": s.last.Add(idleAge), "serverTime": a.now()}
	if s.browser != "" {
		info["rememberUntil"] = s.until
	}
	return info
}
func (s session) valid(now time.Time) bool {
	return s.hash != "" && now.Before(s.end()) && now.Before(s.last.Add(idleAge))
}
func (a *app) current(s session) bool {
	a.mu.Lock()
	defer a.mu.Unlock()
	active := a.session
	if s.browser != "" {
		active = a.browserSessions[s.browser]
	}
	return active.valid(a.now()) && equal(active.hash, s.hash)
}
func (a *app) authorize(r *http.Request) (session, bool) {
	cookies := r.CookiesNamed(sessionCookie)
	if len(cookies) != 1 || !digest.MatchString(cookies[0].Value) {
		return session{}, false
	}
	a.mu.Lock()
	defer a.mu.Unlock()
	now := a.now()
	h := hashed(cookies[0].Value)
	s := a.session
	if !s.valid(now) {
		a.session = session{}
		s = session{}
	}
	if !equal(h, s.hash) {
		s = session{}
		for id, t := range a.browserSessions {
			if !t.valid(now) {
				delete(a.browserSessions, id)
				continue
			}
			if equal(h, t.hash) {
				s = t
				break
			}
		}
	}
	if s.hash == "" {
		return session{}, false
	}
	if r.Method == "GET" && r.URL.Path == "/api/overview" || r.Method == "POST" && (r.URL.Path == "/api/bootstrap" || equal(s.csrf, r.Header.Get("X-CSRF-Token"))) {
		s.last = now
		if s.browser == "" {
			a.session = s
		} else {
			a.browserSessions[s.browser] = s
		}
	}
	return s, true
}
func setCookie(w http.ResponseWriter, value string, age int) {
	http.SetCookie(w, &http.Cookie{Name: sessionCookie, Value: value, Path: "/", MaxAge: age, HttpOnly: true, Secure: true, SameSite: http.SameSiteStrictMode})
}
func (a *app) establish(w http.ResponseWriter) {
	s := a.installSession(w, "", time.Time{})
	send(w, 200, a.sessionInfo(s))
}
func (a *app) lock(w http.ResponseWriter, r *http.Request, s session) {
	a.lifecycle.Lock()
	defer a.lifecycle.Unlock()
	if !a.current(s) {
		fail(w, 401, "登录状态已变更。")
		return
	}
	if s.browser != "" {
		if _, e := a.db.Exec(r.Context(), `UPDATE control.browser_grant SET revoked_at=$2 WHERE id=$1 AND revoked_at IS NULL`, s.browser, a.now()); e != nil {
			unavailable(w)
			return
		}
		a.invalidate(s.browser)
	}
	a.mu.Lock()
	if equal(a.session.hash, s.hash) {
		a.session = session{}
	}
	a.mu.Unlock()
	setCookie(w, "", -1)
	remember(w, "", "", 0)
	if a.db != nil {
		_, _ = a.db.Exec(r.Context(), `INSERT INTO control.audit(action) VALUES ('logout')`)
	}
	send(w, 200, map[string]bool{"ok": true})
}
func (a *app) denied(w http.ResponseWriter, ctx context.Context) {
	if a.db != nil {
		_, _ = a.db.Exec(ctx, `INSERT INTO control.audit(action,actor) VALUES ('denied','guest')`)
	}
	fail(w, 401, "验证未通过。请检查输入内容，或等待下一组动态码。")
}
func (a *app) authenticate(w http.ResponseWriter, r *http.Request) {
	started := time.Now()
	if !a.allow("ip:"+clientID(r), 8) || !a.allow("all", 40) {
		w.Header().Set("Retry-After", "60")
		fail(w, 429, "尝试过于频繁，请一分钟后再试。")
		return
	}
	select {
	case a.expensive <- struct{}{}:
		defer func() { <-a.expensive }()
	default:
		fail(w, 429, "正在验证其他请求，请稍后再试。")
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 8*time.Second)
	defer cancel()
	if r.URL.Path == "/api/enroll/start" {
		var v struct {
			Activation string `json:"activation"`
		}
		if !read(w, r, &v) || !equal(hashed(v.Activation), a.activeCode()) {
			a.denied(w, ctx)
			return
		}
		var exists bool
		if err := a.db.QueryRow(ctx, "SELECT EXISTS(SELECT 1 FROM control.operator)").Scan(&exists); err != nil {
			unavailable(w)
			return
		}
		if exists {
			a.denied(w, ctx)
			return
		}
		k, err := totp.Generate(totp.GenerateOpts{Issuer: "有课咩", AccountName: "admin@" + host, SecretSize: 20})
		if err != nil {
			unavailable(w)
			return
		}
		img, err := k.Image(248, 248)
		if err != nil {
			unavailable(w)
			return
		}
		var b bytes.Buffer
		if png.Encode(&b, img) != nil {
			unavailable(w)
			return
		}
		ticket := random()
		a.mu.Lock()
		a.pending = enrollment{activation: hashed(v.Activation), hash: hashed(ticket), secret: k.Secret(), until: a.now().Add(5 * time.Minute)}
		a.mu.Unlock()
		send(w, 200, map[string]string{"ticket": ticket, "qr": "data:image/png;base64," + base64.StdEncoding.EncodeToString(b.Bytes())})
		return
	}
	var v credentials
	if !read(w, r, &v) {
		invalid(w)
		return
	}
	if len(v.Password) > 72 || utf8.RuneCountInString(v.Password) < 12 || strings.TrimSpace(v.Password) == "" || v.Account != "admin" {
		a.denied(w, ctx)
		return
	}
	if r.URL.Path == "/api/enroll/finish" {
		a.finish(w, ctx, v)
		return
	}
	var hash, secret []byte
	e := a.db.QueryRow(ctx, `SELECT password_hash,otp_cipher FROM control.operator WHERE singleton`).Scan(&hash, &secret)
	if e != nil && !errors.Is(e, pgx.ErrNoRows) {
		unavailable(w)
		return
	}
	if e != nil || bcrypt.CompareHashAndPassword(hash, []byte(v.Password)) != nil {
		a.denied(w, ctx)
		return
	}
	a.lifecycle.Lock()
	held := true
	defer func() {
		if held {
			a.lifecycle.Unlock()
		}
	}()
	tx, e := a.db.Begin(ctx)
	if e != nil {
		unavailable(w)
		return
	}
	defer tx.Rollback(ctx)
	if !a.consume(ctx, tx, secret, v.Code) {
		_ = tx.Rollback(ctx)
		a.denied(w, ctx)
		return
	}
	// consume holds the row lock. Reject any password change that raced bcrypt.
	var unchanged bool
	if e = tx.QueryRow(ctx, "SELECT password_hash=$1 FROM control.operator WHERE singleton", hash).Scan(&unchanged); e != nil || !unchanged {
		_ = tx.Rollback(ctx)
		a.denied(w, ctx)
		return
	}
	if _, e = tx.Exec(ctx, `INSERT INTO control.audit(action) VALUES ('login')`); e != nil {
		unavailable(w)
		return
	}
	s, e := a.loginSession(w, r, tx, v.Remember)
	if e != nil {
		unavailable(w)
		return
	}
	a.lifecycle.Unlock()
	held = false
	if r.Header.Get("X-Console-Start") == "1" {
		a.bootstrapResponse(w, r, s, time.Since(started))
		return
	}
	send(w, 200, a.sessionInfo(s))
}
func (a *app) finish(w http.ResponseWriter, ctx context.Context, v credentials) {
	a.mu.Lock()
	p := a.pending
	match := equal(hashed(v.Ticket), p.hash) && a.now().Before(p.until) && p.tries < 5
	if match {
		a.pending.tries++
	}
	a.mu.Unlock()
	if !match || !equal(p.activation, a.activeCode()) {
		a.denied(w, ctx)
		return
	}
	counter := step(v.Code, p.secret, a.now())
	if counter < 0 {
		a.denied(w, ctx)
		return
	}
	pw, e := bcrypt.GenerateFromPassword([]byte(v.Password), 12)
	if e != nil {
		unavailable(w)
		return
	}
	vault, e := a.vault()
	if e != nil {
		unavailable(w)
		return
	}
	blob := vault.Seal(nil, nil, []byte(p.secret), []byte(host))
	a.mu.Lock()
	ok := equal(a.pending.hash, p.hash) && a.now().Before(p.until)
	if ok {
		a.pending = enrollment{}
	}
	a.mu.Unlock()
	if !ok {
		a.denied(w, ctx)
		return
	}
	tx, e := a.db.Begin(ctx)
	if e != nil {
		unavailable(w)
		return
	}
	defer tx.Rollback(ctx)
	result, e := tx.Exec(ctx, `INSERT INTO control.operator(password_hash,otp_cipher,last_step) VALUES ($1,$2,$3) ON CONFLICT DO NOTHING`, pw, blob, counter)
	if e != nil {
		unavailable(w)
		return
	}
	if result.RowsAffected() != 1 {
		fail(w, 409, "管理员已经启用，请登录。")
		return
	}
	if _, e = tx.Exec(ctx, `INSERT INTO control.audit(action) VALUES ('enrolled')`); e != nil || tx.Commit(ctx) != nil {
		unavailable(w)
		return
	}
	a.establish(w)
}
func (a *app) consume(ctx context.Context, tx pgx.Tx, blob []byte, code string) bool {
	vault, e := a.vault()
	if e != nil {
		return false
	}
	plain, e := vault.Open(nil, nil, blob, []byte(host))
	if e != nil {
		return false
	}
	n := step(code, string(plain), a.now())
	if n < 0 {
		return false
	}
	result, e := tx.Exec(ctx, `UPDATE control.operator SET last_step=$1 WHERE singleton AND last_step<$1`, n)
	return e == nil && result.RowsAffected() == 1
}

func (a *app) changePassword(w http.ResponseWriter, r *http.Request, s session) {
	var v struct {
		Current string `json:"current"`
		Next    string `json:"next"`
		Code    string `json:"code"`
	}
	if !read(w, r, &v) || v.Next == v.Current || utf8.RuneCountInString(v.Next) < 12 || len(v.Next) > 72 || strings.TrimSpace(v.Next) == "" || len(v.Current) > 72 {
		fail(w, 400, "新密码须与原密码不同，至少 12 个字符，最多 72 个字节。")
		return
	}
	if !a.allow("stepup", 6) {
		fail(w, 429, "尝试过于频繁，请一分钟后重试。")
		return
	}
	select {
	case a.expensive <- struct{}{}:
		defer func() { <-a.expensive }()
	default:
		fail(w, 429, "请稍后重试。")
		return
	}
	a.lifecycle.Lock()
	defer a.lifecycle.Unlock()
	ctx, cancel := context.WithTimeout(r.Context(), 8*time.Second)
	defer cancel()
	tx, e := a.db.Begin(ctx)
	if e != nil {
		unavailable(w)
		return
	}
	defer tx.Rollback(ctx)
	var current, secret []byte
	if e = tx.QueryRow(ctx, "SELECT password_hash,otp_cipher FROM control.operator WHERE singleton FOR UPDATE").Scan(&current, &secret); e != nil {
		unavailable(w)
		return
	}
	if bcrypt.CompareHashAndPassword(current, []byte(v.Current)) != nil || !a.consume(ctx, tx, secret, v.Code) {
		_ = tx.Rollback(ctx)
		_, _ = a.db.Exec(ctx, "INSERT INTO control.audit(action) VALUES ('stepup_denied')")
		fail(w, 403, "请检查当前密码和新的验证器动态码。")
		return
	}
	next, e := bcrypt.GenerateFromPassword([]byte(v.Next), 12)
	if e != nil {
		unavailable(w)
		return
	}
	if !a.current(s) {
		fail(w, 401, "请重新登录。")
		return
	}
	if _, e = tx.Exec(ctx, "UPDATE control.operator SET password_hash=$1 WHERE singleton", next); e != nil {
		unavailable(w)
		return
	}
	if _, e = tx.Exec(ctx, "UPDATE control.browser_grant SET revoked_at=$1 WHERE revoked_at IS NULL", a.now()); e != nil {
		unavailable(w)
		return
	}
	if _, e = tx.Exec(ctx, "INSERT INTO control.audit(action) VALUES ('password')"); e != nil || tx.Commit(ctx) != nil {
		unavailable(w)
		return
	}
	a.mu.Lock()
	a.session = session{}
	a.browserSessions = nil
	a.mu.Unlock()
	setCookie(w, "", -1)
	remember(w, "", "", 0)
	send(w, 200, map[string]bool{"ok": true})
}
