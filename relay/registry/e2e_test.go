package registry

import (
	"bytes"
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/json"
	"errors"
	"io"
	"log"
	"math/big"
	"net"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"slices"
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

// End-to-end enrollment on loopback only. Real components: the HTTP API, the
// zone file and its resolver, HTTPSProber through RouteDialer, relay-side
// Responders behind TLS, signed bindings and backups. Test substitutions,
// all in this file: a fake clock for registry time, a disposable CA, and
// loopback listeners standing in for documentation addresses on port 443.

const e2eZone = "names.test"

// testCA is a disposable certificate authority. Before issuing it checks the
// hostname through the controlled resolver: the name must already resolve to
// exactly the addresses of the relay asking for it.
type testCA struct {
	key  *ecdsa.PrivateKey
	cert *x509.Certificate
	pool *x509.CertPool
}

func newTestCA(t *testing.T) *testCA {
	key, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	tmpl := &x509.Certificate{SerialNumber: big.NewInt(1), Subject: pkix.Name{CommonName: "Sprigs disposable test CA"},
		NotBefore: time.Now().Add(-time.Hour), NotAfter: time.Now().Add(24 * time.Hour), IsCA: true,
		BasicConstraintsValid: true, KeyUsage: x509.KeyUsageCertSign}
	der, err := x509.CreateCertificate(rand.Reader, tmpl, tmpl, &key.PublicKey, key)
	if err != nil {
		t.Fatal(err)
	}
	cert, _ := x509.ParseCertificate(der)
	pool := x509.NewCertPool()
	pool.AddCert(cert)
	return &testCA{key: key, cert: cert, pool: pool}
}

func (ca *testCA) issue(resolver Resolver, host string, addrs []string, key *ecdsa.PrivateKey) (*tls.Certificate, error) {
	got, err := resolver.Resolve(context.Background(), host)
	if err != nil {
		return nil, err
	}
	got, _ = CanonicalAddresses(got)
	if want, _ := CanonicalAddresses(addrs); !slices.Equal(got, want) {
		return nil, errors.New("test CA: hostname does not resolve to the requesting relay")
	}
	return ca.leaf(host, key)
}

func (ca *testCA) leaf(host string, key *ecdsa.PrivateKey) (*tls.Certificate, error) {
	tmpl := &x509.Certificate{SerialNumber: big.NewInt(time.Now().UnixNano()), DNSNames: []string{host},
		NotBefore: time.Now().Add(-time.Hour), NotAfter: time.Now().Add(time.Hour), ExtKeyUsage: []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth}}
	der, err := x509.CreateCertificate(rand.Reader, tmpl, ca.cert, &key.PublicKey, ca.key)
	if err != nil {
		return nil, err
	}
	return &tls.Certificate{Certificate: [][]byte{der}, PrivateKey: key}, nil
}

// testRelay answers probes at loopback listeners, one per public address it
// claims. Until it holds a CA certificate for its name it presents only the
// listener's self-signed certificate.
type testRelay struct {
	node
	responder *Responder
	tlsKey    *ecdsa.PrivateKey
	cert      atomic.Pointer[tls.Certificate]
}

func newTestRelay(t *testing.T, routes map[string]string, addrs ...string) *testRelay {
	r := &testRelay{node: newNode(t, addrs...)}
	r.responder = NewResponder(r.key, e2eZone)
	r.tlsKey, _ = ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	for _, a := range addrs {
		r.listen(t, routes, a)
	}
	return r
}

func (r *testRelay) listen(t *testing.T, routes map[string]string, addr string) {
	srv := httptest.NewUnstartedServer(r.responder)
	srv.Config.ErrorLog = log.New(io.Discard, "", 0) // expected handshake failures before issuance
	srv.TLS = &tls.Config{GetCertificate: func(*tls.ClientHelloInfo) (*tls.Certificate, error) { return r.cert.Load(), nil }}
	srv.StartTLS()
	t.Cleanup(srv.Close)
	routes[net.JoinHostPort(addr, "443")] = srv.Listener.Addr().String()
}

// apiClient speaks the registry API over loopback HTTP.
type apiClient struct {
	t    *testing.T
	base string
}

func (c apiClient) call(method, path string, in any, out any) (int, string) {
	c.t.Helper()
	var body bytes.Buffer
	if in != nil {
		json.NewEncoder(&body).Encode(in)
	}
	req, _ := http.NewRequest(method, c.base+path, &body)
	resp, err := http.DefaultTransport.(*http.Transport).Clone().RoundTrip(req)
	if err != nil {
		c.t.Fatal(err)
	}
	defer resp.Body.Close()
	var raw json.RawMessage
	json.NewDecoder(resp.Body).Decode(&raw)
	if resp.StatusCode != 200 {
		var e struct{ Error string }
		json.Unmarshal(raw, &e)
		return resp.StatusCode, e.Error
	}
	if out != nil {
		if err := json.Unmarshal(raw, out); err != nil {
			c.t.Fatal(err)
		}
	}
	return 200, ""
}

