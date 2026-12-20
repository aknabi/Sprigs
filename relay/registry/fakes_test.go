package registry

import (
	"context"
	"crypto/ed25519"
	"crypto/rand"
	"errors"
	"path/filepath"
	"slices"
	"strings"
	"sync"
	"testing"
	"time"
)

// All fakes live in tests. Nothing here touches the network.

const testZone = "names.example"

type fakeClock struct {
	mu sync.Mutex
	t  time.Time
}

func (c *fakeClock) Now() time.Time {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.t
}
func (c *fakeClock) Advance(d time.Duration) {
	c.mu.Lock()
	c.t = c.t.Add(d)
	c.mu.Unlock()
}

// fakeDNS is an idempotent provider for one zone. failNext makes the next
// calls fail before applying; applyThenFail applies the change and then
// reports an error, like a lost response or a crash before acknowledgement.
// When hold is set, the next Upsert or Delete signals entered and waits for
// release before it applies, like a provider call that is still in flight.
type fakeDNS struct {
	mu            sync.Mutex
	t             *testing.T
	records       map[string][]string
	upserts       int
	deletes       int
	failNext      int
	applyThenFail int
	hold          bool
	entered       chan struct{}
	release       chan struct{}
}

func newDNS(t *testing.T) *fakeDNS {
	return &fakeDNS{t: t, records: map[string][]string{}}
}

func (d *fakeDNS) check(name string) {
	label, zone, ok := strings.Cut(name, ".")
	if !ok || zone != testZone || strings.Contains(label, ".") {
		d.t.Errorf("DNS write outside the managed zone: %q", name)
	}
}

func (d *fakeDNS) wait() {
	d.mu.Lock()
	hold := d.hold
	d.mu.Unlock()
	if hold {
		d.entered <- struct{}{}
		<-d.release
	}
}

func (d *fakeDNS) setHold(hold bool) {
	d.mu.Lock()
	defer d.mu.Unlock()
	d.hold = hold
	if hold && d.entered == nil {
		d.entered, d.release = make(chan struct{}), make(chan struct{})
	}
}

func (d *fakeDNS) Upsert(ctx context.Context, name string, addrs []string) error {
	d.check(name)
	d.wait()
	d.mu.Lock()
	defer d.mu.Unlock()
	d.upserts++
	if d.failNext > 0 {
		d.failNext--
		return errors.New("provider unavailable")
	}
	d.records[name] = slices.Clone(addrs)
	if d.applyThenFail > 0 {
		d.applyThenFail--
		return errors.New("connection reset after write")
	}
	return nil
}

func (d *fakeDNS) Delete(ctx context.Context, name string) error {
	d.check(name)
	d.wait()
	d.mu.Lock()
	defer d.mu.Unlock()
	d.deletes++
	if d.failNext > 0 {
		d.failNext--
		return errors.New("provider unavailable")
	}
	delete(d.records, name)
	return nil
}

// Resolve and List make the fake provider its own controlled resolver.
func (d *fakeDNS) Resolve(ctx context.Context, host string) ([]string, error) {
	if got := d.lookup(host); got != nil {
		return got, nil
	}
	return nil, errors.New("no such record")
}

func (d *fakeDNS) List(ctx context.Context) (map[string][]string, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	out := map[string][]string{}
	for k, v := range d.records {
		out[k] = slices.Clone(v)
	}
	return out, nil
}

func (d *fakeDNS) lookup(name string) []string {
	d.mu.Lock()
	defer d.mu.Unlock()
	return slices.Clone(d.records[name])
}

func (d *fakeDNS) counts() (int, int, int) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.upserts, d.deletes, len(d.records)
}

// fakeNet stands in for port 443 on public addresses. Each address is served
// by whichever relay key the test placed there. The registry resolves host
// probes through the fake DNS first, so a confirmation cannot pass before
// publication.
type fakeNet struct {
	mu     sync.Mutex
	dns    *fakeDNS
	serve  map[string]ed25519.PrivateKey
	probes int
}

func (n *fakeNet) place(addr string, key ed25519.PrivateKey) {
	n.mu.Lock()
	defer n.mu.Unlock()
	if key == nil {
		delete(n.serve, addr)
	} else {
		n.serve[addr] = key
	}
}

func (n *fakeNet) Probe(ctx context.Context, p ProbeStatement) (string, error) {
	n.mu.Lock()
	defer n.mu.Unlock()
	n.probes++
	k := n.serve[p.Address]
	if k == nil {
		return "", errors.New("unreachable on port 443")
	}
	return Sign(k, p.Bytes()), nil
}

