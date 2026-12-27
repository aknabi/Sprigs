package main

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestOperatorBootstrap(t *testing.T) {
	t.Setenv("RELAY_ADMIN", "")
	dir := t.TempDir()
	file := filepath.Join(dir, "keys", "operator")
	raw, err := operatorCredential(file, dir)
	if err != nil || len(raw) != 43 {
		t.Fatal("failed to bootstrap", err)
	}
	if info, err := os.Stat(file); err != nil || info.Mode().Perm() != 0600 {
		t.Fatal("insecure key permissions")
	}
	if again, err := operatorCredential(file, dir); err != nil || again != raw {
		t.Fatal("credential was replaced")
	}
	if err := os.WriteFile(filepath.Join(dir, "members.json"), []byte("{}"), 0600); err != nil {
		t.Fatal(err)
	}
	if _, err := operatorCredential(file+".missing", dir); err == nil {
		t.Fatal("generated a replacement credential without consent")
	}
	if err := os.Chmod(file, 0644); err != nil {
		t.Fatal(err)
	}
	if _, err := operatorCredential(file, dir); err == nil {
		t.Fatal("accepted readable operator file")
	}
	t.Setenv("RELAY_ADMIN", token())
	if _, err := operatorCredential(file, dir); err == nil {
		t.Fatal("accepted competing credentials")
	}
	for _, bad := range []string{"http://example.test", "https://user@relay.test", "https://relay.test/admin", "https://relay.test?t=1", "https://example.test#secret"} {
		if validPublicURL(bad) {
			t.Errorf("accepted %s", bad)
		}
	}
	if !validPublicURL("https://relay.test:8443") {
		t.Fatal("refused relay origin")
	}
}

func TestOperatorIsolationAndPolicy(t *testing.T) {
	raw := token()
	dir := t.TempDir()
	s, err := openSpool(dir, raw)
	if err != nil {
		t.Fatal(err)
	}
	if err = s.manage("Family", "manual,open"); err != nil {
		t.Fatal(err)
	}
	s.separateAdmin = true
	handler := http.HandlerFunc(s.managementOnly)
	call := func(h http.Handler, path string, c adminCommand, want int) map[string]any {
		t.Helper()
		body, err := json.Marshal(c)
		if err != nil {
			t.Fatal(err)
		}
		req := httptest.NewRequest("POST", path, bytes.NewReader(body))
		req.Header.Set("Authorization", "Bearer "+raw)
		req.Header.Set("Content-Type", "application/json")
		w := httptest.NewRecorder()
		h.ServeHTTP(w, req)
		if w.Code != want {
			t.Fatalf("%s %s got %d expected %d", path, c.Action, w.Code, want)
		}
		if strings.Contains(w.Body.String(), raw) {
			t.Fatal("exposed credential")
		}
		var out map[string]any
		json.Unmarshal(w.Body.Bytes(), &out)
		return out
	}
	command := func(c adminCommand, want int) map[string]any { t.Helper(); return call(handler, "/v3/admin", c, want) }
	status := adminCommand{Action: "status"}
	call(s, "/v3/admin", status, 404)
	call(handler, "/v3/nonce", status, 404)
	call(handler, "/v3/admin?key=test", status, 403)
	for _, path := range []string{"/admin", "/ui/admin.html", "/ui/admin.css", "/ui/admin.js", "/ui/../ui/admin.html"} {
		w := httptest.NewRecorder()
		s.ServeHTTP(w, httptest.NewRequest("GET", path, nil))
		if w.Code != 404 {
			t.Fatalf("%s visible on delivery port", path)
		}
	}
	before := command(status, 200)
	command(adminCommand{Action: "invite"}, 409)
	p := s.access.Policy
	p.Methods = []string{"invite"}
	for _, bad := range []int{-1, (1 << 22) + 1} {
		p.TransferGiB = &bad
		command(adminCommand{Action: "policy", Policy: p}, 400)
	}
	target := 1000
	p.TransferGiB = &target
	command(adminCommand{Action: "policy", Version: before["version"].(string), Policy: p}, 200)
	command(adminCommand{Action: "policy", Version: before["version"].(string), Policy: p}, 409)
	command(adminCommand{Action: "invite", Hours: 169}, 400)
	command(adminCommand{Action: "invite", Email: "petra@example.test"}, 409)
	command(adminCommand{Action: "invite", Label: "bad\u202ename"}, 400)
	inv := command(adminCommand{Action: "invite", Hours: 1}, 201)
	id := inv["id"].(string)
	rawTicket := inv["ticket"].(string)
	if until := s.access.Invites[id].Until; until-s.now().Unix() > 3600 || until-s.now().Unix() < 3598 {
		t.Fatal("incorrect lifetime")
	}
	b, _ := json.Marshal(command(status, 200))
	if bytes.Contains(b, []byte(rawTicket)) {
		t.Fatal("ticket re-exposed")
	}
	command(adminCommand{Action: "cancel", ID: id}, 200)
	command(adminCommand{Action: "cancel", ID: id}, 409)
	p.Methods = []string{}
	p.TransferGiB = nil // existing console omits the optional target
	command(adminCommand{Action: "policy", Policy: p}, 200)
	if err := s.manage("Restart", "open"); err != nil {
		t.Fatal(err)
	}
	if len(s.access.Policy.Methods) != 0 || len(s.access.Invites) != 0 || len(s.access.Events) != 4 {
		t.Fatal("lost access changes on restart")
	}
	if v := s.access.Policy.TransferGiB; v == nil || *v != target {
		t.Fatal("old client or restart lost target")
	}
	p.TransferGiB = new(int)
	command(adminCommand{Action: "policy", Policy: p}, 200)
	if *s.access.Policy.TransferGiB != 0 {
		t.Fatal("cannot disable warnings")
	}
	for i := 0; i <= eventLimit; i++ {
		s.access.record(int64(i), "cleanup", "", "")
	}
	if len(s.access.Events) != eventLimit || s.access.Events[0].At != 1 {
		t.Fatal("history limit")
	}
}

