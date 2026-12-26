package main

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/jackc/pgx/v5"
)

const prodID = "cn.gdmuayn.campus"
const debugID = prodID + ".debug"
const maxAPK = 80 << 20

var digest = regexp.MustCompile("^[0-9a-f]{64}$")
var signerLine = regexp.MustCompile(`(?m)^Signer #\d+ certificate SHA-256 digest: ([0-9A-Fa-f]{64})\s*$`)
var apkInfo = regexp.MustCompile(`(?m)^package: name='([^']+)' versionCode='([1-9][0-9]{0,9})' versionName='([a-zA-Z0-9._+-]{1,64})'`)

type build struct {
	ID      int64     `json:"id"`
	App     string    `json:"app"`
	Channel string    `json:"channel"`
	Code    int64     `json:"code"`
	Version string    `json:"version"`
	Note    string    `json:"note"`
	Hash    string    `json:"hash"`
	Signer  string    `json:"signer"`
	Bytes   int       `json:"bytes"`
	State   string    `json:"state"`
	Created time.Time `json:"created"`
}
type event struct {
	At      time.Time `json:"at"`
	Action  string    `json:"action"`
	Subject string    `json:"subject"`
	Actor   string    `json:"actor"`
}
type entry struct {
	Title string `json:"title"`
	Date  string `json:"date"`
	URL   string `json:"url"`
}
type catalog struct {
	Calendars  []entry   `json:"calendars"`
	Notices    []entry   `json:"notices"`
	SyncedAt   time.Time `json:"syncedAt"`
	CalendarAt time.Time `json:"calendarAt"`
	NoticesAt  time.Time `json:"noticesAt"`
}

func list[T any](ctx context.Context, tx pgx.Tx, q string) ([]T, error) {
	rows, e := tx.Query(ctx, q)
	if e != nil {
		return nil, e
	}
	return pgx.CollectRows(rows, pgx.RowToStructByPos[T])
}

const cols = `id, app, channel, code, version, notes, sha, signer, octet_length(apk), state, created`

