package main

import (
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"example.org/messenger/relay/push"
)

func TestPushLeaseExpiryRevocationAndRestart(t *testing.T) {
	dir := t.TempDir()
	now := time.Now()
	admin := token()
	g, err := push.New(push.Config{Simulated: true})
	if err != nil {
		t.Fatal(err)
	}
	open := func() *spool {
		s, err := openSpool(dir, admin)
		if err != nil {
			t.Fatal(err)
		}
		s.now = func() time.Time { return now }
		if err = s.manage("Test", "open"); err != nil {
			t.Fatal(err)
		}
		s.enablePush(g, t.Context())
		return s
	}
	s := open()
	key, id := token(), token()
	s.access.Devices[id] = member{State: "active"}
	leaseKey := hash([]byte(key))
	session := func() { s.access.sessions[leaseKey] = lease{ID: id, Until: now.Unix() + 600} }
	session()
	request := func(body string) int {
		r := httptest.NewRequest("POST", "/v3/push", strings.NewReader(body))
		r.Header.Set("X-Device", key)
		w := httptest.NewRecorder()
		s.ServeHTTP(w, r)
		return w.Code
	}
	endpoint := token()
	data := "{\"provider\":\"simulated\",\"token\":\"" + endpoint + "\"}"
	if request(data+"{}") != 400 || request(strings.Replace(data, "{", "{\"body\":\"hi\",", 1)) != 400 || request(data) != 204 {
		t.Fatal("strict registration")
	}
	s = open()
	if s.access.Push[id].Token != endpoint {
		t.Fatal("lost after restart")
	}
	if request(data) != 401 {
		t.Fatal("accepted old session")
	}
	now = now.Add(7 * 24 * time.Hour)
	if err = s.maintenance(); err != nil || len(s.access.Push) != 0 {
		t.Fatal("expired registration", err)
	}
	session()
	if request(data) != 204 {
		t.Fatal("renewal")
	}
	cmd := "{\"action\":\"suspend\",\"id\":\"" + id + "\"}"
	r := httptest.NewRequest("POST", "/v3/admin", strings.NewReader(cmd))
	r.Header.Set("Content-Type", "application/json")
	r.Header.Set("Authorization", "Bearer "+admin)
	w := httptest.NewRecorder()
	s.ServeHTTP(w, r)
	if w.Code != 200 || len(s.access.Push) > 0 || request(data) != 401 {
		t.Fatal("suspended device", w.Code)
	}
}
