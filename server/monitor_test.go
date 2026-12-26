package main

import (
	"context"
	"encoding/json"
	"errors"
	"net/http/httptest"
	"testing"
	"time"
)

func TestIndependentCatalogRecovery(t *testing.T) {
	ctx := context.Background()
	db := new(memory)
	before := time.Now().UTC().Add(-10 * time.Hour).Truncate(time.Second)
	initial := Catalog{Version: 1, SyncedAt: before, Calendars: []Entry{{Title: "old calendar"}, {Title: "2"}}, Notices: []Entry{{Title: "old notice"}, {Title: "2"}}}
	db.b, _ = json.Marshal(initial)
	partial := func(_ context.Context, cal bool) ([]Entry, error) {
		if cal {
			return nil, errors.New("calendar down")
		}
		return []Entry{{Title: "new notice"}, {Title: "2"}}, nil
	}
	if syncPublic(ctx, db, partial) == nil {
		t.Fatal("partial failure must be visible")
	}
	var got Catalog
	if json.Unmarshal(db.b, &got) != nil || got.Notices[0].Title != "new notice" || got.Calendars[0].Title != "old calendar" || !got.CalendarAt.Equal(before) || !needsRefresh(got, time.Now()) {
		t.Fatalf("unexpected partial sync %+v", got)
	}
	old := string(db.b)
	if syncPublic(ctx, db, func(context.Context, bool) ([]Entry, error) { return nil, errors.New("fail") }) == nil || string(db.b) != old {
		t.Fatal("failed sources overwrote snapshot")
	}
	fresh := func(_ context.Context, _ bool) ([]Entry, error) { return []Entry{{Title: "a"}, {Title: "b"}}, nil }
	if syncPublic(ctx, db, fresh) != nil {
		t.Fatal("recovery failed")
	}
	h := routes(db)
	w := httptest.NewRecorder()
	h.ServeHTTP(w, httptest.NewRequest("GET", "/v1/status", nil))
	var data map[string]any
	if w.Code != 200 || json.Unmarshal(w.Body.Bytes(), &data) != nil || data["stale"] != false || data["notices"] != float64(2) {
		t.Fatal("invalid status", w.Body.String())
	}
}
func TestStatusEmpty(t *testing.T) {
	w := httptest.NewRecorder()
	routes(new(memory)).ServeHTTP(w, httptest.NewRequest("GET", "/v1/status", nil))
	if w.Code != 503 {
		t.Fatal(w.Code)
	}
}