func (c apiClient) challenge(n node, action string) string {
	c.t.Helper()
	var out struct{ Challenge string }
	if status, code := c.call("POST", "/v1/challenge", map[string]string{"owner": n.owner, "action": action}, &out); status != 200 {
		c.t.Fatalf("challenge: %d %s", status, code)
	}
	return out.Challenge
}

func (c apiClient) claimBody(n node, label string, addrs []string) map[string]any {
	ch := c.challenge(n, ActionClaim)
	ca, _ := CanonicalAddresses(addrs)
	st := ClaimStatement{Action: ActionClaim, Zone: e2eZone, Owner: n.owner, Label: label, Addresses: ca, Challenge: ch}
	return map[string]any{"owner": n.owner, "label": label, "addresses": addrs, "challenge": ch, "signature": Sign(n.key, st.Bytes())}
}

func (c apiClient) change(n node, action, label string, addrs []string, revision int64) (int, string, ClaimView) {
	ch := c.challenge(n, action)
	var ca []string
	if addrs != nil {
		ca, _ = CanonicalAddresses(addrs)
	}
	st := ChangeStatement{Action: action, Zone: e2eZone, Owner: n.owner, Label: label, Addresses: ca, Revision: revision, Challenge: ch}
	var v ClaimView
	status, code := c.call("POST", "/v1/"+action, map[string]any{"owner": n.owner, "label": label, "addresses": addrs,
		"revision": revision, "challenge": ch, "signature": Sign(n.key, st.Bytes())}, &v)
	return status, code, v
}

func (c apiClient) verified(label string, now time.Time) SignedBinding {
	c.t.Helper()
	var sb SignedBinding
	var keys struct {
		Zone string
		Keys []SignerKey
	}
	if status, code := c.call("GET", "/v1/binding?label="+label, nil, &sb); status != 200 {
		c.t.Fatalf("binding: %d %s", status, code)
	}
	c.call("GET", "/v1/keys", nil, &keys)
	if err := VerifyBinding(sb, keys.Keys, now); err != nil || keys.Zone != e2eZone {
		c.t.Fatalf("binding does not verify: %v", err)
	}
	return sb
}

type e2eRegistry struct {
	t      *testing.T
	dir    string
	clock  *fakeClock
	zone   *ZoneFile
	prober *HTTPSProber
	keys   *Keyring
	reg    *Registry
	srv    *httptest.Server
	api    apiClient
}

func (e *e2eRegistry) start() {
	cfg := Config{Zone: e2eZone, Now: e.clock.Now, DNS: e.zone, Resolver: e.zone, Prober: e.prober, Signer: e.keys,
		MaxAttempts: 4, ReconcileBeforeWrites: true}
	reg, err := Open(filepath.Join(e.dir, DatabaseFile), cfg)
	if err != nil {
		e.t.Fatal(err)
	}
	e.reg = reg
	e.srv = httptest.NewServer(Handler(reg, ServerOptions{WritesPerMinute: 6000, WriteBurst: 100}))
	e.api = apiClient{t: e.t, base: e.srv.URL}
	if status, code := e.api.call("POST", "/v1/challenge", map[string]string{"owner": PublicKey(newNode(e.t).key), "action": "claim"}, nil); status != 503 || code != "not_ready" {
		e.t.Fatalf("writes before reconciliation: %d %s", status, code)
	}
	if err = reg.Reconcile(context.Background()); err != nil {
		e.t.Fatal(err)
	}
}

func (e *e2eRegistry) stop() {
	e.srv.Close()
	if err := e.reg.Close(); err != nil {
		e.t.Fatal(err)
	}
}

func (e *e2eRegistry) step() {
	e.t.Helper()
	if _, err := e.reg.Step(context.Background()); err != nil {
		e.t.Fatal(err)
	}
}

func (e *e2eRegistry) state(label string) ClaimView {
	var v ClaimView
	e.api.call("GET", "/v1/claim?label="+label, nil, &v)
	return v
}

