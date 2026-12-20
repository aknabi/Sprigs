package registry

import (
	"context"
	"crypto/ed25519"
	"errors"
	"os"
	"path/filepath"
	"slices"
	"sync"
	"testing"
	"time"
)

// Lifecycle tests for bindings, updates, renewals, expiry, signer rotation,
// backup and reconciliation. They use the fakes in fakes_test.go.

const day = 24 * time.Hour

func signChange(n node, action, label string, addrs []string, revision int64, challenge string) ChangeRequest {
	canon, _ := Canonical(label)
	var ca []string
	if addrs != nil {
		ca, _ = CanonicalAddresses(addrs)
	}
	st := ChangeStatement{Action: action, Zone: testZone, Owner: n.owner, Label: canon, Addresses: ca, Revision: revision, Challenge: challenge}
	return ChangeRequest{Owner: n.owner, Label: label, Addresses: addrs, Revision: revision, Challenge: challenge, Signature: Sign(n.key, st.Bytes())}
}

func (e *env) changeRequest(n node, action, label string, addrs []string, revision int64) ChangeRequest {
	ch, err := e.reg.Challenge(n.owner, action)
	if err != nil {
		e.t.Fatal(err)
	}
	return signChange(n, action, label, addrs, revision, ch.ID)
}

func (e *env) activate(n node, label string) Claim {
	e.claim(n, label)
	e.drain()
	c := e.lookup(label)
	if c.State != StateActive {
		e.t.Fatalf("%s not active: %+v", label, c)
	}
	return c
}

func (e *env) binding(label string) SignedBinding {
	sb, err := e.reg.Binding(label)
	if err != nil {
		e.t.Fatal(err)
	}
	if err = VerifyBinding(sb, e.reg.SignerKeys(), e.clock.Now()); err != nil {
		e.t.Fatal(err)
	}
	return sb
}

func TestBindingIssuedOnActivation(t *testing.T) {
	e := newEnv(t)
	e.claim(e.b, "other-relay")
	if _, err := e.reg.Binding("other-relay"); !errors.Is(err, ErrNotFound) {
		t.Fatal("pending claim has a binding")
	}
	c := e.activate(e.a, "maker-relay")
	sb := e.binding("maker-relay")
	b := sb.Binding
	if b.Owner != e.a.owner || !slices.Equal(b.Addresses, e.a.addrs) || b.Host != "maker-relay."+testZone ||
		b.Revision != c.BindingRevision || b.Revision != c.Revision || b.Expires != c.Activated.Add(30*day).UnixMilli() {
		t.Fatalf("%+v %+v", b, c)
	}
	keys := e.reg.SignerKeys()
	for name, m := range map[string]func(*SignedBinding){
		"owner":     func(s *SignedBinding) { s.Binding.Owner = e.b.owner },
		"addresses": func(s *SignedBinding) { s.Binding.Addresses = []string{"198.51.100.7"} },
		"revision":  func(s *SignedBinding) { s.Binding.Revision++ },
		"expires":   func(s *SignedBinding) { s.Binding.Expires += 1000 },
		"label":     func(s *SignedBinding) { s.Binding.Label, s.Binding.Host = "maker-relax", "maker-relax."+testZone },
		"host":      func(s *SignedBinding) { s.Binding.Host = "maker-relay.other.example" },
		"zone":      func(s *SignedBinding) { s.Binding.Zone, s.Binding.Host = "other.example", "maker-relay.other.example" },
		"signer":    func(s *SignedBinding) { s.Binding.Signer = "unknown" },
		"signature": func(s *SignedBinding) { s.Signature = Sign(e.a.key, s.Binding.Bytes()) },
	} {
		forged := sb
		forged.Binding.Addresses = slices.Clone(sb.Binding.Addresses)
		m(&forged)
		if err := VerifyBinding(forged, keys, e.clock.Now()); !errors.Is(err, ErrBinding) {
			t.Errorf("%s: forged binding accepted", name)
		}
	}
	if err := VerifyBinding(sb, keys, time.UnixMilli(b.Expires)); err == nil {
		t.Error("binding valid at its expiry")
	}
	if err := VerifyBinding(sb, keys, time.UnixMilli(b.Issued-1)); err == nil {
		t.Error("binding valid before issue")
	}
	other, _ := CreateKeyring(filepath.Join(t.TempDir(), "k.json"), e.clock.Now(), 365*day)
	if err := VerifyBinding(sb, other.Public(e.clock.Now()), e.clock.Now()); err == nil {
		t.Error("binding verified with an unrelated registry key")
	}
}

