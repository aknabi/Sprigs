package main

import (
	"bytes"
	"encoding/json"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"
)

type contactLab struct {
	t       *testing.T
	s       *spool
	clock   time.Time
	devices map[string]string
}

func openContactLab(t *testing.T, dir, admin string) *contactLab {
	t.Helper()
	s, err := openSpool(dir, admin)
	if err != nil {
		t.Fatal(err)
	}
	lab := &contactLab{t: t, s: s, clock: time.Now(), devices: map[string]string{}}
	s.now = func() time.Time { return lab.clock }
	if err := s.manage("Friends", "open"); err != nil {
		t.Fatal(err)
	}
	return lab
}
func (l *contactLab) join(name string) string {
	key := hash([]byte("device/" + name))
	grant := token()
	l.s.access.Devices[key] = member{Name: name, State: "active", Via: "open"}
	l.s.access.sessions[hash([]byte(grant))] = lease{key, l.clock.Unix() + 90*86400}
	l.devices[name] = grant
	return key
}
func (l *contactLab) raw(name string, q any) *httptest.ResponseRecorder {
	data, _ := json.Marshal(q)
	r := httptest.NewRequest("POST", "/v4/contacts", bytes.NewReader(data))
	r.Header.Set("Content-Type", "application/json")
	r.Header.Set("X-Device", l.devices[name])
	w := httptest.NewRecorder()
	l.s.ServeHTTP(w, r)
	return w
}
func (l *contactLab) ask(name string, q contactRequest, want int) contactReport {
	l.t.Helper()
	w := l.raw(name, q)
	if w.Code != want {
		l.t.Fatalf("%s %s got %d, want %d", name, q.Action, w.Code, want)
	}
	var out contactReport
	_ = json.Unmarshal(w.Body.Bytes(), &out)
	return out
}
func (l *contactLab) setup(name string, q contactRequest) []string {
	l.t.Helper()
	w := l.raw(name, q)
	var out struct{ Setup string }
	if w.Code != 200 || json.Unmarshal(w.Body.Bytes(), &out) != nil {
		l.t.Fatalf("%s %s got %d", name, q.Action, w.Code)
	}
	parts := strings.Split(out.Setup, ".")
	if len(parts) != 5 || parts[0] != "spr1" {
		l.t.Fatal("invalid setup")
	}
	return parts
}
func (l *contactLab) deliver(method, name, slot, key, body string, want int) string {
	l.t.Helper()
	path := "/v1/envelopes"
	if method == "PUT" {
		path += "/" + hash([]byte(body))[:32]
	}
	r := httptest.NewRequest(method, path, strings.NewReader(body))
	r.Header.Set("X-Device", l.devices[name])
	r.Header.Set("X-Slot", slot)
	r.Header.Set("Authorization", "Bearer "+key)
	w := httptest.NewRecorder()
	l.s.ServeHTTP(w, r)
	if w.Code != want {
		l.t.Fatalf("%s %s got %d, want %d", method, name, w.Code, want)
	}
	return w.Body.String()
}

const contactCode = "ABCDEFGHJKLMNPQRSTUV"
const contactID = "0123456789abcdef0123456789abcdef"

func newContact(uses int, seconds int64) contactRequest {
	return contactRequest{Action: "create", ID: contactID, Digest: contactDigest(contactCode), Uses: uses, Seconds: seconds}
}

