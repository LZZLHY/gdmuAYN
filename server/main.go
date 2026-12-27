package main

import (
	"context"
	"crypto/sha256"
	_ "embed"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"log"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"
)

//go:embed schema.sql
var schema string

type Store interface {
	Load(context.Context) ([]byte, error)
	Save(context.Context, []byte) error
}
type Postgres struct{ *pgxpool.Pool }

func (db Postgres) Load(ctx context.Context) ([]byte, error) {
	var b []byte
	err := db.QueryRow(ctx, "SELECT payload FROM campus_v1_catalog WHERE singleton").Scan(&b)
	return b, err
}
func (db Postgres) Save(ctx context.Context, b []byte) error {
	_, err := db.Exec(ctx, `INSERT INTO campus_v1_catalog (fetched_at,payload) VALUES (($1::jsonb->>'syncedAt')::timestamptz,$1::jsonb)
        ON CONFLICT (singleton) DO UPDATE SET fetched_at=EXCLUDED.fetched_at, payload=EXCLUDED.payload
        WHERE campus_v1_catalog.fetched_at <= EXCLUDED.fetched_at`, string(b))
	return err
}
func routes(store Store) http.Handler {
	mux := http.NewServeMux()
	if db, ok := store.(Postgres); ok {
		publicUpdates(mux, db)
		utilities := newUtilityAPI(db)
		for _, path := range []string{"directory", "bind", "read"} {
			mux.Handle("POST /v1/utilities/"+path, utilities)
		}
		mux.Handle("POST /v1/feedback", newFeedbackInbox(db.saveFeedback))
	}
	mux.HandleFunc("GET /healthz", func(w http.ResponseWriter, r *http.Request) { fmt.Fprintln(w, `{"status":"ok"}`) })
	serve := func(w http.ResponseWriter, r *http.Request) {
		ctx, cancel := context.WithTimeout(r.Context(), 3*time.Second)
		defer cancel()
		b, e := store.Load(ctx)
		if e != nil {
			w.WriteHeader(503)
			fmt.Fprintln(w, `{"error":"catalog_unavailable"}`)
			return
		}
		if r.URL.Path == "/readyz" {
			fmt.Fprintln(w, `{"status":"ready"}`)
			return
		}
		etag := fmt.Sprintf(`"%x"`, sha256.Sum256(b))
		w.Header().Set("ETag", etag)
		w.Header().Set("Cache-Control", "public, max-age=900")
		if r.Header.Get("If-None-Match") == etag {
			w.WriteHeader(304)
			return
		}
		w.Write(b)
	}
	mux.HandleFunc("GET /readyz", serve)
	mux.HandleFunc("GET /v1/campus", serve)
	mux.HandleFunc("GET /v1/status", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Cache-Control", "no-store")
		ctx, cancel := context.WithTimeout(r.Context(), 3*time.Second)
		defer cancel()
		if info, e := catalogReport(ctx, store); e == nil {
			jsonResponse(w, info)
		} else {
			w.WriteHeader(503)
			jsonResponse(w, map[string]any{"status": "unavailable"})
		}
	})
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("Content-Type", "application/json; charset=utf-8")
		upload := r.Method == "POST" && (r.URL.Path == "/v1/feedback" || utilityPath(r.URL.Path)) && r.URL.RawPath == ""
		if r.URL.RawQuery != "" || r.URL.ForceQuery || (!upload && r.ContentLength != 0) || r.Header.Get("Cookie") != "" || r.Header.Get("Authorization") != "" {
			w.WriteHeader(400)
			fmt.Fprintln(w, `{"error":"public_requests_only"}`)
			return
		}
		mux.ServeHTTP(w, r)
	})
}

func main() {
	once := flag.Bool("sync", false, "update official public indexes and exit")
	flag.Parse()
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	config, err := pgxpool.ParseConfig(os.Getenv("DATABASE_URL"))
	if err != nil {
		log.Fatal("invalid database configuration")
	}
	config.MaxConns = 6
	pool, err := pgxpool.NewWithConfig(ctx, config)
	if err != nil {
		log.Fatal("database unavailable")
	}
	defer pool.Close()
	db := Postgres{pool}
	initCtx, cancel := context.WithTimeout(ctx, 10*time.Second)
	_, err = db.Exec(initCtx, schema)
	cancel()
	if err != nil {
		log.Fatal("database migration failed; check connection and privileges")
	}
	if *once {
		if err = refresh(ctx, db); err != nil {
			log.Fatal(err)
		}
		log.Print("public catalog updated")
		return
	}
	go func() {
		for ctx.Err() == nil {
			old, err := db.Load(ctx)
			var c Catalog
			if err != nil || json.Unmarshal(old, &c) != nil || needsRefresh(c, time.Now()) {
				if err = refresh(ctx, db); err != nil {
					log.Printf("retaining previous catalog: %v", err)
				} else {
					log.Print("public catalog updated")
				}
			}
			select {
			case <-ctx.Done():
				return
			case <-time.After(30 * time.Minute):
			}
		}
	}()
	addr := os.Getenv("CAMPUS_ADDR")
	if key := os.Getenv("CAMPUS_ADMIN_KEY"); len(key) >= 32 {
		go serveAdmin(ctx, db, key)
	}
	if addr == "" {
		addr = "127.0.0.1:18781"
	}
	srv := http.Server{Addr: addr, Handler: routes(db), ReadHeaderTimeout: 4 * time.Second, ReadTimeout: 8 * time.Second, WriteTimeout: 150 * time.Second, IdleTimeout: 45 * time.Second, MaxHeaderBytes: 16384}
	go func() {
		<-ctx.Done()
		s, c := context.WithTimeout(context.Background(), 5*time.Second)
		defer c()
		_ = srv.Shutdown(s)
	}()
	log.Printf("campus API listening on %s", addr)
	if err = srv.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
		log.Fatal(err)
	}
}
