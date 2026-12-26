package main

import (
	"context"
	"errors"
	"net/http"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"
)

const rememberCookie = "__Host-gdmu-browser"
const rememberAge = 7 * 24 * time.Hour

type browser struct {
	ID      string    `json:"id"`
	Label   string    `json:"label"`
	Created time.Time `json:"created"`
	Renewed time.Time `json:"renewed"`
	Expires time.Time `json:"expires"`
}

func browserLabel(ua string) string {
	browser, platform := "浏览器", "其他设备"
	for _, v := range [][2]string{{"Edg/", "Edge"}, {"Firefox/", "Firefox"}, {"FxiOS/", "Firefox"}, {"Chrome/", "Chrome"}, {"CriOS/", "Chrome"}, {"Safari/", "Safari"}} {
		if strings.Contains(ua, v[0]) {
			browser = v[1]
			break
		}
	}
	for _, v := range [][2]string{{"Android", "Android"}, {"iPhone", "iPhone"}, {"iPad", "iPad"}, {"Windows", "Windows"}, {"Macintosh", "macOS"}, {"Linux", "Linux"}} {
		if strings.Contains(ua, v[0]) {
			platform = v[1]
			break
		}
	}
	return browser + " · " + platform
}
func remember(w http.ResponseWriter, id, secret string, remaining time.Duration) {
	c := &http.Cookie{Name: rememberCookie, Path: "/", Secure: true, HttpOnly: true, SameSite: http.SameSiteStrictMode, MaxAge: -1}
	if remaining >= time.Second {
		c.Value = id + "." + secret
		c.MaxAge = int(remaining / time.Second)
	}
	http.SetCookie(w, c)
}
func browserSecret(r *http.Request) (string, string) {
	cookies := r.CookiesNamed(rememberCookie)
	if len(cookies) != 1 {
		return "", ""
	}
	id, secret, ok := strings.Cut(cookies[0].Value, ".")
	if !ok || !digest.MatchString(id) || !digest.MatchString(secret) {
		return "", ""
	}
	return id, hashed(secret)
}
func (s session) end() time.Time {
	end := s.created.Add(maxAge)
	if !s.until.IsZero() && s.until.Before(end) {
		return s.until
	}
	return end
}
func (a *app) installSession(w http.ResponseWriter, id string, until time.Time) session {
	token := random()
	now := a.now()
	s := session{hash: hashed(token), csrf: random(), created: now, last: now, browser: id, until: until}
	a.mu.Lock()
	if id == "" {
		a.session = s
	} else {
		if a.browserSessions == nil {
			a.browserSessions = map[string]session{}
		}
		for key, old := range a.browserSessions {
			if !old.valid(now) {
				delete(a.browserSessions, key)
			}
		}
		a.browserSessions[id] = s
	}
	a.pending = enrollment{}
	a.mu.Unlock()
	setCookie(w, token, max(1, int(s.end().Sub(now).Seconds())))
	return s
}
func (a *app) invalidate(id string) {
	a.mu.Lock()
	defer a.mu.Unlock()
	if id != "" {
		delete(a.browserSessions, id)
	}
}
func (a *app) loginSession(w http.ResponseWriter, r *http.Request, tx pgx.Tx, optIn bool) (session, error) {
	now := a.now()
	var id, secret string
	var until time.Time
	old, proof := browserSecret(r)
	if old != "" {
		tag, e := tx.Exec(r.Context(), `UPDATE control.browser_grant SET revoked_at=$3 WHERE id=$1 AND validator=$2 AND revoked_at IS NULL`, old, proof, now)
		if e != nil {
			return session{}, e
		}
		if tag.RowsAffected() == 0 {
			old = ""
		}
	}
	if optIn {
		if _, e := tx.Exec(r.Context(), `DELETE FROM control.browser_grant WHERE expires_at <= $1 OR revoked_at IS NOT NULL`, now); e != nil {
			return session{}, e
		}
		id = random()
		secret = random()
		until = now.Add(rememberAge)
		label := browserLabel(r.UserAgent())
		if _, e := tx.Exec(r.Context(), `INSERT INTO control.browser_grant(id,validator,label,created_at,renewed_at,expires_at) VALUES($1,$2,$3,$4,$4,$5)`, id, hashed(secret), label, now, until); e != nil {
			return session{}, e
		}
		if _, e := tx.Exec(r.Context(), `INSERT INTO control.audit(action,subject) VALUES('browser_add',$1)`, label); e != nil {
			return session{}, e
		}
	}
	if e := tx.Commit(r.Context()); e != nil {
		return session{}, e
	}
	a.invalidate(old)
	// New authentication replaces any ordinary access session from this browser.
	if prior, err := r.Cookie(sessionCookie); err == nil {
		a.mu.Lock()
		if equal(a.session.hash, hashed(prior.Value)) {
			a.session = session{}
		}
		a.mu.Unlock()
	}
	if optIn || old != "" {
		remember(w, id, secret, until.Sub(now))
	}
	return a.installSession(w, id, until), nil
}