func TestContactInviteCreatesSeparatePairs(t *testing.T) {
	dir, admin := t.TempDir(), token()
	l := openContactLab(t, dir, admin)
	for _, name := range []string{"Alex", "Hans", "Lea", "Mina"} {
		l.join(name)
	}
	l.ask("Alex", newContact(2, 3600), 201)
	l.ask("Alex", newContact(2, 3600), 200)
	l.ask("Alex", newContact(3, 3600), 409)
	l.ask("Hans", newContact(2, 3600), 409)
	claim := contactRequest{Action: "claim", Code: contactCode}
	l.ask("Alex", claim, 404)
	hans := l.setup("Hans", claim)
	if again := l.setup("Hans", claim); strings.Join(again, ".") != strings.Join(hans, ".") {
		t.Fatal("retry made another pairing")
	}
	lea := l.setup("Lea", claim)
	seen := map[string]bool{}
	for _, value := range append(hans[1:], lea[1:]...) {
		if seen[value] {
			t.Fatal("two guests share a route or credential")
		}
		seen[value] = true
	}
	l.ask("Mina", claim, 410)
	l.deliver("PUT", "Hans", hans[3], hans[4], "hans key", 201)
	l.deliver("PUT", "Lea", lea[3], lea[4], "lea key", 201)
	l.deliver("PUT", "Lea", hans[3], hans[4], "forged", 403)

	// Restart between the claims and the creator's return.
	l.s.db.Close()
	grants := l.devices
	l = openContactLab(t, dir, admin)
	for name := range grants {
		l.join(name)
	}
	if joined := l.setup("Hans", claim); strings.Join(joined, ".") != strings.Join(hans, ".") {
		t.Fatal("restart changed the pairing")
	}
	w := l.raw("Alex", contactRequest{Action: "list"})
	var list struct{ Invites []contactReport }
	if json.Unmarshal(w.Body.Bytes(), &list) != nil || len(list.Invites) != 1 || list.Invites[0].State != "used" || len(list.Invites[0].Claims) != 2 {
		t.Fatal("incomplete list", w.Body.String())
	}
	// The creator learns no device identity beyond a pairing reference.
	for name := range l.devices {
		if strings.Contains(w.Body.String(), hash([]byte("device/"+name))) {
			t.Fatal("list exposes a device")
		}
	}
	bodies := map[string]bool{}
	for _, c := range list.Invites[0].Claims {
		q := contactRequest{Action: "collect", ID: contactID, Claim: c.ID}
		l.ask("Hans", q, 404)
		mine := l.setup("Alex", q)
		bodies[l.deliver("GET", "Alex", mine[1], mine[2], "", 200)] = true
		q.Action = "settle"
		l.ask("Alex", q, 204)
		l.ask("Alex", q, 204)
	}
	if !bodies["hans key"] || !bodies["lea key"] {
		t.Fatal("pairing mix-up", bodies)
	}
	if w = l.raw("Hans", contactRequest{Action: "list"}); strings.TrimSpace(w.Body.String()) != `{"invites":[]}` {
		t.Fatal(w.Body.String())
	}
	data, _ := os.ReadFile(filepath.Join(dir, "mail.sqlite"))
	wal, _ := os.ReadFile(filepath.Join(dir, "mail.sqlite-wal"))
	for _, secret := range []string{contactCode, hans[2], hans[4], lea[2], lea[4]} {
		if bytes.Contains(append(data, wal...), []byte(secret)) {
			t.Fatal("stored raw secret")
		}
	}
}

func TestContactInviteLimitIsAtomic(t *testing.T) {
	l := openContactLab(t, t.TempDir(), token())
	l.join("Alex")
	names := []string{}
	for i := range 24 {
		name := "Guest " + string(rune('A'+i))
		l.join(name)
		names = append(names, name)
	}
	l.ask("Alex", newContact(5, 3600), 201)
	var wait sync.WaitGroup
	var mu sync.Mutex
	counts := map[int]int{}
	for _, name := range names {
		for range 3 {
			wait.Go(func() {
				w := l.raw(name, contactRequest{Action: "claim", Code: contactCode})
				mu.Lock()
				counts[w.Code]++
				mu.Unlock()
			})
		}
	}
	wait.Wait()
	if counts[200] != 15 || counts[410] != 57 || len(l.s.slots) != 10 || len(l.s.contacts[contactID].Claims) != 5 {
		t.Fatal(counts, len(l.s.slots))
	}
	// A failed write leaves no use, claim or mailbox behind.
	if _, err := l.s.db.Exec("CREATE TRIGGER fail BEFORE UPDATE ON contact_invites BEGIN SELECT RAISE(ABORT,'disk failure'); END;"); err != nil {
		t.Fatal(err)
	}
	other := newContact(2, 3600)
	other.ID, other.Digest = strings.Repeat("a", 32), contactDigest("BBCDEFGHJKLMNPQRSTUV")
	l.ask("Alex", other, 201)
	l.ask(names[0], contactRequest{Action: "claim", Code: "BBCDEFGHJKLMNPQRSTUV"}, 503)
	var rows int
	if err := l.s.db.QueryRow("SELECT count(*) FROM mailboxes").Scan(&rows); err != nil || rows != 10 || len(l.s.slots) != 10 || len(l.s.contacts[other.ID].Claims) != 0 {
		t.Fatal("partial claim", rows, err)
	}
}

