package main

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestPeerBudgetsAndRecovery(t *testing.T) {
	var c peerControls
	ctx := context.Background()
	const now int64 = 120
	start := func(home string, kind lane, n, at int64, want int) *peerLease {
		t.Helper()
		lease, status := c.begin(ctx, home, "https://"+home, kind, n, at)
		if status != want {
			t.Fatalf("%s at %d got %d want %d", home, at, status, want)
		}
		return lease
	}
	a := start("a", incomingMail, 100, now, 200)
	b := start("a", incomingMail, 10, now, 200)
	start("a", incomingMail, 1, now, 429)
	start("b", incomingMail, 1, now, 200).finish(now, false, false)
	a.finish(now, false, false)
	b.finish(now, false, false)
	start("a", incomingMail, maxPeerBytes, now, 429)
	start("a", incomingMail, maxPeerBytes, now+60, 200).finish(now, false, false)
	for i := 0; i < laneLimits[incomingDirectory]; i++ {
		start("a", incomingDirectory, 0, now+60, 200).finish(now, false, false)
	}
	start("a", incomingDirectory, 0, now+60, 429)
	start("b", incomingDirectory, 0, now+60, 200).finish(now, false, false)
	for i := 0; i < tripFailures; i++ {
		start("a", outgoingMail, 0, now+60, 200).finish(now+60, true, false)
	}
	start("a", outgoingMail, 0, now+61, 503)
	if c.canSchedule("a", "https://a", now+61) {
		t.Fatal("unreachable peer took a worker")
	}
	start("b", outgoingMail, 0, now+61, 200).finish(now+61, true, true)
	probe := start("a", outgoingMail, 0, now+90, 200)
	start("a", outgoingMail, 0, now+90, 503)
	probe.finish(now+90, true, false)
	start("a", outgoingMail, 0, now+91, 503)
	start("a", outgoingMail, 0, now+120, 200).finish(now+120, true, true)
	if !c.canSchedule("a", "https://a", now+120) {
		t.Fatal("failed to restore a healthy peer")
	}
	lease := start("a", outgoingDirectory, 0, now+120, 200)
	c.install(map[string]string{"a": "https://a"})
	if lease.ctx.Err() == nil || !c.blocked("replacement", "https://a") || !c.blocked("a", "https://new") {
		t.Fatal("pause did not cover in-flight work, the key and its address")
	}
	lease.finish(now+120, false, false)
	for kind := lane(0); kind < laneCount; kind++ {
		start("a", kind, 0, now+120, 403)
	}
	c.install(nil)
	start("a", outgoingMail, 0, now+120, 200).finish(now+120, true, true)
}

func TestRoundRobinBetweenHomesAndMailboxes(t *testing.T) {
	var order dispatchOrder
	waiting := func() map[string][]attempt {
		jobs := map[string][]attempt{}
		for _, home := range []string{"a", "b", "c", "d", "e"} {
			for _, slot := range []string{"3", "1", "2"} {
				jobs[home] = append(jobs[home], attempt{slot: home + slot, route: remoteRoute{Node: home}})
			}
		}
		return jobs
	}
	var sequence []string
	for i := 0; i < 3; i++ {
		batch := order.take(waiting(), 4)
		for _, job := range batch {
			sequence = append(sequence, job.slot)
			order.running[job.route.Node]--
		}
	}
	if strings.Join(sequence, " ") != "a1 b1 c1 d1 e1 a2 b2 c2 d2 e2 a3 b3" {
		t.Fatal(sequence)
	}
	only := map[string][]attempt{"a": waiting()["a"]}
	if len(order.take(only, 4)) != maxPeerWorkers || len(order.take(only, 4)) != 0 {
		t.Fatal("one home monopolized workers")
	}
}

