package main

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"regexp"
	"strings"
	"sync"
	"time"
	"unicode/utf8"

	"github.com/jackc/pgx/v5/pgconn"
)

const (
	feedbackImage    = 12_000_000
	feedbackVideo    = 100_000_000
	feedbackTotal    = 120_000_000
	feedbackEnvelope = feedbackTotal + 64*1024
)

var feedbackKey = regexp.MustCompile(`^[a-f0-9]{32}$`)
var feedbackVersion = regexp.MustCompile(`^[0-9][a-zA-Z0-9.+_-]{0,47}$`)
var errFull = errors.New("feedback capacity reached")

type feedbackFile struct {
	media string
	data  []byte
}
type feedbackForm struct {
	id, kind, message, contact, version string
	files                               []feedbackFile
	total                               int
}
type feedbackWindow struct {
	start time.Time
	n     int
	bytes int64
}
type feedbackInbox struct {
	save      func(context.Context, feedbackForm) error
	slots     chan struct{}
	textSlots chan struct{}
	mu        sync.Mutex
	windows   map[string]feedbackWindow
}

func newFeedbackInbox(save func(context.Context, feedbackForm) error) *feedbackInbox {
	return &feedbackInbox{save: save, slots: make(chan struct{}, 1), textSlots: make(chan struct{}, 3), windows: make(map[string]feedbackWindow)}
}

// The proxy overwrites X-Feedback-IP. Ignore it on requests from outside the internal network.
func (a *feedbackInbox) admit(r *http.Request) bool {
	addr, _, _ := net.SplitHostPort(r.RemoteAddr)
	if ip := net.ParseIP(addr); ip != nil && (ip.IsPrivate() || ip.IsLoopback()) {
		if peer := net.ParseIP(r.Header.Get("X-Feedback-IP")); peer != nil {
			addr = peer.String()
		}
	}
	now := time.Now()
	a.mu.Lock()
	defer a.mu.Unlock()
	if len(a.windows) >= 4096 {
		for k, v := range a.windows {
			if now.Sub(v.start) >= 10*time.Minute {
				delete(a.windows, k)
			}
		}
		if _, ok := a.windows[addr]; !ok && len(a.windows) >= 4096 {
			return false
		}
	}
	f := a.windows[addr]
	if now.Sub(f.start) >= 10*time.Minute {
		f = feedbackWindow{start: now}
	}
	f.n++
	f.bytes += r.ContentLength
	a.windows[addr] = f
	return f.n <= 12 && f.bytes <= 360_000_000
}
func (a *feedbackInbox) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	fail := func(status int, code string) {
		w.WriteHeader(status)
		jsonResponse(w, map[string]string{"error": code})
	}
	if r.Method != "POST" || r.URL.RawPath != "" || r.URL.Path != "/v1/feedback" || r.URL.RawQuery != "" || r.URL.ForceQuery || r.Header.Get("Content-Encoding") != "" || r.Header.Get("Origin") != "" || len(r.Header.Values("Cookie")) > 0 || len(r.Header.Values("Authorization")) > 0 {
		fail(400, "invalid_request")
		return
	}
	if r.ContentLength <= 0 {
		fail(411, "length_required")
		return
	}
	if r.ContentLength > feedbackEnvelope {
		fail(413, "too_large")
		return
	}
	if !a.admit(r) {
		w.Header().Set("Retry-After", "600")
		fail(429, "slow_down")
		return
	}
	slots := a.slots
	if r.ContentLength < 32*1024 {
		slots = a.textSlots
	}
	select {
	case slots <- struct{}{}:
		defer func() { <-slots }()
	default:
		w.Header().Set("Retry-After", "15")
		fail(503, "busy")
		return
	}
	ctrl := http.NewResponseController(w)
	_ = ctrl.SetReadDeadline(time.Now().Add(6 * time.Minute))
	_ = ctrl.SetWriteDeadline(time.Now().Add(7 * time.Minute))
	r.Body = http.MaxBytesReader(w, r.Body, feedbackEnvelope)
	f, code := parseFeedback(r)
	if code != 0 {
		if code == 413 {
			fail(413, "too_large")
		} else {
			fail(code, "invalid_feedback")
		}
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 40*time.Second)
	defer cancel()
	if err := a.save(ctx, f); err != nil {
		if errors.Is(err, errFull) {
			fail(507, "inbox_full")
		} else {
			fail(503, "unavailable")
		}
		return
	}
	w.WriteHeader(http.StatusCreated)
	jsonResponse(w, map[string]string{"ticket": f.id})
}

