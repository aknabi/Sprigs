package registry

import (
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

// serve sends one request straight to the handler, without a network.
func serve(h http.Handler, method, path, body, from string) *httptest.ResponseRecorder {
	req := httptest.NewRequest(method, path, strings.NewReader(body))
	req.RemoteAddr = from + ":40000"
	w := httptest.NewRecorder()
	h.ServeHTTP(w, req)
	return w
}

func errorCode(t *testing.T, w *httptest.ResponseRecorder) string {
	t.Helper()
	var e struct{ Error string }
	if err := json.Unmarshal(w.Body.Bytes(), &e); err != nil {
		t.Fatalf("%d %q", w.Code, w.Body)
	}
	return e.Error
}

func TestAPIRejectsMalformedAndOversizedRequests(t *testing.T) {
	e := newEnv(t)
	h := Handler(e.reg, ServerOptions{WritesPerMinute: 600, WriteBurst: 100})
	owner := e.a.owner
	for _, c := range []struct {
		name, method, path, body string
		status                   int
		code                     string
	}{
		{"unknown field", "POST", "/v1/challenge", `{"owner":"` + owner + `","action":"claim","extra":1}`, 400, "malformed"},
		{"trailing data", "POST", "/v1/challenge", `{"owner":"` + owner + `","action":"claim"} {}`, 400, "malformed"},
		{"wrong type", "POST", "/v1/claim", `{"owner":1}`, 400, "malformed"},
		{"not json", "POST", "/v1/update", `owner=x`, 400, "malformed"},
		{"too large", "POST", "/v1/claim", `{"owner":"` + strings.Repeat("a", 5000) + `"}`, 413, "too_large"},
		{"bad key", "POST", "/v1/challenge", `{"owner":"x","action":"claim"}`, 400, "invalid_key"},
		{"bad action", "POST", "/v1/challenge", `{"owner":"` + owner + `","action":"transfer"}`, 401, "bad_challenge"},
		{"bad label", "GET", "/v1/claim?label=-x", "", 400, "invalid_label"},
		{"reserved label", "GET", "/v1/claim?label=www", "", 400, "reserved_label"},
		{"no claim", "GET", "/v1/claim?label=nobody-here", "", 404, "not_found"},
		{"no binding", "GET", "/v1/binding?label=nobody-here", "", 404, "not_found"},
		{"forged claim", "POST", "/v1/claim", `{"owner":"` + owner + `","label":"maker-relay","addresses":["192.0.2.43"],"challenge":"c","signature":"AAAA"}`, 401, ""},
	} {
		w := serve(h, c.method, c.path, c.body, "192.0.2.1")
		if w.Code != c.status || (c.code != "" && errorCode(t, w) != c.code) {
			t.Errorf("%s: %d %s", c.name, w.Code, w.Body)
		}
		if w.Header().Get("Cache-Control") != "no-store" || w.Header().Get("X-Content-Type-Options") != "nosniff" {
			t.Errorf("%s: headers %v", c.name, w.Header())
		}
	}
	for _, c := range []struct{ method, path string }{{"GET", "/v1/challenge"}, {"DELETE", "/v1/claim"}, {"PUT", "/v1/renew"}} {
		if w := serve(h, c.method, c.path, "", "192.0.2.1"); w.Code != http.StatusMethodNotAllowed {
			t.Errorf("%s %s: %d", c.method, c.path, w.Code)
		}
	}
	if w := serve(h, "GET", "/v1/rotate", "", "192.0.2.1"); w.Code != 404 {
		t.Errorf("operator function exposed: %d", w.Code)
	}
}

func TestAPIClaimAndReadsOverHandler(t *testing.T) {
	e := newEnv(t)
	h := Handler(e.reg, ServerOptions{WritesPerMinute: 600, WriteBurst: 100})
	w := serve(h, "POST", "/v1/challenge", `{"owner":"`+e.a.owner+`","action":"claim"}`, "192.0.2.1")
	var ch struct {
		Challenge string
		Action    string
		Expires   int64
	}
	if w.Code != 200 || json.Unmarshal(w.Body.Bytes(), &ch) != nil || ch.Action != ActionClaim || ch.Expires <= e.clock.Now().UnixMilli() {
		t.Fatalf("%d %s", w.Code, w.Body)
	}
	req := signRequest(e.a, "maker-relay", e.a.addrs, ch.Challenge)
	body, _ := json.Marshal(map[string]any{"owner": req.Owner, "label": req.Label, "addresses": req.Addresses,
		"challenge": req.Challenge, "signature": req.Signature})
	for i := range 2 { // a retry of the same request is idempotent
		w = serve(h, "POST", "/v1/claim", string(body), "192.0.2.1")
		var v ClaimView
		if w.Code != 200 || json.Unmarshal(w.Body.Bytes(), &v) != nil || v.Owner != e.a.owner || v.State != StatePending || v.Retry != (i == 1) {
			t.Fatalf("claim %d: %d %s", i, w.Code, w.Body)
		}
	}
	w = serve(h, "GET", "/v1/availability?label=Maker-Relay", "", "192.0.2.1")
	var a struct{ Label, Status string }
	if json.Unmarshal(w.Body.Bytes(), &a) != nil || a.Label != "maker-relay" || a.Status != "taken" {
		t.Fatalf("%s", w.Body)
	}
	w = serve(h, "GET", "/v1/keys", "", "192.0.2.1")
	var keys struct {
		Zone string
		Keys []SignerKey
	}
	if json.Unmarshal(w.Body.Bytes(), &keys) != nil || keys.Zone != testZone || len(keys.Keys) != 1 {
		t.Fatalf("%s", w.Body)
	}
	if strings.Contains(w.Body.String(), "seed") {
		t.Fatal("signing seed published")
	}
}

func TestAPIThrottlesPerClient(t *testing.T) {
	e := newEnv(t)
	h := Handler(e.reg, ServerOptions{ReadsPerMinute: 60, ReadBurst: 2, WritesPerMinute: 6, WriteBurst: 2})
	read := func(from string) int { return serve(h, "GET", "/v1/keys", "", from).Code }
	write := func(from string) *httptest.ResponseRecorder {
		return serve(h, "POST", "/v1/challenge", `{"owner":"`+e.a.owner+`","action":"claim"}`, from)
	}
	if read("192.0.2.1") != 200 || read("192.0.2.1") != 200 || read("192.0.2.1") != 429 {
		t.Fatal("reads not limited")
	}
	if read("192.0.2.2") != 200 {
		t.Fatal("one client throttled another")
	}
	write("192.0.2.1")
	write("192.0.2.1")
	w := write("192.0.2.1")
	if w.Code != 429 || errorCode(t, w) != "throttled" || w.Header().Get("Retry-After") == "" {
		t.Fatalf("writes not limited: %d %v", w.Code, w.Header())
	}
	e.clock.Advance(10 * time.Second) // one token at six a minute
	if w = write("192.0.2.1"); w.Code != 200 {
		t.Fatalf("no refill: %d", w.Code)
	}
	if w = write("192.0.2.1"); w.Code != 429 {
		t.Fatalf("refilled more than one token: %d", w.Code)
	}
}

func TestLimiterTableIsBounded(t *testing.T) {
	c := &fakeClock{t: time.Unix(0, 0)}
	l := newLimiter(c.Now, 60, 2, 2)
	if !l.allow("a") || !l.allow("b") {
		t.Fatal()
	}
	if l.allow("c") {
		t.Fatal("table grew past its bound while every bucket was in use")
	}
	c.Advance(time.Second) // a and b each regain their one token
	if !l.allow("c") || len(l.buckets) > 2 {
		t.Fatalf("refilled buckets not evicted: %d", len(l.buckets))
	}
}

func TestErrorCodesDoNotLeakDetail(t *testing.T) {
	for _, e := range errorCodes {
		w := httptest.NewRecorder()
		reply(w, nil, fmt.Errorf("wrapped: %w", e.err))
		var body map[string]string
		json.Unmarshal(w.Body.Bytes(), &body)
		if w.Code != e.status || body["error"] != e.code || len(body) != 1 {
			t.Errorf("%v: %d %v", e.err, w.Code, body)
		}
	}
	w := httptest.NewRecorder()
	reply(w, nil, errors.New("database is locked at /secret/path"))
	if w.Code != 500 || strings.Contains(w.Body.String(), "secret") || errorCode(t, w) != "internal" {
		t.Fatalf("%d %s", w.Code, w.Body)
	}
}