func TestUpdateKeepsOldBindingUntilNewEndpointProves(t *testing.T) {
	e := newEnv(t)
	c := e.activate(e.a, "maker-relay")
	old := e.binding("maker-relay")
	moved := []string{"192.0.2.99"}
	host := "maker-relay." + testZone
	unchanged := func(when string) {
		t.Helper()
		now := e.binding("maker-relay")
		if now.Signature != old.Signature || !slices.Equal(e.dns.lookup(host), e.a.addrs) {
			t.Fatalf("%s: binding or DNS changed: %+v %v", when, now.Binding, e.dns.lookup(host))
		}
		if got := e.lookup("maker-relay"); got.Step != StepNone || got.Target != nil || !slices.Equal(got.Addresses, e.a.addrs) {
			t.Fatalf("%s: %+v", when, got)
		}
	}
	update := func() Claim {
		t.Helper()
		u, err := e.reg.Update(e.changeRequest(e.a, ActionUpdate, "maker-relay", moved, c.BindingRevision))
		if err != nil || u.Step != StepUpdateVerify || !slices.Equal(u.Target, moved) {
			t.Fatalf("%+v %v", u, err)
		}
		return u
	}

	// Nothing answers at the new address: no DNS change, old binding kept.
	update()
	upserts, _, _ := e.dns.counts()
	e.drain()
	if after, _, _ := e.dns.counts(); after != upserts {
		t.Fatal("DNS written without proof from the new address")
	}
	unchanged("unreachable")

	// Another relay's key answers at the new address.
	e.net.place("192.0.2.99", e.b.key)
	update()
	e.drain()
	unchanged("wrong key")

	// Proof passes and DNS moves, but the hostname check then fails: the old
	// addresses are restored.
	e.net.place("192.0.2.99", e.a.key)
	update()
	e.step() // update-verify
	e.step() // update-publish
	if !slices.Equal(e.dns.lookup(host), moved) {
		t.Fatal("DNS not moved")
	}
	if now := e.binding("maker-relay"); now.Signature != old.Signature {
		t.Fatal("binding changed before the hostname check")
	}
	e.net.place("192.0.2.99", nil)
	e.drain()
	unchanged("confirmation failed")

	// The new endpoint proves possession: only now does the binding change.
	e.net.place("192.0.2.99", e.a.key)
	update()
	e.drain()
	nb := e.binding("maker-relay")
	if nb.Binding.Revision <= old.Binding.Revision || !slices.Equal(nb.Binding.Addresses, moved) ||
		nb.Binding.Expires != old.Binding.Expires || !slices.Equal(e.dns.lookup(host), moved) {
		t.Fatalf("%+v", nb.Binding)
	}
	if _, err := e.reg.Update(e.changeRequest(e.a, ActionUpdate, "maker-relay", e.a.addrs, old.Binding.Revision)); !errors.Is(err, ErrStale) {
		t.Fatalf("update from the old revision: %v", err)
	}
}