func TestOwnerPauseSurvivesRestart(t *testing.T) {
	dir := t.TempDir()
	owner, viewer, admin := token(), token(), token()
	local, peer := token(), token()
	policy := delegation{Network: token(), Nodes: map[string]string{local: "https://local.example", peer: "https://peer.example"}, Primary: peer, Federation: true, Expires: time.Now().Unix() + 3600}
	open := func() *spool {
		s, err := openSpool(dir, admin)
		if err != nil {
			t.Fatal(err)
		}
		s.operators = []operator{{"lee", "owner", hash([]byte(owner))}, {"pat", "viewer", hash([]byte(viewer))}}
		s.names = &nameDirectory{shared: true, self: local, now: func() int64 { return s.now().Unix() }, trusted: trustChain{{Policy: policy}}}
		s.names.snapshot.Book = nameBook{Sequence: 1, Until: policy.Expires, Policy: policy.id()}
		if err = s.manage("Trial", "invite"); err != nil {
			t.Fatal(err)
		}
		return s
	}
	s := open()
	call := func(who, action, key, revision string, want int) {
		t.Helper()
		request := adminCommand{Action: action, ID: key, PeerRevision: revision}
		r := httptest.NewRequest("POST", "/v3/admin", bytes.NewReader(marshal(request)))
		r.Header.Set("Authorization", "Bearer "+who)
		r.Header.Set("Content-Type", "application/json")
		w := httptest.NewRecorder()
		s.managementOnly(w, r)
		if w.Code != want {
			t.Fatalf("%s: got %d want %d", action, w.Code, want)
		}
	}
	first := peerRevision(policy, s.access.registry)
	call(viewer, "pausePeer", peer, first, 403)
	call(owner, "pausePeer", local, first, 409)
	call(owner, "pausePeer", token(), first, 409)
	path := s.access.path
	s.access.path = dir
	call(owner, "pausePeer", peer, first, 503)
	s.access.path = path
	if len(s.access.Events) != 0 || s.names.peers.blocked(peer, policy.Nodes[peer]) {
		t.Fatal("failed change took effect")
	}
	call(owner, "pausePeer", peer, first, 200)
	s = open()
	if s.names.live() || s.names.authorizes(remoteRoute{Network: policy.Network, Node: peer}, "") {
		t.Fatal("paused writer still trusted")
	}
	if s.names.forward(context.Background(), peer, "claim", token(), nil) == 200 {
		t.Fatal("contacted paused directory")
	}
	call(owner, "resumePeer", peer, first, 409)
	second := peerRevision(policy, s.access.registry)
	call(viewer, "resumePeer", peer, second, 403)
	call(owner, "resumePeer", peer, second, 200)
	s = open()
	if !s.names.live() || len(s.access.Events) != 2 || s.access.Events[0].Actor != "lee" {
		t.Fatal("recovery or audit failed")
	}
	call(owner, "pausePeer", peer, first, 409)
}

func TestIndependentStorageAndTransferReserves(t *testing.T) {
	dir, secret, peer := t.TempDir(), token(), token()
	open := func() *spool {
		s, err := openSpool(dir, secret)
		if err != nil {
			t.Fatal(err)
		}
		s.names = &nameDirectory{}
		if err = s.manage("Test", "open"); err != nil {
			t.Fatal(err)
		}
		return s
	}
	s := open()
	box := &slot{Remote: &remoteRoute{Node: peer}}
	packet := make([]byte, maxBytes)
	for i := 0; i < 128; i++ {
		box.Messages = append(box.Messages, record{Bytes: packet})
	}
	s.slots["remote"] = box
	if s.queueFits(box, 1) || !s.queueFits(&slot{}, 1) || !s.queueFits(&slot{Remote: &remoteRoute{Node: token()}}, 1) {
		t.Fatal("incorrect queue isolation")
	}
	data := bytes.Repeat([]byte{9}, 50)
	if s.saveMediaLocked(hash(data), data, peer) != 201 {
		t.Fatal("media write")
	}
	s = open()
	inv, err := s.mediaUsage(false)
	if err != nil || inv.peers[peer].bytes != 50 {
		t.Fatal("file ownership lost")
	}
	if s.saveMediaLocked(hash(data), data, token()) != 204 {
		t.Fatal("shared file duplicate")
	}
	if err = os.Truncate(s.mediaPath(hash(data)), mediaCapacity/8); err != nil {
		t.Fatal(err)
	}
	data[0]++
	if s.saveMediaLocked(hash(data), data, peer) != 429 || s.saveMediaLocked(hash(data), data, "") != 201 {
		t.Fatal("local media reserve")
	}
	now := time.Now().UTC()
	budget, err := openBudget(dir, 4)
	if err != nil || budget.reserveFor(now, 2<<20, peer) != 200 {
		t.Fatal("transfer")
	}
	budget, err = openBudget(dir, 4)
	if err != nil || budget.reserveFor(now, 1, peer) != 429 || budget.reserveFor(now, 1<<20, token()) != 200 || budget.reserveFor(now, 1, token()) != 429 || budget.reserve(now, 1<<20) != 200 {
		t.Fatal("monthly shares")
	}
	if budget.reserveFor(now.AddDate(0, 1, 0), 1, peer) != 200 {
		t.Fatal("month did not roll over")
	}
}

