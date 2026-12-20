package registry

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"runtime"
	"slices"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

func TestAvailabilityIsAdvisoryAndConsistent(t *testing.T) {
	e := newEnv(t)
	for in, want := range map[string]string{"maker-relay": "available", "Maker-Relay": "available", "admin": "invalid", "a.b": "invalid", "x": "invalid"} {
		got, err := e.reg.Availability(in)
		if err != nil || got.Status != want {
			t.Errorf("Availability(%q) = %+v, %v; want %s", in, got, err, want)
		}
	}
	// Advisory: both keys see "available"; only one claim can succeed.
	reqA, reqB := e.request(e.a, "maker-relay"), e.request(e.b, "MAKER-RELAY")
	if _, err := e.reg.Claim(reqA); err != nil {
		t.Fatal(err)
	}
	if _, err := e.reg.Claim(reqB); !errors.Is(err, ErrConflict) {
		t.Fatalf("case collision accepted: %v", err)
	}
	for _, in := range []string{"maker-relay", "Maker-Relay"} {
		if got, _ := e.reg.Availability(in); got.Status != "taken" || got.Label != "maker-relay" {
			t.Errorf("Availability(%q) = %+v", in, got)
		}
	}
	// Claims use the same rules as availability.
	for _, bad := range []string{"admin", "maker.relay", "-maker", "maker_relay"} {
		if _, err := e.reg.Claim(e.request(e.a, bad)); err == nil {
			t.Errorf("claimed invalid label %q", bad)
		}
	}
}

func TestClaimProofIsBoundToEveryField(t *testing.T) {
	e := newEnv(t)
	ch, err := e.reg.Challenge(e.a.owner, ActionClaim)
	if err != nil {
		t.Fatal(err)
	}
	good := signRequest(e.a, "maker-relay", e.a.addrs, ch.ID)
	mutate := map[string]func(*ClaimRequest){
		"label":   func(r *ClaimRequest) { r.Label = "maker-relax" },
		"address": func(r *ClaimRequest) { r.Addresses = []string{"192.0.2.44"} },
		"owner":   func(r *ClaimRequest) { r.Owner = e.b.owner },
		"challenge": func(r *ClaimRequest) {
			// Another valid, unused challenge for the same owner: only the
			// signature binding can reject it.
			other, err := e.reg.Challenge(e.a.owner, ActionClaim)
			if err != nil || other.ID == r.Challenge {
				t.Fatal(err)
			}
			r.Challenge = other.ID
		},
		"wrong key": func(r *ClaimRequest) {
			*r = signRequest(node{key: e.b.key, owner: e.a.owner}, "maker-relay", e.a.addrs, ch.ID)
		},
		"zone": func(r *ClaimRequest) {
			st := ClaimStatement{Action: ActionClaim, Zone: "other.example", Owner: e.a.owner, Label: "maker-relay", Addresses: []string{"192.0.2.43", "2001:db8::43"}, Challenge: ch.ID}
			r.Signature = Sign(e.a.key, st.Bytes())
		},
		"action": func(r *ClaimRequest) {
			st := ClaimStatement{Action: "update", Zone: testZone, Owner: e.a.owner, Label: "maker-relay", Addresses: []string{"192.0.2.43", "2001:db8::43"}, Challenge: ch.ID}
			r.Signature = Sign(e.a.key, st.Bytes())
		},
		"signature": func(r *ClaimRequest) { r.Signature = "AAAA" },
	}
	for name, m := range mutate {
		r := good
		m(&r)
		if _, err := e.reg.Claim(r); !errors.Is(err, ErrSignature) {
			t.Errorf("%s: got %v, want ErrSignature", name, err)
		}
	}
	// A correctly signed request with a challenge issued to another key.
	chB, _ := e.reg.Challenge(e.b.owner, ActionClaim)
	if _, err := e.reg.Claim(signRequest(e.a, "maker-relay", e.a.addrs, chB.ID)); !errors.Is(err, ErrChallenge) {
		t.Errorf("foreign challenge: %v", err)
	}
	if _, err := e.reg.Claim(signRequest(e.a, "maker-relay", e.a.addrs, "unknown")); !errors.Is(err, ErrChallenge) {
		t.Errorf("unknown challenge: %v", err)
	}
	if _, err := e.reg.Challenge(e.a.owner, "transfer"); err == nil {
		t.Error("issued a challenge for an unsupported action")
	}
	if n, _ := e.reg.Availability("maker-relay"); n.Status != "available" {
		t.Fatal("a rejected request reserved the name")
	}

	// Expiry: a valid request after the challenge lifetime.
	e.clock.Advance(5 * time.Minute)
	if _, err := e.reg.Claim(good); !errors.Is(err, ErrExpired) {
		t.Fatalf("expired challenge: %v", err)
	}

	// Replay: a used challenge cannot authorize a different request.
	ch2, _ := e.reg.Challenge(e.a.owner, ActionClaim)
	if _, err := e.reg.Claim(signRequest(e.a, "maker-relay", e.a.addrs, ch2.ID)); err != nil {
		t.Fatal(err)
	}
	if _, err := e.reg.Claim(signRequest(e.a, "other-name", e.a.addrs, ch2.ID)); !errors.Is(err, ErrReplay) {
		t.Fatalf("replayed challenge for another label: %v", err)
	}
	if _, err := e.reg.Availability("other-name"); err != nil {
		t.Fatal(err)
	}
	if got, _ := e.reg.Availability("other-name"); got.Status != "available" {
		t.Fatal("replay reserved a name")
	}
}

