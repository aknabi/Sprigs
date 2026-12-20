package registry

import (
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"encoding/json"
	"io"
	"log"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestRouteDialerAcceptsOnlyLoopbackRoutes(t *testing.T) {
	for _, routes := range []map[string]string{
		{"example.com:443": "127.0.0.1:9000"},
		{"10.0.0.1:443": "127.0.0.1:9000"},           // private source
		{"[::ffff:192.0.2.1]:443": "127.0.0.1:9000"}, // mapped IPv4
		{"[2001:DB8::1]:443": "127.0.0.1:9000"},      // not canonical
		{"192.0.2.1:443": "192.0.2.2:9000"},          // target off loopback
		{"192.0.2.1:443": "127.0.0.1:0"},             // no target port
		{"192.0.2.1:443": "localhost:9000"},          // names are never resolved
	} {
		if _, err := RouteDialer(routes); err == nil {
			t.Errorf("accepted %v", routes)
		}
	}
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer ln.Close()
	go func() {
		for {
			c, err := ln.Accept()
			if err != nil {
				return
			}
			c.Close()
		}
	}()
	dial, err := RouteDialer(map[string]string{"192.0.2.1:443": ln.Addr().String()})
	if err != nil {
		t.Fatal(err)
	}
	ctx := context.Background()
	if c, err := dial(ctx, "tcp", "192.0.2.1:443"); err != nil {
		t.Fatal(err)
	} else {
		c.Close()
	}
	for _, addr := range []string{"192.0.2.1:80", "192.0.2.2:443", ln.Addr().String()} {
		if _, err := dial(ctx, "tcp", addr); err == nil {
			t.Errorf("dialed unrouted %s", addr)
		}
	}
	if _, err := dial(ctx, "udp", "192.0.2.1:443"); err == nil {
		t.Error("dialed udp")
	}
	if _, err := NoDial(ctx, "tcp", "192.0.2.1:443"); err == nil {
		t.Error("NoDial dialed")
	}
}

// probeServer is a TLS listener routed from 192.0.2.1:443.
func probeServer(t *testing.T, h http.Handler, cert *tls.Certificate) *HTTPSProber {
	srv := httptest.NewUnstartedServer(h)
	srv.Config.ErrorLog = log.New(io.Discard, "", 0)
	if cert != nil {
		srv.TLS = &tls.Config{Certificates: []tls.Certificate{*cert}}
	}
	srv.StartTLS()
	t.Cleanup(srv.Close)
	dial, err := RouteDialer(map[string]string{"192.0.2.1:443": srv.Listener.Addr().String()})
	if err != nil {
		t.Fatal(err)
	}
	return &HTTPSProber{Dial: dial, Timeout: 2 * time.Second}
}

func TestHTTPSProberBoundsAnswers(t *testing.T) {
	n := newNode(t, "192.0.2.1")
	st := ProbeStatement{Action: "probe", Zone: testZone, Owner: n.owner, Label: "maker-relay",
		Addresses: n.addrs, Address: "192.0.2.1", Token: "t"}
	responder := NewResponder(n.key, testZone)
	responder.Expect("maker-relay", n.addrs)
	sig, err := probeServer(t, responder, nil).Probe(context.Background(), st)
	if err != nil || !verify(n.owner, st.Bytes(), sig) {
		t.Fatalf("address probe: %v", err)
	}
	release := make(chan struct{})
	defer close(release) // runs before the servers' cleanups close them
	for name, h := range map[string]http.HandlerFunc{
		"redirect": func(w http.ResponseWriter, r *http.Request) {
			http.Redirect(w, r, "https://192.0.2.9/", http.StatusFound)
		},
		"status": func(w http.ResponseWriter, r *http.Request) { http.Error(w, "no", http.StatusForbidden) },
		"oversize": func(w http.ResponseWriter, r *http.Request) {
			io.WriteString(w, `{"signature":"`+strings.Repeat("A", 2000)+`"}`)
		},
		"unknown field": func(w http.ResponseWriter, r *http.Request) { io.WriteString(w, `{"signature":"x","more":1}`) },
		"huge header": func(w http.ResponseWriter, r *http.Request) {
			w.Header().Set("X-Pad", strings.Repeat("a", 8000))
			io.WriteString(w, `{"signature":"x"}`)
		},
		"slow": func(w http.ResponseWriter, r *http.Request) { <-release },
	} {
		p := probeServer(t, h, nil)
		p.Timeout = 200 * time.Millisecond
		start := time.Now()
		if _, err := p.Probe(context.Background(), st); err == nil {
			t.Errorf("%s: accepted", name)
		}
		if time.Since(start) > 5*time.Second {
			t.Errorf("%s: unbounded", name)
		}
	}
	if _, err := (&HTTPSProber{}).Probe(context.Background(), st); err == nil {
		t.Error("probed without a dialer")
	}
}

func TestHTTPSProberVerifiesHostnameCertificates(t *testing.T) {
	n := newNode(t, "192.0.2.1")
	responder := NewResponder(n.key, testZone)
	responder.Expect("maker-relay", n.addrs)
	host := "maker-relay." + testZone
	st := ProbeStatement{Action: "probe", Zone: testZone, Owner: n.owner, Label: "maker-relay",
		Addresses: n.addrs, Address: "192.0.2.1", Host: host, Token: "t"}
	ca := newTestCA(t)
	key, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	good, _ := ca.leaf(host, key)
	wrong, _ := ca.leaf("other-relay."+testZone, key)
	other := newTestCA(t)
	untrusted, _ := other.leaf(host, key)

	p := probeServer(t, responder, good)
	p.Roots = ca.pool
	if _, err := p.Probe(context.Background(), st); err != nil {
		t.Fatalf("trusted certificate: %v", err)
	}
	p.Roots = nil
	if _, err := p.Probe(context.Background(), st); err == nil {
		t.Error("nil roots trusted a certificate")
	}
	for name, cert := range map[string]*tls.Certificate{"wrong host": wrong, "untrusted": untrusted} {
		p := probeServer(t, responder, cert)
		p.Roots = ca.pool
		if _, err := p.Probe(context.Background(), st); err == nil {
			t.Errorf("%s: accepted", name)
		}
	}
}

func TestResponderSignsOnlyExpectedProbes(t *testing.T) {
	n := newNode(t, "192.0.2.43", "2001:db8::43")
	other := newNode(t)
	r := NewResponder(n.key, testZone)
	if r.Expect("maker-relay", []string{"10.0.0.1"}) == nil {
		t.Fatal("expected a private address")
	}
	r.Expect("maker-relay", n.addrs)
	base := ProbeStatement{Action: "probe", Zone: testZone, Owner: n.owner, Label: "maker-relay",
		Addresses: n.addrs, Address: "2001:db8::43", Token: "t"}
	post := func(path, method string, body string) *httptest.ResponseRecorder {
		w := httptest.NewRecorder()
		r.ServeHTTP(w, httptest.NewRequest(method, path, strings.NewReader(body)))
		return w
	}
	enc := func(st ProbeStatement) string { b, _ := json.Marshal(st); return string(b) }
	if w := post(ProbePath, "POST", enc(base)); w.Code != 200 {
		t.Fatalf("%d", w.Code)
	} else {
		var a struct{ Signature string }
		if json.Unmarshal(w.Body.Bytes(), &a) != nil || !verify(n.owner, base.Bytes(), a.Signature) {
			t.Fatal("bad answer")
		}
	}
	hosted := base
	hosted.Host = "maker-relay." + testZone
	if w := post(ProbePath, "POST", enc(hosted)); w.Code != 200 {
		t.Fatalf("hostname probe: %d", w.Code)
	}
	for name, mutate := range map[string]func(*ProbeStatement){
		"action":      func(s *ProbeStatement) { s.Action = "claim" },
		"zone":        func(s *ProbeStatement) { s.Zone = "names.other" },
		"owner":       func(s *ProbeStatement) { s.Owner = other.owner },
		"label":       func(s *ProbeStatement) { s.Label = "other-relay" },
		"address":     func(s *ProbeStatement) { s.Address = "192.0.2.44" },
		"set":         func(s *ProbeStatement) { s.Addresses = []string{"192.0.2.43"} },
		"host":        func(s *ProbeStatement) { s.Host = "other-relay." + testZone },
		"empty token": func(s *ProbeStatement) { s.Token = "" },
	} {
		st := base
		mutate(&st)
		if w := post(ProbePath, "POST", enc(st)); w.Code == 200 {
			t.Errorf("%s: signed", name)
		}
	}
	if w := post(ProbePath, "GET", ""); w.Code == 200 {
		t.Error("GET signed")
	}
	if w := post("/other", "POST", enc(base)); w.Code == 200 {
		t.Error("other path signed")
	}
	if w := post(ProbePath, "POST", strings.TrimSuffix(enc(base), "}")+`,"x":1}`); w.Code == 200 {
		t.Error("unknown field signed")
	}
	if w := post(ProbePath, "POST", `{"token":"`+strings.Repeat("a", 5000)+`"}`); w.Code == 200 {
		t.Error("oversize signed")
	}
}

func TestZoneFileStaysInsideItsZone(t *testing.T) {
	path := filepath.Join(t.TempDir(), "zone", "records.json")
	z, err := OpenZoneFile(path, testZone)
	if err != nil {
		t.Fatal(err)
	}
	ctx := context.Background()
	for _, name := range []string{"maker-relay.names.other", "a.b." + testZone, "Maker-Relay." + testZone, testZone,
		"-x." + testZone, "maker-relay." + testZone + ".evil.example"} {
		if z.Upsert(ctx, name, []string{"192.0.2.1"}) == nil || z.Delete(ctx, name) == nil {
			t.Errorf("wrote %q", name)
		}
		if _, err := z.Resolve(ctx, name); err == nil {
			t.Errorf("resolved %q", name)
		}
	}
	if z.Upsert(ctx, "maker-relay."+testZone, []string{"10.0.0.1"}) == nil {
		t.Error("published a private address")
	}
	if err = z.Upsert(ctx, "maker-relay."+testZone, []string{"2001:db8::1", "192.0.2.1"}); err != nil {
		t.Fatal(err)
	}
	if _, err = z.Resolve(ctx, "other-relay."+testZone); err == nil {
		t.Error("resolved a missing name")
	}
	if info, _ := os.Stat(path); info.Mode().Perm() != 0600 {
		t.Errorf("zone file mode %v", info.Mode())
	}
	if _, err = OpenZoneFile(path, "names.other"); err == nil {
		t.Error("opened another zone's file")
	}
	again, _ := OpenZoneFile(path, testZone)
	got, err := again.Resolve(ctx, "maker-relay."+testZone)
	if err != nil || len(got) != 2 || got[0] != "192.0.2.1" {
		t.Fatalf("%v %v", got, err)
	}
	cancelled, cancel := context.WithCancel(ctx)
	cancel()
	if again.Delete(cancelled, "maker-relay."+testZone) == nil {
		t.Error("wrote after cancellation")
	}
}
