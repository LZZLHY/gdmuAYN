package main

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"sync"
	"time"
)

func catalogReport(ctx context.Context, store Store) (map[string]any, error) {
	data, err := store.Load(ctx)
	var c Catalog
	if err != nil || json.Unmarshal(data, &c) != nil || c.Version != 1 || len(c.Calendars) == 0 || len(c.Notices) == 0 {
		return nil, errors.New("no records")
	}
	if c.CalendarAt.IsZero() {
		c.CalendarAt = c.SyncedAt
	}
	if c.NoticesAt.IsZero() {
		c.NoticesAt = c.SyncedAt
	}
	return map[string]any{"status": "ready", "service": "gdmu-campus", "version": 1, "calendarAt": c.CalendarAt, "noticesAt": c.NoticesAt,
		"calendars": len(c.Calendars), "notices": len(c.Notices), "stale": needsRefresh(c, time.Now()), "serverTime": time.Now().UTC()}, nil
}
func registerCatalogAdmin(mux *http.ServeMux, db Postgres) {
	var gate sync.Mutex
	var next time.Time
	mux.HandleFunc("GET /manage/status", func(w http.ResponseWriter, r *http.Request) {
		ctx, cancel := context.WithTimeout(r.Context(), 4*time.Second)
		defer cancel()
		info, e := catalogReport(ctx, db)
		if e != nil {
			info = map[string]any{"status": "unavailable"}
		}
		info["database"] = db.Ping(ctx) == nil
		var count int
		info["releases"] = db.QueryRow(ctx, "SELECT count(*) FROM campus_releases WHERE state='live'").Scan(&count) == nil
		info["onlineBuilds"] = count
		jsonResponse(w, info)
	})
	mux.HandleFunc("POST /manage/refresh", func(w http.ResponseWriter, r *http.Request) {
		gate.Lock()
		if time.Now().Before(next) {
			gate.Unlock()
			http.Error(w, "已请求同步，请在一分钟后再试", 429)
			return
		}
		next = time.Now().Add(time.Minute)
		gate.Unlock()
		ctx, cancel := context.WithTimeout(r.Context(), 42*time.Second)
		defer cancel()
		e := refresh(ctx, db)
		if errors.Is(e, busyCatalog) {
			http.Error(w, "正在刷新，请稍后查看", 409)
			return
		}
		if e != nil {
			http.Error(w, "部分来源未能更新，已保留上次有效资料", 502)
			return
		}
		jsonResponse(w, map[string]bool{"ok": true})
	})
}
