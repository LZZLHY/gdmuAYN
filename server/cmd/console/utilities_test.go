package main

import (
	"context"
	"encoding/json"
	"github.com/jackc/pgx/v5/pgxpool"
	"net/http/httptest"
	"os"
	"testing"
	"time"
)

func TestDormantConsole(t *testing.T) {
	if os.Getenv("GDMU_UTILITY_ISOLATED") != "yes" || os.Getenv("GDMU_UTILITY_DORMANT") != "yes" {
		t.Skip("isolated dormant directory only")
	}
	ctx := context.Background()
	db, e := pgxpool.New(ctx, "")
	if e != nil {
		t.Fatal(e)
	}
	defer db.Close()
	a, _ := fixture()
	a.db = db
	w := httptest.NewRecorder()
	a.establish(w)
	c := w.Result().Cookies()[0]
	for _, item := range []struct {
		filter utilityFilter
		want   int
	}{
		{utilityFilter{View: "latest"}, 0},
		{utilityFilter{View: "latest", Archive: true}, 3},
		{utilityFilter{View: "latest", Archive: true, Late: true}, 0},
		{utilityFilter{View: "history"}, 3},
	} {
		r := req("POST", "/api/utilities/list", item.filter)
		r.AddCookie(c)
		r.Header.Set("X-CSRF-Token", a.session.csrf)
		var data struct {
			Summary struct {
				Rooms, Directory, Failed, Overdue int
				Power, Water                      *string
			}
			Items []struct{ Activated *time.Time }
		}
		if err := json.Unmarshal(check(t, a, r, 200).Body.Bytes(), &data); err != nil {
			t.Fatal(err)
		}
		if data.Summary.Rooms != 0 || data.Summary.Directory != 3 || data.Summary.Overdue != 0 || data.Summary.Failed != 0 ||
			data.Summary.Power != nil || data.Summary.Water != nil || len(data.Items) != item.want {
			t.Fatal("dormant values leaked into live totals or history unavailable")
		}
	}
	var dormant bool
	if e := db.QueryRow(ctx, "SELECT bool_and(activated_at IS NULL) FROM utility.rooms").Scan(&dormant); e != nil || !dormant {
		t.Fatal("admin reads activated a room")
	}
}

func TestUtilityOperator(t *testing.T) {
	const path = "/api/utilities/list"
	a, _ := fixture()
	check(t, a, req("POST", path, utilityFilter{View: "latest"}), 401)
	w := httptest.NewRecorder()
	a.establish(w)
	c := w.Result().Cookies()[0]
	r := req("POST", path, utilityFilter{View: "history"})
	r.AddCookie(c)
	check(t, a, r, 403)
	call := func(q utilityFilter, want int) []byte {
		r := req("POST", path, q)
		r.AddCookie(c)
		r.Header.Set("X-CSRF-Token", a.session.csrf)
		return check(t, a, r, want).Body.Bytes()
	}
	call(utilityFilter{View: "other"}, 400)
	call(utilityFilter{View: "latest", Day: "not a date"}, 400)
	if os.Getenv("GDMU_UTILITY_ISOLATED") != "yes" {
		return
	}
	db, e := pgxpool.New(context.Background(), "")
	if e != nil {
		t.Fatal(e)
	}
	defer db.Close()
	a.db = db
	for _, view := range []string{"latest", "history", "rounds"} {
		var data struct {
			Summary struct {
				Rooms, Sampled, Failed int
				Power                  string
			}
			Items []struct {
				ID    int64
				Power string
				DP    *string
				At    *string
			}
		}
		if e := json.Unmarshal(call(utilityFilter{View: view}, 200), &data); e != nil || data.Summary.Rooms != 2 || data.Summary.Failed != 1 || data.Summary.Power != "-1.5" || len(data.Items) != map[string]int{"latest": 2, "history": 3, "rounds": 2}[view] {
			t.Fatal(view, e)
		}
		if view == "history" {
			data.Items = data.Items[1:]
		}
		if view != "latest" && (data.Items[0].DP == nil || *data.Items[0].DP != "-12" || data.Items[1].DP != nil) {
			t.Fatal("deltas")
		}
	}
	if _, e = db.Exec(context.Background(), "DELETE FROM utility.points WHERE false"); e == nil {
		t.Fatal("console may not change points")
	}
}