func TestContactInviteExpiryRevocationAndGrace(t *testing.T) {
	l := openContactLab(t, t.TempDir(), token())
	for _, name := range []string{"Alex", "Hans", "Lea"} {
		l.join(name)
	}
	claim := contactRequest{Action: "claim", Code: contactCode}
	l.ask("Alex", newContact(3, 900), 201)
	first := l.setup("Hans", claim)
	revoke := contactRequest{Action: "revoke", ID: contactID}
	l.ask("Hans", revoke, 404)
	if r := l.ask("Alex", revoke, 200); r.State != "revoked" || r.Used != 1 {
		t.Fatal(r)
	}
	l.ask("Alex", revoke, 200)
	l.ask("Lea", claim, 410)
	// Revoking stops new requests. It never cuts off one already made.
	if again := l.setup("Hans", claim); again[1] != first[1] {
		t.Fatal("lost claimed pairing")
	}
	l.clock = l.clock.Add(inviteGrace + time.Minute)
	if err := l.s.maintenance(); err != nil || len(l.s.slots) != 0 || len(l.s.contacts) != 0 {
		t.Fatal("abandoned claim remains", err, len(l.s.slots), len(l.s.contacts))
	}
	l.ask("Lea", claim, 404)

	l.ask("Alex", newContact(3, 900), 201)
	mine := l.setup("Hans", claim)
	id := l.s.contacts[contactID].Claims[0].ID
	l.ask("Alex", contactRequest{Action: "settle", ID: contactID, Claim: id}, 204)
	l.clock = l.clock.Add(16 * time.Minute)
	l.ask("Lea", claim, 410)
	l.clock = l.clock.Add(inviteGrace)
	if err := l.s.maintenance(); err != nil || len(l.s.contacts) != 0 || l.s.slots[mine[1]] == nil {
		t.Fatal("settled pairing must outlive its invitation", err)
	}
	// A lapsed request in a long invitation still counts as a use.
	l.ask("Alex", newContact(1, 30*86400), 201)
	l.setup("Lea", claim)
	l.clock = l.clock.Add(inviteGrace + time.Minute)
	if err := l.s.maintenance(); err != nil || len(l.s.slots) != 2 {
		t.Fatal(err, len(l.s.slots))
	}
	l.ask("Lea", claim, 410)
	if r := l.ask("Alex", revoke, 200); r.Used != 1 || r.Claims[0].State != "lapsed" {
		t.Fatal(r)
	}
}

func TestContactInviteBounds(t *testing.T) {
	l := openContactLab(t, t.TempDir(), token())
	owner := l.join("Alex")
	l.join("Hans")
	for _, q := range []contactRequest{newContact(0, 3600), newContact(21, 3600), newContact(1, 899), newContact(1, 30*86400+1),
		{Action: "create", ID: "short", Digest: contactDigest(contactCode), Uses: 1, Seconds: 3600},
		{Action: "create", ID: contactID, Digest: contactCode, Uses: 1, Seconds: 3600},
		{Action: "claim", Code: "ABCD2345EFGH"}, {Action: "unknown", ID: contactID}} {
		want := 400
		if q.Action == "unknown" {
			want = 404
		}
		l.ask("Alex", q, want)
	}
	if w := l.raw("Alex", map[string]any{"action": "list", "label": "Gardeners"}); w.Code != 400 {
		t.Fatal("accepted a private label")
	}
	if w := l.raw("nobody", contactRequest{Action: "list"}); w.Code != 401 {
		t.Fatal(w.Code)
	}
	for i := range inviteActive + 1 {
		q := newContact(1, 3600)
		q.ID = strings.Repeat(string("0123456789"[i]), 32)
		q.Digest = hash([]byte(q.ID))
		want := 201
		if i == inviteActive {
			want = 429
		}
		l.ask("Alex", q, want)
	}
	// Misses count toward the claim limit.
	for i := range inviteAttempts + 1 {
		want := 404
		if i == inviteAttempts {
			want = 429
		}
		l.ask("Hans", contactRequest{Action: "claim", Code: contactCode}, want)
	}
	l.clock = l.clock.Add(time.Minute)
	l.ask("Hans", contactRequest{Action: "claim", Code: contactCode}, 404)
	m := l.s.access.Devices[owner]
	m.State = "revoked"
	l.s.access.Devices[owner] = m
	if err := l.s.maintenance(); err != nil || len(l.s.contacts) != 0 {
		t.Fatal("revoked owner keeps invitations", err)
	}
}

