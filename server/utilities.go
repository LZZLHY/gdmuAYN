package main

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"mime"
	"net"
	"net/http"
	"regexp"
	"strconv"
	"sync"
	"time"
)

func utilityPath(s string) bool {
	return s == "/v1/utilities/directory" || s == "/v1/utilities/bind" || s == "/v1/utilities/read"
}

type utilityLimit struct {
	since        time.Time
	count, reads int
}
type utilityAPI struct {
	db    Postgres
	mu    sync.Mutex
	peers map[string]utilityLimit
	slots chan struct{}
	queue chan struct{}
}

func newUtilityAPI(db Postgres) *utilityAPI {
	return &utilityAPI{db: db, peers: make(map[string]utilityLimit), slots: make(chan struct{}, 3), queue: make(chan struct{}, 128)}
}
func (a *utilityAPI) allow(r *http.Request) bool {
	ip, _, _ := net.SplitHostPort(r.RemoteAddr)
	if proxy := net.ParseIP(ip); proxy != nil && (proxy.IsPrivate() || proxy.IsLoopback()) {
		if peer := net.ParseIP(r.Header.Get("X-Utility-IP")); peer != nil {
			ip = peer.String()
		}
	}
	a.mu.Lock()
	defer a.mu.Unlock()
	now := time.Now()
	if len(a.peers) >= 4096 {
		for k, v := range a.peers {
			if now.Sub(v.since) >= time.Minute {
				delete(a.peers, k)
			}
		}
		if _, ok := a.peers[ip]; !ok && len(a.peers) >= 4096 {
			return false
		}
	}
	cur := a.peers[ip]
	if now.Sub(cur.since) >= time.Minute {
		cur = utilityLimit{since: now}
	}
	if r.URL.Path == "/v1/utilities/read" {
		cur.reads++
		a.peers[ip] = cur
		return cur.reads <= 600
	}
	cur.count++
	a.peers[ip] = cur
	return cur.count <= 120
}

var bindingID = regexp.MustCompile(`^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$`)

func utilityRequest(r *http.Request) (string, any, error) {
	invalid := errors.New("invalid utility request")
	typ, _, e := mime.ParseMediaType(r.Header.Get("Content-Type"))
	if e != nil || typ != "application/json" || r.Header.Get("Origin") != "" || r.Header.Get("Content-Encoding") != "" ||
		len(r.Header.Values("Cookie")) != 0 || len(r.Header.Values("Authorization")) != 0 ||
		r.ContentLength <= 0 || r.ContentLength > 512 || r.URL.RawPath != "" || !utilityPath(r.URL.Path) {
		return "", nil, invalid
	}
	d := json.NewDecoder(io.LimitReader(r.Body, 513))
	d.DisallowUnknownFields()
	var id string
	switch r.URL.Path {
	case "/v1/utilities/directory":
		var q struct {
			Building string `json:"building"`
		}
		if d.Decode(&q) != nil || d.Decode(&struct{}{}) != io.EOF {
			return "", nil, invalid
		}
		if q.Building == "" {
			return "SELECT utility.directory($1)", int64(0), nil
		}
		id = q.Building
	case "/v1/utilities/bind":
		var q struct {
			Room string `json:"room"`
		}
		if d.Decode(&q) != nil || d.Decode(&struct{}{}) != io.EOF {
			return "", nil, invalid
		}
		id = q.Room
	case "/v1/utilities/read":
		var q struct {
			Binding string `json:"binding"`
			Days    int    `json:"days"`
		}
		if d.Decode(&q) != nil || d.Decode(&struct{}{}) != io.EOF || !bindingID.MatchString(q.Binding) {
			return "", nil, invalid
		}
		switch q.Days {
		case 0:
			return "SELECT utility.read_room($1::text::uuid)", q.Binding, nil
		case 7:
			return "SELECT utility.room_history($1::text::uuid,7)", q.Binding, nil
		case 30:
			return "SELECT utility.room_history($1::text::uuid,30)", q.Binding, nil
		default:
			return "", nil, invalid
		}
	}
	n, err := strconv.ParseInt(id, 10, 64)
	if err != nil || n <= 0 || strconv.FormatInt(n, 10) != id {
		return "", nil, invalid
	}
	if r.URL.Path == "/v1/utilities/directory" {
		return "SELECT utility.directory($1)", n, nil
	}
	return "SELECT utility.bind_room($1)", n, nil
}
func (a *utilityAPI) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	fail := func(status int, code string) {
		w.WriteHeader(status)
		jsonResponse(w, map[string]string{"error": code})
	}
	sql, arg, e := utilityRequest(r)
	if e != nil {
		fail(400, "invalid_request")
		return
	}
	if !a.allow(r) {
		w.Header().Set("Retry-After", "60")
		fail(429, "slow_down")
		return
	}
	select {
	case a.queue <- struct{}{}:
		defer func() { <-a.queue }()
	default:
		fail(503, "busy")
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 3*time.Second)
	defer cancel()
	select {
	case a.slots <- struct{}{}:
		defer func() { <-a.slots }()
	case <-ctx.Done():
		fail(503, "busy")
		return
	}
	var raw []byte
	if a.db.QueryRow(ctx, sql, arg).Scan(&raw) != nil {
		fail(503, "utility_unavailable")
		return
	}
	if len(raw) == 0 {
		if r.URL.Path == "/v1/utilities/directory" {
			w.Write([]byte("[]"))
			return
		}
		fail(404, "room_unavailable")
		return
	}
	w.Write(raw)
}