// The large fixture has 6,000 equal timestamps per half-hour, plus retired rooms.
func TestUtilityArchivePages(t *testing.T) {
	if os.Getenv("GDMU_UTILITY_ARCHIVE") != "yes" || os.Getenv("GDMU_UTILITY_ISOLATED") != "yes" {
		t.Skip("isolated archive fixture only")
	}
	db, err := pgxpool.New(context.Background(), "")
	if err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	a, _ := fixture()
	a.db = db
	w := httptest.NewRecorder()
	a.establish(w)
	c := w.Result().Cookies()[0]
	type row struct {
		ID     int64
		At     time.Time
		Active bool
	}
	list := func(q utilityFilter) []row {
		r := req("POST", "/api/utilities/list", q)
		r.AddCookie(c)
		r.Header.Set("X-CSRF-Token", a.session.csrf)
		var data struct{ Items []row }
		if err := json.Unmarshal(check(t, a, r, 200).Body.Bytes(), &data); err != nil {
			t.Fatal(err)
		}
		return data.Items
	}
	var boundary time.Time
	if err := db.QueryRow(context.Background(), `SELECT date_trunc('month',now() AT TIME ZONE 'Asia/Shanghai') AT TIME ZONE 'Asia/Shanghai'`).Scan(&boundary); err != nil {
		t.Fatal(err)
	}
	zone := time.FixedZone("China", 8*3600)
	q := utilityFilter{View: "history", Day: boundary.Add(-time.Hour).In(zone).Format("2006-01-02")}
	started := time.Now()
	var previous row
	for page := 0; page < 6; page++ {
		items := list(q)
		if len(items) != 41 {
			t.Fatal("archive missing page", page)
		}
		if page > 0 && items[0] != previous {
			t.Fatal("cursor skipped or repeated same-time readings")
		}
		previous = items[40]
		q.LastID = items[39].ID
		at := items[39].At
		q.Before = &at
	}
	q.Before = nil
	q.LastID = 0
	q.Room = previous.ID
	records := list(q)
	if len(records) != 41 {
		t.Fatal("missing dated room history")
	}
	q.Before = &records[39].At
	q.LastID = q.Room
	if len(list(q)) != 7 {
		t.Fatal("expected 47 samples on previous month-end day")
	}
	archived := list(utilityFilter{View: "latest", Search: "样例校区", Archive: true})
	if len(archived) != 2 || archived[0].Active || len(list(utilityFilter{View: "history", Room: archived[0].ID})) != 3 {
		t.Fatal("retired history")
	}
	t.Logf("6 cursor pages, 2 single-room pages, retired directory and full retired history in %v", time.Since(started))
}

func TestUtilityChartScopes(t *testing.T) {
	const path = "/api/utilities/chart"
	a, _ := fixture()
	a.now = time.Now
	check(t, a, req("POST", path, chartQuery{}), 401)
	w := httptest.NewRecorder()
	a.establish(w)
	c := w.Result().Cookies()[0]
	call := func(q chartQuery, want int) []byte {
		r := req("POST", path, q)
		r.AddCookie(c)
		r.Header.Set("X-CSRF-Token", a.session.csrf)
		return check(t, a, r, want).Body.Bytes()
	}
	call(chartQuery{Days: 999, Floor: -1}, 400)
	call(chartQuery{Days: 1, Floor: 3}, 400)
	if os.Getenv("GDMU_UTILITY_ISOLATED") != "yes" {
		return
	}
	db, e := pgxpool.New(context.Background(), "")
	if e != nil {
		t.Fatal(e)
	}
	defer db.Close()
	a.db = db
	var ok bool
	if err := db.QueryRow(context.Background(), `SELECT utility.storey('留2栋301')=3 AND utility.storey('10楼K21001')=10
 AND utility.storey('楼层未知')=0 AND NOT utility.residential('2栋热水总表') AND NOT utility.residential('2楼大厅1')`).Scan(&ok); err != nil || !ok {
		t.Fatal(err)
	}
	for _, q := range []chartQuery{
		{Days: 1, Floor: -1}, {Days: 7, Campus: 1, Floor: -1}, {Days: 30, Campus: 1, Block: "一栋", Floor: -1},
		{Days: 1, Campus: 1, Block: "一栋", Floor: 3}, {Days: 1, Campus: 1, Block: "一栋", Floor: 3, Room: 1},
		{Days: 7, Campus: 1, Block: "一栋", Floor: 3, Room: 1, Combined: true},
	} {
		var data struct {
			Menu   []struct{ Meters int }
			Rooms  []struct{ ID int64 }
			Series []struct {
				Samples int
				Power   float64
				Water   float64
				DP      *float64
			}
		}
		if e = json.Unmarshal(call(q, 200), &data); e != nil || len(data.Menu) != 1 || data.Menu[0].Meters != 2 || len(data.Series) != 2 || data.Series[1].DP == nil || *data.Series[1].DP != -12 || data.Series[1].Water != 2.5 || data.Series[1].Power != -1.5 || (q.Block != "" && len(data.Rooms) != 2) {
			t.Fatal("chart did not match raw samples", q, e)
		}
	}
}