func parseFeedback(r *http.Request) (feedbackForm, int) {
	var f feedbackForm
	m, err := r.MultipartReader()
	if err != nil {
		return f, 415
	}
	fields := map[string]string{}
	images, videos := 0, 0
	for count := 0; ; count++ {
		p, e := m.NextRawPart()
		if e == io.EOF {
			break
		}
		if e != nil || count >= 12 || len(p.Header) > 6 || p.Header.Get("Content-Transfer-Encoding") != "" {
			return f, 400
		}
		field := p.FormName()
		switch field {
		case "key", "kind", "message", "contact", "version":
			if _, exists := fields[field]; exists || p.FileName() != "" {
				return f, 400
			}
			b, e := io.ReadAll(io.LimitReader(p, 8001))
			if e != nil || len(b) > 8000 || !utf8.Valid(b) || strings.IndexByte(string(b), 0) >= 0 {
				return f, 400
			}
			fields[field] = strings.TrimSpace(string(b))
		case "image", "video":
			if p.FileName() == "" {
				return f, 400
			}
			limit := feedbackImage
			if field == "video" {
				videos++
				limit = feedbackVideo
			} else {
				images++
			}
			if videos > 1 || images > 6 {
				return f, 413
			}
			limit = min(limit, feedbackTotal-f.total, int(r.ContentLength)-f.total)
			if limit <= 0 {
				return f, 413
			}
			// Bound allocations even if a client lies about part length. PostgreSQL receives 1 MB chunks.
			b := make([]byte, limit+1)
			n, e := io.ReadFull(p, b)
			if n > limit {
				return f, 413
			}
			if e != io.ErrUnexpectedEOF || n == 0 {
				return f, 400
			}
			if n < limit/2 {
				b = append([]byte(nil), b[:n]...)
			} else {
				b = b[:n:n]
			}
			typ := feedbackMedia(b, field == "video")
			if typ == "" || p.Header.Get("Content-Type") != typ {
				return f, 415
			}
			f.files = append(f.files, feedbackFile{typ, b})
			f.total += n
		default:
			return f, 400
		}
		if p.Close() != nil {
			return f, 400
		}
	}
	f.kind = fields["kind"]
	f.message = fields["message"]
	f.contact = fields["contact"]
	f.version = fields["version"]
	if !feedbackKey.MatchString(fields["key"]) || (f.kind != "issue" && f.kind != "idea") || f.message == "" || utf8.RuneCountInString(f.message) > 2000 ||
		utf8.RuneCountInString(f.contact) > 100 || strings.ContainsAny(f.contact, "\r\n") || !feedbackVersion.MatchString(f.version) {
		return f, 400
	}
	// Replaying the same form after a lost response returns the same receipt, even with a different boundary.
	h := sha256.New()
	for _, v := range []string{fields["key"], f.kind, f.message, f.contact, f.version} {
		fmt.Fprintf(h, "%d:", len(v))
		io.WriteString(h, v)
	}
	for _, v := range f.files {
		fmt.Fprintf(h, "%s:%d:", v.media, len(v.data))
		h.Write(v.data)
	}
	f.id = hex.EncodeToString(h.Sum(nil)[:12])
	return f, 0
}

func (db Postgres) saveFeedback(ctx context.Context, f feedbackForm) error {
	tx, e := db.Begin(ctx)
	if e != nil {
		return e
	}
	defer tx.Rollback(context.Background())
	result, e := tx.Exec(ctx, `INSERT INTO campus_feedback(id,kind,message,contact,version,bytes)
 VALUES ($1,$2,$3,$4,$5,$6) ON CONFLICT DO NOTHING`, f.id, f.kind, f.message, f.contact, f.version, f.total)
	if e != nil {
		var pg *pgconn.PgError
		if errors.As(e, &pg) && pg.Code == "P5400" {
			return errFull
		}
		return e
	}
	if result.RowsAffected() == 0 {
		return nil
	}
	for i, file := range f.files {
		if _, e = tx.Exec(ctx, `INSERT INTO campus_feedback_files(ticket,slot,media,bytes) VALUES($1,$2,$3,$4)`, f.id, i, file.media, len(file.data)); e != nil {
			return e
		}
		for start := 0; start < len(file.data); start += 1_000_000 {
			end := min(start+1_000_000, len(file.data))
			if _, e = tx.Exec(ctx, `INSERT INTO campus_feedback_chunks(ticket,slot,part,payload) VALUES($1,$2,$3,$4)`, f.id, i, start/1_000_000, file.data[start:end]); e != nil {
				return e
			}
		}
	}
	return tx.Commit(ctx)
}
