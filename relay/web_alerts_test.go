package main

import (
	"bytes"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"example.org/messenger/relay/push"
)

type alertTransport func(*http.Request) (*http.Response, error)

func (f alertTransport) RoundTrip(r *http.Request) (*http.Response, error) { return f(r) }

func TestWebAlertsLifecycle(t *testing.T) {
	dir := t.TempDir()
	owner, viewer := token(), token()
	now := time.Now()
	load := func() *spool {
		t.Helper()
		s, err := openSpool(dir, token())
		if err != nil {
			t.Fatal(err)
		}
		s.operators = []operator{{"owner", "owner", hash([]byte(owner))}, {"viewer", "viewer", hash([]byte(viewer))}}
		s.now = func() time.Time { return now }
		s.publicURL = "https://chat.example.org"
		if err = s.manage("Family", "manual"); err != nil {
			t.Fatal(err)
		}
		s.restoreWebAlerts(t.Context())
		return s
	}
	s := load()
	call := func(who string, cmd adminCommand, want int) string {
		t.Helper()
		body, _ := json.Marshal(cmd)
		r := httptest.NewRequest("POST", "/v3/admin", bytes.NewReader(body))
		r.Header.Set("Authorization", "Bearer "+who)
		r.Header.Set("Content-Type", "application/json")
		w := httptest.NewRecorder()
		s.managementOnly(w, r)
		if w.Code != want {
			t.Fatalf("%s got %d expected %d", cmd.Action, w.Code, want)
		}
		return w.Body.String()
	}
	var rev uint64
	cfg := adminCommand{Action: "enableWebPush", WebRevision: &rev, Email: "admin@example.org"}
	keyFile := filepath.Join(dir, "web-push.pem")
	s.publicURL = ""
	call(owner, cfg, 409)
	s.publicURL = "https://chat.example.org"
	call(viewer, cfg, 403)
	for _, addr := range []string{"", "wrong", "Example <user@example.org>", "user@example.org\nBCC: someone", "name@example"} {
		bad := cfg
		bad.Email = addr
		call(owner, bad, 400)
	}
	if present(keyFile) {
		t.Fatal("generated key without owner consent")
	}
	s.externalPush = true
	call(owner, cfg, 409)
	s.externalPush = false
	call(owner, cfg, 200)
	key := s.access.WebAlerts.PublicKey
	meta, err := os.Stat(keyFile)
	if err != nil || meta.Mode().Perm() != 0600 || len(key) != 87 {
		t.Fatal("private signing key")
	}
	call(owner, cfg, 409)
	rev++
	raw := call(viewer, adminCommand{Action: "status"}, 200)
	if strings.Contains(raw, cfg.Email) || strings.Contains(raw, key) {
		t.Fatal("viewer sees settings")
	}
	path := s.access.path
	s.access.path = dir // a failed registry commit must keep the active service
	off := adminCommand{Action: "disableWebPush", WebRevision: &rev}
	call(owner, off, 503)
	s.access.path = path
	if s.push.service.PublicKey() != key {
		t.Fatal("lost service on failed write")
	}
	test := adminCommand{Action: "testWebPush", WebRevision: &rev}
	for _, endpoint := range []string{"https://notallowed.example.org/abc", "http://fcm.googleapis.com/fcm/send/y", "https://fcm.googleapis.com.evil.example/fcm/send/y", "https://jmt17.google.com.evil.example/fcm/send/y", "https://jmt18.google.com/fcm/send/y", "https://127.0.0.1/x"} {
		test.Endpoint = endpoint
		call(owner, test, 409)
	}
	// Chromium 156 issues jmt17 endpoints. Existing Google subscriptions must also work.
	for _, host := range []string{"fcm.googleapis.com", "jmt17.google.com"} {
		if !s.push.service.Valid(push.Target{Provider: "web", Token: "https://" + host + "/fcm/send/only-for-this-test"}) {
			t.Fatalf("valid Chromium endpoint rejected for %s", host)
		}
	}
	test.Endpoint = "https://web.push.apple.com/only-for-this-test"
	call(viewer, test, 403)
	// Exercise the real gateway and signed HTTP request, without external traffic.
	old := http.DefaultTransport
	defer func() { http.DefaultTransport = old }()
	status, requests := 201, 0
	http.DefaultTransport = alertTransport(func(r *http.Request) (*http.Response, error) {
		requests++
		if r.Method != "POST" || r.URL.String() != test.Endpoint || r.Body != nil || !strings.HasSuffix(r.Header.Get("Authorization"), ", k="+key) {
			t.Fatal("unexpected web push request")
		}
		if requests <= 2 && (r.Header.Get("Urgency") != "high" || r.Header.Get("Topic") != "") {
			t.Fatal("test should be immediate and ungrouped")
		}
		if requests > 2 && (r.Header.Get("Urgency") != "normal" || r.Header.Get("Topic") == "") {
			t.Fatal("member wake should still coalesce")
		}
		return &http.Response{StatusCode: status, Body: io.NopCloser(strings.NewReader(`{"reason":"ServiceUnavailable","path":"only-for-this-test"}`))}, nil
	})
	call(owner, test, 200)
	call(owner, test, 429)
	now = now.Add(31 * time.Second)
	status = 503
	failure := call(owner, test, 502)
	if !strings.Contains(failure, "ServiceUnavailable") || !strings.Contains(failure, `"status":503`) || strings.Contains(failure, "only-for-this-test") {
		t.Fatal("incorrect test diagnostics")
	}
	if requests != 2 || s.push.web.Tests != 2 || s.push.web.TestAccepted != 1 || len(s.access.Push) != 0 {
		t.Fatal("test quota, stats or persisted endpoint")
	}
	id := token()
	s.access.Devices[id] = member{State: "active"}
	s.access.Push[id] = push.Lease{Target: push.Target{Provider: "web", Token: test.Endpoint}, Until: now.Unix() + 600}
	status = 201
	s.deliverHint(t.Context(), id)
	status = 503
	s.deliverHint(t.Context(), id)
	if s.push.web.Accepted != 1 || s.push.web.Failed != 1 || len(s.access.Push) != 1 {
		t.Fatal("attempt counters")
	}
	if strings.Contains(call(owner, adminCommand{Action: "status"}, 200), "only-for-this-test") {
		t.Fatal("exposed endpoint")
	}
	call(owner, off, 200)
	rev++
	s.deliverHint(t.Context(), id)
	if requests != 4 || len(s.pushProviders()) != 0 {
		t.Fatal("sent despite pause")
	}
	s = load()
	if len(s.pushProviders()) != 0 {
		t.Fatal("pause lost after restart")
	}
	cfg.Email = "new@example.org"
	call(owner, cfg, 200)
	rev++
	s = load()
	if s.push.service.PublicKey() != key || s.access.WebAlerts.Contact != cfg.Email {
		t.Fatal("key or contact changed on restart")
	}
	status = 410
	s.deliverHint(t.Context(), id)
	if requests != 5 || s.push.web.Retired != 1 || len(s.access.Push) != 0 {
		t.Fatal("expired subscription")
	}
	if err = os.Rename(keyFile, keyFile+".saved"); err != nil {
		t.Fatal(err)
	}
	s = load()
	if s.webControl() != "repair" || present(keyFile) || len(s.pushProviders()) > 0 {
		t.Fatal("silent key replacement")
	}
	call(owner, cfg, 503)
	if err = os.Rename(keyFile+".saved", keyFile); err != nil {
		t.Fatal(err)
	}
	call(owner, cfg, 200)
	if s.push.service.PublicKey() != key {
		t.Fatal("key repair")
	}
}
