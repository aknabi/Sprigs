package main

import (
	"encoding/json"
	"net/http/httptest"
	"slices"
	"strings"
	"testing"

	"example.org/messenger/relay/push"
)

func TestCapabilitiesDescribeOnlyConfiguredDeliveryAndLivePeers(t *testing.T) {
	s, err := openSpool(t.TempDir(), token())
	if err != nil {
		t.Fatal(err)
	}
	if err = s.manage("Sample", "invite"); err != nil {
		t.Fatal(err)
	}
	read := func() capabilities {
		t.Helper()
		w := httptest.NewRecorder()
		s.ServeHTTP(w, httptest.NewRequest("GET", "/v3/capabilities", nil))
		var c capabilities
		if w.Code != 200 || w.Header().Get("Cache-Control") != "no-store" ||
			json.Unmarshal(w.Body.Bytes(), &c) != nil || c.Chat != "same-relay" ||
			c.Peers == nil || c.Push == nil || strings.Contains(w.Body.String(), "secret") {
			t.Fatal(w.Code, w.Body.String())
		}
		return c
	}
	if c := read(); len(c.Push) != 0 || len(c.Peers) != 0 {
		t.Fatal(c)
	}
	if len(s.access.challenges) != 0 {
		t.Fatal("check allocated an enrollment")
	}
	for _, request := range [][2]string{{"GET", "?handle=petra"}, {"POST", ""}} {
		w := httptest.NewRecorder()
		s.ServeHTTP(w, httptest.NewRequest(request[0], "/v3/capabilities"+request[1], nil))
		if w.Code != 400 {
			t.Fatal(w.Code)
		}
	}
	g, err := push.New(push.Config{Forward: "https://secret.test/wake", Secret: token(), Providers: []string{"unified", "apns"}})
	if err != nil {
		t.Fatal(err)
	}
	s.enablePush(g, t.Context())
	now := int64(100)
	p := delegation{Expires: 150, Nodes: map[string]string{"a": "https://self.test", "b": "https://two.test", "c": "https://one.test"}}
	s.names = &nameDirectory{shared: true, self: "a", trusted: trustChain{{Policy: p}}, now: func() int64 { return now },
		snapshot: nameSnapshot{Book: nameBook{Sequence: 1, Policy: p.id(), Issued: 90, Until: 140}}}
	if c := read(); c.Directory != "shared" || !slices.Equal(c.Peers, []string{"https://one.test", "https://two.test"}) || !slices.Equal(c.Push, []string{"apns", "unified"}) {
		t.Fatal(c)
	}
	now = 140
	if c := read(); c.Directory != "stale" || len(c.Peers) != 0 {
		t.Fatal(c)
	}
}
