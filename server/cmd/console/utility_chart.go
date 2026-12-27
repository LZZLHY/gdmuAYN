package main

import (
	"context"
	"encoding/json"
	"net/http"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"
)

type chartQuery struct {
	Combined bool   `json:"combined"`
	Campus   int64  `json:"campus"`
	Block    string `json:"block"`
	Floor    int    `json:"floor"` // -1: all, 0: unclassified
	Room     int64  `json:"room"`
	Days     int    `json:"days"`
	Day      string `json:"day"`
}

func (a *app) utilityChart(w http.ResponseWriter, r *http.Request) {
	q := chartQuery{Floor: -1, Days: 1}
	if !read(w, r, &q) || q.Campus < 0 || len(q.Block) > 256 || strings.IndexByte(q.Block, 0) >= 0 ||
		q.Floor < -1 || q.Floor > 99 || q.Room < 0 || (q.Block != "" && q.Campus == 0) || (q.Floor >= 0 && q.Block == "") ||
		(q.Days != 1 && q.Days != 7 && q.Days != 30) {
		invalid(w)
		return
	}
	until := a.now().UTC().Truncate(30 * time.Minute).Add(30 * time.Minute)
	if q.Day != "" {
		date, err := time.ParseInLocation("2006-01-02", q.Day, time.FixedZone("CST", 8*3600))
		if err != nil || date.Year() < 2000 || date.Year() > 9998 {
			invalid(w)
			return
		}
		until = date.Add(24 * time.Hour)
	}
	since := until.Add(-time.Duration(q.Days) * 24 * time.Hour)
	ctx, cancel := context.WithTimeout(r.Context(), 10*time.Second)
	defer cancel()
	tx, err := a.db.BeginTx(ctx, pgx.TxOptions{IsoLevel: pgx.RepeatableRead, AccessMode: pgx.ReadOnly})
	if err != nil {
		unavailable(w)
		return
	}
	defer tx.Rollback(ctx)
	if _, err = tx.Exec(ctx, "SET LOCAL plan_cache_mode=force_custom_plan"); err != nil {
		unavailable(w)
		return
	}
	var menu, rooms, series json.RawMessage
	err = tx.QueryRow(ctx, `SELECT coalesce(jsonb_agg(m ORDER BY campus,block,floor),'[]'::jsonb)
 FROM (SELECT campus_id AS id,campus,block,floor,count(*) AS meters,count(*) FILTER(WHERE project LIKE '%电%') AS np,count(*) FILTER(WHERE project LIKE '%水%') AS nw,count(DISTINCT dwelling) AS units
 FROM utility.address WHERE active GROUP BY campus_id,campus,block,floor) m`).Scan(&menu)
	if err != nil {
		unavailable(w)
		return
	}
	rooms = json.RawMessage("[]")
	if q.Block != "" {
		err = tx.QueryRow(ctx, `SELECT coalesce(jsonb_agg(m ORDER BY floor,name,id),'[]'::jsonb)
   FROM (SELECT a.id,a.name,a.dwelling,a.building,a.floor,a.project,r.activated_at AS activated,r.sampled_at AS at,
      CASE WHEN a.project LIKE '%电%' THEN trim_scale(r.power)::text END AS power,CASE WHEN a.project LIKE '%水%' THEN trim_scale(r.water)::text END AS water,
      CASE WHEN a.project LIKE '%电%' THEN trim_scale(p.dp)::text END AS dp,CASE WHEN a.project LIKE '%水%' THEN trim_scale(p.dw)::text END AS dw
     FROM utility.address a JOIN utility.rooms r ON a.id=r.id
     LEFT JOIN utility.points p ON p.room=r.id AND p.at=r.sampled_at
     WHERE (a.active OR a.id=$4) AND a.campus_id=$1 AND a.block=$2 AND ($3::int<0 OR a.floor=$3)) m`,
			q.Campus, q.Block, q.Floor, q.Room).Scan(&rooms)
		if err != nil {
			unavailable(w)
			return
		}
	}
	// Per-room charts use the immutable observations. Broader charts combine
	// disjoint, transactionally maintained floor sums derived from those rows.
	query := `SELECT slot AS at,sum(samples) AS samples,sum(compared) AS compared,
   sum(np) AS np,sum(nw) AS nw,sum(cp) AS cp,sum(cw) AS cw,
   CASE WHEN sum(np)>0 THEN sum(power) END AS power,CASE WHEN sum(nw)>0 THEN sum(water) END AS water,
   CASE WHEN sum(cp)>0 THEN sum(dp) END AS dp,CASE WHEN sum(cw)>0 THEN sum(dw) END AS dw
   FROM utility.floor_bins WHERE slot>=$1 AND slot<$2 AND ($3::bigint=0 OR campus_id=$3)
   AND ($4='' OR block=$4) AND ($5::int<0 OR floor=$5) GROUP BY slot`
	args := []any{since, until, q.Campus, q.Block, q.Floor}
	if q.Room > 0 {
		query = `SELECT date_bin('30 min',p.at,timestamptz '2000-01-01 00:00+00') AS at,
   1 AS samples,(p.dp IS NOT NULL)::int AS compared,CASE WHEN a.project LIKE '%电%' THEN p.power END AS power,
   CASE WHEN a.project LIKE '%水%' THEN p.water END AS water,CASE WHEN a.project LIKE '%电%' THEN p.dp END AS dp,
   CASE WHEN a.project LIKE '%水%' THEN p.dw END AS dw,p.at AS observed
   FROM utility.points p JOIN utility.address a ON a.id=p.room
   WHERE p.room=$3 AND p.at>=$1 AND p.at<$2 AND p.outcome='ok'
   AND ($4::bigint=0 OR a.campus_id=$4) AND ($5='' OR a.block=$5) AND ($6::int<0 OR a.floor=$6)`
		if q.Combined {
			query = `WITH selected AS (
        SELECT s.id,s.project FROM utility.address a JOIN utility.address s
        ON (s.campus_id,s.block,s.floor,s.dwelling)=(a.campus_id,a.block,a.floor,a.dwelling)
        WHERE a.id=$3 AND ($4::bigint=0 OR a.campus_id=$4) AND ($5='' OR a.block=$5) AND ($6::int<0 OR a.floor=$6)
        AND (s.active OR s.id=a.id)
      ) SELECT date_bin('30 min',p.at,timestamptz '2000-01-01 00:00+00') AS at,count(*) AS samples,
      count(p.dp) AS compared,sum(p.power) FILTER(WHERE s.project LIKE '%电%') AS power,sum(p.water) FILTER(WHERE s.project LIKE '%水%') AS water,
      sum(p.dp) FILTER(WHERE s.project LIKE '%电%') AS dp,sum(p.dw) FILTER(WHERE s.project LIKE '%水%') AS dw,
      count(*) FILTER(WHERE s.project LIKE '%电%') AS np,count(*) FILTER(WHERE s.project LIKE '%水%') AS nw,
      count(p.dp) FILTER(WHERE s.project LIKE '%电%') AS cp,count(p.dw) FILTER(WHERE s.project LIKE '%水%') AS cw
      FROM selected s JOIN utility.points p ON p.room=s.id WHERE p.at>=$1 AND p.at<$2 AND p.outcome='ok' GROUP BY 1`
		}
		args = []any{since, until, q.Room, q.Campus, q.Block, q.Floor}
	}
	err = tx.QueryRow(ctx, "SELECT coalesce(jsonb_agg(b ORDER BY at),'[]'::jsonb) FROM ("+query+") b", args...).Scan(&series)
	if err != nil || tx.Commit(ctx) != nil {
		unavailable(w)
		return
	}
	send(w, 200, map[string]any{"menu": menu, "rooms": rooms, "series": series, "since": since, "until": until})
}
