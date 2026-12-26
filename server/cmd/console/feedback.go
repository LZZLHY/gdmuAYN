package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"regexp"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/jackc/pgx/v5"
)

var feedbackTicket = regexp.MustCompile(`^[a-f0-9]{24}$`)

func validStage(s string) bool { return s == "new" || s == "working" || s == "done" || s == "archived" }

type ticketRow struct {
	ID       string          `json:"id"`
	Kind     string          `json:"kind"`
	Message  string          `json:"message"`
	Contact  string          `json:"contact"`
	Version  string          `json:"version"`
	Created  time.Time       `json:"created"`
	Changed  time.Time       `json:"changed"`
	State    string          `json:"state"`
	Note     string          `json:"note"`
	Revision int             `json:"revision"`
	Files    json.RawMessage `json:"files"`
}

func (a *app) listFeedback(w http.ResponseWriter, r *http.Request) {
	var q struct {
		Kind, State, Search string
		Page                int
	}
	if !read(w, r, &q) || q.Page < 0 || q.Page > 5000 || len(q.Search) > 320 || strings.IndexByte(q.Search, 0) >= 0 ||
		(q.Kind != "" && q.Kind != "issue" && q.Kind != "idea") || (q.State != "" && !validStage(q.State)) {
		invalid(w)
		return
	}
	ctx := r.Context()
	const where = ` FROM campus_feedback t WHERE ($1='' OR t.kind=$1) AND ($2='' OR t.state=$2)
 AND ($3='' OR strpos(lower(t.message||' '||t.note||' '||t.id||' '||t.version),lower($3))>0)`
	args := []any{q.Kind, q.State, strings.TrimSpace(q.Search)}
	var total, unread int
	var used int64
	tx, err := a.db.BeginTx(ctx, pgx.TxOptions{IsoLevel: pgx.RepeatableRead, AccessMode: pgx.ReadOnly})
	if err != nil {
		unavailable(w)
		return
	}
	defer tx.Rollback(ctx)
	if tx.QueryRow(ctx, "SELECT count(*)"+where, args...).Scan(&total) != nil ||
		tx.QueryRow(ctx, `SELECT count(*) FILTER(WHERE state='new'),COALESCE(sum(bytes),0) FROM campus_feedback`).Scan(&unread, &used) != nil {
		unavailable(w)
		return
	}
	rows, err := tx.Query(ctx, `SELECT t.id,t.kind,t.message,t.contact,t.version,t.created,t.changed,t.state,t.note,t.revision,
 COALESCE((SELECT json_agg(json_build_object('slot',f.slot,'type',f.media,'bytes',f.bytes) ORDER BY f.slot)
 FROM campus_feedback_files f WHERE f.ticket=t.id),'[]'::json)`+where+" ORDER BY t.created DESC,t.id LIMIT 15 OFFSET $4", append(args, q.Page*15)...)
	if err != nil {
		unavailable(w)
		return
	}
	list := make([]ticketRow, 0, 15)
	for rows.Next() {
		var t ticketRow
		if rows.Scan(&t.ID, &t.Kind, &t.Message, &t.Contact, &t.Version, &t.Created, &t.Changed, &t.State, &t.Note, &t.Revision, &t.Files) != nil {
			rows.Close()
			unavailable(w)
			return
		}
		list = append(list, t)
	}
	if rows.Err() != nil || tx.Commit(ctx) != nil {
		unavailable(w)
		return
	}
	send(w, 200, map[string]any{"items": list, "total": total, "unread": unread, "used": used})
}
func (a *app) changeFeedback(w http.ResponseWriter, r *http.Request) {
	var q struct {
		ID, State, Note, Confirm string
		Revision                 int
	}
	del := r.URL.Path == "/api/feedback/delete"
	if !read(w, r, &q) || !feedbackTicket.MatchString(q.ID) || q.Revision < 1 || utf8.RuneCountInString(q.Note) > 1000 || strings.IndexByte(q.Note, 0) >= 0 ||
		(del && q.Confirm != q.ID) || (!del && !validStage(q.State)) {
		invalid(w)
		return
	}
	ctx := r.Context()
	tx, e := a.db.Begin(ctx)
	if e != nil {
		unavailable(w)
		return
	}
	defer tx.Rollback(ctx)
	op := "feedback_update"
	sql := `UPDATE campus_feedback SET state=$3,note=$4,changed=now(),revision=revision+1 WHERE id=$1 AND revision=$2`
	args := []any{q.ID, q.Revision, q.State, strings.TrimSpace(q.Note)}
	if del {
		op = "feedback_delete"
		sql = "DELETE FROM campus_feedback WHERE id=$1 AND revision=$2"
		args = args[:2]
	}
	result, e := tx.Exec(ctx, sql, args...)
	if e != nil {
		unavailable(w)
		return
	}
	if result.RowsAffected() != 1 {
		fail(w, 409, "这条反馈已被修改或删除，请刷新后再操作。")
		return
	}
	if _, e = tx.Exec(ctx, "INSERT INTO control.audit(action,subject) VALUES($1,$2)", op, q.ID); e != nil || tx.Commit(ctx) != nil {
		unavailable(w)
		return
	}
	send(w, 200, map[string]bool{"ok": true})
}
func (a *app) feedbackFile(w http.ResponseWriter, r *http.Request) {
	var q struct {
		ID   string
		Slot *int
	}
	if !read(w, r, &q) || !feedbackTicket.MatchString(q.ID) || q.Slot == nil || *q.Slot < 0 || *q.Slot > 6 {
		invalid(w)
		return
	}
	ctx := r.Context()
	var media string
	var length int
	err := a.db.QueryRow(ctx, "SELECT media,bytes FROM campus_feedback_files WHERE ticket=$1 AND slot=$2", q.ID, *q.Slot).Scan(&media, &length)
	if errors.Is(err, pgx.ErrNoRows) {
		fail(w, 404, "附件已删除或不存在。")
		return
	}
	ext := map[string]string{"image/jpeg": "jpg", "image/png": "png", "video/mp4": "mp4"}[media]
	if err != nil || ext == "" {
		unavailable(w)
		return
	}
	if _, err = a.db.Exec(ctx, "INSERT INTO control.audit(action,subject) VALUES('feedback_file',$1)", q.ID); err != nil {
		unavailable(w)
		return
	}
	_ = http.NewResponseController(w).SetWriteDeadline(time.Now().Add(6 * time.Minute))
	w.Header().Set("Content-Type", media)
	w.Header().Set("Content-Length", strconv.Itoa(length))
	w.Header().Set("Content-Disposition", fmt.Sprintf("attachment; filename=\"feedback-%s-%d.%s\"", q.ID, *q.Slot, ext))
	// Do not hold a transaction or a database connection while the operator downloads a large file.
	for part := 0; length > 0; part++ {
		var data []byte
		err = a.db.QueryRow(ctx, "SELECT payload FROM campus_feedback_chunks WHERE ticket=$1 AND slot=$2 AND part=$3", q.ID, *q.Slot, part).Scan(&data)
		if err != nil || len(data) != min(length, 1_000_000) {
			return
		}
		if _, err = w.Write(data); err != nil {
			return
		}
		length -= len(data)
	}
}
