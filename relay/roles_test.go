package main

import (
	"bytes"
	"encoding/json"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestNamedOperators(t *testing.T) {
	dir := t.TempDir()
	original, owner, registrar, viewer := token(), token(), token(), token()
	s, err := openSpool(dir, original)
	if err != nil {
		t.Fatal(err)
	}
	if err = s.manage("Family", "invite"); err != nil {
		t.Fatal(err)
	}
	path := filepath.Join(dir, "roles.json")
	actors := []operator{{"lee", "owner", hash([]byte(owner))}, {"pat", "registrar", hash([]byte(registrar))}, {"kim", "viewer", hash([]byte(viewer))}}
	write := func(ops []operator) error {
		data, _ := json.Marshal(ops)
		if err := os.WriteFile(path, data, 0600); err != nil {
			t.Fatal(err)
		}
		s.operators, err = loadOperators(path, s.admin)
		return err
	}
	if write(actors[1:]) == nil || write(append(actors, actors[1])) == nil || write(append(actors, operator{"spare", "owner", s.admin})) == nil {
		t.Fatal("unsafe operator list")
	}
	if err = write(actors); err != nil {
		t.Fatal(err)
	}
	call := func(raw, action string, want int) string {
		t.Helper()
		r := httptest.NewRequest("POST", "/v3/admin", bytes.NewBufferString(`{"action":"`+action+`"}`))
		r.Header.Set("Authorization", "Bearer "+raw)
		r.Header.Set("Content-Type", "application/json")
		w := httptest.NewRecorder()
		s.managementOnly(w, r)
		body := w.Body.String()
		if w.Code != want || strings.Contains(body, raw) || strings.Contains(body, hash([]byte(raw))) {
			t.Fatalf("bad response for %s: %d", action, w.Code)
		}
		return body
	}
	call(original, "status", 403)
	call(viewer, "invite", 403)
	call(registrar, "policy", 403)
	call(registrar, "revoke", 403)
	call(registrar, "cleanup", 403)
	if len(s.access.Events) != 0 {
		t.Fatal("denied request changed registry")
	}
	call(registrar, "invite", 201)
	call(owner, "cleanup", 200)
	status := call(viewer, "status", 200)
	for _, field := range []string{`"actor":"pat"`, `"actor":"lee"`, `"role":"viewer"`} {
		if !strings.Contains(status, field) {
			t.Fatal("missing actor or role")
		}
	}
	if err = write(actors[:1]); err != nil {
		t.Fatal(err)
	}
	call(viewer, "status", 403)
	call(owner, "status", 200)
}
