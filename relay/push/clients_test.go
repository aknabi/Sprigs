package push

import (
	"crypto/sha256"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestIndependentGatewayClients(t *testing.T) {
	first, second := strings.Repeat("a", 32), strings.Repeat("b", 32)
	digest := func(s string) string { return fmt.Sprintf("%x", sha256.Sum256([]byte(s))) }
	a := Client{"club", digest(first), []string{"unified"}}
	b := Client{"friends", digest(second), []string{"unified"}}
	config := Config{Clients: []Client{a, b}, UnifiedHosts: []string{"test.example"}}
	gateway, err := New(config)
	if err != nil {
		t.Fatal(err)
	}
	calls := 0
	gateway.client.Transport = transport(func(r *http.Request) (*http.Response, error) {
		calls++
		return &http.Response{StatusCode: 204, Body: http.NoBody}, nil
	})
	h, err := gateway.Handler()
	if err != nil {
		t.Fatal(err)
	}
	call := func(who string, want int) {
		t.Helper()
		r := httptest.NewRequest("POST", "/wake", strings.NewReader(`{"provider":"unified","token":"https://test.example/id"}`))
		r.Header.Set("Authorization", "Bearer "+who)
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		if w.Code != want {
			t.Fatalf("got %d want %d", w.Code, want)
		}
	}
	call(first, 204)
	call(second, 204)
	gateway.cfg.Clients = []Client{b}
	h, err = gateway.Handler()
	if err != nil {
		t.Fatal(err)
	}
	call(first, 403)
	call(second, 204)
	if calls != 3 {
		t.Fatal("delivery count")
	}
	for _, bad := range [][]Client{{a, a}, {a, {Name: "other", Digest: a.Digest, Providers: b.Providers}}, {{Name: "club", Digest: a.Digest, Providers: []string{"web"}}}} {
		config.Clients = bad
		if _, err = New(config); err == nil {
			t.Fatal("invalid grant accepted")
		}
	}
	x, y := grant{}, grant{}
	now := time.Unix(60, 0)
	for n := 0; n < 240; n++ {
		if !x.enter(now) {
			t.Fatal(n)
		}
		x.leave()
	}
	if x.enter(now) || !y.enter(now) || !x.enter(now.Add(time.Minute)) {
		t.Fatal("independent windows")
	}
}
