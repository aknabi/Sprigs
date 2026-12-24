package main

import (
	"cmp"
	"crypto/hmac"
	"crypto/sha256"
	"database/sql"
	"encoding/base64"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"regexp"
	"slices"
	"strings"
	"time"
)

// A contact invitation lets a bounded number of registered devices ask one
// creator for a private chat. Every claim makes its own pair of mailboxes, so
// guests never share a route, key or credential. Claiming approves nothing.
// Both people still compare the safety code and accept.
//
// The relay keeps a digest of the code. Labels stay on the creator's device.
const (
	inviteMinimum  = 15 * time.Minute
	inviteMaximum  = 30 * 24 * time.Hour
	inviteUses     = 20
	inviteActive   = 8  // open invitations per device
	inviteHistory  = 16 // ended invitations kept per device for lost responses
	inviteAttempts = 12 // claims, including misses, per device and minute
	inviteCreates  = 12 // new invitations per device and minute
	// An envelope queue outlives neither a claim nor its creator's absence.
	inviteGrace = lifetime
)

// Legacy single-use codes have 12 characters. The length selects the flow.
var contactCodePattern = regexp.MustCompile("^[A-HJ-NP-Z2-9]{20}$")
var digestPattern = regexp.MustCompile("^[0-9a-f]{64}$")

const contactSchema = `CREATE TABLE IF NOT EXISTS contact_invites (id TEXT PRIMARY KEY, record BLOB NOT NULL) STRICT`

type contactClaim struct {
	ID, Guest   string
	Mine, Other string // creator's reading slot, guest's reading slot
	Until       int64
	Settled     bool `json:",omitempty"`
	Lapsed      bool `json:",omitempty"`
}
type contactInvite struct {
	Digest, Owner          string
	Created, Until, Closed int64
	Uses                   int
	Claims                 []contactClaim
}

func (i *contactInvite) open(now int64) bool {
	return i.Closed == 0 && i.Until > now && len(i.Claims) < i.Uses
}
func (i *contactInvite) ended() int64 {
	if i.Closed != 0 {
		return min(i.Closed, i.Until)
	}
	return i.Until
}

func contactDigest(code string) string { return hash([]byte("Sprigs/contact-invite/v1/" + code)) }

func loadContacts(db *sql.DB, invites map[string]*contactInvite) error {
	// Additive on purpose. The mailbox version stays at 1 so an automatic
	// rollback to the previous image can still open this database.
	if _, err := db.Exec(contactSchema); err != nil {
		return err
	}
	rows, err := db.Query("SELECT id,record FROM contact_invites")
	if err != nil {
		return err
	}
	defer rows.Close()
	for rows.Next() {
		var id string
		var data []byte
		if err := rows.Scan(&id, &data); err != nil {
			return err
		}
		var item contactInvite
		if json.Unmarshal(data, &item) != nil || !validID.MatchString(id) || !digestPattern.MatchString(item.Digest) || item.Uses < 1 || len(item.Claims) > item.Uses {
			return errors.New("invalid contact invitation record")
		}
		invites[id] = &item
	}
	return rows.Err()
}

func saveContact(tx *sql.Tx, id string, next *contactInvite) error {
	if next == nil {
		_, err := tx.Exec("DELETE FROM contact_invites WHERE id=?", id)
		return err
	}
	data, err := json.Marshal(next)
	if err != nil {
		return err
	}
	_, err = tx.Exec("INSERT INTO contact_invites VALUES(?,?) ON CONFLICT(id) DO UPDATE SET record=excluded.record", id, data)
	return err
}

// Caller holds the spool lock. Unanswered claims lapse with their queued
// introduction, or at once when either mailbox is gone, such as after the guest
// was revoked. A lapsed claim still counts, so waiting never refunds a use.
func (s *spool) expireContacts(now int64, slots map[string]*slot) map[string]*contactInvite {
	changes := map[string]*contactInvite{}
	for id, item := range s.contacts {
		if s.access != nil && s.access.Devices[item.Owner].State == "revoked" {
			changes[id] = nil
			continue
		}
		waiting := false
		var next *contactInvite
		for n, claim := range item.Claims {
			if claim.Settled || claim.Lapsed {
				continue
			}
			gone := func(key string) bool {
				change, planned := slots[key]
				return s.slots[key] == nil || planned && change == nil
			}
			if claim.Until > now && !gone(claim.Mine) && !gone(claim.Other) {
				waiting = true
				continue
			}
			if next == nil {
				clone := *item
				clone.Claims = slices.Clone(item.Claims)
				next = &clone
			}
			next.Claims[n].Lapsed = true
			for _, key := range []string{claim.Mine, claim.Other} {
				if s.slots[key] != nil {
					slots[key] = nil
				}
			}
		}
		if !waiting && item.ended()+int64(inviteGrace/time.Second) <= now {
			changes[id] = nil
		} else if next != nil {
			changes[id] = next
		}
	}
	return changes
}