func TestIdenticalRetryChangesNothing(t *testing.T) {
	e := newEnv(t)
	req := e.request(e.a, "maker-relay")
	first, err := e.reg.Claim(req)
	if err != nil || first.Retry || first.State != StatePending {
		t.Fatalf("%+v %v", first, err)
	}
	e.clock.Advance(4 * time.Minute)
	again, err := e.reg.Claim(req) // lost response, same signed request
	if err != nil || !again.Retry || again.ID != first.ID || !again.Deadline.Equal(first.Deadline) || again.Revision != first.Revision {
		t.Fatalf("retry changed the claim: %+v %v", again, err)
	}
	e.clock.Advance(10 * time.Minute) // challenge has expired: the original result still returns
	if again, err = e.reg.Claim(req); err != nil || !again.Deadline.Equal(first.Deadline) {
		t.Fatalf("late retry: %+v %v", again, err)
	}
	fresh := e.request(e.a, "maker-relay") // same owner, new challenge
	if again, err = e.reg.Claim(fresh); err != nil || !again.Retry || !again.Deadline.Equal(first.Deadline) || again.Revision != first.Revision {
		t.Fatalf("fresh challenge extended or changed the claim: %+v %v", again, err)
	}
	// The same owner cannot move a pending claim with a new address set.
	moved := e.request(node{key: e.a.key, owner: e.a.owner, addrs: []string{"192.0.2.99"}}, "maker-relay")
	if _, err = e.reg.Claim(moved); !errors.Is(err, ErrConflict) {
		t.Fatalf("pending claim moved: %v", err)
	}
	e.drain()
	active := e.lookup("maker-relay")
	if active.State != StateActive || active.Owner != e.a.owner {
		t.Fatalf("%+v", active)
	}
	if again, err = e.reg.Claim(req); err != nil || again.State != StateActive || again.Revision != active.Revision {
		t.Fatalf("retry after activation: %+v %v", again, err)
	}
}

// raceClaims starts two independent keys at the same instant and returns the
// two results. Run with -race and -count to repeat the contention.
func raceClaims(t *testing.T, regA, regB *Registry, reqA, reqB ClaimRequest) [2]error {
	var wg sync.WaitGroup
	start := make(chan struct{})
	var errs [2]error
	for i, x := range []struct {
		r   *Registry
		req ClaimRequest
	}{{regA, reqA}, {regB, reqB}} {
		wg.Add(1)
		go func() {
			defer wg.Done()
			<-start
			_, errs[i] = x.r.Claim(x.req)
		}()
	}
	close(start)
	wg.Wait()
	return errs
}

