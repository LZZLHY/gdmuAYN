package main

import (
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"math/big"
	"net/http"
	"strings"
	"time"
	"unicode"
	"unicode/utf8"

	"github.com/jackc/pgx/v5"
)

const devicePrefix = "/api/device/"
const challengeTTL = 60 * time.Second
const readRoute = "GET /api/device/overview"
const draftRoute = "POST /api/device/drafts"
const deviceProtocol = "GDMU-Console/1"

var proofFields = []string{"X-Device-Id", "X-Device-Nonce", "X-Device-Signature", "X-Device-Digest"}

type device struct {
	ID      string     `json:"id"`
	Name    string     `json:"name"`
	Created time.Time  `json:"created"`
	Last    *time.Time `json:"last"`
	Revoked *time.Time `json:"revoked"`
}
type deviceGrant struct {
	id, bodyHash string
}

func publicKey(der []byte) (*ecdsa.PublicKey, bool) {
	if len(der) != 91 {
		return nil, false
	}
	pub, err := x509.ParsePKIXPublicKey(der)
	key, ok := pub.(*ecdsa.PublicKey)
	if err != nil || !ok || key.Curve != elliptic.P256() {
		return nil, false
	}
	return key, true
}
func hasProof(r *http.Request) bool {
	for _, field := range proofFields {
		if len(r.Header.Values(field)) > 0 {
			return true
		}
	}
	return false
}

func (a *app) challenge(w http.ResponseWriter, r *http.Request) {
	if r.ContentLength != 0 || len(r.TransferEncoding) > 0 || hasProof(r) {
		invalid(w)
		return
	}
	if !a.allow("device-challenge", 120) || !a.allow("device-ip:"+clientID(r), 30) {
		fail(w, 429, "请稍后再试。")
		return
	}
	nonce := random()
	a.mu.Lock()
	now := a.now()
	if a.nonces == nil {
		a.nonces = make(map[string]time.Time)
	}
	for k, end := range a.nonces {
		if !now.Before(end) {
			delete(a.nonces, k)
		}
	}
	if len(a.nonces) >= 256 {
		a.mu.Unlock()
		fail(w, 429, "请稍后再试。")
		return
	}
	a.nonces[nonce] = now.Add(challengeTTL)
	a.mu.Unlock()
	send(w, 200, map[string]any{"nonce": nonce, "ttl": 60})
}

func (a *app) takeNonce(n string) bool {
	a.mu.Lock()
	defer a.mu.Unlock()
	end, ok := a.nonces[n]
	delete(a.nonces, n)
	return ok && a.now().Before(end)
}

// The request is signed once using the Windows CNG key and fixed-width P1363 format.
// Bind the intended host, action and exact content (including the multipart boundary).
func signedMessage(r *http.Request) []byte {
	return []byte(strings.Join([]string{deviceProtocol, origin, r.Method, r.URL.Path, r.Header.Get("Content-Type"),
		r.Header.Get("X-Device-Digest"), r.Header.Get("X-Device-Id"), r.Header.Get("X-Device-Nonce")}, "\n"))
}
func validProof(pub *ecdsa.PublicKey, r *http.Request) bool {
	sig, e := base64.StdEncoding.Strict().DecodeString(r.Header.Get("X-Device-Signature"))
	if e != nil || len(sig) != 64 {
		return false
	}
	h := sha256.Sum256(signedMessage(r))
	return ecdsa.Verify(pub, h[:], new(big.Int).SetBytes(sig[:32]), new(big.Int).SetBytes(sig[32:]))
}

func (a *app) machine(w http.ResponseWriter, r *http.Request) {
	// Never combine browser credentials and a device proof. No session is created here.
	for _, field := range []string{"Cookie", "Origin", "Sec-Fetch-Site", "X-CSRF-Token", "X-Console-Client", "Content-Encoding"} {
		if len(r.Header.Values(field)) > 0 {
			fail(w, 403, "设备请求不能使用浏览器会话。")
			return
		}
	}
	route := r.Method + " " + r.URL.Path
	switch route {
	case "GET /api/device/challenge":
		a.challenge(w, r)
		return
	case readRoute, draftRoute:
	default:
		fail(w, 403, "此操作需要管理员本人确认。")
		return
	}
	reject := func() { fail(w, 401, "设备未授权、已撤销或请求已失效。") }
	for _, field := range proofFields {
		if len(r.Header.Values(field)) != 1 {
			reject()
			return
		}
	}
	id, nonce, body := r.Header.Get("X-Device-Id"), r.Header.Get("X-Device-Nonce"), r.Header.Get("X-Device-Digest")
	if !digest.MatchString(id) || !digest.MatchString(body) || !digest.MatchString(nonce) || len(r.Header.Values("Content-Type")) > 1 || !a.takeNonce(nonce) {
		reject()
		return
	}
	if route == readRoute && (r.ContentLength != 0 || len(r.TransferEncoding) > 0 || body != hashed("") || r.Header.Get("Content-Type") != "") {
		reject()
		return
	}
	if route == draftRoute && (r.ContentLength < 1 || r.ContentLength > maxAPK+65536) {
		invalid(w)
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 5*time.Second)
	defer cancel()
	var der []byte
	e := a.db.QueryRow(ctx, `SELECT public_key FROM control.device WHERE id=$1 AND revoked_at IS NULL`, id).Scan(&der)
	if e != nil && !errors.Is(e, pgx.ErrNoRows) {
		unavailable(w)
		return
	}
	pub, ok := publicKey(der)
	if !ok || !validProof(pub, r) {
		reject()
		return
	}
	grant := deviceGrant{id, body}
	if route == draftRoute {
		a.draft(w, r, session{}, &grant)
		return
	}
	tx, e := a.db.Begin(ctx)
	if e != nil {
		unavailable(w)
		return
	}
	defer tx.Rollback(ctx)
	actor, e := grant.touch(ctx, tx)
	if e != nil {
		reject()
		return
	}
	if _, e = tx.Exec(ctx, `INSERT INTO control.audit(action,actor) VALUES ('device_read',$1)`, actor); e != nil || tx.Commit(ctx) != nil {
		unavailable(w)
		return
	}
	a.overview(w, r)
}

