package main

import (
	"context"
	"encoding/json"
	"net/http"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"
)

type utilityFilter struct {
	View    string     `json:"view"`
	Search  string     `json:"search"`
	Late    bool       `json:"late"`
	Room    int64      `json:"room"`
	Day     string     `json:"day"`
	Before  *time.Time `json:"before"`
	LastID  int64      `json:"lastId"`
	Archive bool       `json:"archive"`
}

func (a *app) utilityList(w http.ResponseWriter, r *http.Request) {
	var q utilityFilter
	if !read(w, r, &q) || (q.View != "latest" && q.View != "history" && q.View != "rounds") ||
		len(q.Search) > 160 || strings.IndexByte(q.Search, 0) >= 0 || q.Room < 0 || q.LastID < 0 ||
		(q.Before != nil && (q.Before.Year() < 2000 || q.Before.Year() > 9998)) {
		invalid(w)
		return
	}
	var day *time.Time
	if q.Day != "" {
		t, e := time.ParseInLocation("2006-01-02", q.Day, time.FixedZone("CST", 8*3600))
		if e != nil || t.Year() < 2000 || t.Year() > 9998 {
			invalid(w)
			return
		}
		day = &t
	}
	ctx, cancel := context.WithTimeout(r.Context(), 8*time.Second)
	defer cancel()
	tx, err := a.db.BeginTx(ctx, pgx.TxOptions{IsoLevel: pgx.RepeatableRead, AccessMode: pgx.ReadOnly})
	if err != nil {
		unavailable(w)
		return
	}
	defer tx.Rollback(ctx)
	// The global feed and a single room have very different access paths.
	// Plan with the actual bounds so old partitions can be pruned before a scan.
	if _, err := tx.Exec(ctx, "SET LOCAL plan_cache_mode=force_custom_plan"); err != nil {
		unavailable(w)
		return
	}
	var summary, items json.RawMessage
	err = tx.QueryRow(ctx, `SELECT jsonb_build_object(
 'rooms',count(*),'directory',(SELECT count(*) FROM utility.address WHERE active),
 'dwellings',(SELECT count(DISTINCT (a.campus_id,a.block,a.dwelling)) FROM utility.address a JOIN utility.rooms r USING(id) WHERE a.active AND r.activated_at IS NOT NULL),'fresh',count(*) FILTER(WHERE sampled_at>=now()-interval '45 minutes'),
 'sampled',count(sampled_at),'failed',count(*) FILTER(WHERE failures>0),
 'overdue',count(*) FILTER(WHERE next_at<now()-interval '5 min'),
 'power',trim_scale(sum(power) FILTER(WHERE project LIKE '%电%'))::text,'water',trim_scale(sum(water) FILTER(WHERE project LIKE '%水%'))::text,
 'checkedAt',now(),'last',max(sampled_at),'sync',(SELECT jsonb_build_object(
 'heartbeat',heartbeat,'catalog',catalog_at,'hold',hold_until,
 'renewed',renewed_at,'expires',expires_at,'renewRetry',renew_retry_at,
 'reason',reason,'interval',interval_ms,'workers',workers,'requests',requests,'failed',failed,'limited',limited,'mean',mean_ms) FROM utility.sync))
 FROM utility.rooms WHERE active AND activated_at IS NOT NULL AND utility.residential(name)`).Scan(&summary)
	if err != nil {
		unavailable(w)
		return
	}
	// Use keyset pagination: arrivals on page one cannot shift older records.
	const roomFields = `r.id,r.campus_id AS campus,regexp_replace(r.building,'-空调电表$','') AS block,utility.storey(r.name) AS floor,concat_ws(' · ',r.campus,r.building,r.name) AS label,r.project,`
	var sql string
	var args []any
	switch q.View {
	case "latest":
		sql = `SELECT ` + roomFields + ` r.active,r.activated_at AS activated,r.sampled_at AS at,CASE WHEN r.project LIKE '%电%' THEN trim_scale(r.power)::text END AS power,CASE WHEN r.project LIKE '%水%' THEN trim_scale(r.water)::text END AS water,
    r.failures,r.activated_at IS NOT NULL AND coalesce(r.sampled_at<now()-interval '45 min',true) AS late
    FROM utility.rooms r WHERE utility.residential(r.name) AND ((r.active AND r.activated_at IS NOT NULL) OR $4) AND r.id>$1
    AND ($2='' OR strpos(lower(concat_ws(' ',r.campus,r.building,r.name,r.project)),lower($2))>0)
    AND (NOT $3 OR (r.active AND r.activated_at IS NOT NULL AND (r.failures>0 OR r.sampled_at IS NULL OR r.sampled_at<now()-interval '45 min')))
    ORDER BY r.id LIMIT 41`
		args = []any{q.LastID, strings.TrimSpace(q.Search), q.Late, q.Archive}
	case "history":
		sql = `SELECT ` + roomFields + ` p.at,p.outcome,CASE WHEN r.project LIKE '%电%' THEN trim_scale(p.power)::text END AS power,CASE WHEN r.project LIKE '%水%' THEN trim_scale(p.water)::text END AS water,
    CASE WHEN r.project LIKE '%电%' THEN trim_scale(p.dp)::text END AS dp,CASE WHEN r.project LIKE '%水%' THEN trim_scale(p.dw)::text END AS dw FROM utility.points p JOIN utility.rooms r ON r.id=p.room
    WHERE utility.residential(r.name) AND ($1::bigint=0 OR p.room=$1) AND ($2::timestamptz IS NULL OR (p.at,p.room)<($2,$3))
    AND ($4::timestamptz IS NULL OR (p.at>=$4 AND p.at<$4+interval '24 hours'))
    ORDER BY p.at DESC,p.room DESC LIMIT 41`
		args = []any{q.Room, q.Before, q.LastID, day}
	case "rounds":
		sql = `SELECT slot AS at,sum(samples) AS samples,sum(compared) AS compared,
    CASE WHEN sum(np)>0 THEN trim_scale(sum(power))::text END AS power,CASE WHEN sum(nw)>0 THEN trim_scale(sum(water))::text END AS water,
    CASE WHEN sum(cp)>0 THEN trim_scale(sum(dp))::text END AS dp,
    CASE WHEN sum(cw)>0 THEN trim_scale(sum(dw))::text END AS dw
    FROM utility.floor_bins WHERE ($1::timestamptz IS NULL OR slot<$1)
    AND ($2::timestamptz IS NULL OR (slot>=$2 AND slot<$2+interval '24 hours')) GROUP BY slot ORDER BY slot DESC LIMIT 41`
		args = []any{q.Before, day}
	}
	err = tx.QueryRow(ctx, "SELECT coalesce(jsonb_agg(t),'[]'::jsonb) FROM ("+sql+") t", args...).Scan(&items)
	if err != nil || tx.Commit(ctx) != nil {
		unavailable(w)
		return
	}
	send(w, 200, map[string]any{"summary": summary, "items": items})
}