func (a *app) snapshot(parent context.Context) (map[string]any, error) {
	ctx, cancel := context.WithTimeout(parent, 3*time.Second)
	defer cancel()
	tx, e := a.db.BeginTx(ctx, pgx.TxOptions{IsoLevel: pgx.RepeatableRead, AccessMode: pgx.ReadOnly})
	if e != nil {
		return nil, errors.New("snapshot unavailable")
	}
	defer tx.Rollback(ctx)
	var raw []byte
	var c catalog
	e = tx.QueryRow(ctx, `SELECT payload FROM public.campus_v1_catalog WHERE singleton`).Scan(&raw)
	if e != nil && !errors.Is(e, pgx.ErrNoRows) {
		return nil, errors.New("snapshot unavailable")
	}
	if len(raw) > 0 && json.Unmarshal(raw, &c) != nil {
		return nil, errors.New("snapshot unavailable")
	}
	if c.CalendarAt.IsZero() {
		c.CalendarAt = c.SyncedAt
	}
	if c.NoticesAt.IsZero() {
		c.NoticesAt = c.SyncedAt
	}
	versions, e := list[build](ctx, tx, `SELECT `+cols+` FROM public.campus_releases
 WHERE state='live' OR id IN (SELECT id FROM public.campus_releases ORDER BY id DESC LIMIT 250) ORDER BY id DESC`)
	if e != nil {
		return nil, errors.New("snapshot unavailable")
	}
	events, e := list[event](ctx, tx, `SELECT occurred,action,subject,actor FROM control.audit ORDER BY id DESC LIMIT 150`)
	if e != nil {
		return nil, errors.New("snapshot unavailable")
	}
	devices, e := list[device](ctx, tx, `SELECT id,name,created_at,last_used_at,revoked_at FROM control.device ORDER BY revoked_at NULLS FIRST,created_at DESC`)
	if e != nil {
		return nil, errors.New("snapshot unavailable")
	}
	type daily struct {
		Date    string `json:"date"`
		Reads   int    `json:"reads"`
		Changes int    `json:"changes"`
		Alerts  int    `json:"alerts"`
	}
	days, e := list[daily](ctx, tx, `WITH days AS (
	 SELECT (now() AT TIME ZONE 'Asia/Shanghai')::date-offset_days AS day FROM generate_series(0,6) AS offset_days
	) SELECT to_char(day,'YYYY-MM-DD'),count(*) FILTER (WHERE action='device_read'),
	  count(*) FILTER (WHERE action NOT IN ('device_read','denied','stepup_denied')),
	  count(*) FILTER (WHERE action IN ('denied','stepup_denied'))
	 FROM days LEFT JOIN control.audit ON occurred>=day::timestamp AT TIME ZONE 'Asia/Shanghai'
	  AND occurred<(day+1)::timestamp AT TIME ZONE 'Asia/Shanghai'
	 GROUP BY day ORDER BY day`)
	if e != nil {
		return nil, errors.New("snapshot unavailable")
	}
	if tx.Commit(ctx) != nil {
		return nil, errors.New("snapshot unavailable")
	}
	return map[string]any{"catalog": c, "builds": versions, "events": events, "devices": devices, "days": days, "checkedAt": a.now(), "debugPinned": digest.MatchString(a.config.DebugSigner), "releasePinned": digest.MatchString(a.config.ReleaseSigner)}, nil
}
func (a *app) trusted(b build) bool {
	if !digest.MatchString(b.Signer) {
		return false
	}
	switch b.App {
	case debugID:
		return b.Channel == "beta" && b.Signer == a.config.DebugSigner
	case prodID:
		return (b.Channel == "beta" || b.Channel == "stable") && b.Signer == a.config.ReleaseSigner && b.Signer != a.config.DebugSigner
	}
	return false
}
func apkMetadata(info, sign []byte, ch string) (build, error) {
	var b build
	parts := apkInfo.FindSubmatch(info)
	certs := signerLine.FindAllSubmatch(sign, -1)
	if len(parts) != 4 || len(certs) != 1 {
		return b, errors.New("invalid apk")
	}
	b.App = string(parts[1])
	b.Channel = ch
	b.Signer = strings.ToLower(string(certs[0][1]))
	b.Version = string(parts[3])
	code, e := strconv.ParseInt(string(parts[2]), 10, 64)
	if e != nil || code > 2100000000 {
		return b, errors.New("invalid version")
	}
	b.Code = code
	return b, nil
}
func inspect(ctx context.Context, name, ch string) (build, error) {
	ctx, cancel := context.WithTimeout(ctx, 45*time.Second)
	defer cancel()
	var b build
	aapt := "/usr/bin/aapt"
	signCmd := exec.CommandContext(ctx, "/usr/bin/apksigner", "verify", "--print-certs", name)
	if tools := os.Getenv("CONSOLE_ANDROID_TOOLS"); filepath.IsAbs(tools) {
		aapt = filepath.Join(tools, "aapt")
		signCmd = exec.CommandContext(ctx, "java", "-Xmx128m", "-jar", filepath.Join(tools, "lib", "apksigner.jar"), "verify", "--print-certs", name)
	}
	sign, e := signCmd.Output()
	if e != nil {
		return b, e
	}
	info, e := exec.CommandContext(ctx, aapt, "dump", "badging", name).Output()
	if e != nil {
		return b, e
	}
	return apkMetadata(info, sign, ch)
}
func (a *app) draft(w http.ResponseWriter, r *http.Request, s session, grant *deviceGrant) {
	if !digest.MatchString(a.config.DebugSigner) && !digest.MatchString(a.config.ReleaseSigner) {
		fail(w, 409, "尚未配置可信的签名证书。")
		return
	}
	select {
	case a.upload <- struct{}{}:
		defer func() { <-a.upload }()
	default:
		fail(w, 429, "已有文件正在核验，请稍后重试。")
		return
	}
	r.Body = http.MaxBytesReader(w, r.Body, maxAPK+65536)
	bodyHash := sha256.New()
	if grant != nil {
		r.Body = io.NopCloser(io.TeeReader(r.Body, bodyHash))
	}
	if r.ParseMultipartForm(1<<20) != nil {
		fail(w, 400, "请选择不超过 80 MiB 的 APK。")
		return
	}
	defer r.MultipartForm.RemoveAll()
	if grant != nil {
		_, err := io.Copy(io.Discard, r.Body)
		if err != nil || !equal(hex.EncodeToString(bodyHash.Sum(nil)), grant.bodyHash) {
			fail(w, 401, "上传内容与设备签名不匹配。")
			return
		}
	}
	ch := r.PostForm.Get("channel")
	notes := strings.TrimSpace(r.PostForm.Get("notes"))
	if len(r.MultipartForm.File) != 1 || len(r.MultipartForm.File["apk"]) != 1 || len(r.PostForm) != 2 || len(r.PostForm["notes"]) != 1 || len(r.PostForm["channel"]) != 1 || notes == "" || utf8.RuneCountInString(notes) > 4000 || !utf8.ValidString(notes) || strings.ContainsRune(notes, 0) || (ch != "beta" && ch != "stable") {
		invalid(w)
		return
	}
	if ch == "stable" && !digest.MatchString(a.config.ReleaseSigner) {
		fail(w, 409, "稳定版签名还未配置。")
		return
	}
	data, fh, e := r.FormFile("apk")
	if e != nil {
		invalid(w)
		return
	}
	defer data.Close()
	if fh.Size < 1 || fh.Size > maxAPK || !strings.HasSuffix(strings.ToLower(fh.Filename), ".apk") {
		invalid(w)
		return
	}
	tmp, e := os.CreateTemp("", "console-*.apk")
	if e != nil {
		unavailable(w)
		return
	}
	defer os.Remove(tmp.Name())
	n, e := io.Copy(tmp, io.LimitReader(data, maxAPK+1))
	closed := tmp.Close()
	if e != nil || closed != nil || n != fh.Size {
		invalid(w)
		return
	}
	b, e := inspect(r.Context(), tmp.Name(), ch)
	if e != nil || !a.trusted(b) {
		fail(w, 400, "未通过验签，请核对应用、签名和通道。")
		return
	}
	apk, e := os.ReadFile(tmp.Name())
	if e != nil {
		unavailable(w)
		return
	}
	h := sha256.Sum256(apk)
	b.Hash = hex.EncodeToString(h[:])
	b.Note = notes
	if grant == nil && !a.current(s) {
		fail(w, 401, "会话已过期，请重新登录。")
		return
	}
	if e = a.insertDraft(r.Context(), &b, apk, grant); e != nil {
		if errors.Is(e, pgx.ErrNoRows) {
			fail(w, 401, "设备已撤销。")
			return
		}
		fail(w, 409, "草稿未保存，请检查该通道是否已有相同构建号。")
		return
	}
	send(w, 201, map[string]any{"id": b.ID, "version": b.Version, "code": b.Code, "channel": b.Channel, "state": "draft", "sha256": b.Hash})
}
func (b build) label() string {
	return fmt.Sprintf("%s · %s · %s (%d)", b.App, b.Channel, b.Version, b.Code)
}
func (a *app) saveDraft(ctx context.Context, b *build, apk []byte) error {
	return a.insertDraft(ctx, b, apk, nil)
}
func (a *app) insertDraft(ctx context.Context, b *build, apk []byte, grant *deviceGrant) error {
	tx, e := a.db.Begin(ctx)
	if e != nil {
		return e
	}
	defer tx.Rollback(ctx)
	if !a.trusted(*b) {
		return errors.New("signer")
	}
	actor := "admin"
	if grant != nil {
		actor, e = grant.touch(ctx, tx)
		if e != nil {
			return e
		}
	}
	e = tx.QueryRow(ctx, `INSERT INTO public.campus_releases(app,channel,code,version,notes,sha,signer,apk) VALUES($1,$2,$3,$4,$5,$6,$7,$8) RETURNING id`, b.App, b.Channel, b.Code, b.Version, b.Note, b.Hash, b.Signer, apk).Scan(&b.ID)
	if e != nil {
		return e
	}
	if e = recordAs(ctx, tx, *b, "draft", actor); e != nil {
		return e
	}
	return tx.Commit(ctx)
}
func record(ctx context.Context, tx pgx.Tx, b build, action string) error {
	return recordAs(ctx, tx, b, action, "admin")
}
func recordAs(ctx context.Context, tx pgx.Tx, b build, action, actor string) error {
	if _, e := tx.Exec(ctx, `INSERT INTO public.campus_release_events(release_id,action) VALUES($1,$2)`, b.ID, action); e != nil {
		return e
	}
	_, e := tx.Exec(ctx, `INSERT INTO control.audit(action,subject,actor) VALUES($1,$2,$3)`, action, b.label(), actor)
	return e
}

