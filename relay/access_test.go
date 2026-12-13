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
		in.Name = "Hans"
		in.Signature = sign(k, "Sprigs/access/v1/"+nonce)
		return in
	}
	send := func(in enroll, want int) map[string]any { return api("session", in, "", "", want) }
	operator := func(action, id string, want int) map[string]any {
		return api("admin", map[string]string{"action": action, "id": id}, admin, "", want)
	}
	api("admin", nil, "wrong", "", 403)
	hannah, hans, other := newKey(), newKey(), newKey()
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
	invite := api("sponsor", enroll{Identity: pub(hans)}, "", dev, 201)["ticket"].(string)
	claim := func(who, key *ecdsa.PrivateKey) enroll {
		return prepare(key, enroll{Mode: "trusted", Ticket: invite, Identity: pub(who), Proof: sign(who, "Sprigs/sponsor/v1/"+invite+"/"+pub(key))})
	}
	send(claim(other, other), 403)
	second := send(claim(hans, other), 200)
	send(claim(hans, newKey()), 403)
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
	mailbox("join", guest, 200)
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
	operator("revoke", first["id"].(string), 200)
	read(dev, 401)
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
	s.access.Policy.Methods = []string{"email"}
	mailKey := newKey()
	in := enroll{Mode: "email", Email: "hans@example.test"}
	send(prepare(mailKey, in), 202)
	select {
	case in.Code = <-codes:
	case <-time.After(time.Second):
		t.Fatal("missing verification")
	}
	send(prepare(newKey(), in), 403)
	send(prepare(mailKey, in), 200)
	send(prepare(newKey(), in), 403)
}
