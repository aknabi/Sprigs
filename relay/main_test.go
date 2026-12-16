package main

import (
	"bytes"
	"encoding/json"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
	"time"
)

const id = "0123456789abcdef0123456789abcdef"

func call(s *spool, method, path, slot, key string, data []byte) *httptest.ResponseRecorder {
	req := httptest.NewRequest(method, "/v1/"+path, bytes.NewReader(data))
	req.Header.Set("Authorization", "Bearer "+key)
	req.Header.Set("X-Slot", slot)
	req.Header.Set("X-Envelope-ID", id)
	w := httptest.NewRecorder()
	s.ServeHTTP(w, req)
	return w
}
func TestSpool(t *testing.T) {
	dir := t.TempDir()
	admin := token()
	s, err := openSpool(dir, admin)
	if err != nil {
		t.Fatal(err)
	}
	check := func(w *httptest.ResponseRecorder, code int) {
		t.Helper()
		if w.Code != code {
			t.Fatalf("status %d wanted %d", w.Code, code)
		}
	}
	check(call(s, "POST", "slots", "", "wrong", nil), 403)
	w := call(s, "POST", "slots", "", admin, nil)
	check(w, 201)
	var a map[string]string
	if err := json.Unmarshal(w.Body.Bytes(), &a); err != nil {
		t.Fatal(err)
	}
	box := a["slot"]
	put := func(key string, b []byte) *httptest.ResponseRecorder {
		return call(s, "PUT", "envelopes/"+id, box, key, b)
	}
	get := func(key string) *httptest.ResponseRecorder { return call(s, "GET", "envelopes", box, key, nil) }
	payload := []byte{0, 31, 255, 42}
	check(put(a["read"], payload), 403)
	check(put(a["write"], make([]byte, maxBytes+1)), 413)
	check(put(a["write"], payload), 201)
	check(put(a["write"], payload), 204)
	check(put(a["write"], []byte{1}), 409)
	check(get(a["write"]), 403)
	if err := s.db.Close(); err != nil {
		t.Fatal(err)
	}
	data, err := os.ReadFile(filepath.Join(dir, "mail.sqlite"))
	if err != nil || len(data) == 0 {
		t.Fatal("missing database")
	}
	if bytes.Contains(data, []byte(a["write"])) {
		t.Fatal("raw credential on disk")
	}
	s, err = openSpool(dir, admin)
	if err != nil {
		t.Fatal(err)
	}
	for i := 0; i < 2; i++ {
		w = get(a["read"])
		check(w, 200)
		if !bytes.Equal(w.Body.Bytes(), payload) || w.Header().Get("X-Envelope-ID") != id {
			t.Fatal("incorrect replay")
		}
	}
	check(call(s, "POST", "ack", box, a["write"], nil), 403)
	check(call(s, "POST", "ack", box, a["read"], nil), 204)
	check(put(a["write"], payload), 204)
	check(get(a["read"]), 204)
	now := time.Now().Add(lifetime + time.Minute)
	s.now = func() time.Time { return now }
	check(put(a["write"], payload), 201)
	now = now.Add(lifetime)
	check(get(a["read"]), 204)
	check(call(s, "POST", "revoke", box, a["read"], nil), 403)
	check(call(s, "POST", "revoke", box, a["revoke"], nil), 204)
	check(get(a["read"]), 403)
	check(put(a["write"], payload), 403)
}

func TestSlotSeparationAndSimultaneousRetry(t *testing.T) {
	admin := token()
	s, err := openSpool(t.TempDir(), admin)
	if err != nil {
		t.Fatal(err)
	}
	provision := func() map[string]string {
		w := call(s, "POST", "slots", "", admin, nil)
		var a map[string]string
		if err := json.Unmarshal(w.Body.Bytes(), &a); err != nil {
			t.Fatal(err)
		}
		return a
	}
	personal, work := provision(), provision()
	for _, method := range []string{"GET", "PUT"} {
		path, token := "envelopes", personal["read"]
		if method == "PUT" {
			path += "/" + id
			token = personal["write"]
		}
		if call(s, method, path, work["slot"], token, []byte{1}).Code != 403 {
			t.Fatal("cross-slot access")
		}
	}
	statuses := make(chan int, 8)
	for range 8 {
		go func() { statuses <- call(s, "PUT", "envelopes/"+id, work["slot"], work["write"], []byte{1}).Code }()
	}
	created := 0
	for range 8 {
		switch <-statuses {
		case 201:
			created++
		case 204:
		default:
			t.Fatal("retry failed")
		}
	}
	if created != 1 {
		t.Fatal("not exactly one enqueue")
	}
	if call(s, "GET", "envelopes", personal["slot"], personal["read"], nil).Code != 204 {
		t.Fatal("misdelivery")
	}
}
func TestInvalidConfigAndQuota(t *testing.T) {
	if _, err := openSpool(t.TempDir(), ""); err == nil {
		t.Fatal("empty token accepted")
	}
	admin := token()
	s, err := openSpool(t.TempDir(), admin)
	if err != nil {
		t.Fatal(err)
	}
	for i := 0; i < 32; i++ {
		if call(s, "POST", "slots", "", admin, nil).Code != 201 {
			t.Fatal("provision failed")
		}
	}
	if call(s, "POST", "slots", "", admin, nil).Code != 429 {
		t.Fatal("unbounded slots")
	}
}
