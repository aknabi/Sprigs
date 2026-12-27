package main

import (
	"bytes"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestManagedEnrollment(t *testing.T) {
	dir := t.TempDir()
	admin := token()
	s, _ := openSpool(dir, admin)
	if err := s.manage("Friends", "invite,manual,trusted"); err != nil {
		t.Fatal(err)
	}
	api := func(path string, data any, auth, device string, want int) map[string]any {
		payload, _ := json.Marshal(data)
		req := httptest.NewRequest("POST", "/v3/"+path, bytes.NewReader(payload))
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("X-Device", device)
		req.Header.Set("Authorization", "Bearer "+auth)
		w := httptest.NewRecorder()
		s.ServeHTTP(w, req)
		if w.Code != want {
			t.Fatalf("%s got %d expected %d", path, w.Code, want)
		}
		out := map[string]any{}
		json.Unmarshal(w.Body.Bytes(), &out)
		return out
	}
	newKey := func() *ecdsa.PrivateKey { k, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader); return k }
	pub := func(k *ecdsa.PrivateKey) string {
		b, _ := x509.MarshalPKIXPublicKey(&k.PublicKey)
		return base64.RawURLEncoding.EncodeToString(b)
	}
	sign := func(k *ecdsa.PrivateKey, text string) string {
		h := sha256.Sum256([]byte(text))
		sig, _ := ecdsa.SignASN1(rand.Reader, k, h[:])
		return base64.RawURLEncoding.EncodeToString(sig)
	}
	prepare := func(k *ecdsa.PrivateKey, in enroll) enroll {
		nonce := api("nonce", map[string]string{}, "", "", 200)["nonce"].(string)
		in.Key = pub(k)
		in.Nonce = nonce
		in.Name = "Petra"
		in.Signature = sign(k, "Sprigs/access/v1/"+nonce)
		return in
	}
	send := func(in enroll, want int) map[string]any { return api("session", in, "", "", want) }
	operator := func(action, id string, want int) map[string]any {
		return api("admin", map[string]string{"action": action, "id": id}, admin, "", want)
	}
	api("admin", nil, "wrong", "", 403)
	hannah, petra, other := newKey(), newKey(), newKey()
	send(prepare(hannah, enroll{Mode: "open"}), 403)
	raw := operator("invite", "", 201)["ticket"].(string)
	e := prepare(hannah, enroll{Mode: "invite", Ticket: raw})
	tampered := e
	tampered.Key = pub(other)
	send(tampered, 403)
	send(e, 403) // once challenged, even a failed proof consumes the nonce
	e = prepare(hannah, enroll{Mode: "invite", Ticket: raw})
	first := send(e, 200)
	send(e, 403)
	send(prepare(other, enroll{Mode: "invite", Ticket: raw}), 403)
	dev := first["session"].(string)
	invite := api("sponsor", enroll{Identity: pub(petra)}, "", dev, 201)["ticket"].(string)
	claim := func(who, key *ecdsa.PrivateKey) enroll {
		return prepare(key, enroll{Mode: "trusted", Ticket: invite, Identity: pub(who), Proof: sign(who, "Sprigs/sponsor/v1/"+invite+"/"+pub(key))})
	}
	send(claim(other, other), 403)
	second := send(claim(petra, other), 200)
	send(claim(petra, newKey()), 403)
	mailbox := func(action, device string, want int) string {
		req := httptest.NewRequest("POST", "/v2/"+action, nil)
		req.Header.Set("X-Invitation", "ABCD2345EFGJ")
		req.Header.Set("Authorization", "Bearer "+token())
		req.Header.Set("X-Device", device)
		w := httptest.NewRecorder()
		s.ServeHTTP(w, req)
		if w.Code != want {
			t.Fatalf("mailbox: %d", w.Code)
		}
		return w.Body.String()
	}
	mailbox("invite", "", 401)
	setup := strings.Split(mailbox("invite", dev, 200), ".")
	guest := second["session"].(string)
	joined := strings.Split(mailbox("join", guest, 200), ".")
	read := func(device string, want int) {
		req := httptest.NewRequest("GET", "/v1/envelopes", nil)
		req.Header.Set("Authorization", "Bearer "+setup[2])
		req.Header.Set("X-Slot", setup[1])
		req.Header.Set("X-Device", device)
		w := httptest.NewRecorder()
		s.ServeHTTP(w, req)
		if w.Code != want {
			t.Fatalf("read got %d expected %d", w.Code, want)
		}
	}
	read(guest, 403)
	read(dev, 204)
	// A paused profile retains its queue but cannot reuse any session.
	req := httptest.NewRequest("PUT", "/v1/envelopes/"+strings.Repeat("a", 32), strings.NewReader("opaque"))
	req.Header.Set("X-Device", guest)
	req.Header.Set("Authorization", "Bearer "+joined[4])
	req.Header.Set("X-Slot", joined[3])
	w := httptest.NewRecorder()
	s.ServeHTTP(w, req)
	if w.Code != 201 {
		t.Fatal(w.Code)
	}
	firstID := first["id"].(string)
	old := send(prepare(hannah, enroll{}), 200)["session"].(string)
	api("sponsor", enroll{Identity: pub(newKey())}, "", dev, 201)
	operator("suspend", firstID, 200)
	read(dev, 401)
	send(prepare(hannah, enroll{}), 403)
	operator("cleanup", "", 200)
	if summary := operator("status", "", 200); summary["queued"] != float64(1) || summary["queuedBytes"] != float64(6) || summary["slots"] != float64(2) {
		t.Fatal("suspension lost a queued item")
	}
	operator("resume", firstID, 200)
	read(dev, 401)
	read(old, 401)
	dev = send(prepare(hannah, enroll{}), 200)["session"].(string)
	read(dev, 200)
	operator("revoke", firstID, 200)
	operator("resume", firstID, 409)
	read(dev, 401)
	if err := s.maintenance(); err != nil || len(s.slots) != 0 || len(s.access.Invites) != 0 {
		t.Fatal("revocation left mailboxes or sponsorships", err)
	}
	manual := newKey()
	pending := send(prepare(manual, enroll{Mode: "manual"}), 202)
	operator("approve", pending["id"].(string), 200)
	send(prepare(manual, enroll{}), 200)
	s, _ = openSpool(dir, admin)
	if err := s.manage("restart", "open"); err != nil {
		t.Fatal(err)
	}
	send(prepare(hannah, enroll{Mode: "invite", Ticket: raw}), 403)
	send(prepare(manual, enroll{}), 200)
	codes := make(chan string, 1)
	s.access.mailer = func(_, code string) error { codes <- code; return nil }
	p := s.access.Policy
	p.RequireTicket = true
	p.Methods = []string{"email", "open"}
	api("admin", adminCommand{Action: "policy", Policy: p}, admin, "", 400)
	p.Methods = []string{"email"}
	api("admin", adminCommand{Action: "policy", Policy: p}, admin, "", 200)
	if m := api("nonce", enroll{}, "", "", 200)["ticketMethods"].([]any); len(m) != 1 || m[0] != "email" {
		t.Fatal("missing ticket requirement")
	}
	mailKey := newKey()
	in := enroll{Mode: "email", Email: "petra@example.test"}
	send(prepare(mailKey, in), 403)
	in.Ticket = api("admin", adminCommand{Action: "invite", Email: in.Email, Label: "Office phone"}, admin, "", 201)["ticket"].(string)
	send(prepare(newKey(), enroll{Mode: "email", Ticket: in.Ticket, Email: "other@example.test"}), 403)
	send(prepare(mailKey, in), 202)
	select {
	case in.Code = <-codes:
	case <-time.After(time.Second):
		t.Fatal("missing verification")
	}
	send(prepare(newKey(), in), 403)
	mailID := send(prepare(mailKey, in), 200)["id"].(string)
	m := s.access.Devices[mailID]
	if m.Label != "Office phone" || m.VerifiedEmail != in.Email {
		t.Fatal("missing verified identity or label")
	}
	send(prepare(newKey(), in), 403)
}