func TestChangeRequestsAreAuthenticatedAndCurrent(t *testing.T) {
	e := newEnv(t)
	c := e.activate(e.a, "maker-relay")
	e.activate(e.a, "second-relay")
	e.claim(e.a, "pending-relay") // left pending
	rev := c.BindingRevision
	before := e.binding("maker-relay")

	cases := map[string]struct {
		req ChangeRequest
		err error
	}{
		"wrong owner":   {e.changeRequest(e.b, ActionUpdate, "maker-relay", e.b.addrs, rev), ErrOwner},
		"older":         {e.changeRequest(e.a, ActionRenew, "maker-relay", nil, rev-1), ErrStale},
		"newer":         {e.changeRequest(e.a, ActionRenew, "maker-relay", nil, rev+1), ErrStale},
		"pending name":  {e.changeRequest(e.a, ActionRenew, "pending-relay", nil, 0), ErrNotActive},
		"unknown name":  {e.changeRequest(e.a, ActionRenew, "nobody-relay", nil, 1), ErrNotFound},
		"renew address": {e.changeRequest(e.a, ActionRenew, "maker-relay", e.a.addrs, rev), ErrAddresses},
	}
	ch, _ := e.reg.Challenge(e.a.owner, ActionClaim)
	cases["claim challenge"] = struct {
		req ChangeRequest
		err error
	}{signChange(e.a, ActionRenew, "maker-relay", nil, rev, ch.ID), ErrChallenge}
	altered := e.changeRequest(e.a, ActionRenew, "maker-relay", nil, rev)
	altered.Revision++
	cases["altered after signing"] = struct {
		req ChangeRequest
		err error
	}{altered, ErrSignature}
	for name, c := range cases {
		var err error
		if c.req.Addresses != nil && name != "renew address" {
			_, err = e.reg.Update(c.req)
		} else {
			_, err = e.reg.Renew(c.req)
		}
		if !errors.Is(err, c.err) {
			t.Errorf("%s: got %v, want %v", name, err, c.err)
		}
	}
	if now := e.binding("maker-relay"); now.Signature != before.Signature {
		t.Fatal("a rejected request changed the binding")
	}

	// Expired challenge.
	late := e.changeRequest(e.a, ActionRenew, "maker-relay", nil, rev)
	e.clock.Advance(5 * time.Minute)
	if _, err := e.reg.Renew(late); !errors.Is(err, ErrExpired) {
		t.Fatal(err)
	}

	// Applied once; the identical retry changes nothing; the challenge cannot
	// authorize anything else.
	req := e.changeRequest(e.a, ActionRenew, "maker-relay", nil, rev)
	first, err := e.reg.Renew(req)
	if err != nil || first.BindingRevision <= rev {
		t.Fatal(first, err)
	}
	again, err := e.reg.Renew(req)
	if err != nil || !again.Retry || again.Revision != first.Revision || !again.Expires.Equal(first.Expires) {
		t.Fatalf("retry changed the name: %+v %v", again, err)
	}
	other := signChange(e.a, ActionRenew, "second-relay", nil, e.lookup("second-relay").BindingRevision, req.Challenge)
	if _, err = e.reg.Renew(other); !errors.Is(err, ErrReplay) {
		t.Fatalf("challenge reused for another name: %v", err)
	}

	// One change at a time.
	e.net.place("192.0.2.99", e.a.key)
	if _, err = e.reg.Update(e.changeRequest(e.a, ActionUpdate, "maker-relay", []string{"192.0.2.99"}, first.BindingRevision)); err != nil {
		t.Fatal(err)
	}
	if _, err = e.reg.Renew(e.changeRequest(e.a, ActionRenew, "maker-relay", nil, first.BindingRevision)); !errors.Is(err, ErrNotActive) {
		t.Fatalf("renewal during an update: %v", err)
	}
}