type change struct {
	ID      int64  `json:"id"`
	Action  string `json:"action"`
	Code    int64  `json:"code"`
	Hash    string `json:"hash"`
	OTP     string `json:"otp"`
	Current int64  `json:"current"`
}

var conflict = errors.New("conflict")
var errOTP = errors.New("invalid otp")

func (a *app) transition(w http.ResponseWriter, r *http.Request, s session) {
	var v change
	if !read(w, r, &v) || v.ID <= 0 || v.Code <= 0 || !digest.MatchString(v.Hash) || (v.Action != "publish" && v.Action != "retire") {
		invalid(w)
		return
	}
	if !a.allow("stepup", 6) {
		fail(w, 429, "确认次数过多，请一分钟后重试。")
		return
	}
	e := a.apply(r.Context(), s, v)
	switch {
	case e == nil:
		send(w, 200, map[string]bool{"ok": true})
	case errors.Is(e, errOTP):
		fail(w, 403, "请输入验证器中未用过的新动态码。")
	case errors.Is(e, conflict):
		fail(w, 409, "版本或通道状态已变化，或签名未配置。请刷新再核对。")
	default:
		unavailable(w)
	}
}
func (a *app) apply(ctx context.Context, s session, v change) error {
	tx, e := a.db.Begin(ctx)
	if e != nil {
		return e
	}
	defer tx.Rollback(ctx)
	var blob []byte
	if e = tx.QueryRow(ctx, "SELECT otp_cipher FROM control.operator WHERE singleton").Scan(&blob); e != nil {
		return e
	}
	if !a.consume(ctx, tx, blob, v.OTP) {
		_ = tx.Rollback(ctx)
		_, _ = a.db.Exec(ctx, `INSERT INTO control.audit(action) VALUES('stepup_denied')`)
		return errOTP
	}
	// Serialise all channel transitions, including changes from a second writer.
	if _, e = tx.Exec(ctx, "SELECT pg_advisory_xact_lock(18784)"); e != nil {
		return e
	}
	var b build
	e = tx.QueryRow(ctx, "SELECT "+cols+" FROM public.campus_releases WHERE id=$1 FOR UPDATE", v.ID).Scan(&b.ID, &b.App, &b.Channel, &b.Code, &b.Version, &b.Note, &b.Hash, &b.Signer, &b.Bytes, &b.State, &b.Created)
	if errors.Is(e, pgx.ErrNoRows) {
		return conflict
	}
	if e != nil {
		return e
	}
	if b.Hash != v.Hash || b.Code != v.Code || !a.current(s) {
		return conflict
	}
	var live, highest int64
	if e = tx.QueryRow(ctx, `SELECT coalesce(max(id) FILTER (WHERE state='live'),0),coalesce(max(code) FILTER (WHERE state<>'draft'),0) FROM public.campus_releases WHERE app=$1 AND channel=$2`, b.App, b.Channel).Scan(&live, &highest); e != nil {
		return e
	}
	if live != v.Current {
		return conflict
	}
	state := "retired"
	if v.Action == "publish" && b.State == "draft" && b.Code > highest && a.trusted(b) {
		var valid bool
		if e = tx.QueryRow(ctx, `SELECT encode(sha256(apk),'hex')=sha FROM public.campus_releases WHERE id=$1`, b.ID).Scan(&valid); e != nil {
			return e
		}
		if !valid {
			return conflict
		}
		if live > 0 {
			res, e := tx.Exec(ctx, `UPDATE public.campus_releases SET state='retired',changed=now() WHERE id=$1 AND state='live'`, live)
			if e != nil {
				return e
			}
			if res.RowsAffected() != 1 {
				return conflict
			}
			if _, e = tx.Exec(ctx, `INSERT INTO public.campus_release_events(release_id,action) VALUES($1,'superseded')`, live); e != nil {
				return e
			}
		}
		state = "live"
	} else if v.Action != "retire" || b.State != "live" || live != b.ID {
		return conflict
	}
	if _, e = tx.Exec(ctx, `UPDATE public.campus_releases SET state=$1,changed=now() WHERE id=$2`, state, b.ID); e != nil {
		return e
	}
	if e = record(ctx, tx, b, v.Action); e != nil {
		return e
	}
	return tx.Commit(ctx)
}