func checkOneWinner(t *testing.T, errs [2]error) int {
	t.Helper()
	winner := -1
	for i, err := range errs {
		switch {
		case err == nil && winner == -1:
			winner = i
		case errors.Is(err, ErrConflict):
		default:
			t.Fatalf("results %v: want one winner and one ErrConflict", errs)
		}
	}
	if winner == -1 {
		t.Fatalf("no winner: %v", errs)
	}
	return winner
}

func TestRaceTwoKeysOneWinner(t *testing.T) {
	for i := 0; i < 20; i++ {
		e := newEnv(t)
		errs := raceClaims(t, e.reg, e.reg, e.request(e.a, "maker-relay"), e.request(e.b, "Maker-Relay"))
		w := checkOneWinner(t, errs)
		winner, loser := []node{e.a, e.b}[w], []node{e.a, e.b}[1-w]
		before := e.lookup("maker-relay")
		if before.Owner != winner.owner {
			t.Fatalf("owner %s, want winner", before.Owner)
		}
		// The losing key cannot modify the claim, before or after activation.
		for _, addrs := range [][]string{loser.addrs, winner.addrs} {
			l := node{key: loser.key, owner: loser.owner, addrs: addrs}
			if _, err := e.reg.Claim(e.request(l, "maker-relay")); !errors.Is(err, ErrConflict) {
				t.Fatalf("loser: %v", err)
			}
		}
		if after := e.lookup("maker-relay"); fmt.Sprint(after) != fmt.Sprint(before) {
			t.Fatalf("loser changed the claim: %+v -> %+v", before, after)
		}
		e.drain()
		active := e.lookup("maker-relay")
		if active.State != StateActive || active.Owner != winner.owner || !slices.Equal(e.dns.lookup("maker-relay."+testZone), active.Addresses) {
			t.Fatalf("%+v", active)
		}
		if _, err := e.reg.Claim(e.request(loser, "maker-relay")); !errors.Is(err, ErrConflict) {
			t.Fatalf("loser after activation: %v", err)
		}
	}
}

// Two writer handles on the same file: the database itself serializes the
// reservation, so this holds even if a stale process is still running.
func TestRaceAcrossHandles(t *testing.T) {
	for i := 0; i < 10; i++ {
		e := newEnv(t)
		other, err := Open(e.path, e.cfg)
		if err != nil {
			t.Fatal(err)
		}
		errs := raceClaims(t, e.reg, other, e.request(e.a, "maker-relay"), e.request(e.b, "maker-relay"))
		checkOneWinner(t, errs)
		other.Close()
		var live int
		e.reg.db.QueryRow("SELECT count(*) FROM claims WHERE label='maker-relay'").Scan(&live)
		if live != 1 {
			t.Fatalf("%d rows for one label", live)
		}
		// The database also refuses a second live row, whatever the code path.
		_, err = e.reg.db.Exec(`INSERT INTO claims(label,owner,addresses,signature,token,state,step,revision,created,deadline,next_attempt)
			VALUES('maker-relay','x','[]','x','x','pending','verify',1,0,0,0)`)
		if err == nil {
			t.Fatal("second live claim for one label")
		}
	}
}

func TestRestartBetweenReservationAndPublication(t *testing.T) {
	e := newEnv(t)
	c := e.claim(e.a, "maker-relay")
	e.restart() // after reservation, before any work
	if got := e.lookup("maker-relay"); got.ID != c.ID || got.Step != StepVerify {
		t.Fatalf("%+v", got)
	}
	if !e.step() || e.lookup("maker-relay").Step != StepPublish {
		t.Fatal("verify did not complete")
	}
	if up, _, _ := e.dns.counts(); up != 0 {
		t.Fatal("published before the publish step")
	}
	e.restart() // verified, DNS not yet written
	if _, err := e.reg.Claim(e.request(e.b, "maker-relay")); !errors.Is(err, ErrConflict) {
		t.Fatalf("other key during restart window: %v", err)
	}
	e.drain()
	got := e.lookup("maker-relay")
	if got.State != StateActive || got.Owner != e.a.owner || !got.Deadline.Equal(c.Deadline) {
		t.Fatalf("%+v", got)
	}
	if addrs := e.dns.lookup("maker-relay." + testZone); !slices.Equal(addrs, e.a.addrs) {
		t.Fatalf("DNS %v", addrs)
	}
	// A different key at the published endpoint cannot redirect the name.
	if _, err := e.reg.Claim(e.request(node{key: e.b.key, owner: e.b.owner, addrs: e.a.addrs}, "maker-relay")); !errors.Is(err, ErrConflict) {
		t.Fatal(err)
	}
}