func TestRenewalExtendsValidity(t *testing.T) {
	e := newEnv(t)
	c := e.activate(e.a, "maker-relay")
	old := e.binding("maker-relay")
	e.clock.Advance(20 * day)
	r, err := e.reg.Renew(e.changeRequest(e.a, ActionRenew, "maker-relay", nil, c.BindingRevision))
	if err != nil {
		t.Fatal(err)
	}
	nb := e.binding("maker-relay")
	if nb.Binding.Revision != r.BindingRevision || nb.Binding.Revision <= old.Binding.Revision ||
		nb.Binding.Expires != e.clock.Now().Add(30*day).UnixMilli() || !slices.Equal(nb.Binding.Addresses, old.Binding.Addresses) {
		t.Fatalf("%+v", nb.Binding)
	}
	e.clock.Advance(20 * day) // past the old expiry, within the renewed one
	if e.step() {
		t.Fatal("renewed name treated as expired")
	}
	e.binding("maker-relay")
}

func TestExpiryRemovesDNSAndQuarantines(t *testing.T) {
	for _, during := range []string{"idle", "update"} {
		t.Run(during, func(t *testing.T) {
			e := newEnv(t)
			c := e.activate(e.a, "maker-relay")
			if during == "update" {
				e.net.place("192.0.2.99", e.a.key)
				if _, err := e.reg.Update(e.changeRequest(e.a, ActionUpdate, "maker-relay", []string{"192.0.2.99"}, c.BindingRevision)); err != nil {
					t.Fatal(err)
				}
				e.step()
				e.step() // DNS now points at the update target
			}
			e.clock.Advance(30 * day)
			e.drain()
			got := e.lookup("maker-relay")
			if got.State != StateQuarantined || e.dns.lookup("maker-relay."+testZone) != nil {
				t.Fatalf("%+v %v", got, e.dns.lookup("maker-relay."+testZone))
			}
			if _, err := e.reg.Binding("maker-relay"); !errors.Is(err, ErrNotFound) {
				t.Fatal("expired name still has a binding")
			}
			if a, _ := e.reg.Availability("maker-relay"); a.Status != "quarantined" {
				t.Fatal(a)
			}
			for _, n := range []node{e.a, e.b} {
				if _, err := e.reg.Claim(e.request(n, "maker-relay")); !errors.Is(err, ErrQuarantined) {
					t.Fatalf("claim after expiry: %v", err)
				}
			}
			if _, err := e.reg.Renew(e.changeRequest(e.a, ActionRenew, "maker-relay", nil, got.BindingRevision)); !errors.Is(err, ErrQuarantined) {
				t.Fatalf("renewal after expiry: %v", err)
			}
			e.clock.Advance(400 * day)
			if e.step() {
				t.Fatal("work for a quarantined name")
			}
		})
	}
}

// An update call that outlives its deadline cannot land after the update is
// aborted: the old addresses end up in DNS.
func TestLateUpdateWriteCannotOutliveIt(t *testing.T) {
	e := newEnv(t)
	c := e.activate(e.a, "maker-relay")
	old := e.binding("maker-relay")
	e.net.place("192.0.2.99", e.a.key)
	if _, err := e.reg.Update(e.changeRequest(e.a, ActionUpdate, "maker-relay", []string{"192.0.2.99"}, c.BindingRevision)); err != nil {
		t.Fatal(err)
	}
	e.step() // update-verify
	e.dns.setHold(true)
	done := make(chan error)
	go func() { _, err := e.reg.Step(context.Background()); done <- err }()
	<-e.dns.entered
	e.clock.Advance(31 * time.Minute) // past the update deadline and the lease
	e.dns.setHold(false)
	e.settleDue()
	if _, err := e.reg.Renew(e.changeRequest(e.a, ActionRenew, "maker-relay", nil, c.BindingRevision)); !errors.Is(err, ErrNotActive) {
		t.Fatalf("change during the held call: %v", err)
	}
	e.dns.release <- struct{}{}
	if err := <-done; err != nil {
		t.Fatal(err)
	}
	e.drain()
	if got := e.dns.lookup("maker-relay." + testZone); !slices.Equal(got, e.a.addrs) {
		t.Fatalf("DNS %v after the aborted update", got)
	}
	if nb := e.binding("maker-relay"); nb.Signature != old.Signature {
		t.Fatal("binding changed")
	}
}