// Lock and recheck the grant in the same transaction as the draft. Revocation
// while a large APK is being checked cannot leave a new draft behind.
func (d deviceGrant) touch(ctx context.Context, tx pgx.Tx) (string, error) {
	var name string
	err := tx.QueryRow(ctx, `UPDATE control.device SET last_used_at=now() WHERE id=$1 AND revoked_at IS NULL RETURNING name`, d.id).Scan(&name)
	if err != nil {
		return "", err
	}
	return name + " · " + d.id[:12], nil
}

type deviceAction struct {
	Name   string `json:"name"`
	Public string `json:"publicKey"`
	ID     string `json:"id"`
	Code   string `json:"code"`
}

func (a *app) editDevice(w http.ResponseWriter, r *http.Request, s session) {
	if !a.allow("stepup", 6) {
		fail(w, 429, "确认次数过多，请一分钟后重试。")
		return
	}
	var v deviceAction
	if !read(w, r, &v) {
		invalid(w)
		return
	}
	add := r.URL.Path == "/api/devices/add"
	var der []byte
	if add {
		name := strings.TrimSpace(v.Name)
		key, e := base64.StdEncoding.Strict().DecodeString(v.Public)
		_, ok := publicKey(key)
		if e != nil || !ok || v.ID != "" || name == "" || utf8.RuneCountInString(name) > 48 || strings.IndexFunc(name, func(c rune) bool { return unicode.IsControl(c) || unicode.In(c, unicode.Cf) }) >= 0 {
			fail(w, 400, "请填写清晰的设备名称和有效的 P-256 公钥。")
			return
		}
		der = key
		v.Name = name
		h := sha256.Sum256(key)
		v.ID = hex.EncodeToString(h[:])
	} else if !digest.MatchString(v.ID) || v.Name != "" || v.Public != "" {
		invalid(w)
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 8*time.Second)
	defer cancel()
	tx, e := a.db.Begin(ctx)
	if e != nil {
		unavailable(w)
		return
	}
	defer tx.Rollback(ctx)
	var blob []byte
	if e = tx.QueryRow(ctx, "SELECT otp_cipher FROM control.operator WHERE singleton").Scan(&blob); e != nil {
		unavailable(w)
		return
	}
	if !a.consume(ctx, tx, blob, v.Code) {
		_ = tx.Rollback(ctx)
		_, _ = a.db.Exec(ctx, `INSERT INTO control.audit(action) VALUES ('stepup_denied')`)
		fail(w, 403, "请使用验证器中的新动态码。")
		return
	}
	if !a.current(s) {
		fail(w, 401, "会话已失效。")
		return
	}
	action := "device_revoke"
	if add {
		action = "device_add"
		res, e := tx.Exec(ctx, `INSERT INTO control.device(id,name,public_key) VALUES($1,$2,$3) ON CONFLICT DO NOTHING`, v.ID, v.Name, der)
		if e != nil {
			unavailable(w)
			return
		}
		if res.RowsAffected() != 1 {
			fail(w, 409, "密钥已登记或已撤销，请使用新密钥。")
			return
		}
	} else {
		e = tx.QueryRow(ctx, `UPDATE control.device SET revoked_at=now() WHERE id=$1 AND revoked_at IS NULL RETURNING name`, v.ID).Scan(&v.Name)
		if errors.Is(e, pgx.ErrNoRows) {
			fail(w, 409, "设备已撤销或不存在。")
			return
		}
		if e != nil {
			unavailable(w)
			return
		}
	}
	if _, e = tx.Exec(ctx, `INSERT INTO control.audit(action,subject) VALUES ($1,$2)`, action, v.Name+" · "+v.ID[:12]); e != nil || tx.Commit(ctx) != nil {
		unavailable(w)
		return
	}
	send(w, 200, map[string]string{"id": v.ID})
}
