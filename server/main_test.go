package main

import (
	"context"
	"errors"
	"net/http/httptest"
	"strings"
	"testing"
)

type memory struct{ b []byte }

func (m *memory) Load(context.Context) ([]byte, error) {
	if len(m.b) == 0 {
		return nil, errors.New("empty")
	}
	return m.b, nil
}
func (m *memory) Save(_ context.Context, b []byte) error { m.b = b; return nil }

func TestParsePublicIndex(t *testing.T) {
	row := `<li><span>2026-12-01</span><a title="新版校历" href="info/1010/1234.htm">校历</a></li>`
	b := row + row + strings.Replace(row, "info/", "https://other.example/info/", 1) + strings.Replace(row, "info/1010/1234.htm", "info/1006/1234.htm", 1)
	c, err := parseIndex(strings.NewReader(b), true)
	if err != nil || len(c) != 1 || c[0].Date != "2026-12-01" || c[0].URL != origin+"/info/1010/1234.htm" {
		t.Fatal(c, err)
	}
	n, err := parseIndex(strings.NewReader(b), false)
	if err != nil || len(n) != 1 {
		t.Fatal(n, err)
	}
	if _, err = parseIndex(strings.NewReader("<html>请登录</html>"), true); err == nil {
		t.Fatal("login is not a calendar")
	}
}
func TestPublicOnly(t *testing.T) {
	m := new(memory)
	h := routes(m)
	check := func(method, path, header, value string, want int) string {
		t.Helper()
		w := httptest.NewRecorder()
		r := httptest.NewRequest(method, path, nil)
		if header != "" {
			r.Header.Set(header, value)
		}
		h.ServeHTTP(w, r)
		if w.Code != want {
			t.Fatalf("%s %s got %d", method, path, w.Code)
		}
		return w.Header().Get("ETag")
	}
	check("GET", "/healthz", "", "", 200)
	check("GET", "/readyz", "", "", 503)
	check("GET", "/v1/campus", "", "", 503)
	m.b = []byte(`{"version":1}`)
	check("GET", "/readyz", "", "", 200)
	tag := check("GET", "/v1/campus", "", "", 200)
	if tag == "" {
		t.Fatal("missing etag")
	}
	check("GET", "/v1/campus", "If-None-Match", tag, 304)
	check("GET", "/v1/campus", "Cookie", "school=private", 400)
	check("GET", "/v1/campus?student=demo", "", "", 400)
	check("GET", "/v1/grades", "", "", 404)
	check("POST", "/v1/campus", "", "", 405)
}