func TestNoPublicationWithoutProof(t *testing.T) {
	for name, setup := range map[string]func(e *env){
		"unreachable": func(e *env) { e.net.place("192.0.2.43", nil) },
		"wrong key":   func(e *env) { e.net.place("192.0.2.43", e.b.key); e.net.place("2001:db8::43", e.b.key) },
		"split keys":  func(e *env) { e.net.place("2001:db8::43", e.b.key) },
	} {
		t.Run(name, func(t *testing.T) {
			e := newEnv(t)
			setup(e)
			e.claim(e.a, "maker-relay")
			e.drain()
			if up, del, n := e.dns.counts(); up != 0 || del != 0 || n != 0 {
				t.Fatalf("DNS touched without proof: %d %d %d", up, del, n)
			}
			// One round per attempt; a round stops at the first address that fails.
			if p := e.net.probeCount(); p < e.cfg.MaxAttempts || p > 2*e.cfg.MaxAttempts {
				t.Fatalf("%d probes, want %d rounds of at most 2 addresses", p, e.cfg.MaxAttempts)
			}
			if _, err := e.reg.Lookup("maker-relay"); !errors.Is(err, ErrNotFound) {
				t.Fatalf("failed claim still holds the name: %v", err)
			}
			var activated int
			e.reg.db.QueryRow("SELECT count(*) FROM claims WHERE state='abandoned' AND activated IS NULL").Scan(&activated)
			if activated != 1 {
				t.Fatal("abandoned claim not kept as history")
			}
			// The abandoned label is free for another key.
			if c := e.claim(e.b, "maker-relay"); c.Owner != e.b.owner {
				t.Fatal(c)
			}
		})
	}
}

func TestProviderFailureAndLostAcknowledgement(t *testing.T) {
	e := newEnv(t)
	e.claim(e.a, "maker-relay")
	e.step() // verify
	e.dns.failNext = 2
	e.step()
	e.restart()
	e.clock.Advance(10 * time.Second)
	e.step()
	if c := e.lookup("maker-relay"); c.Step != StepPublish || c.Attempts != 2 || c.LastError == "" {
		t.Fatalf("%+v", c)
	}
	// The provider applies the change but the response is lost.
	e.dns.applyThenFail = 1
	e.clock.Advance(20 * time.Second)
	e.step()
	if got := e.dns.lookup("maker-relay." + testZone); !slices.Equal(got, e.a.addrs) {
		t.Fatalf("provider state %v", got)
	}
	if c := e.lookup("maker-relay"); c.Step != StepPublish {
		t.Fatalf("acknowledged a failed call: %+v", c)
	}
	e.restart()
	e.drain()
	up, _, n := e.dns.counts()
	if c := e.lookup("maker-relay"); c.State != StateActive || n != 1 || up != 4 {
		t.Fatalf("%+v upserts=%d records=%d", c, up, n)
	}
}