func TestSignerRotationOverlaps(t *testing.T) {
	e := newEnv(t)
	c := e.activate(e.a, "maker-relay")
	b1 := e.binding("maker-relay")
	if err := e.reg.RotateSigner(30 * day); !errors.Is(err, ErrConfig) {
		t.Fatal("rotation accepted a key shorter than a binding")
	}
	e.clock.Advance(day)
	if err := e.reg.RotateSigner(365 * day); err != nil {
		t.Fatal(err)
	}
	keys := e.reg.SignerKeys()
	if len(keys) != 2 {
		t.Fatalf("%d keys published", len(keys))
	}
	if err := VerifyBinding(b1, keys, e.clock.Now()); err != nil {
		t.Fatalf("old binding rejected during the overlap: %v", err)
	}
	e.clock.Advance(9 * day) // renew well inside the overlap
	// The rotation is persisted with exactly one current signer.
	reloaded, err := LoadKeyring(e.keys.path)
	if err != nil || len(reloaded.Public(e.clock.Now())) != 2 {
		t.Fatal(err)
	}
	if _, err = e.reg.Renew(e.changeRequest(e.a, ActionRenew, "maker-relay", nil, c.BindingRevision)); err != nil {
		t.Fatal(err)
	}
	b2 := e.binding("maker-relay")
	if b2.Binding.Signer == b1.Binding.Signer {
		t.Fatal("renewal signed by the retired key")
	}
	// The old key cannot vouch for anything beyond its overlap.
	var oldSeed string
	for _, k := range e.keys.keys {
		if k.ID == b1.Binding.Signer {
			oldSeed = k.Seed
		}
	}
	seed, _ := canonicalB64(oldSeed, ed25519.SeedSize)
	forged := b2
	forged.Binding.Signer = b1.Binding.Signer
	forged.Signature = Sign(ed25519.NewKeyFromSeed(seed), forged.Binding.Bytes())
	if err = VerifyBinding(forged, e.reg.SignerKeys(), e.clock.Now()); err == nil {
		t.Fatal("retired key signed a binding beyond its overlap")
	}
	e.clock.Advance(22 * day) // the old key's overlap has ended; b2 is still valid
	if keys = e.reg.SignerKeys(); len(keys) != 1 || keys[0].ID != b2.Binding.Signer {
		t.Fatalf("retired key still published: %+v", keys)
	}
	e.binding("maker-relay")

	if err = os.Chmod(e.keys.path, 0644); err != nil {
		t.Fatal(err)
	}
	if _, err = LoadKeyring(e.keys.path); err == nil {
		t.Fatal("loaded a keyring readable by others")
	}
}