func TestIngressAndSnapshotBounds(t *testing.T) {
	var gate requestGate
	p := requestPolicy{1, 1}
	if !gate.enter("127.0.0.1:42", 100, p) || gate.enter("127.0.0.2:40", 100, p) {
		t.Fatal("concurrency")
	}
	gate.leave()
	if gate.enter("127.0.0.1:43", 100, p) || !gate.enter("127.0.0.1:44", 120, p) {
		t.Fatal("window")
	}
	var i ingress
	i.gates[mediaIO].active = classPolicy[mediaIO].concurrency
	handler := i.wrap(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { w.WriteHeader(204) }), false)
	for path, want := range map[string]int{"/v3/media/example": 429, "/v3/wait": 204, "/v3/nonce": 204, "/v3/admin": 204, "/v1/envelopes": 204} {
		w := httptest.NewRecorder()
		handler.ServeHTTP(w, httptest.NewRequest("GET", path, nil))
		if w.Code != want {
			t.Fatalf("class %s got %d", path, w.Code)
		}
	}
	now := int64(100)
	d := nameDirectory{now: func() int64 { return now }}
	if !d.reserveSnapshot(128<<20) || d.reserveSnapshot(1) {
		t.Fatal("snapshot allowance")
	}
	now += 60
	if !d.reserveSnapshot(1) {
		t.Fatal("snapshot did not resume")
	}
}

func TestSignedPeerRemoval(t *testing.T) {
	dir := t.TempDir()
	key, old, next := filepath.Join(dir, "custodian"), filepath.Join(dir, "old"), filepath.Join(dir, "new")
	root, err := keyFile(key, true)
	if err != nil {
		t.Fatal(err)
	}
	primary, peer := token(), token()
	run := func(args ...string) {
		t.Helper()
		if err := directoryCLI(args); err != nil {
			t.Fatal(err)
		}
	}
	run("create", "-file", old, "-federation", "-nodes", primary+"=https://one.example,"+peer+"=https://two.example", "-primary", primary, "-roots", publicName(root))
	run("sign", "-file", old, "-key", key)
	if directoryCLI([]string{"update", "-file", old, "-out", next, "-remove-node", primary}) == nil {
		t.Fatal("removed writer without succession")
	}
	run("update", "-file", old, "-out", next, "-remove-node", peer)
	var chain trustChain
	if nameFile(next, &chain) != nil || chain.check(nil) == nil {
		t.Fatal("unsigned removal")
	}
	run("sign", "-file", next, "-key", key)
	if nameFile(next, &chain) != nil || chain.check(nil) != nil || chain.current().Nodes[peer] != "" || chain[0].Policy.Nodes[peer] == "" || !chain.current().Federation {
		t.Fatal("removal changed history")
	}
	b, _ := json.Marshal(chain.current())
	if bytes.Contains(b, []byte(peer)) {
		t.Fatal("removed key in current policy")
	}
}

func TestSnapshotMeterPersistsAndAllowsCachedReads(t *testing.T) {
	dir := t.TempDir()
	now := time.Date(2026, 1, 31, 23, 55, 0, 0, time.UTC).Unix()
	home := token()
	p := delegation{Network: token(), Primary: home, Nodes: map[string]string{home: "https://test.example"}, Expires: now + 3600}
	d := nameDirectory{shared: true, self: home, now: func() int64 { return now }, trusted: trustChain{{Policy: p}}}
	d.snapshot = nameSnapshot{Signature: "snapshot", Book: nameBook{Sequence: 1, Until: p.Expires, Policy: p.id()}}
	d.encoded = bytes.Repeat([]byte{1}, 1<<19)
	check := func(tag string, want int) {
		t.Helper()
		var err error
		d.snapshotBudget, err = openTransferBudget(dir, "snapshot-transfer.json", 1)
		if err != nil {
			t.Fatal(err)
		}
		r := httptest.NewRequest("GET", "/directory/v1/snapshot", nil)
		r.Header.Set("If-None-Match", tag)
		w := httptest.NewRecorder()
		d.public(w, r)
		if w.Code != want || want != 200 && w.Body.Len() > 0 {
			t.Fatalf("expected %d, received %d", want, w.Code)
		}
	}
	check("", 200)
	check("", 200)
	check("", 429)
	check(`"snapshot"`, 304)
	now += 600
	check("", 200)
}