func TestBoundedRetryBackoff(t *testing.T) {
	e := newEnv(t)
	e.net.place("192.0.2.43", nil)
	e.claim(e.a, "maker-relay")
	var delays []time.Duration
	for i := 0; i < e.cfg.MaxAttempts-1; i++ {
		before := e.clock.Now()
		if !e.step() {
			t.Fatal("no work")
		}
		c := e.lookup("maker-relay")
		var next int64
		e.reg.db.QueryRow("SELECT next_attempt FROM claims WHERE id=?", c.ID).Scan(&next)
		delays = append(delays, time.UnixMilli(next).Sub(before))
		if e.step() {
			t.Fatal("retried before its delay")
		}
		e.clock.Advance(delays[i])
	}
	if fmt.Sprint(delays) != "[10s 20s 40s]" {
		t.Fatalf("delays %v", delays)
	}
	e.step()
	if _, err := e.reg.Lookup("maker-relay"); !errors.Is(err, ErrNotFound) {
		t.Fatal("not abandoned after the attempt limit")
	}
	if e.step() {
		t.Fatal("work continued after abandonment")
	}
}

func TestExpiryBeforeAndDuringWork(t *testing.T) {
	t.Run("before verification", func(t *testing.T) {
		e := newEnv(t)
		e.claim(e.a, "maker-relay")
		e.clock.Advance(30 * time.Minute)
		// Availability and claims agree: nothing reached DNS, so the name is free.
		if got, _ := e.reg.Availability("maker-relay"); got.Status != "available" {
			t.Fatalf("%+v", got)
		}
		e.drain()
		if e.net.probeCount() != 0 {
			t.Fatal("stale work probed after expiry")
		}
		if up, del, _ := e.dns.counts(); up+del != 0 {
			t.Fatal("stale work touched DNS")
		}
		e.claim(e.b, "maker-relay")
	})
	t.Run("before publication", func(t *testing.T) {
		e := newEnv(t)
		e.claim(e.a, "maker-relay")
		e.step() // verified
		e.clock.Advance(30 * time.Minute)
		// An expired claim is released inline when it never touched DNS.
		c := e.claim(e.b, "maker-relay")
		e.drain()
		if up, _, _ := e.dns.counts(); up != 1 || !slices.Equal(e.dns.lookup("maker-relay."+testZone), e.b.addrs) || e.lookup("maker-relay").ID != c.ID {
			t.Fatal("stale publication for the expired claim")
		}
	})
	t.Run("during publication", func(t *testing.T) {
		e := newEnv(t)
		first := e.claim(e.a, "maker-relay")
		e.step()
		e.dns.setHold(true)
		done := make(chan error)
		go func() { _, err := e.reg.Step(context.Background()); done <- err }()
		<-e.dns.entered
		// A simultaneous worker finds the item leased and does nothing.
		if e.step() {
			t.Fatal("second worker took leased work")
		}
		e.clock.Advance(31 * time.Minute) // deadline passes while the provider call runs
		if got, _ := e.reg.Availability("maker-relay"); got.Status != "busy" {
			t.Fatalf("%+v", got)
		}
		if _, err := e.reg.Claim(e.request(e.b, "maker-relay")); !errors.Is(err, ErrBusy) {
			t.Fatalf("claimed while stale DNS may exist: %v", err)
		}
		e.dns.setHold(false)
		e.dns.release <- struct{}{}
		if err := <-done; err != nil {
			t.Fatal(err)
		}
		if c := e.lookup("maker-relay"); c.State != StateAbandoning || c.Step != StepCleanup {
			t.Fatalf("late success activated or kept the claim: %+v", c)
		}
		e.dns.failNext = 1 // cleanup retries too
		e.drain()
		if _, _, n := e.dns.counts(); n != 0 {
			t.Fatal("stale record left in DNS")
		}
		var state string
		var activated any
		e.reg.db.QueryRow("SELECT state,activated FROM claims WHERE id=?", first.ID).Scan(&state, &activated)
		if state != StateAbandoned || activated != nil {
			t.Fatal(state, activated)
		}
		e.claim(e.b, "maker-relay")
		e.drain()
		if !slices.Equal(e.dns.lookup("maker-relay."+testZone), e.b.addrs) {
			t.Fatal("new owner not published")
		}
	})
}

