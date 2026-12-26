package main

import (
	"bytes"
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"mime/multipart"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
	"time"
)

func keyFixture(t *testing.T) (*ecdsa.PrivateKey, string, string) {
	t.Helper()
	priv, e := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if e != nil {
		t.Fatal(e)
	}
	der, e := x509.MarshalPKIXPublicKey(&priv.PublicKey)
	if e != nil {
		t.Fatal(e)
	}
	return priv, base64.StdEncoding.EncodeToString(der), hashed(string(der))
}
func deviceRequest(t *testing.T, a *app, k *ecdsa.PrivateKey, id string, body []byte, media string) *http.Request {
	t.Helper()
	nonceResponse := check(t, a, httptest.NewRequest("GET", origin+"/api/device/challenge", nil), 200)
	var n struct{ Nonce string }
	if json.Unmarshal(nonceResponse.Body.Bytes(), &n) != nil || !digest.MatchString(n.Nonce) {
		t.Fatal("bad challenge")
	}
	method, endpoint := "GET", "overview"
	if media != "" {
		method, endpoint = "POST", "drafts"
	}
	r := httptest.NewRequest(method, origin+devicePrefix+endpoint, bytes.NewReader(body))
	if media != "" {
		r.Header.Set("Content-Type", media)
	}
	r.Header.Set("X-Device-Id", id)
	r.Header.Set("X-Device-Nonce", n.Nonce)
	r.Header.Set("X-Device-Digest", hashed(string(body)))
	h := sha256.Sum256(signedMessage(r))
	x, y, e := ecdsa.Sign(rand.Reader, k, h[:])
	if e != nil {
		t.Fatal(e)
	}
	buf := make([]byte, 64)
	x.FillBytes(buf[:32])
	y.FillBytes(buf[32:])
	r.Header.Set("X-Device-Signature", base64.StdEncoding.EncodeToString(buf))
	return r
}
func TestDeviceSeparation(t *testing.T) {
	a, now := fixture()
	priv, _, id := keyFixture(t)
	get := func() *http.Request { return deviceRequest(t, a, priv, id, nil, "") }
	for _, suffix := range []string{"login", "password", "logout", "session", "transition", "devices/add", "devices/revoke", "enroll/start", "enroll/finish", "device/transition", "device/password", "device/devices/add"} {
		r := get()
		r.Method = "POST"
		r.URL.Path = "/api/" + suffix
		check(t, a, r, 403)
	}
	for _, header := range []string{"Origin", "Cookie", "X-Console-Client", "Sec-Fetch-Site", "X-CSRF-Token"} {
		r := get()
		r.Header.Set(header, "test")
		check(t, a, r, 403)
	}
	r := get()
	r.Header.Add("X-Device-Id", id)
	check(t, a, r, 401)
	r = get()
	*now = now.Add(challengeTTL)
	check(t, a, r, 401)
	r = get()
	if !validProof(&priv.PublicKey, r) {
		t.Fatal("valid proof")
	}
	r.Method = "POST"
	if validProof(&priv.PublicKey, r) {
		t.Fatal("method not signed")
	}
	r.Method = "GET"
	r.URL.Path = "/api/device/drafts"
	if validProof(&priv.PublicKey, r) {
		t.Fatal("route not signed")
	}
	if a.session.hash != "" {
		t.Fatal("device created session")
	}
}

func verifyDevice(t *testing.T, a *app, now *time.Time, auth func(*http.Request) *http.Request, next func() string) {
	ctx := context.Background()
	key, pub, id := keyFixture(t)
	read := func() *http.Request { return deviceRequest(t, a, key, id, nil, "") }
	check(t, a, read(), 401)
	add := deviceAction{Name: "隔离设备", Public: pub, Code: next()}
	check(t, a, auth(req("POST", "/api/devices/add", add)), 403)
	*now = now.Add(90 * time.Second)
	add.Code = next()
	check(t, a, auth(req("POST", "/api/devices/add", add)), 200)
	r := read()
	w := check(t, a, r, 200)
	if w.Header().Get("Set-Cookie") != "" || strings.Contains(w.Body.String(), pub) || !strings.Contains(w.Body.String(), id) {
		t.Fatal("device response")
	}
	check(t, a, r, 401)
	other, _, _ := keyFixture(t)
	check(t, a, deviceRequest(t, a, other, id, nil, ""), 401)
	r = read()
	r.Header.Set("X-Device-Digest", hashed("changed"))
	check(t, a, r, 401)
	makeBody := func(apk []byte) ([]byte, string) {
		var buf bytes.Buffer
		m := multipart.NewWriter(&buf)
		_ = m.WriteField("channel", "beta")
		_ = m.WriteField("notes", "来自已授权设备")
		file, _ := m.CreateFormFile("apk", "campus.apk")
		_, _ = file.Write(apk)
		_ = m.Close()
		return buf.Bytes(), m.FormDataContentType()
	}
	raw, ct := makeBody([]byte("not an apk"))
	r = deviceRequest(t, a, key, id, raw, ct)
	raw[bytes.Index(raw, []byte("not an apk"))] = 'N'
	check(t, a, r, 401)
	if path := os.Getenv("CONSOLE_DEVICE_APK"); path != "" {
		a.config.DebugSigner = os.Getenv("CONSOLE_TEST_SIGNER")
		apk, e := os.ReadFile(path)
		if e != nil {
			t.Fatal("test apk")
		}
		body, ct := makeBody(apk)
		result := check(t, a, deviceRequest(t, a, key, id, body, ct), 201)
		if !strings.Contains(result.Body.String(), `"state":"draft"`) {
			t.Fatal("not a draft")
		}
		var n int
		if a.db.QueryRow(ctx, `SELECT count(*) FROM control.audit WHERE action='draft' AND actor LIKE '隔离设备%'`).Scan(&n) != nil || n != 1 {
			t.Fatal("draft attribution")
		}
		check(t, a, deviceRequest(t, a, key, id, body, ct), 409)
		t.Log("verified signed device upload, attribution and duplicate rejection")
	}
	*now = now.Add(time.Minute)
	pending := read()
	v := deviceAction{ID: id, Code: next()}
	check(t, a, auth(req("POST", "/api/devices/revoke", v)), 200)
	check(t, a, pending, 401)
	check(t, a, read(), 401)
	b := build{App: debugID, Channel: "beta", Code: 304, Version: "0.3.4", Note: "synthetic", Signer: a.config.DebugSigner, Hash: hashed("test")}
	if a.insertDraft(ctx, &b, []byte("test"), &deviceGrant{id: id}) == nil {
		t.Fatal("late upload survived revocation")
	}
	*now = now.Add(time.Minute)
	add.Code = next()
	check(t, a, auth(req("POST", "/api/devices/add", add)), 409)
	*now = now.Add(time.Minute)
	check(t, a, auth(req("GET", "/api/session", nil)), 200)
	if _, e := a.db.Exec(ctx, "DELETE FROM control.device"); e == nil {
		t.Fatal("console may erase device history")
	}
}
