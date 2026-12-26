package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"sort"
	"strings"
	"sync"
	"time"

	"golang.org/x/net/html"
)

const origin = "https://jwc.gdmu.edu.cn"
const maxPage = 2 << 20

type Entry struct {
	Title string `json:"title"`
	Date  string `json:"date"`
	URL   string `json:"url"`
}
type Catalog struct {
	Version    int       `json:"version"`
	SyncedAt   time.Time `json:"syncedAt"`
	Calendars  []Entry   `json:"calendars"`
	Notices    []Entry   `json:"notices"`
	CalendarAt time.Time `json:"calendarAt,omitempty"`
	NoticesAt  time.Time `json:"noticesAt,omitempty"`
}

var itemPath = regexp.MustCompile(`^/info/(1006|1007|1008|1010)/[0-9]+[.]htm$`)
var datePattern = regexp.MustCompile(`\b20[0-9]{2}-[0-9]{2}-[0-9]{2}\b`)

func attr(n *html.Node, key string) string {
	for _, a := range n.Attr {
		if a.Key == key {
			return a.Val
		}
	}
	return ""
}
func nodeText(n *html.Node) string {
	if n.Type == html.TextNode {
		return n.Data
	}
	if n.Data == "script" || n.Data == "style" {
		return ""
	}
	var b strings.Builder
	for c := n.FirstChild; c != nil; c = c.NextSibling {
		b.WriteString(nodeText(c))
		b.WriteByte(' ')
	}
	return b.String()
}

// Only links from the two public indexes, never a user-supplied URL or a login page.
func parseIndex(body io.Reader, calendar bool) ([]Entry, error) {
	doc, err := html.Parse(body)
	if err != nil {
		return nil, err
	}
	base, _ := url.Parse(origin + "/")
	var rows []Entry
	seen := make(map[string]bool)
	for a := range doc.Descendants() {
		if a.Type != html.ElementNode || a.Data != "a" {
			continue
		}
		u, e := base.Parse(attr(a, "href"))
		if e != nil || u.Scheme != "https" || u.Host != base.Host || u.User != nil || u.RawQuery != "" || u.Fragment != "" || !itemPath.MatchString(u.EscapedPath()) {
			continue
		}
		if strings.HasPrefix(u.Path, "/info/1010/") != calendar || seen[u.Path] {
			continue
		}
		title := strings.Join(strings.Fields(attr(a, "title")), " ")
		if title == "" || len([]rune(title)) > 200 || (calendar && !strings.Contains(title, "校历")) {
			continue
		}
		row := a.Parent
		for row != nil && row.Data != "li" {
			row = row.Parent
		}
		if row == nil {
			continue
		}
		date := datePattern.FindString(nodeText(row))
		if _, e = time.Parse(time.DateOnly, date); e != nil {
			continue
		}
		seen[u.Path] = true
		rows = append(rows, Entry{title, date, origin + u.Path})
	}
	if len(rows) == 0 {
		return nil, errors.New("no valid public entries")
	}
	sort.SliceStable(rows, func(i, j int) bool { return rows[i].Date > rows[j].Date })
	return rows[:min(len(rows), 24)], nil
}

var publicClient = &http.Client{Timeout: 18 * time.Second, CheckRedirect: func(_ *http.Request, _ []*http.Request) error { return http.ErrUseLastResponse }}

func readSchool(ctx context.Context, calendar bool) ([]Entry, error) {
	path := "/"
	if calendar {
		path = "/xxxl.htm"
	}
	req, _ := http.NewRequestWithContext(ctx, "GET", origin+path, nil)
	req.Header.Set("User-Agent", "GDMUAYN-public-index/0.3")
	resp, err := publicClient.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		return nil, fmt.Errorf("index status %d", resp.StatusCode)
	}
	body, err := io.ReadAll(io.LimitReader(resp.Body, maxPage+1))
	if err != nil || len(body) > maxPage {
		return nil, errors.New("invalid index size")
	}
	return parseIndex(strings.NewReader(string(body)), calendar)
}

var catalogGate sync.Mutex
var busyCatalog = errors.New("synchronization already active")

func refresh(ctx context.Context, db Store) error {
	if !catalogGate.TryLock() {
		return busyCatalog
	}
	defer catalogGate.Unlock()
	return syncPublic(ctx, db, readSchool)
}
func syncPublic(ctx context.Context, db Store, fetch func(context.Context, bool) ([]Entry, error)) error {
	var snap Catalog
	if previous, e := db.Load(ctx); e == nil {
		if json.Unmarshal(previous, &snap) != nil || snap.Version != 1 {
			return errors.New("invalid previous catalog")
		}
		if snap.CalendarAt.IsZero() {
			snap.CalendarAt = snap.SyncedAt
		}
		if snap.NoticesAt.IsZero() {
			snap.NoticesAt = snap.SyncedAt
		}
	}
	stamp := time.Now().UTC().Truncate(time.Second)
	calendars, e1 := fetch(ctx, true)
	notices, e2 := fetch(ctx, false)
	cOK, nOK := e1 == nil && len(calendars) >= 2, e2 == nil && len(notices) >= 2
	if !cOK && !nOK {
		return errors.New("both indexes unavailable")
	}
	if cOK {
		snap.Calendars = calendars
		snap.CalendarAt = stamp
	}
	if nOK {
		snap.Notices = notices
		snap.NoticesAt = stamp
	}
	if len(snap.Calendars) < 2 || len(snap.Notices) < 2 {
		return errors.New("incomplete catalog")
	}
	snap.Version = 1
	snap.SyncedAt = stamp
	data, e := json.Marshal(snap)
	if e != nil {
		return e
	}
	if e = db.Save(ctx, data); e != nil {
		return e
	}
	if !cOK || !nOK {
		return errors.New("one index retained from prior sync")
	}
	return nil
}
func needsRefresh(c Catalog, now time.Time) bool {
	for _, d := range []time.Time{c.CalendarAt, c.NoticesAt} {
		if d.IsZero() || now.Sub(d) >= 6*time.Hour {
			return true
		}
	}
	return false
}