func TestStaleLeaseAfterRestart(t *testing.T) {
	e := newEnv(t)
	e.claim(e.a, "maker-relay")
	e.step()
	// Simulate a crash with work leased and possibly applied.
	tk, ok, err := e.reg.lease()
	if err != nil || !ok || tk.lease == "" {
		t.Fatal(ok, err)
	}
	if err = e.dns.Upsert(context.Background(), "maker-relay."+testZone, e.a.addrs); err != nil {
		t.Fatal(err)
	}
	e.restart()
	// The old worker's late result is ignored; the new writer redoes the step.
	if err = e.reg.settle(tk, nil); err != nil {
		t.Fatal(err)
	}
	if c := e.lookup("maker-relay"); c.Step != StepPublish {
		t.Fatalf("stale lease settled work: %+v", c)
	}
	e.drain()
	if c := e.lookup("maker-relay"); c.State != StateActive {
		t.Fatal(c)
	}
	if _, _, n := e.dns.counts(); n != 1 {
		t.Fatal(n)
	}
}

func TestActivatedNameIsNeverRecycled(t *testing.T) {
	e := newEnv(t)
	e.claim(e.a, "maker-relay")
	e.drain()
	c := e.lookup("maker-relay")
	if e.step() {
		t.Fatal("work for an active name before its binding expires")
	}
	if got, _ := e.reg.Availability("maker-relay"); got.Status != "taken" {
		t.Fatal(got)
	}
	if _, err := e.reg.Claim(e.request(e.b, "maker-relay")); !errors.Is(err, ErrConflict) {
		t.Fatal(err)
	}
	// Even after its binding expires and it is quarantined, nobody else gets it.
	e.clock.Advance(400 * 24 * time.Hour)
	e.drain()
	if got, _ := e.reg.Availability("maker-relay"); got.Status != "quarantined" {
		t.Fatal(got)
	}
	if _, err := e.reg.Claim(e.request(e.b, "maker-relay")); !errors.Is(err, ErrQuarantined) {
		t.Fatal(err)
	}
	if e.dns.lookup("maker-relay."+testZone) != nil {
		t.Fatal("expired name left in DNS")
	}
	// The schema refuses to treat an activated name as abandoned.
	if _, err := e.reg.db.Exec("UPDATE claims SET state='abandoned' WHERE id=?", c.ID); err == nil {
		t.Fatal("activated claim was abandoned")
	}
	tx, _ := e.reg.db.Begin()
	if err := abandon(tx, 0, c.ID, true, "test"); err == nil {
		t.Fatal("abandon accepted an active claim")
	}
	tx.Rollback()
	if got := e.lookup("maker-relay"); got.Owner != e.a.owner || got.State != StateQuarantined || got.ID != c.ID {
		t.Fatal(got)
	}
	if _, err := e.reg.db.Exec("UPDATE claims SET state='abandoned' WHERE id=?", c.ID); err == nil {
		t.Fatal("quarantined claim was abandoned")
	}
}

func TestOpenRejectsIncompleteConfig(t *testing.T) {
	e := newEnv(t)
	for _, cfg := range []Config{
		{Zone: testZone, Now: e.clock.Now, DNS: e.dns},
		{Zone: "example", Now: e.clock.Now, DNS: e.dns, Prober: e.net},
		{Zone: "Names.Example", Now: e.clock.Now, DNS: e.dns, Prober: e.net},
		{Zone: testZone, DNS: e.dns, Prober: e.net},
	} {
		if _, err := Open(e.path, cfg); !errors.Is(err, ErrConfig) {
			t.Errorf("%+v: %v", cfg, err)
		}
	}
}

// dnsMatchesRegistry checks the fake zone against the registry once work is
// quiet: an active name has exactly its addresses, any other label nothing.
func dnsMatchesRegistry(e *env, label string) {
	e.t.Helper()
	got := e.dns.lookup(label + "." + testZone)
	c, err := e.reg.Lookup(label)
	switch {
	case err == nil && c.State == StateActive:
		if !slices.Equal(got, c.Addresses) {
			e.t.Fatalf("DNS has %v, active owner has %v", got, c.Addresses)
		}
	case errors.Is(err, ErrNotFound) || err == nil:
		if got != nil {
			e.t.Fatalf("DNS has %v for a name that is not active (%+v)", got, c)
		}
	default:
		e.t.Fatal(err)
	}
}