func TestBackupRestoreReconcilesBeforeWrites(t *testing.T) {
	e := newEnv(t)
	c := e.activate(e.a, "maker-relay")
	dest := filepath.Join(t.TempDir(), "backup")
	if err := e.reg.Backup(dest); err != nil {
		t.Fatal(err)
	}
	if err := e.reg.Backup(dest); err == nil {
		t.Fatal("backup overwrote an existing directory")
	}
	// After the backup the live registry moves on and is then lost.
	e.activate(e.b, "beta-relay")
	e.net.place("192.0.2.99", e.a.key)
	if _, err := e.reg.Update(e.changeRequest(e.a, ActionUpdate, "maker-relay", []string{"192.0.2.99"}, c.BindingRevision)); err != nil {
		t.Fatal(err)
	}
	e.drain()
	lost := e.binding("maker-relay")
	if err := e.reg.Close(); err != nil {
		t.Fatal(err)
	}

	// Restore in isolation from the backup alone. The DNS provider still has
	// the newer records.
	keys, err := LoadKeyring(filepath.Join(dest, KeyringFile))
	if err != nil {
		t.Fatal(err)
	}
	cfg := e.cfg
	cfg.Signer, cfg.ReconcileBeforeWrites = keys, true
	e.cfg, e.path, e.keys = cfg, filepath.Join(dest, DatabaseFile), keys
	e.open()
	if _, err = e.reg.Challenge(e.a.owner, ActionRenew); !errors.Is(err, ErrNotReconciled) {
		t.Fatalf("write before reconciliation: %v", err)
	}
	if _, err = e.reg.Step(context.Background()); !errors.Is(err, ErrNotReconciled) {
		t.Fatalf("work before reconciliation: %v", err)
	}
	if err = e.reg.Reconcile(context.Background()); err != nil {
		t.Fatal(err)
	}
	if got := e.dns.lookup("maker-relay." + testZone); !slices.Equal(got, e.a.addrs) {
		t.Fatalf("restored name points at %v", got)
	}
	if e.dns.lookup("beta-relay."+testZone) != nil {
		t.Fatal("record unknown to the backup left in DNS")
	}
	if got := e.lookup("beta-relay"); got.State != StateQuarantined {
		t.Fatalf("unknown name not quarantined: %+v", got)
	}
	if _, err = e.reg.Claim(e.request(e.b, "beta-relay")); !errors.Is(err, ErrQuarantined) {
		t.Fatal(err)
	}
	restored := e.binding("maker-relay")
	if restored.Binding.Revision <= lost.Binding.Revision || !slices.Equal(restored.Binding.Addresses, e.a.addrs) {
		t.Fatalf("restored binding %+v does not supersede %+v", restored.Binding, lost.Binding)
	}
	// Writes resume from the restored revision.
	if _, err = e.reg.Renew(e.changeRequest(e.a, ActionRenew, "maker-relay", nil, restored.Binding.Revision)); err != nil {
		t.Fatal(err)
	}
	// A second reconciliation does not bump again.
	before := e.lookup("maker-relay").Revision
	if err = e.reg.Reconcile(context.Background()); err != nil || e.lookup("maker-relay").Revision != before {
		t.Fatal(err)
	}
}

func TestReconcileAfterRestartLeavesWorkAlone(t *testing.T) {
	e := newEnv(t)
	e.activate(e.b, "beta-relay")
	e.claim(e.a, "maker-relay")
	e.step() // verify
	e.step() // publish; confirmation still pending
	e.dns.records["beta-relay."+testZone] = []string{"192.0.2.200"}
	e.dns.records["stray-relay."+testZone] = []string{"192.0.2.201"}
	e.reg.Close()
	e.cfg.ReconcileBeforeWrites = true
	e.open()
	if err := e.reg.Reconcile(context.Background()); err != nil {
		t.Fatal(err)
	}
	if got := e.dns.lookup("beta-relay." + testZone); !slices.Equal(got, e.b.addrs) {
		t.Fatalf("active record not repaired: %v", got)
	}
	if e.dns.lookup("stray-relay."+testZone) != nil || e.lookup("stray-relay").State != StateQuarantined {
		t.Fatal("stray record not removed and quarantined")
	}
	if got := e.dns.lookup("maker-relay." + testZone); !slices.Equal(got, e.a.addrs) {
		t.Fatal("pending work's record touched")
	}
	e.drain()
	if e.lookup("maker-relay").State != StateActive {
		t.Fatal("pending work did not resume")
	}
}

func TestThrottles(t *testing.T) {
	e := newEnv(t)
	e.reg.Close()
	e.cfg.MaxPendingPerOwner, e.cfg.MaxOpenChallenges = 2, 3
	e.open()
	for i := 0; i < 3; i++ {
		if _, err := e.reg.Challenge(e.a.owner, ActionClaim); err != nil {
			t.Fatal(err)
		}
	}
	if _, err := e.reg.Challenge(e.a.owner, ActionClaim); !errors.Is(err, ErrThrottled) {
		t.Fatalf("challenge flood: %v", err)
	}
	if _, err := e.reg.Challenge(e.b.owner, ActionClaim); err != nil {
		t.Fatal("one owner's limit blocked another")
	}
	e.clock.Advance(5 * time.Minute) // unused challenges expire and are discarded
	e.claim(e.a, "one-relay")
	e.claim(e.a, "two-relay")
	if _, err := e.reg.Claim(e.request(e.a, "three-relay")); !errors.Is(err, ErrThrottled) {
		t.Fatalf("third pending claim: %v", err)
	}
	e.claim(e.b, "three-relay")
}