func (n *fakeNet) probeCount() int {
	n.mu.Lock()
	defer n.mu.Unlock()
	return n.probes
}

type node struct {
	key   ed25519.PrivateKey
	owner string
	addrs []string
}

func newNode(t *testing.T, addrs ...string) node {
	_, k, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	return node{key: k, owner: PublicKey(k), addrs: addrs}
}

type env struct {
	t     *testing.T
	path  string
	clock *fakeClock
	dns   *fakeDNS
	net   *fakeNet
	cfg   Config
	reg   *Registry
	keys  *Keyring
	a, b  node
}

func newEnv(t *testing.T) *env {
	e := &env{t: t, path: filepath.Join(t.TempDir(), "registry.sqlite"),
		clock: &fakeClock{t: time.Date(2026, 12, 1, 12, 0, 0, 0, time.UTC)}, dns: newDNS(t)}
	e.net = &fakeNet{dns: e.dns, serve: map[string]ed25519.PrivateKey{}}
	keys, err := CreateKeyring(filepath.Join(t.TempDir(), "signing", "keyring.json"), e.clock.Now(), 365*24*time.Hour)
	if err != nil {
		t.Fatal(err)
	}
	e.keys = keys
	e.cfg = Config{Zone: testZone, Now: e.clock.Now, DNS: e.dns, Resolver: e.dns, Prober: e.net, Signer: keys, MaxAttempts: 4, MaxPendingPerOwner: 8, MaxOpenChallenges: 64}
	e.a = newNode(t, "192.0.2.43", "2001:db8::43")
	e.b = newNode(t, "198.51.100.7")
	for _, n := range []node{e.a, e.b} {
		for _, addr := range n.addrs {
			e.net.place(addr, n.key)
		}
	}
	e.open()
	return e
}

func (e *env) open() {
	r, err := Open(e.path, e.cfg)
	if err != nil {
		e.t.Fatal(err)
	}
	e.reg = r
	e.t.Cleanup(func() { r.Close() })
}

// restart closes the writer and opens the same file, like a process restart.
func (e *env) restart() {
	if err := e.reg.Close(); err != nil {
		e.t.Fatal(err)
	}
	e.open()
}

func (e *env) request(n node, label string) ClaimRequest {
	ch, err := e.reg.Challenge(n.owner, ActionClaim)
	if err != nil {
		e.t.Fatal(err)
	}
	return signRequest(n, label, n.addrs, ch.ID)
}

func signRequest(n node, label string, addrs []string, challenge string) ClaimRequest {
	canon, _ := Canonical(label)
	ca, _ := CanonicalAddresses(addrs)
	st := ClaimStatement{Action: ActionClaim, Zone: testZone, Owner: n.owner, Label: canon, Addresses: ca, Challenge: challenge}
	return ClaimRequest{Owner: n.owner, Label: label, Addresses: addrs, Challenge: challenge, Signature: Sign(n.key, st.Bytes())}
}

func (e *env) claim(n node, label string) Claim {
	c, err := e.reg.Claim(e.request(n, label))
	if err != nil {
		e.t.Fatal(err)
	}
	return c
}

func (e *env) step() bool {
	ok, err := e.reg.Step(context.Background())
	if err != nil {
		e.t.Fatal(err)
	}
	return ok
}

// drain runs due work, advancing the fake clock to each retry time, until
// nothing is pending. It returns the number of steps taken.
func (e *env) drain() int {
	steps := 0
	for i := 0; i < 100; i++ {
		if e.step() {
			steps++
			continue
		}
		var next int64
		err := e.reg.db.QueryRow("SELECT coalesce(min(next_attempt),0) FROM claims WHERE state IN ('pending','abandoning','expiring') OR (state='active' AND step!='none')").Scan(&next)
		if err != nil {
			e.t.Fatal(err)
		}
		if next == 0 {
			return steps
		}
		if wait := time.UnixMilli(next).Sub(e.clock.Now()); wait > 0 {
			e.clock.Advance(wait)
		}
	}
	e.t.Fatal("work did not converge")
	return steps
}

// settleDue runs work that is due now without moving the clock.
func (e *env) settleDue() {
	for i := 0; e.step(); i++ {
		if i > 50 {
			e.t.Fatal("work did not settle")
		}
	}
}

func (e *env) lookup(label string) Claim {
	c, err := e.reg.Lookup(label)
	if err != nil {
		e.t.Fatal(err)
	}
	return c
}
