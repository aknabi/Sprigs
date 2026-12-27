package main

import (
	"bytes"
	"context"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
	"time"
)

func TestFederationBoundPairAndReceipts(t *testing.T) {
	s, err := openSpool(t.TempDir(), token())
	if err != nil {
		t.Fatal(err)
	}
	if err = s.manage("Friends", "open"); err != nil {
		t.Fatal(err)
	}
	s.invites = true
	now := time.Now().Unix()
	alice, petra, outsider := offlineKey(t), offlineKey(t), offlineKey(t)
	a, b := publicName(alice), publicName(petra)
	net := delegation{Network: token(), Expires: now + 3600, Federation: true, Nodes: map[string]string{a: "https://a.example", b: "https://b.example"}}
	d := &nameDirectory{shared: true, self: b, key: petra, trusted: trustChain{{Policy: net}}, now: func() int64 { return now }}
	s.names = d
	s.federation = &federation{incoming: make(chan struct{}, 4), wake: make(chan struct{}, 1)}
	s.access.Devices["local"] = member{State: "active"}
	claim := transit{Policy: net.id(), From: a, To: b, Slot: strings.Repeat("a", 32), Other: strings.Repeat("b", 32), Account: token(), Nonce: token(), Until: now + 45}
	s.slots[claim.Slot] = &slot{ReadID: "local", Remote: &remoteRoute{Network: net.Network, Node: a, Other: claim.Other, Account: claim.Account}, Pair: &pairInfo{Creator: "local", Other: claim.Other, Expiry: now + 900}}
	deliver := func(m transit, body []byte, want int) {
		t.Helper()
		req := httptest.NewRequest("POST", "/federation/v1/forward", bytes.NewReader(body))
		req.Header.Set("Content-Type", "application/octet-stream")
		req.Header.Set("Sprigs-Transit", name64.EncodeToString(marshal(m)))
		signer := alice
		if m.From == publicName(outsider) {
			signer = outsider
		}
		req.Header.Set("Sprigs-Proof", nameSign(signer, "transit", m))
		w := httptest.NewRecorder()
		s.ServeHTTP(w, req)
		if w.Code != want {
			t.Fatalf("expected %d, received %d", want, w.Code)
		}
		if want == 200 && !nameVerify(b, "transit-receipt", m.receipt(200), w.Header().Get("Sprigs-Receipt")) {
			t.Fatal("missing proof of delivery")
		}
	}
	data := []byte("sealed")
	msg := claim
	msg.ID, msg.Digest, msg.Expires, msg.Length = strings.Repeat("d", 32), hash(data), now+300, len(data)
	deliver(msg, data, 403)
	deliver(claim, nil, 200)
	deliver(claim, nil, 200)
	for _, change := range []func(*transit){
		func(m *transit) { m.Account = token() },
		func(m *transit) { m.From = publicName(outsider) },
		func(m *transit) { m.To = a },
		func(m *transit) { m.From = token() },
		func(m *transit) { m.Policy = token() },
		func(m *transit) { m.Other = strings.Repeat("c", 32) },
		func(m *transit) { m.Until = now - 1 },
		func(m *transit) { m.Expires = now - 1 },
	} {
		bad := msg
		change(&bad)
		deliver(bad, data, 403)
	}
	deliver(msg, []byte("forged"), 400)
	media := bytes.Repeat([]byte{9}, 150)
	msg.Media = hash(media)
	deliver(msg, append(bytes.Clone(data), bytes.Repeat([]byte{5}, 150)...), 400)
	body := append(bytes.Clone(data), media...)
	for _, state := range []string{"suspended", "revoked"} {
		s.access.Devices["local"] = member{State: state}
		deliver(msg, body, 404)
	}
	s.access.Devices["local"] = member{State: "active"}
	for _, policy := range []delegation{{Network: net.Network, Nodes: net.Nodes, Expires: net.Expires}, {Network: net.Network, Nodes: net.Nodes, Federation: true, Expires: now}} {
		d.trusted[0].Policy = policy
		bad := msg
		bad.Policy = policy.id()
		deliver(bad, body, 403)
	}
	d.trusted[0].Policy = net
	deliver(msg, body, 200)
	deliver(msg, body, 200)
	records := s.slots[msg.Slot].Messages
	if len(records) != 1 || records[0].Until != msg.Expires || !bytes.Equal(records[0].Bytes, data) {
		t.Fatal("retry or expiry mismatch")
	}
	if saved, err := os.ReadFile(s.mediaPath(msg.Media)); err != nil || !bytes.Equal(saved, media) {
		t.Fatal("missing media")
	}
	records[0].Bytes = nil // An acknowledgement releases the payload, retaining the retry marker.
	deliver(msg, body, 200)
	if len(s.slots[msg.Slot].Messages) != 1 || len(records[0].Bytes) != 0 {
		t.Fatal("duplicate revived an acknowledged record")
	}
	media[0]++
	msg.Media = hash(media)
	deliver(msg, append(bytes.Clone(data), media...), 409)
	if _, err := os.Stat(s.mediaPath(msg.Media)); !os.IsNotExist(err) {
		t.Fatal("conflicting retry stored another attachment")
	}

	// A plain HTTP success cannot retire a queued message.
	fake := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { w.WriteHeader(200) }))
	defer fake.Close()
	net.Nodes[a] = fake.URL
	d.client = fake.Client()
	if got := s.postRemote(context.Background(), "local", claim.Other, remoteRoute{Network: net.Network, Node: a, Other: claim.Slot}, record{ID: msg.ID, Digest: hash(data), Bytes: data, Until: now + 300}); got != 503 {
		t.Fatalf("unverified receipt accepted: %d", got)
	}
}

func TestFederationRequiresSignedOptIn(t *testing.T) {
	dir := t.TempDir()
	signer, err := keyFile(dir+"/root", true)
	if err != nil {
		t.Fatal(err)
	}
	pub := publicName(offlineKey(t))
	cli := func(args ...string) {
		t.Helper()
		if err := directoryCLI(args); err != nil {
			t.Fatal(err)
		}
	}
	prior := dir + "/v1"
	cli("create", "-file", prior, "-nodes", pub+"=https://relay.example", "-primary", pub, "-roots", publicName(signer))
	for _, step := range []struct {
		out   string
		flags []string
		want  bool
	}{
		{prior, nil, false},
		{dir + "/v2", []string{"-federation"}, true},
		{dir + "/v3", nil, true},
		{dir + "/v4", []string{"-federation=false"}, false},
	} {
		if step.out != prior {
			cli(append([]string{"update", "-file", prior, "-out", step.out}, step.flags...)...)
		}
		cli("sign", "-file", step.out, "-key", dir+"/root")
		var chain trustChain
		if err := nameFile(step.out, &chain); err != nil || chain.check(nil) != nil || chain.current().Federation != step.want {
			t.Fatalf("invalid policy at %s", step.out)
		}
		if !step.want && bytes.Contains(marshal(chain.current()), []byte("federation")) {
			t.Fatal("disabled policy changed legacy signing format")
		}
		chain[len(chain)-1].Policy.Federation = !step.want
		if chain.check(nil) == nil {
			t.Fatal("unsigned federation change accepted")
		}
		prior = step.out
	}
}
