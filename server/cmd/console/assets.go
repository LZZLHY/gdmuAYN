package main

import (
	"bytes"
	"compress/gzip"
	"fmt"
	"net/http"
	"strconv"
	"strings"
	"time"
)

var preloadLinks = func() []string {
	var links []string
	entries, _ := ui.ReadDir("ui/assets")
	for _, f := range entries {
		switch {
		case strings.HasSuffix(f.Name(), ".js"):
			links = append(links, "</assets/"+f.Name()+">; rel=modulepreload; crossorigin")
		case strings.HasSuffix(f.Name(), ".css"):
			links = append(links, "</assets/"+f.Name()+">; rel=preload; as=style; crossorigin")
		}
	}
	return links
}()

// Precompress only build-time, content-hashed assets. Never compress a response
// containing cookies, session state, operator data or submitted input.
var compressed = func() map[string][]byte {
	result := map[string][]byte{}
	files, e := ui.ReadDir("ui/assets")
	if e != nil {
		return result
	}
	for _, f := range files {
		if !strings.HasSuffix(f.Name(), ".css") && !strings.HasSuffix(f.Name(), ".js") {
			continue
		}
		name := "assets/" + f.Name()
		data, e := ui.ReadFile("ui/" + name)
		if e != nil {
			continue
		}
		var buf bytes.Buffer
		gz, _ := gzip.NewWriterLevel(&buf, gzip.BestCompression)
		_, _ = gz.Write(data)
		_ = gz.Close()
		result[name] = buf.Bytes()
	}
	return result
}()

func acceptsGzip(header string) bool {
	for _, field := range strings.Split(header, ",") {
		coding, params, has := strings.Cut(strings.TrimSpace(field), ";")
		if !strings.EqualFold(strings.TrimSpace(coding), "gzip") {
			continue
		}
		if !has {
			return true
		}
		k, v, _ := strings.Cut(strings.TrimSpace(params), "=")
		q, err := strconv.ParseFloat(strings.TrimSpace(v), 64)
		return strings.EqualFold(strings.TrimSpace(k), "q") && err == nil && q > 0 && q <= 1
	}
	return false
}
func timing(name string, d time.Duration) string {
	return fmt.Sprintf("%s;dur=%.2f", name, float64(d.Microseconds())/1000)
}

func (a *app) overview(w http.ResponseWriter, r *http.Request) {
	start := time.Now()
	data, e := a.snapshot(r.Context())
	if e != nil {
		unavailable(w)
		return
	}
	w.Header().Set("Server-Timing", timing("overview", time.Since(start)))
	send(w, 200, data)
}
