package main

import (
	"net/http/httptest"
	"strings"
	"testing"
)

func TestManagementBoundary(t *testing.T) {
	key := strings.Repeat("x", 64)
	h := adminRoutes(Postgres{}, key)
	for _, c := range []struct {
		host, path, origin, token string
		want                      int
	}{
		{adminHost, "/manage/versions", "", "", 401},
		{adminHost, "/manage/versions", "", "wrong", 401},
		{adminHost, "/admin/", "", "", 200},
		{"thirdparty.example", "/admin/", "", "", 403},
		{adminHost, "/manage/versions", "https://thirdparty.example", key, 403},
		{adminHost, "/manage/missing", "", key, 404},
	} {
		req := httptest.NewRequest("GET", "http://"+c.host+c.path, nil)
		req.Header.Set("Origin", c.origin)
		req.Header.Set("Authorization", "Bearer "+c.token)
		w := httptest.NewRecorder()
		h.ServeHTTP(w, req)
		if w.Code != c.want {
			t.Fatalf("%s: %d", c.path, w.Code)
		}
	}
}
func TestReleaseShape(t *testing.T) {
	if validTrack("invalid", "beta") || validTrack(productionApp, "none") || !validTrack(debugApp, "beta") {
		t.Fatal("track")
	}
	if shaPattern.MatchString("../bad") || !shaPattern.MatchString(strings.Repeat("a", 64)) {
		t.Fatal("artifact path")
	}
}
