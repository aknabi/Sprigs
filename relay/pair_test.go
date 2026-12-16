package main

import (
	"bytes"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
	"time"
)

func TestInvitation(t *testing.T) {
	dir, admin := t.TempDir(), token()
	s, _ := openSpool(dir, admin)
	a, b, c := token(), token(), token()
	code := "ABCD2345EFGH"
	request := func(action, key string, want int) string {
		req := httptest.NewRequest("POST", "/v2/"+action, nil)
		req.Header.Set("Authorization", "Bearer "+key)
		req.Header.Set("X-Invitation", code)
		w := httptest.NewRecorder()
		s.ServeHTTP(w, req)
		if w.Code != want {
			t.Fatalf("%s got %d expected %d", action, w.Code, want)
		}
		return w.Body.String()
	}
	request("invite", a, 403)
	s.invites = true
	checkStatus := func(key, want string) {
		t.Helper()
		if got := request("invitation-status", key, 200); got != want {
			t.Fatalf("got %q, want %q", got, want)
		}
	}
	first := request("invite", a, 200)
	checkStatus(a, "waiting")
	checkStatus(b, "expired")
	request("join", a, 404)
	request("invite", c, 409)
	second := request("join", b, 200)
	request("join", c, 404)
	request("cancel", a, 409)
	checkStatus(a, "claimed")
	s.db.Close()
	s, _ = openSpool(dir, admin)
	s.invites = true
	if request("join", b, 200) != second || request("invite", a, 200) != first {
		t.Fatal("unstable retry")
	}
	x, y := strings.Split(first, "."), strings.Split(second, ".")
	if x[1] != y[3] || x[3] != y[1] || x[2] == y[2] || x[4] == y[4] {
		t.Fatal("scopes")
	}
	data, _ := os.ReadFile(s.file)
	for _, secret := range []string{code, a, b, x[2], x[4], y[2], y[4]} {
		if bytes.Contains(data, []byte(secret)) {
			t.Fatal("stored raw secret")
		}
	}
	code = "ABCD2345EFGK"
	request("invite", a, 200)
	request("cancel", b, 404)
	request("cancel", a, 204)
	request("join", b, 404)
	code = "ABCD2345EFGJ"
	request("invite", a, 200)
	s.now = func() time.Time { return time.Now().Add(16 * time.Minute) }
	request("join", b, 404)
	checkStatus(a, "expired")
	code = "ABCD2345EFGH"
	checkStatus(a, "claimed")
	if len(s.slots) != 2 {
		t.Fatal("orphaned invitation")
	}
}