func TestOperatorStorage(t *testing.T) {
	dir := t.TempDir()
	s, err := openSpool(dir, token())
	if err != nil {
		t.Fatal(err)
	}
	if err = s.manage("Family", "manual"); err != nil {
		t.Fatal(err)
	}
	root := filepath.Join(dir, "attachments")
	if err := os.Mkdir(root, 0700); err != nil {
		t.Fatal(err)
	}
	fresh, expired := filepath.Join(root, hash([]byte("fresh"))), filepath.Join(root, hash([]byte("expired")))
	for _, name := range []string{fresh, expired} {
		if err := os.WriteFile(name, []byte("opaque"), 0600); err != nil {
			t.Fatal(err)
		}
	}
	old := s.now().Add(-169 * time.Hour)
	if err := os.Chtimes(expired, old, old); err != nil {
		t.Fatal(err)
	}
	now := s.now().Unix()
	box := &slot{}
	for i := 0; i < 256; i++ {
		box.Messages = append(box.Messages, record{Bytes: []byte{0}, Until: now + 60})
	}
	s.slots["box"] = box
	read := func() map[string]any { return s.operatorStatus(s.access.copy(), now, false) }
	status := read()
	if status["media"] != (mediaTotals{2, 12, 1}) || status["full"] != 1 {
		t.Fatal("inaccurate storage information")
	}
	if _, err := os.Stat(expired); err != nil {
		t.Fatal("status pruned data")
	}
	box.Messages[0].Bytes = nil
	if read()["full"] != 0 {
		t.Fatal("obsolete retry marker counted as pending")
	}
	if err := s.maintenance(); err != nil {
		t.Fatal(err)
	}
	if read()["media"] != (mediaTotals{1, 6, 0}) {
		t.Fatal("maintenance did not remove exactly one expired attachment")
	}
	if _, err := os.Stat(fresh); err != nil {
		t.Fatal("fresh attachment deleted")
	}
}
