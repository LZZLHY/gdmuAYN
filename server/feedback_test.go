package main

import (
	"bytes"
	"context"
	"encoding/binary"
	"encoding/json"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
	"image"
	"image/png"
	"io"
	"mime/multipart"
	"net/http"
	"net/http/httptest"
	"net/textproto"
	"net/url"
	"os"
	"os/exec"
	"strings"
	"testing"
)

func testImage() []byte {
	var b bytes.Buffer
	_ = png.Encode(&b, image.NewRGBA(image.Rect(0, 0, 12, 16)))
	return b.Bytes()
}
func sampleFeedback(t *testing.T, kind string, files ...feedbackFile) *http.Request {
	t.Helper()
	var b bytes.Buffer
	m := multipart.NewWriter(&b)
	for k, v := range map[string]string{"key": strings.Repeat("1", 32), "kind": kind, "version": "0.5.0", "message": "QA 校园反馈，检查多媒体和备注", "contact": ""} {
		_ = m.WriteField(k, v)
	}
	for _, file := range files {
		name := "image"
		if file.media == "video/mp4" {
			name = "video"
		}
		p, e := m.CreatePart(textproto.MIMEHeader{"Content-Disposition": {`form-data; name="` + name + `"; filename="untitled"`}, "Content-Type": {file.media}})
		if e != nil {
			t.Fatal(e)
		}
		_, _ = p.Write(file.data)
	}
	_ = m.Close()
	r := httptest.NewRequest("POST", "/v1/feedback", &b)
	r.Header.Set("Content-Type", m.FormDataContentType())
	return r
}
func TestFeedbackProtection(t *testing.T) {
	pic := feedbackFile{"image/png", testImage()}
	writes := 0
	a := newFeedbackInbox(func(_ context.Context, f feedbackForm) error { writes++; return nil })
	send := func(r *http.Request, want int) string {
		w := httptest.NewRecorder()
		a.ServeHTTP(w, r)
		if w.Code != want {
			t.Fatalf("want %d got %d", want, w.Code)
		}
		return w.Body.String()
	}
	send(sampleFeedback(t, "issue"), 201)
	one := send(sampleFeedback(t, "idea", pic), 201)
	if two := send(sampleFeedback(t, "idea", pic), 201); one != two {
		t.Fatal("duplicate receipt")
	}
	send(sampleFeedback(t, "idea", pic, pic, pic, pic, pic, pic, pic), 413)
	send(sampleFeedback(t, "idea", feedbackFile{"image/jpeg", pic.data}), 415)
	send(sampleFeedback(t, "issue", feedbackFile{"video/mp4", []byte("not video")}), 415)
	send(sampleFeedback(t, "issue", feedbackFile{"image/png", []byte("<svg/>")}), 415)
	send(sampleFeedback(t, "unknown"), 400)
	bad := sampleFeedback(t, "idea")
	bad.ContentLength = feedbackEnvelope + 1
	send(bad, 413)
	for _, key := range []string{"Origin", "Cookie", "Authorization"} {
		r := sampleFeedback(t, "idea")
		r.Header.Set(key, "unexpected")
		send(r, 400)
	}
	if writes != 3 {
		t.Fatalf("unexpected writes: %d", writes)
	}
	for i := 0; i < 4; i++ {
		send(sampleFeedback(t, "issue"), 201)
	}
	send(sampleFeedback(t, "issue"), 429)
	if feedbackMedia(append(testImage(), 0), false) != "" {
		t.Fatal("trailing junk")
	}
}
func TestFeedbackIngressPostgres(t *testing.T) {
	if os.Getenv("GDMU_FEEDBACK_ISOLATED") != "yes" {
		t.Skip("isolated feedback database only")
	}
	ctx := context.Background()
	cfg, e := pgxpool.ParseConfig("")
	if e != nil || cfg.ConnConfig.Host != "127.0.0.1" || cfg.ConnConfig.Port != 29841 || cfg.ConnConfig.Database != "campus" || cfg.ConnConfig.User != "gdmu_owner" {
		t.Fatal("test DB required")
	}
	cfg.AfterConnect = func(ctx context.Context, c *pgx.Conn) error { _, e := c.Exec(ctx, "SET ROLE campus"); return e }
	pool, e := pgxpool.NewWithConfig(ctx, cfg)
	if e != nil {
		t.Fatal(e)
	}
	defer pool.Close()
	if _, e = pool.Exec(ctx, "SELECT message FROM campus_feedback"); e == nil {
		t.Fatal("ingress must not read")
	}
	api := routes(Postgres{pool})

	var prev string
	for n := 0; n < 2; n++ {
		w := httptest.NewRecorder()
		api.ServeHTTP(w, sampleFeedback(t, "issue", feedbackFile{"image/png", testImage()}))
		if w.Code != 201 {
			t.Fatalf("public upload HTTP %d", w.Code)
		}
		var v struct{ Ticket string }
		_ = json.Unmarshal(w.Body.Bytes(), &v)
		if len(v.Ticket) != 24 || (n > 0 && v.Ticket != prev) {
			t.Fatal("unexpected receipt")
		}
		prev = v.Ticket
	}
	for _, path := range []string{"/v1/feedback", "/v1/feedback/" + prev, "/api/feedback/list", "/api/feedback/media"} {
		w := httptest.NewRecorder()
		api.ServeHTTP(w, httptest.NewRequest("GET", path, nil))
		if w.Code < 400 {
			t.Fatal("public read")
		}
	}
	if os.Getenv("GDMU_FEEDBACK_AVD") != "yes" {
		return
	}
	// Exact boundary using the synthetic clip with legal unused MP4 padding.
	sample, e := os.ReadFile(os.Getenv("GDMU_FEEDBACK_LIMIT_SAMPLE"))
	if e != nil || len(sample) > 12_000_000 {
		t.Fatal("synthetic clip required")
	}
	full := make([]byte, feedbackVideo)
	copy(full, sample)
	binary.BigEndian.PutUint32(full[len(sample):], uint32(len(full)-len(sample)))
	copy(full[len(sample)+4:], "free")
	r := sampleFeedback(t, "idea", feedbackFile{"video/mp4", full})
	w := httptest.NewRecorder()
	api.ServeHTTP(w, r)
	if w.Code != 201 {
		t.Fatalf("100 MB boundary upload HTTP %d", w.Code)
	}
	t.Log("100000000-byte MP4 accepted at the exact boundary.")
	srv := httptest.NewServer(api)
	defer srv.Close()
	adb := func(args ...string) string {
		out, e := exec.Command("adb", append([]string{"-s", "emulator-5582"}, args...)...).CombinedOutput()
		if e != nil {
			t.Fatalf("isolated device action: %.300s", out)
		}
		return string(out)
	}
	if !strings.HasPrefix(adb("emu", "avd", "name"), "GdmuQA") {
		t.Fatal("wrong device")
	}
	u, _ := url.Parse(srv.URL)
	adb("reverse", "tcp:18781", "tcp:"+u.Port())
	defer adb("reverse", "tcp:18781", "tcp:18781")
	out := adb("shell", "am", "instrument", "-w", "-e", "class", "cn.gdmuayn.campus.FeedbackDeviceTest#realUploadToIsolatedService", "-e", "feedbackDevice", "yes", "cn.gdmuayn.campus.debug.test/androidx.test.runner.AndroidJUnitRunner")
	if !strings.Contains(out, "OK (1 test)") {
		t.Fatalf("isolated Android feedback: %.1150s", out)
	}
	t.Log("Android composed and sent one image + one MP4 to the production handler on loopback.")
}
func TestFeedbackReadLimit(t *testing.T) {
	if testing.Short() {
		t.Skip("large upload")
	}
	var b bytes.Buffer
	m := multipart.NewWriter(&b)
	_, _ = m.CreateFormFile("video", "oversize.mp4")
	prefix := append([]byte{}, b.Bytes()...)
	r := httptest.NewRequest("POST", "/v1/feedback", io.MultiReader(bytes.NewReader(prefix), io.LimitReader(zeroFeedback{}, feedbackVideo+4096)))
	r.ContentLength = int64(len(prefix) + feedbackVideo + 4096)
	r.Header.Set("Content-Type", m.FormDataContentType())
	_, status := parseFeedback(r)
	if status != 413 {
		t.Fatalf("oversize file accepted %d", status)
	}
}

type zeroFeedback struct{}

func (zeroFeedback) Read(p []byte) (int, error) { clear(p); return len(p), nil }