func TestContactInvitesKeepRollbackAndLegacyCodes(t *testing.T) {
	dir, admin := t.TempDir(), token()
	old, err := openMailStore(filepath.Join(dir, "mail.sqlite"), map[string]*slot{})
	if err != nil {
		t.Fatal(err)
	}
	old.Close()
	l := openContactLab(t, dir, admin)
	l.join("Alex")
	l.join("Hans")
	l.ask("Alex", newContact(2, 3600), 201)
	l.setup("Hans", contactRequest{Action: "claim", Code: contactCode})
	legacy := func(action, name string, want int) {
		t.Helper()
		r := httptest.NewRequest("POST", "/v2/"+action, nil)
		r.Header.Set("Authorization", "Bearer "+token())
		r.Header.Set("X-Device", l.devices[name])
		r.Header.Set("X-Invitation", "ABCD2345EFGH")
		w := httptest.NewRecorder()
		l.s.ServeHTTP(w, r)
		if w.Code != want {
			t.Fatal(action, w.Code)
		}
	}
	legacy("invite", "Alex", 200)
	l.clock = l.clock.Add(16 * time.Minute)
	legacy("join", "Hans", 404)
	legacy("invite", "Alex", 200)
	legacy("join", "Hans", 200)
	l.s.db.Close()
	// The previous release checks this version and reads only its own tables.
	slots := map[string]*slot{}
	again, err := openMailStore(filepath.Join(dir, "mail.sqlite"), slots)
	if err != nil || len(slots) != 4 {
		t.Fatal("previous release cannot open the database", err, len(slots))
	}
	defer again.Close()
	var version int
	if again.QueryRow("PRAGMA user_version").Scan(&version) != nil || version != 1 {
		t.Fatal(version)
	}
}

// A guest who loses access between claiming and collection must not leave work
// behind that blocks the next guest or repeats on every sync.
func TestRevokedGuestEndsItsClaimOnly(t *testing.T) {
	l := openContactLab(t, t.TempDir(), token())
	l.join("Alex")
	hans := l.join("Hans")
	l.join("Lea")
	claim := contactRequest{Action: "claim", Code: contactCode}
	l.ask("Alex", newContact(3, 3600), 201)
	l.setup("Hans", claim)
	gone := l.s.contacts[contactID].Claims[0].ID
	m := l.s.access.Devices[hans]
	m.State = "revoked"
	l.s.access.Devices[hans] = m
	lea := l.setup("Lea", claim)
	for range 3 {
		var list struct{ Invites []contactReport }
		if json.Unmarshal(l.raw("Alex", contactRequest{Action: "list"}).Body.Bytes(), &list) != nil || len(list.Invites) != 1 {
			t.Fatal("no list")
		}
		claims := list.Invites[0].Claims
		if len(claims) != 2 || claims[0].State != "lapsed" || claims[1].State != "waiting" || list.Invites[0].Used != 2 {
			t.Fatal(claims)
		}
	}
	l.ask("Alex", contactRequest{Action: "collect", ID: contactID, Claim: gone}, 410)
	l.ask("Alex", contactRequest{Action: "settle", ID: contactID, Claim: gone}, 204)
	mine := l.setup("Alex", contactRequest{Action: "collect", ID: contactID, Claim: l.s.contacts[contactID].Claims[1].ID})
	if mine[1] != lea[3] || len(l.s.slots) != 2 {
		t.Fatal("later guest lost its pairing")
	}
	l.ask("Alex", contactRequest{Action: "settle", ID: contactID, Claim: l.s.contacts[contactID].Claims[1].ID}, 204)
	l.clock = l.clock.Add(inviteGrace + 2*time.Hour)
	if err := l.s.maintenance(); err != nil || len(l.s.contacts) != 0 {
		t.Fatal("revoked guest keeps the invitation alive", err)
	}
}

