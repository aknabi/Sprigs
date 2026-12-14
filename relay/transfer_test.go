package main

import (
	"bytes"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
	"time"
)

func TestAttachmentBudget(t *testing.T) {
	dir := t.TempDir()
	s, err := openSpool(dir, token())
	if err != nil {
		t.Fatal(err)
	}
	if err = s.manage("Trial", "invite"); err != nil {
		t.Fatal(err)
	}
	now := time.Now().UTC()
	s.now = func() time.Time { return now }
	s.access.Policy.Hours = 720
	s.access.Devices["sam"] = member{State: "active"}
	s.access.sessions[hash([]byte("session"))] = lease{"sam", now.Add(65 * 24 * time.Hour).Unix()}
	s.budget, err = openBudget(dir, 1)
	if err != nil {
		t.Fatal(err)
	}
	data := bytes.Repeat([]byte{1}, 1<<19)
	route := "/v3/media/" + hash(data)
	request := func(method, path string, want int) {
		t.Helper()
		body := data
		if method == "POST" {
			body = []byte("{}")
		}
		req := httptest.NewRequest(method, path, bytes.NewReader(body))
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("X-Device", "session")
		w := httptest.NewRecorder()
		s.ServeHTTP(w, req)
		if w.Code != want {
			t.Fatalf("%s got %d want %d", method, w.Code, want)
		}
		if method == "GET" && want == 200 && !bytes.Equal(w.Body.Bytes(), data) {
			t.Fatal("truncated")
		}
		if want == 429 && w.Body.Len() != 0 {
			t.Fatal("download after budget exhausted")
		}
	}
	request("PUT", route, 201)
	request("GET", route, 200)
	request("GET", route, 200)
	s.budget, err = openBudget(dir, 1)
	if err != nil {
		t.Fatal(err)
	}
	request("GET", route, 429)
	request("POST", "/v3/nonce", 200)
	// The same device can still fetch queued text and poll an empty mailbox.
	s.access.Devices["alex"] = member{State: "active"}
	s.slots["inbox"] = &slot{ReadID: "sam", WriteID: "alex", Reader: hash([]byte("reader"))}
	read := func() *httptest.ResponseRecorder {
		req := httptest.NewRequest("GET", "/v1/envelopes", nil)
		req.Header.Set("X-Device", "session")
		req.Header.Set("Authorization", "Bearer reader")
		req.Header.Set("X-Slot", "inbox")
		w := httptest.NewRecorder()
		s.ServeHTTP(w, req)
		return w
	}
	if w := read(); w.Code != 204 {
		t.Fatal("idle mailbox", w.Code)
	}
	s.slots["inbox"].Messages = []record{{Bytes: []byte("ciphertext"), Until: now.Add(time.Hour).Unix()}}
	if w := read(); w.Code != 200 || w.Body.String() != "ciphertext" {
		t.Fatal("mail blocked at media limit", w.Code)
	}
	now = now.AddDate(0, 0, 1-now.Day()).AddDate(0, 1, 0)
	name := filepath.Join(dir, "attachments", hash(data))
	if err = os.Chtimes(name, now, now); err != nil {
		t.Fatal(err)
	}
	request("GET", route, 200)
	if n, limit := s.budget.totals(now); n != 1<<19 || limit != 1<<20 {
		t.Fatal(n, limit)
	}
	if err = os.WriteFile(s.budget.path, []byte("bad"), 0600); err != nil {
		t.Fatal(err)
	}
	if _, err = openBudget(dir, 1); err == nil {
		t.Fatal("corrupt meter accepted")
	}
}
