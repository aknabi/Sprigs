package main

import (
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"
)

func TestResourceSampling(t *testing.T) {
	var mon resourceMonitor
	now := time.Now()
	tick := func(i int, busy float64) *resourceSample {
		mon.publish(cpuCounters{at: now.Add(time.Duration(i) * 5 * time.Second), scope: "host", busy: busy, total: float64(i * 100)}, nil, nil)
		return mon.latest.Load()
	}
	if tick(0, 0).CPU != nil {
		t.Fatal("no CPU reading before first interval")
	}
	for i := 1; i <= 12; i++ {
		s := tick(i, float64(i*85))
		if s.CPU == nil || *s.CPU != 85 || s.Busy != (i == 12) {
			t.Fatalf("tick %d %+v", i, s)
		}
	}
	if tick(13, 1025).Busy || tick(14, 0).CPU != nil {
		t.Fatal("pressure and reset handling")
	}
	dir := t.TempDir()
	mon.sample(dir)
	if d := mon.latest.Load().Disk; d == nil || d.Total == 0 || d.Used > d.Total {
		t.Fatal("invalid data volume")
	}
	if dataVolume(filepath.Join(dir, "missing")) != nil {
		t.Fatal("missing volume displayed as zero")
	}
}

func TestTrafficScopeAndPersistence(t *testing.T) {
	dir := t.TempDir()
	now := time.Date(2026, 1, 31, 18, 59, 59, 0, time.FixedZone("west", -5*3600))
	clock := func() time.Time { return now }
	m := openTraffic(dir, clock)
	handler := m.public(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprint(w, "sample")
	}))
	for _, path := range []string{"/v3/media/item", "/ui/", "/ui/admin.js", "/v3/admin"} {
		handler.ServeHTTP(httptest.NewRecorder(), httptest.NewRequest("GET", path, nil))
	}
	handler.ServeHTTP(httptest.NewRecorder(), httptest.NewRequest("HEAD", "/ui/", nil))
	req := httptest.NewRequest("POST", "/directory/v1/forward", strings.NewReader("private payload"))
	partial := countedBody{req.Body, m}
	if n, err := partial.Read(make([]byte, 4)); n != 4 || err != nil {
		t.Fatal(n, err)
	}
	if got := m.report(); got.Responses != 12 || got.Forwarded != 4 || got.SaveFailed {
		t.Fatal(got)
	}
	m.checkpoint()
	data, err := os.ReadFile(m.path)
	var fields map[string]int64
	if err != nil || json.Unmarshal(data, &fields) != nil || len(fields) != 3 || fields["since"] != now.Unix() || fields["responses"] != 12 || fields["forwarded"] != 4 {
		t.Fatal("unexpected persisted fields", err)
	}
	fresh := openTraffic(dir, clock)
	if fresh.report() != m.report() {
		t.Fatal("totals changed on restart")
	}
	now = now.Add(time.Second)
	fresh.add(2, 0)
	if got := fresh.report(); got.Responses != 2 || got.Forwarded != 0 || got.Since != now.Unix() {
		t.Fatal("UTC rollover", got)
	}
	fresh.checkpoint()
	if openTraffic(dir, clock).report() != fresh.report() {
		t.Fatal("rollover not persisted")
	}
}

func TestTrafficUnavailableAndConcurrent(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "traffic.json")
	if err := os.WriteFile(path, []byte("{"), 0600); err != nil {
		t.Fatal(err)
	}
	bad := openTraffic(dir, time.Now)
	bad.add(100, 0)
	bad.checkpoint()
	if b, err := os.ReadFile(path); err != nil || string(b) != "{" || !bad.report().SaveFailed {
		t.Fatal("damaged file was lost or hidden")
	}
	m := openTraffic(t.TempDir(), time.Now)
	var workers sync.WaitGroup
	for i := 0; i < 8; i++ {
		workers.Add(1)
		go func() {
			defer workers.Done()
			for n := 0; n < 100; n++ {
				m.add(1, 2)
				m.report()
			}
		}()
	}
	m.checkpoint()
	workers.Wait()
	m.checkpoint()
	if got := m.report(); got.Responses != 800 || got.Forwarded != 1600 || got.SaveFailed {
		t.Fatal(got)
	}
}