// A provider call that is still in flight when its lease and the claim
// deadline pass must not land after cleanup or after a new owner publishes.
func TestLateProviderCallsCannotOutliveTheClaim(t *testing.T) {
	for _, call := range []string{"upsert", "delete"} {
		t.Run(call, func(t *testing.T) {
			e := newEnv(t)
			e.claim(e.a, "maker-relay")
			e.step() // verified
			if call == "delete" {
				e.step() // A's record is published
				e.clock.Advance(31 * time.Minute)
				e.step() // expired: cleanup is now due
				if c := e.lookup("maker-relay"); c.Step != StepCleanup {
					t.Fatalf("%+v", c)
				}
			}
			e.dns.setHold(true)
			done := make(chan error)
			go func() { _, err := e.reg.Step(context.Background()); done <- err }()
			<-e.dns.entered                   // A's call has started and is blocked
			e.clock.Advance(31 * time.Minute) // past the lease and any deadline
			e.dns.setHold(false)              // later calls run normally

			// Other workers and B act while A's call is still outstanding.
			e.settleDue()
			if _, err := e.reg.Claim(e.request(e.b, "maker-relay")); err == nil {
				e.settleDue()
			} else if !errors.Is(err, ErrBusy) {
				t.Fatalf("B during A's call: %v", err)
			}

			e.dns.release <- struct{}{} // A's delayed call lands now
			if err := <-done; err != nil {
				t.Fatal(err)
			}
			e.drain()
			dnsMatchesRegistry(e, "maker-relay")
			if _, err := e.reg.Lookup("maker-relay"); errors.Is(err, ErrNotFound) {
				e.claim(e.b, "maker-relay")
				e.drain()
			}
			c := e.lookup("maker-relay")
			if c.Owner != e.b.owner || c.State != StateActive {
				t.Fatalf("%+v", c)
			}
			dnsMatchesRegistry(e, "maker-relay")
		})
	}
}

// The zone is part of every signed claim. A database cannot be reopened for
// a different zone, and the refusal must not touch work or leases.
func TestOpenRefusesAnotherZone(t *testing.T) {
	e := newEnv(t)
	c := e.claim(e.a, "maker-relay")
	e.step() // verified, publication pending
	if _, ok, err := e.reg.lease(); err != nil || !ok {
		t.Fatal(ok, err) // leave a lease behind, as after a crash
	}
	if err := e.reg.Close(); err != nil {
		t.Fatal(err)
	}
	snapshot := func() string {
		db, err := sql.Open("sqlite3", "file:"+e.path+"?mode=ro")
		if err != nil {
			t.Fatal(err)
		}
		defer db.Close()
		var s string
		if err := db.QueryRow("SELECT group_concat(id||state||step||revision||attempts||next_attempt||coalesce(lease,'-'),'|') FROM claims").Scan(&s); err != nil {
			t.Fatal(err)
		}
		return s
	}
	before := snapshot()
	wrong := e.cfg
	wrong.Zone = "second.example"
	if r, err := Open(e.path, wrong); !errors.Is(err, ErrZone) {
		if err == nil {
			r.Close()
		}
		t.Fatalf("reopened under another zone: %v", err)
	}
	if after := snapshot(); after != before || !strings.Contains(before, "publish") {
		t.Fatalf("refused open changed work: %s -> %s", before, after)
	}
	if up, _, _ := e.dns.counts(); up != 0 {
		t.Fatal("DNS touched")
	}
	e.open() // the right zone recovers the same claim
	e.drain()
	got := e.lookup("maker-relay")
	if got.ID != c.ID || got.State != StateActive || !slices.Equal(e.dns.lookup("maker-relay."+testZone), e.a.addrs) {
		t.Fatalf("%+v", got)
	}
}