func TestInviteHistoryNeverBlocksASmallRelay(t *testing.T) {
	l := openContactLab(t, t.TempDir(), token())
	l.s.access.Policy.Members = 2
	l.join("Alex")
	l.join("Hans")
	make := func(name string, n int) contactRequest {
		q := newContact(1, 3600)
		q.ID = hash([]byte(name + string(rune(n))))[:32]
		q.Digest = hash([]byte(q.ID))
		return q
	}
	for n := range 60 {
		if n%inviteCreates == 0 {
			l.clock = l.clock.Add(time.Minute)
		}
		q := make("Alex", n)
		l.ask("Alex", q, 201)
		l.ask("Alex", contactRequest{Action: "revoke", ID: q.ID}, 200)
	}
	if len(l.s.contacts) > inviteHistory {
		t.Fatal("unbounded history", len(l.s.contacts))
	}
	l.clock = l.clock.Add(time.Minute)
	for _, name := range []string{"Alex", "Hans"} {
		for n := range inviteActive {
			l.ask(name, make(name+" open", n), 201)
		}
		l.ask(name, make(name+" open", inviteActive), 429)
	}
	l.clock = l.clock.Add(time.Minute)
	for n := range inviteCreates + 1 {
		want := 201
		if n == inviteCreates {
			want = 429
		}
		q := make("fast", n)
		if n < inviteCreates {
			l.ask("Hans", contactRequest{Action: "revoke", ID: make("Hans open", n%inviteActive).ID}, 200)
			if n >= inviteActive {
				l.ask("Hans", contactRequest{Action: "revoke", ID: make("fast", n-inviteActive).ID}, 200)
			}
		} else {
			l.ask("Hans", contactRequest{Action: "revoke", ID: make("fast", n-1).ID}, 200)
		}
		l.ask("Hans", q, want)
	}
	// An unanswered claim survives any amount of later history.
	l.clock = l.clock.Add(time.Minute)
	l.ask("Alex", contactRequest{Action: "revoke", ID: make("Alex open", 0).ID}, 200)
	l.ask("Alex", newContact(1, 3600), 201)
	l.setup("Hans", contactRequest{Action: "claim", Code: contactCode})
	for n := range 40 {
		if n%inviteCreates == 0 {
			l.clock = l.clock.Add(time.Minute)
		}
		q := make("later", n)
		l.ask("Alex", q, 201)
		l.ask("Alex", contactRequest{Action: "revoke", ID: q.ID}, 200)
	}
	if l.s.contacts[contactID] == nil || l.s.contacts[contactID].Claims[0].Lapsed {
		t.Fatal("history displaced an unanswered claim")
	}
}

// Clients refuse longer lists. Every record that history trimming must keep
// has an unanswered claim, which takes one of its creator's contacts.
func TestInviteListFitsClientLimit(t *testing.T) {
	const clientLimit, largestPairPolicy = 600, 512
	a := &admission{}
	p := policy{Name: "Large", Members: 1, Pairs: largestPairPolicy, Hours: 1, Methods: []string{"open"}}
	if !a.validPolicy(p) {
		t.Fatal("largest policy changed")
	}
	p.Pairs++
	if a.validPolicy(p) || inviteActive+inviteHistory+largestPairPolicy > clientLimit {
		t.Fatal("a permitted list can exceed the client limit")
	}
}
