package main

import (
	"io"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"sync"
	"time"
)

// Observational only. The independently enforced media and directory budgets
// reserve bytes before transfer and must never be added to this estimate.
type trafficTotals struct {
	Since     int64  `json:"since"`
	Responses uint64 `json:"responses"`
	Forwarded uint64 `json:"forwarded"`
}

type trafficMeter struct {
	mu             sync.Mutex
	path           string
	now            func() time.Time
	current, saved trafficTotals
	saveFailed     bool
}

type trafficReport struct {
	trafficTotals
	SaveFailed bool `json:"saveFailed"`
}

func openTraffic(dir string, now func() time.Time) *trafficMeter {
	m := &trafficMeter{path: filepath.Join(dir, "traffic.json"), now: now}
	err := nameFile(m.path, &m.saved)
	if !os.IsNotExist(err) && (err != nil || m.saved.Since <= 0 || m.saved.Since > now().Unix() || m.saved.Responses+m.saved.Forwarded < m.saved.Responses) {
		// Never block mail or overwrite a damaged ledger for optional statistics.
		log.Print("cannot load traffic.json, monthly estimate is temporary")
		m.path = ""
		m.saveFailed = true
	} else {
		m.current = m.saved
	}
	m.rollover()
	return m
}

// Keep one UTC month. No IP addresses, device IDs, routes or payloads.
func (m *trafficMeter) rollover() {
	now := m.now().UTC()
	start := time.Date(now.Year(), now.Month(), 1, 0, 0, 0, 0, time.UTC).Unix()
	if m.current.Since < start {
		m.current = trafficTotals{Since: now.Unix()}
	}
}

func (m *trafficMeter) report() trafficReport {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.rollover()
	return trafficReport{m.current, m.saveFailed}
}

func (m *trafficMeter) add(responses, forwarded int) {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.rollover()
	m.current.Responses += uint64(responses)
	m.current.Forwarded += uint64(forwarded)
}

// One background writer checkpoints on a timer and at clean shutdown. Never
// hold the counter lock across disk I/O or write a file per HTTP request.
func (m *trafficMeter) checkpoint() {
	if m.path == "" {
		return
	}
	totals := m.report().trafficTotals
	if totals == m.saved {
		return
	}
	err := writePrivateJSON(m.path, totals)
	m.mu.Lock()
	defer m.mu.Unlock()
	if err == nil {
		m.saved = totals
	} else if !m.saveFailed {
		log.Print("cannot save traffic.json, monthly estimate may be incomplete")
	}
	m.saveFailed = err != nil
}

type countedResponse struct {
	http.ResponseWriter
	meter *trafficMeter
}

func (w countedResponse) Unwrap() http.ResponseWriter { return w.ResponseWriter }
func (w countedResponse) Write(p []byte) (int, error) {
	n, err := w.ResponseWriter.Write(p)
	w.meter.add(n, 0)
	return n, err
}

func (m *trafficMeter) public(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodHead && !adminRoute(r.URL.Path) {
			w = countedResponse{w, m}
		}
		next.ServeHTTP(w, r)
	})
}

// Count actual request body reads by the federation transport, including
// retries and partial reads. The standard transport owns and closes the body.
type peerTransport struct {
	next  http.RoundTripper
	meter *trafficMeter
}
type countedBody struct {
	io.ReadCloser
	meter *trafficMeter
}

func (b countedBody) Read(p []byte) (int, error) {
	n, err := b.ReadCloser.Read(p)
	b.meter.add(0, n)
	return n, err
}
func (t peerTransport) RoundTrip(req *http.Request) (*http.Response, error) {
	if req.Body != nil && req.Body != http.NoBody {
		req = req.WithContext(req.Context())
		req.Body = countedBody{req.Body, t.meter}
	}
	return t.next.RoundTrip(req)
}