// Close must not succeed while a Step can still reach the provider. Otherwise
// a reopened writer cannot know about the call and a late write can land over
// the next owner's record. One registry is open at a time throughout.
func TestCloseCannotLeaveAProviderCallBehind(t *testing.T) {
	e := newEnv(t)
	e.claim(e.a, "maker-relay")
	e.step() // verified
	e.dns.setHold(true)
	first := e.reg
	done := make(chan error)
	go func() { _, err := first.Step(context.Background()); done <- err }()
	<-e.dns.entered // A's upsert is in flight
	e.clock.Advance(31 * time.Minute)
	e.dns.setHold(false)

	closeErr := first.Close()
	if closeErr == nil {
		// A successful Close hands the database to a new writer at once.
		e.open()
		e.drain()
		e.claim(e.b, "maker-relay")
		e.drain()
	} else {
		if !errors.Is(closeErr, ErrInProgress) {
			t.Fatalf("Close during Step: %v", closeErr)
		}
		// Still open and usable: a Step started now finds the label busy.
		if ok, err := first.Step(context.Background()); ok || err != nil {
			t.Fatal(ok, err)
		}
	}
	e.dns.release <- struct{}{}
	stepErr := <-done
	if closeErr != nil {
		if stepErr != nil {
			t.Fatal(stepErr)
		}
		if err := first.Close(); err != nil {
			t.Fatalf("Close after Step returned: %v", err)
		}
		if err := first.Close(); err != nil {
			t.Fatalf("second Close: %v", err)
		}
		if _, err := first.Step(context.Background()); !errors.Is(err, ErrClosed) {
			t.Fatalf("Step after Close: %v", err)
		}
		e.open() // recovery by the next writer
		e.drain()
		e.claim(e.b, "maker-relay")
		e.drain()
	}
	if up, _, _ := e.dns.counts(); up < 2 {
		t.Fatal("B was never published")
	}
	dnsMatchesRegistry(e, "maker-relay")
	if c := e.lookup("maker-relay"); c.Owner != e.b.owner || c.State != StateActive {
		t.Fatalf("%+v", c)
	}
}

// guardDNS fails the test if any provider call starts after Close succeeded.
type guardDNS struct {
	DNS
	t      *testing.T
	closed atomic.Bool
}

func (g *guardDNS) Upsert(ctx context.Context, name string, addrs []string) error {
	if g.closed.Load() {
		g.t.Error("provider upsert after a successful Close")
	}
	return g.DNS.Upsert(ctx, name, addrs)
}

func (g *guardDNS) Delete(ctx context.Context, name string) error {
	if g.closed.Load() {
		g.t.Error("provider delete after a successful Close")
	}
	return g.DNS.Delete(ctx, name)
}

// Workers keep starting Steps while Close is retried until it succeeds.
func TestCloseRacesStartingSteps(t *testing.T) {
	e := newEnv(t)
	labels := []string{"alpha-relay", "beta-relay", "gamma-relay", "delta-relay"}
	for _, l := range labels {
		e.claim(e.a, l)
	}
	g := &guardDNS{DNS: e.dns, t: t}
	if err := e.reg.Close(); err != nil {
		t.Fatal(err)
	}
	e.cfg.DNS = g
	e.open()
	reg := e.reg
	var wg sync.WaitGroup
	start := make(chan struct{})
	for i := 0; i < 4; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			<-start
			for {
				_, err := reg.Step(context.Background())
				if errors.Is(err, ErrClosed) {
					return
				}
				if err != nil {
					t.Error(err)
					return
				}
				runtime.Gosched()
			}
		}()
	}
	close(start)
	for {
		err := reg.Close()
		if err == nil {
			g.closed.Store(true)
			break
		}
		if !errors.Is(err, ErrInProgress) {
			t.Fatal(err)
		}
		runtime.Gosched()
	}
	wg.Wait()
	g.closed.Store(false)
	e.cfg.DNS = e.dns
	e.open() // the next writer finishes whatever was left
	e.drain()
	for _, l := range labels {
		if c := e.lookup(l); c.State != StateActive {
			t.Fatalf("%s: %+v", l, c)
		}
		dnsMatchesRegistry(e, l)
	}
}