// Ended records only answer retries. Keep a few per device and drop the oldest,
// so nobody's history can use up room that another device needs. Never drop one
// with an unanswered claim. Those hold mailboxes and fall under that limit.
func (s *spool) trimContacts(owner string, now int64) map[string]*contactInvite {
	type ended struct {
		id   string
		when int64
	}
	var old []ended
	for id, item := range s.contacts {
		if item.Owner == owner && !item.open(now) && !slices.ContainsFunc(item.Claims, func(c contactClaim) bool { return !c.Settled && !c.Lapsed }) {
			old = append(old, ended{id, item.ended()})
		}
	}
	slices.SortFunc(old, func(a, b ended) int { return cmp.Or(cmp.Compare(a.when, b.when), strings.Compare(a.id, b.id)) })
	changes := map[string]*contactInvite{}
	for len(old) >= inviteHistory {
		changes[old[0].id] = nil
		old = old[1:]
	}
	return changes
}

// Caller holds the spool lock.
func (s *spool) contactBusy(kind, device string, limit int, now int64) bool {
	if s.contactWindow != now/60 {
		s.contactWindow, s.contactTries = now/60, map[string]int{}
	}
	key := kind + "/" + device
	s.contactTries[key]++
	return s.contactTries[key] > limit
}

type contactRequest struct {
	Action, ID, Digest, Code, Claim string
	Seconds                         int64
	Uses                            int
}
type contactClaimReport struct {
	ID    string `json:"id"`
	State string `json:"state"`
}
type contactReport struct {
	ID      string               `json:"id"`
	State   string               `json:"state"`
	Created int64                `json:"created"`
	Until   int64                `json:"until"`
	Uses    int                  `json:"uses"`
	Used    int                  `json:"used"`
	Claims  []contactClaimReport `json:"claims"`
}

func (i *contactInvite) report(id string, now int64) contactReport {
	r := contactReport{ID: id, State: "open", Created: i.Created, Until: i.Until, Uses: i.Uses, Used: len(i.Claims), Claims: []contactClaimReport{}}
	switch {
	case i.Closed != 0:
		r.State = "revoked"
	case i.Until <= now:
		r.State = "expired"
	case len(i.Claims) >= i.Uses:
		r.State = "used"
	}
	for _, c := range i.Claims {
		state := "waiting"
		if c.Settled {
			state = "settled"
		} else if c.Lapsed {
			state = "lapsed"
		}
		r.Claims = append(r.Claims, contactClaimReport{c.ID, state})
	}
	return r
}