// Only revoke the grant proven by this browser's HttpOnly credential. This route
// also works from the lock screen when no short session/CSRF token remains.
func (a *app) forget(w http.ResponseWriter, r *http.Request) {
	a.lifecycle.Lock()
	defer a.lifecycle.Unlock()
	id, proof := browserSecret(r)
	if id != "" {
		res, e := a.db.Exec(r.Context(), `UPDATE control.browser_grant SET revoked_at=$3 WHERE id=$1 AND revoked_at IS NULL
		 AND (validator=$2 OR EXISTS(SELECT 1 FROM control.spent_browser_token WHERE grant_id=$1 AND validator=$2))`, id, proof, a.now())
		if e != nil {
			unavailable(w)
			return
		}
		if res.RowsAffected() == 1 {
			a.invalidate(id)
			_, _ = a.db.Exec(r.Context(), "INSERT INTO control.audit(action) VALUES ('logout')")
		}
	}
	if s, ok := a.authorize(r); ok {
		if s.browser != "" {
			if _, e := a.db.Exec(r.Context(), `UPDATE control.browser_grant SET revoked_at=$2 WHERE id=$1 AND revoked_at IS NULL`, s.browser, a.now()); e != nil {
				unavailable(w)
				return
			}
			a.invalidate(s.browser)
		} else {
			a.mu.Lock()
			if equal(a.session.hash, s.hash) {
				a.session = session{}
			}
			a.mu.Unlock()
		}
	}
	setCookie(w, "", -1)
	remember(w, "", "", 0)
	send(w, 200, map[string]bool{"ok": true})
}
func (a *app) bootstrap(w http.ResponseWriter, r *http.Request) {
	// POST plus the strict origin and custom-header checks in ServeHTTP protect rotation.
	start := time.Now()
	s, ok := a.authorize(r)
	if !ok {
		id, proof := browserSecret(r)
		if id == "" {
			send(w, 200, map[string]bool{"authenticated": false})
			return
		}
		if !a.allow("resume:"+clientID(r), 30) {
			fail(w, 429, "请求过于频繁，请稍后重试。")
			return
		}
		var err error
		s, err = a.restore(w, r, id, proof)
		if errors.Is(err, errSimultaneous) {
			fail(w, 409, "另一个页面刚刚恢复了登录，请刷新。")
			return
		}
		if errors.Is(err, pgx.ErrNoRows) {
			send(w, 200, map[string]bool{"authenticated": false})
			return
		}
		if err != nil {
			unavailable(w)
			return
		}
	}
	a.bootstrapResponse(w, r, s, time.Since(start))
}

var errSimultaneous = errors.New("concurrent refresh")

