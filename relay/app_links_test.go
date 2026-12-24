package main

import (
	"encoding/json"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestInvitationLinksAndAppAssociation(t *testing.T) {
	s, err := openSpool(t.TempDir(), token())
	if err != nil {
		t.Fatal(err)
	}
	if err = s.manage("Friends", "open"); err != nil {
		t.Fatal(err)
	}
	get := func(path string, want int) *httptest.ResponseRecorder {
		t.Helper()
		w := httptest.NewRecorder()
		s.ServeHTTP(w, httptest.NewRequest("GET", path, nil))
		if w.Code != want {
			t.Fatal(path, w.Code)
		}
		return w
	}
	page := get(invitePath, 200)
	if !strings.Contains(page.Body.String(), `src="invite-link.js"`) || page.Header().Get("Referrer-Policy") != "no-referrer" ||
		page.Header().Get("Cache-Control") != "no-store" || !strings.Contains(page.Header().Get("Content-Security-Policy"), "frame-ancestors 'none'") {
		t.Fatal("unsafe invitation page")
	}
	apple, android := "/.well-known/apple-app-site-association", "/.well-known/assetlinks.json"
	get(apple, 404)
	get(android, 404)
	path := filepath.Join(t.TempDir(), "app-links.json")
	print := strings.TrimSuffix(strings.Repeat("AB:", 32), ":")
	write := func(text string) {
		if err := os.WriteFile(path, []byte(text), 0600); err != nil {
			t.Fatal(err)
		}
	}
	for _, bad := range []string{`{}`, `{"apple":["*"]}`, `{"android":[{"package":"org.example.app","fingerprints":[]}]}`,
		`{"android":[{"package":"org.example.app","fingerprints":["AB"]}]}`, `{"apple":["ABCDE12345.org.example.app"],"extra":1}`,
		`{"apple":["ABCDE12345.org.example.app"]}{"apple":["ABCDE12345.org.example.other"]}`, `{"apple":["ABCDE12345.org.example.app"]} x`} {
		write(bad)
		if _, err := openAppLinks(path); err == nil {
			t.Fatal("accepted", bad)
		}
	}
	write(`{"apple":["ABCDE12345.org.example.app"],"android":[{"package":"org.example.app","fingerprints":["` + print + `"]}]}`)
	if s.appLinks, err = openAppLinks(path); err != nil {
		t.Fatal(err)
	}
	for _, route := range []string{apple, android} {
		w := get(route, 200)
		if !json.Valid(w.Body.Bytes()) || w.Header().Get("Content-Type") != "application/json" {
			t.Fatal(route)
		}
	}
	if !strings.Contains(get(apple, 200).Body.String(), `"components":[{"/":"/ui/connect"}]`) {
		t.Fatal("association covers more than invitations")
	}
}