func TestEndToEndEnrollmentOnLoopback(t *testing.T) {
	routes := map[string]string{}
	a := newTestRelay(t, routes, "192.0.2.43", "2001:db8::43")
	b := newTestRelay(t, routes, "198.51.100.7")
	dial, err := RouteDialer(routes)
	if err != nil {
		t.Fatal(err)
	}
	ca := newTestCA(t)
	dir := t.TempDir()
	clock := &fakeClock{t: time.Date(2026, 12, 1, 12, 0, 0, 0, time.UTC)}
	zone, err := OpenZoneFile(filepath.Join(dir, "zone", "records.json"), e2eZone)
	if err != nil {
		t.Fatal(err)
	}
	keys, err := CreateKeyring(filepath.Join(dir, KeyringFile), clock.Now(), 365*day)
	if err != nil {
		t.Fatal(err)
	}
	e := &e2eRegistry{t: t, dir: dir, clock: clock, zone: zone, keys: keys,
		prober: &HTTPSProber{Dial: dial, Roots: ca.pool, Timeout: 5 * time.Second}}
	e.start()
	host := "maker-relay." + e2eZone

	// 1. Two keys race for maker-relay. Exactly one wins.
	bodies := []map[string]any{e.api.claimBody(a.node, "maker-relay", a.addrs), e.api.claimBody(b.node, "maker-relay", b.addrs)}
	var codes [2]string
	var statuses [2]int
	var wg sync.WaitGroup
	start := make(chan struct{})
	for i := range bodies {
		wg.Add(1)
		go func() {
			defer wg.Done()
			<-start
			statuses[i], codes[i] = e.api.call("POST", "/v1/claim", bodies[i], nil)
		}()
	}
	close(start)
	wg.Wait()
	w := slices.Index(statuses[:], 200)
	if w < 0 || statuses[1-w] != 409 || codes[1-w] != "taken" {
		t.Fatalf("race: %v %v", statuses, codes)
	}
	win, lose := []*testRelay{a, b}[w], []*testRelay{a, b}[1-w]
	win.responder.Expect("maker-relay", win.addrs)
	lose.responder.Expect("maker-relay", lose.addrs)

	// 2. Every address proves the owner key before anything is published.
	e.step()
	if v := e.state("maker-relay"); v.Step != StepPublish {
		t.Fatalf("after verification: %+v", v)
	}
	if _, err := zone.Resolve(context.Background(), host); err == nil {
		t.Fatal("published before verification finished")
	}

	// 3. Restart between reservation and publication.
	e.stop()
	e.start()
	if v := e.state("maker-relay"); v.Owner != win.owner || v.Step != StepPublish {
		t.Fatalf("after restart: %+v", v)
	}
	e.step() // publish
	if got, _ := zone.Resolve(context.Background(), host); !slices.Equal(got, win.addrs) {
		t.Fatalf("zone: %v", got)
	}
	e.step() // confirm fails: the relay has no trusted certificate yet
	if v := e.state("maker-relay"); v.State != StatePending || v.Step != StepConfirm {
		t.Fatalf("activated without a trusted certificate: %+v", v)
	}

	// 4. The test CA verifies the hostname through the resolver, then issues.
	if _, err := ca.issue(zone, host, lose.addrs, lose.tlsKey); err == nil {
		t.Fatal("CA issued to a relay the name does not resolve to")
	}
	cert, err := ca.issue(zone, host, win.addrs, win.tlsKey)
	if err != nil {
		t.Fatal(err)
	}
	win.cert.Store(cert)
	clock.Advance(10 * time.Second)
	e.step() // confirm over verified HTTPS with the same relay key
	v := e.state("maker-relay")
	if v.State != StateActive {
		t.Fatalf("%+v", v)
	}
	b1 := e.api.verified("maker-relay", clock.Now())
	if b1.Binding.Owner != win.owner || !slices.Equal(b1.Binding.Addresses, win.addrs) || b1.Binding.Revision != v.BindingRevision {
		t.Fatalf("%+v", b1.Binding)
	}

	// 5. A different key cannot redirect the name.
	if status, code, _ := e.api.change(lose.node, ActionUpdate, "maker-relay", lose.addrs, v.BindingRevision); status != 403 || code != "not_owner" {
		t.Fatalf("redirect by another key: %d %s", status, code)
	}
	if status, code := e.api.call("POST", "/v1/claim", e.api.claimBody(lose.node, "maker-relay", lose.addrs), nil); status != 409 || code != "taken" {
		t.Fatalf("%d %s", status, code)
	}

	// 6. Update: the old binding stays current until the new address proves
	// possession, DNS moves and the hostname check passes.
	moved := "192.0.2.44"
	win.listen(t, routes, moved)
	if e.prober.Dial, err = RouteDialer(routes); err != nil {
		t.Fatal(err)
	}
	win.responder.Expect("maker-relay", []string{moved})
	if status, code, _ := e.api.change(win.node, ActionUpdate, "maker-relay", []string{moved}, v.BindingRevision-1); status != 409 || code != "stale_revision" {
		t.Fatalf("stale update: %d %s", status, code)
	}
	if status, code, u := e.api.change(win.node, ActionUpdate, "maker-relay", []string{moved}, v.BindingRevision); status != 200 || u.Step != StepUpdateVerify {
		t.Fatalf("update: %d %s %+v", status, code, u)
	}
	e.step() // update-verify
	e.step() // update-publish
	if got := e.api.verified("maker-relay", clock.Now()); got.Signature != b1.Signature {
		t.Fatal("binding changed before the new endpoint was confirmed")
	}
	e.step() // update-confirm
	b2 := e.api.verified("maker-relay", clock.Now())
	if b2.Binding.Revision <= b1.Binding.Revision || !slices.Equal(b2.Binding.Addresses, []string{moved}) {
		t.Fatalf("%+v", b2.Binding)
	}

	// 7. Renewal with the current revision; the previous revision is stale.
	clock.Advance(10 * day)
	if status, code, _ := e.api.change(win.node, ActionRenew, "maker-relay", nil, b1.Binding.Revision); status != 409 || code != "stale_revision" {
		t.Fatalf("stale renewal: %d %s", status, code)
	}
	if status, code, _ := e.api.change(win.node, ActionRenew, "maker-relay", nil, b2.Binding.Revision); status != 200 {
		t.Fatalf("renewal: %d %s", status, code)
	}
	b3 := e.api.verified("maker-relay", clock.Now())
	if b3.Binding.Expires <= b2.Binding.Expires {
		t.Fatal("renewal did not extend validity")
	}

	// 8. Overlapping signer rotation: the old binding still verifies; the next
	// renewal is signed by the new key.
	if err = e.reg.RotateSigner(365 * day); err != nil {
		t.Fatal(err)
	}
	e.api.verified("maker-relay", clock.Now())
	if status, _, _ := e.api.change(win.node, ActionRenew, "maker-relay", nil, b3.Binding.Revision); status != 200 {
		t.Fatal("renewal after rotation")
	}
	b4 := e.api.verified("maker-relay", clock.Now())
	if b4.Binding.Signer == b3.Binding.Signer {
		t.Fatal("not signed by the new key")
	}

	// 9. Backup, more changes, loss, isolated restore, reconcile, then writes.
	backup := filepath.Join(t.TempDir(), "backup")
	if err = e.reg.Backup(backup); err != nil {
		t.Fatal(err)
	}
	lose.responder.Expect("beta-relay", lose.addrs)
	if status, code := e.api.call("POST", "/v1/claim", e.api.claimBody(lose.node, "beta-relay", lose.addrs), nil); status != 200 {
		t.Fatalf("%d %s", status, code)
	}
	e.step()
	e.step()
	betaCert, err := ca.issue(zone, "beta-relay."+e2eZone, lose.addrs, lose.tlsKey)
	if err != nil {
		t.Fatal(err)
	}
	lose.cert.Store(betaCert)
	e.step()
	if e.state("beta-relay").State != StateActive {
		t.Fatal("beta-relay not active")
	}
	e.stop()
	e.dir = backup
	if e.keys, err = LoadKeyring(filepath.Join(backup, KeyringFile)); err != nil {
		t.Fatal(err)
	}
	e.start() // refuses writes, then reconciles against the surviving zone
	if _, err = zone.Resolve(context.Background(), "beta-relay."+e2eZone); err == nil {
		t.Fatal("record unknown to the backup survived reconciliation")
	}
	var avail struct{ Status string }
	if e.api.call("GET", "/v1/availability?label=beta-relay", nil, &avail); avail.Status != "quarantined" {
		t.Fatalf("beta-relay %s after restore", avail.Status)
	}
	b5 := e.api.verified("maker-relay", clock.Now())
	if b5.Binding.Revision <= b4.Binding.Revision || !slices.Equal(b5.Binding.Addresses, []string{moved}) {
		t.Fatalf("restored binding %+v", b5.Binding)
	}
	if got, _ := zone.Resolve(context.Background(), host); !slices.Equal(got, []string{moved}) {
		t.Fatalf("zone after restore: %v", got)
	}

	// 10. Expiry removes DNS and quarantines; nobody gets the name back.
	clock.Advance(31 * day)
	for i := 0; i < 4; i++ {
		e.step()
	}
	if _, err = zone.Resolve(context.Background(), host); err == nil {
		t.Fatal("expired name still resolves")
	}
	if status, code := e.api.call("GET", "/v1/binding?label=maker-relay", nil, nil); status != 404 || code != "not_found" {
		t.Fatalf("binding after expiry: %d %s", status, code)
	}
	if status, code := e.api.call("POST", "/v1/claim", e.api.claimBody(lose.node, "maker-relay", lose.addrs), nil); status != 409 || code != "quarantined" {
		t.Fatalf("claim after expiry: %d %s", status, code)
	}
	e.stop()
}