func (a *app) restore(w http.ResponseWriter, r *http.Request, id, proof string) (session, error) {
	a.lifecycle.Lock()
	defer a.lifecycle.Unlock()
	ctx, cancel := context.WithTimeout(r.Context(), 4*time.Second)
	defer cancel()
	tx, e := a.db.Begin(ctx)
	if e != nil {
		return session{}, e
	}
	defer tx.Rollback(ctx)
	now := a.now()
	var hash, label string
	var until time.Time
	e = tx.QueryRow(ctx, `SELECT validator,label,expires_at FROM control.browser_grant WHERE id=$1 AND revoked_at IS NULL AND expires_at>$2 FOR UPDATE`, id, now).Scan(&hash, &label, &until)
	if e != nil {
		return session{}, e
	}
	if !equal(hash, proof) {
		var used time.Time
		e = tx.QueryRow(ctx, `SELECT used_at FROM control.spent_browser_token WHERE grant_id=$1 AND validator=$2`, id, proof).Scan(&used)
		if e != nil {
			return session{}, e
		}
		// Two tabs may send the same old cookie together. Never give the loser a token.
		if now.Sub(used) < 5*time.Second {
			return session{}, errSimultaneous
		}
		if _, e = tx.Exec(ctx, `UPDATE control.browser_grant SET revoked_at=$2 WHERE id=$1`, id, now); e != nil {
			return session{}, e
		}
		if _, e = tx.Exec(ctx, `INSERT INTO control.audit(action,subject) VALUES('browser_replay',$1)`, label); e != nil {
			return session{}, e
		}
		if e = tx.Commit(ctx); e != nil {
			return session{}, e
		}
		a.invalidate(id)
		return session{}, pgx.ErrNoRows
	}
	secret := random()
	if _, e = tx.Exec(ctx, `INSERT INTO control.spent_browser_token(grant_id,validator,used_at) VALUES($1,$2,$3)`, id, hash, now); e != nil {
		return session{}, e
	}
	if _, e = tx.Exec(ctx, `UPDATE control.browser_grant SET validator=$2,renewed_at=$3 WHERE id=$1`, id, hashed(secret), now); e != nil {
		return session{}, e
	}
	if _, e = tx.Exec(ctx, `INSERT INTO control.audit(action,subject) VALUES('browser_resume',$1)`, label); e != nil {
		return session{}, e
	}
	if e = tx.Commit(ctx); e != nil {
		return session{}, e
	}
	remember(w, id, secret, until.Sub(a.now()))
	return a.installSession(w, id, until), nil
}
func (a *app) bootstrapResponse(w http.ResponseWriter, r *http.Request, s session, auth time.Duration) {
	start := time.Now()
	info := a.sessionInfo(s)
	info["authenticated"] = true
	if data, e := a.snapshot(r.Context()); e == nil {
		info["snapshot"] = data
	}
	if !a.current(s) {
		fail(w, 401, "会话已到期，请重新登录。")
		return
	}
	w.Header().Set("Server-Timing", timing("auth", auth)+", "+timing("overview", time.Since(start)))
	send(w, 200, info)
}
func (a *app) listBrowsers(w http.ResponseWriter, r *http.Request, s session) {
	rows, e := a.db.Query(r.Context(), `SELECT id,label,created_at,renewed_at,expires_at FROM control.browser_grant WHERE revoked_at IS NULL AND expires_at>$1 ORDER BY renewed_at DESC`, a.now())
	if e != nil {
		unavailable(w)
		return
	}
	data, e := pgx.CollectRows(rows, pgx.RowToStructByPos[browser])
	if e != nil {
		unavailable(w)
		return
	}
	send(w, 200, map[string]any{"current": s.browser, "browsers": data})
}
func (a *app) revokeBrowser(w http.ResponseWriter, r *http.Request, s session) {
	var input struct {
		ID   string `json:"id"`
		Code string `json:"code"`
	}
	if !read(w, r, &input) || !digest.MatchString(input.ID) {
		invalid(w)
		return
	}
	if !a.allow("stepup", 6) {
		fail(w, 429, "请一分钟后重试。")
		return
	}
	a.lifecycle.Lock()
	defer a.lifecycle.Unlock()
	ctx, cancel := context.WithTimeout(r.Context(), 6*time.Second)
	defer cancel()
	tx, e := a.db.Begin(ctx)
	if e != nil {
		unavailable(w)
		return
	}
	defer tx.Rollback(ctx)
	var blob []byte
	if e = tx.QueryRow(ctx, `SELECT otp_cipher FROM control.operator WHERE singleton`).Scan(&blob); e != nil {
		unavailable(w)
		return
	}
	if !a.consume(ctx, tx, blob, input.Code) {
		_ = tx.Rollback(ctx)
		_, _ = a.db.Exec(ctx, "INSERT INTO control.audit(action) VALUES ('stepup_denied')")
		fail(w, 403, "请输入一组新的动态码。")
		return
	}
	if !a.current(s) {
		fail(w, 401, "请重新登录。")
		return
	}
	var label string
	e = tx.QueryRow(ctx, `UPDATE control.browser_grant SET revoked_at=$2 WHERE id=$1 AND revoked_at IS NULL AND expires_at>$2 RETURNING label`, input.ID, a.now()).Scan(&label)
	if errors.Is(e, pgx.ErrNoRows) {
		fail(w, 409, "该浏览器已经失效。")
		return
	}
	if e != nil {
		unavailable(w)
		return
	}
	if _, e = tx.Exec(ctx, `INSERT INTO control.audit(action,subject) VALUES('browser_revoke',$1)`, label); e != nil || tx.Commit(ctx) != nil {
		unavailable(w)
		return
	}
	a.invalidate(input.ID)
	if s.browser == input.ID {
		setCookie(w, "", -1)
		remember(w, "", "", 0)
	}
	send(w, 200, map[string]bool{"ok": true})
}
