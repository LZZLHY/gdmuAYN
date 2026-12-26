package main

import (
	"context"
	"encoding/json"
	"github.com/jackc/pgx/v5/pgxpool"
	"net/http/httptest"
	"os"
	"testing"
)

func TestFeedbackRequiresSession(t *testing.T) {
	a, _ := fixture()
	w := httptest.NewRecorder()
	a.establish(w)
	for _, method := range []string{"list", "update", "delete", "media"} {
		r := req("POST", "/api/feedback/"+method, map[string]string{})
		check(t, a, r, 401)
		r.AddCookie(w.Result().Cookies()[0])
		check(t, a, r, 403)
	}
}
func TestFeedbackOperatorPostgres(t *testing.T) {
	if os.Getenv("GDMU_CONSOLE_ISOLATED") != "yes" || os.Getenv("GDMU_FEEDBACK_ISOLATED") != "yes" {
		t.Skip("isolated feedback database only")
	}
	ctx := context.Background()
	cfg, e := pgxpool.ParseConfig("")
	if e != nil || cfg.ConnConfig.Host != "127.0.0.1" || cfg.ConnConfig.Port != 29841 || cfg.ConnConfig.Database != "campus" || cfg.ConnConfig.User != "gdmu_console" {
		t.Fatal("test DB required")
	}
	pool, e := pgxpool.NewWithConfig(ctx, cfg)
	if e != nil {
		t.Fatal(e)
	}
	defer pool.Close()
	a, _ := fixture()
	a.db = pool
	w := httptest.NewRecorder()
	a.establish(w)
	call := func(route string, body any, status int) *httptest.ResponseRecorder {
		r := req("POST", "/api/feedback/"+route, body)
		r.AddCookie(w.Result().Cookies()[0])
		r.Header.Set("X-CSRF-Token", a.session.csrf)
		return check(t, a, r, status)
	}
	list := func(kind, state, search string) []ticketRow {
		var result struct {
			Items []ticketRow
			Total int
		}
		if err := json.Unmarshal(call("list", map[string]any{"kind": kind, "state": state, "search": search}, 200).Body.Bytes(), &result); err != nil || result.Total != len(result.Items) {
			t.Fatal("inbox list")
		}
		return result.Items
	}
	rows := list("issue", "new", "QA 校园反馈")
	if len(rows) != 1 {
		t.Fatalf("expected a single deduplicated item, got %d", len(rows))
	}
	if os.Getenv("GDMU_FEEDBACK_AVD") == "yes" {
		large := list("idea", "new", "QA 校园反馈")
		if len(large) != 1 {
			t.Fatal("boundary upload missing")
		}
		item := large[0]
		content := call("media", map[string]any{"id": item.ID, "slot": 0}, 200)
		if content.Body.Len() != 100_000_000 || content.Header().Get("Content-Type") != "video/mp4" {
			t.Fatal("boundary download incomplete")
		}
		call("delete", map[string]any{"id": item.ID, "confirm": item.ID, "revision": 1}, 200)
		t.Log("100 MB authenticated download and cleanup verified.")
		extra := list("idea", "new", "小组件")
		if len(extra) != 1 {
			t.Fatal("missing device feedback")
		}
		rows = append(rows, extra...)
	}
	for i, row := range rows {
		var files []struct {
			Slot, Bytes int
			Type        string
		}
		if json.Unmarshal(row.Files, &files) != nil || len(files) != i+1 {
			t.Fatal("attachments")
		}
		for index, item := range files {
			media := call("media", map[string]any{"id": row.ID, "slot": item.Slot}, 200)
			if media.Body.Len() != item.Bytes || media.Header().Get("Content-Type") != item.Type || item.Bytes == 0 || index == 1 && item.Type != "video/mp4" {
				t.Fatal("private preview")
			}
		}
		update := map[string]any{"id": row.ID, "revision": 1, "state": "working", "note": "已复现，正在检查"}
		call("update", update, 200)
		call("update", update, 409)
		if len(list(row.Kind, "working", "已复现")) != 1 {
			t.Fatal("status or search")
		}
		del := map[string]any{"id": row.ID, "revision": 2}
		call("delete", del, 400)
		del["confirm"] = row.ID
		call("delete", del, 200)
		call("media", map[string]any{"id": row.ID, "slot": 0}, 404)
	}
	if len(list("", "", "")) != 0 {
		t.Fatal("not empty")
	}
}