func (s *spool) contactAPI(w http.ResponseWriter, r *http.Request) {
	if r.Method != "POST" || r.URL.RawQuery != "" || r.Header.Get("Content-Type") != "application/json" {
		w.WriteHeader(400)
		return
	}
	s.mu.Lock()
	actor := s.access.session(r, s.now().Unix())
	s.mu.Unlock()
	if actor == "" {
		w.WriteHeader(401)
		return
	}
	var q contactRequest
	decoder := json.NewDecoder(http.MaxBytesReader(w, r.Body, 2048))
	decoder.DisallowUnknownFields()
	if decoder.Decode(&q) != nil || decoder.Decode(&struct{}{}) != io.EOF {
		w.WriteHeader(400)
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.access.session(r, s.now().Unix()) != actor {
		w.WriteHeader(401)
		return
	}
	if s.purgeLocked() != nil {
		w.WriteHeader(503)
		return
	}
	status, body := s.contactChange(actor, q)
	if body == nil {
		w.WriteHeader(status)
		return
	}
	respond(w, status, body)
}

// Caller holds the spool lock through the commit. That lock and one SQLite
// transaction make the use count, claim and both mailboxes a single change.
func (s *spool) contactChange(actor string, q contactRequest) (int, any) {
	now := s.now().Unix()
	if q.Action == "claim" {
		return s.claimContact(actor, q, now)
	}
	if q.Action == "list" {
		list := []contactReport{}
		for id, item := range s.contacts {
			if item.Owner == actor {
				list = append(list, item.report(id, now))
			}
		}
		slices.SortFunc(list, func(a, b contactReport) int {
			return cmp.Or(cmp.Compare(b.Created, a.Created), strings.Compare(a.ID, b.ID))
		})
		return 200, map[string]any{"invites": list}
	}
	if !validID.MatchString(q.ID) {
		return 400, nil
	}
	item := s.contacts[q.ID]
	if q.Action == "create" {
		return s.createContact(actor, q, item, now)
	}
	// Never tell another device whether an identifier exists.
	if item == nil || item.Owner != actor {
		return 404, nil
	}
	switch q.Action {
	case "revoke":
		if item.Closed == 0 {
			clone := *item
			clone.Closed = now
			if s.commitAll(nil, map[string]*contactInvite{q.ID: &clone}) != nil {
				return 503, nil
			}
			item = &clone
		}
		return 200, item.report(q.ID, now)
	case "collect", "settle":
		n := slices.IndexFunc(item.Claims, func(c contactClaim) bool { return c.ID == q.Claim })
		if n < 0 {
			return 404, nil
		}
		claim := item.Claims[n]
		if q.Action == "settle" {
			if !claim.Settled && !claim.Lapsed {
				clone := *item
				clone.Claims = slices.Clone(item.Claims)
				clone.Claims[n].Settled = true
				if s.commitAll(nil, map[string]*contactInvite{q.ID: &clone}) != nil {
					return 503, nil
				}
			}
			return 204, nil
		}
		if s.slots[claim.Mine] == nil || s.slots[claim.Other] == nil {
			return 410, nil
		}
		return 200, map[string]string{"setup": s.contactSetup(q.ID, claim, true)}
	}
	return 400, nil
}

func (s *spool) createContact(actor string, q contactRequest, prior *contactInvite, now int64) (int, any) {
	if !digestPattern.MatchString(q.Digest) || q.Uses < 1 || q.Uses > inviteUses ||
		q.Seconds < int64(inviteMinimum/time.Second) || q.Seconds > int64(inviteMaximum/time.Second) {
		return 400, nil
	}
	if prior != nil {
		// Repeat a request whose response was lost. Never extend or replace.
		if prior.Owner == actor && prior.Digest == q.Digest && prior.Uses == q.Uses && prior.Until-prior.Created == q.Seconds {
			return 200, prior.report(q.ID, now)
		}
		return 409, nil
	}
	if s.contactBusy("create", actor, inviteCreates, now) {
		return 429, nil
	}
	open := 0
	for _, item := range s.contacts {
		if item.Digest == q.Digest {
			return 409, nil
		}
		if item.Owner == actor && item.open(now) {
			open++
		}
	}
	if open >= inviteActive {
		return 429, nil
	}
	changes := s.trimContacts(actor, now)
	item := &contactInvite{Digest: q.Digest, Owner: actor, Created: now, Until: now + q.Seconds, Uses: q.Uses}
	changes[q.ID] = item
	if s.commitAll(nil, changes) != nil {
		return 503, nil
	}
	return 201, item.report(q.ID, now)
}

func (s *spool) claimContact(actor string, q contactRequest, now int64) (int, any) {
	if !contactCodePattern.MatchString(q.Code) {
		return 400, nil
	}
	if s.contactBusy("claim", actor, inviteAttempts, now) {
		return 429, nil
	}
	digest := contactDigest(q.Code)
	id := ""
	for key, item := range s.contacts {
		if item.Digest == digest {
			id = key
			break
		}
	}
	item := s.contacts[id]
	if item == nil || item.Owner == actor {
		return 404, nil
	}
	// The same device always gets its first pairing back, even after the
	// invitation fills, expires or is revoked. A retry cannot use a second place.
	if n := slices.IndexFunc(item.Claims, func(c contactClaim) bool { return c.Guest == actor }); n >= 0 {
		claim := item.Claims[n]
		if s.slots[claim.Mine] == nil || s.slots[claim.Other] == nil {
			return 410, nil
		}
		return 200, map[string]string{"setup": s.contactSetup(id, claim, false)}
	}
	if !item.open(now) || s.access.Devices[item.Owner].State != "active" {
		return 410, nil
	}
	if s.full(actor) || s.full(item.Owner) || len(s.slots)+2 > s.capacity() {
		return 429, nil
	}
	secret := func(label string) string { return s.contactSecret(id, actor, label) }
	claim := contactClaim{ID: hash([]byte(secret("claim")))[:32], Guest: actor,
		Mine: hash([]byte(secret("a")))[:32], Other: hash([]byte(secret("b")))[:32], Until: now + int64(inviteGrace/time.Second)}
	if s.slots[claim.Mine] != nil || s.slots[claim.Other] != nil {
		return 409, nil
	}
	box := func(label, reader, writer string) *slot {
		return &slot{ReadID: reader, WriteID: writer, Reader: hash([]byte(secret(label + "/read"))),
			Writer: hash([]byte(secret(label + "/write"))), Owner: hash([]byte(secret(label + "/owner")))}
	}
	clone := *item
	clone.Claims = append(slices.Clone(item.Claims), claim)
	if s.commitAll(map[string]*slot{claim.Mine: box("a", item.Owner, actor), claim.Other: box("b", actor, item.Owner)},
		map[string]*contactInvite{id: &clone}) != nil {
		return 503, nil
	}
	// The guest's first envelope also sends a background wake.
	s.signal(item.Owner)
	return 200, map[string]string{"setup": s.contactSetup(id, claim, false)}
}

func (s *spool) contactSecret(id, guest, label string) string {
	mac := hmac.New(sha256.New, []byte(s.admin))
	mac.Write([]byte("contact/v1/" + id + "/" + guest + "/" + label))
	return base64.RawURLEncoding.EncodeToString(mac.Sum(nil))
}

func (s *spool) contactSetup(id string, c contactClaim, creator bool) string {
	secret := func(label string) string { return s.contactSecret(id, c.Guest, label) }
	if creator {
		return "spr1." + c.Mine + "." + secret("a/read") + "." + c.Other + "." + secret("b/write")
	}
	return "spr1." + c.Other + "." + secret("b/read") + "." + c.Mine + "." + secret("a/write")
}