func TestOpenNeedsResolverAndSigner(t *testing.T) {
	e := newEnv(t)
	for _, cfg := range []Config{
		{Zone: testZone, Now: e.clock.Now, DNS: e.dns, Prober: e.net, Signer: e.keys},
		{Zone: testZone, Now: e.clock.Now, DNS: e.dns, Prober: e.net, Resolver: e.dns},
	} {
		if _, err := Open(filepath.Join(t.TempDir(), "r.sqlite"), cfg); !errors.Is(err, ErrConfig) {
			t.Errorf("%v", err)
		}
	}
}

// laggingResolver answers with the provider's records only once caught up,
// like a resolver that has not seen a change yet.
type laggingResolver struct {
	dns    *fakeDNS
	mu     sync.Mutex
	caught bool
	stale  []string // answered before catching up, if set
}

func (l *laggingResolver) Resolve(ctx context.Context, host string) ([]string, error) {
	l.mu.Lock()
	defer l.mu.Unlock()
	if !l.caught && l.stale != nil {
		return slices.Clone(l.stale), nil
	}
	if !l.caught {
		return nil, errors.New("no such record")
	}
	return l.dns.Resolve(ctx, host)
}

func TestConfirmationWaitsForTheResolver(t *testing.T) {
	e := newEnv(t)
	lag := &laggingResolver{dns: e.dns}
	e.reg.Close()
	e.cfg.Resolver = lag
	e.open()
	e.claim(e.a, "maker-relay")
	e.settleDue() // verify, publish, then a confirmation that cannot see the record
	c := e.lookup("maker-relay")
	if c.State != StatePending || c.Step != StepConfirm || c.Attempts == 0 || e.dns.lookup("maker-relay."+testZone) == nil {
		t.Fatalf("%+v", c)
	}
	probes := e.net.probeCount()
	e.clock.Advance(time.Minute)
	e.settleDue()
	if e.net.probeCount() != probes || e.lookup("maker-relay").State != StatePending {
		t.Fatal("hostname probes ran before the resolver agreed")
	}
	lag.mu.Lock()
	lag.stale = []string{"198.51.100.9"} // visible, but not the published set
	lag.mu.Unlock()
	e.clock.Advance(time.Minute)
	e.settleDue()
	if e.net.probeCount() != probes || e.lookup("maker-relay").State != StatePending {
		t.Fatal("hostname probes ran while the resolver disagreed")
	}
	lag.mu.Lock()
	lag.caught = true
	lag.mu.Unlock()
	e.drain()
	if e.lookup("maker-relay").State != StateActive {
		t.Fatal("not active once the resolver agreed")
	}
}

func TestReconcileDoesNotRepublishAnExpiredName(t *testing.T) {
	e := newEnv(t)
	e.activate(e.a, "maker-relay")
	host := "maker-relay." + testZone
	if err := e.dns.Delete(context.Background(), host); err != nil { // drift while stopped
		t.Fatal(err)
	}
	e.clock.Advance(31 * day)
	e.restart()
	if err := e.reg.Reconcile(context.Background()); err != nil {
		t.Fatal(err)
	}
	if e.dns.lookup(host) != nil {
		t.Fatal("reconciliation republished an expired name")
	}
	e.drain()
	if c := e.lookup("maker-relay"); c.State != StateQuarantined {
		t.Fatalf("%+v", c)
	}
}
