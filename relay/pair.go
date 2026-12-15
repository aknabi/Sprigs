package main

import (
	"crypto/hmac"
	"crypto/sha256"
	"encoding/base64"
	"net/http"
	"regexp"
	"time"
)

// Ephemeral rendezvous for an isolated development relay. No name or address book.
type pairInfo struct {
	Other, Creator, Claim string
	Lookup                string `json:",omitempty"`
	Expiry                int64
}

var invitationPattern = regexp.MustCompile("^[A-HJ-NP-Z2-9]{12}$")
var claimantPattern = regexp.MustCompile("^[A-Za-z0-9_-]{43}$")

func (s *spool) capacity() int {
	if s.access != nil {
		return min(16384, s.access.Policy.Members*s.access.Policy.Pairs*2)
	}
	if s.invites {
		return 256
	}
	return 32
}

// Caller holds the spool lock. Derive capabilities independently so an interrupted
// response can be replayed to the same installation, without storing raw tokens.
func (s *spool) pair(w http.ResponseWriter, r *http.Request, raw, caller string) {
	code := r.Header.Get("X-Invitation")
	if len(r.Header.Values("X-Invitation")) != 1 || !invitationPattern.MatchString(code) || !claimantPattern.MatchString(raw) {
		w.WriteHeader(400)
		return
	}
	if err := s.purgeLocked(); err != nil {
		w.WriteHeader(503)
		return
	}
	derive := func(label string) string {
		mac := hmac.New(sha256.New, []byte(s.admin))
		mac.Write([]byte("pairs/v2/" + code + "/" + label))
		return base64.RawURLEncoding.EncodeToString(mac.Sum(nil))
	}
	a, b := hash([]byte(derive("a")))[:32], hash([]byte(derive("b")))[:32]
	if s.names != nil && s.names.shared {
		for key, box := range s.slots {
			if box.Pair != nil && box.Pair.Lookup == a && box.Pair.Creator == caller {
				if r.URL.Path != "/v2/cancel" && r.URL.Path != "/v2/invitation-status" {
					w.WriteHeader(409)
					return
				}
				a, b = key, box.Pair.Other
				break
			}
		}
	}
	first, second := s.slots[a], s.slots[b]
	if r.URL.Path == "/v2/invitation-status" {
		// Only a creator can distinguish a live invitation from an unknown one.
		status := "expired"
		if first != nil && first.Pair != nil && first.Pair.Creator == caller {
			status = "waiting"
			if first.Pair.Claim != "" {
				status = "claimed"
			}
		}
		w.Header().Set("Content-Type", "text/plain")
		_, _ = w.Write([]byte(status))
		return
	}
	if r.URL.Path == "/v2/cancel" {
		// Once claimed the inviter can decline through the encrypted channel.
		// Never invalidate an established pair with an old invitation.
		if first == nil || first.Pair == nil || first.Pair.Creator != caller {
			w.WriteHeader(404)
		} else if first.Pair.Claim != "" {
			w.WriteHeader(409)
		} else if s.commitMany(map[string]*slot{a: nil, b: nil}) != nil {
			w.WriteHeader(503)
		} else {
			w.WriteHeader(204)
		}
		return
	}
	if r.URL.Path == "/v2/invite" {
		if first == nil && second == nil {
			if s.full(caller) || len(s.slots)+2 > s.capacity() {
				w.WriteHeader(429)
				return
			}
			makeSlot := func(id string) *slot {
				return &slot{
					Reader: hash([]byte(derive(id + "/read"))), Writer: hash([]byte(derive(id + "/write"))), Owner: hash([]byte(derive(id + "/owner"))),
				}
			}
			first, second = makeSlot(a), makeSlot(b)
			first.ReadID = caller
			second.WriteID = caller
			first.Pair = &pairInfo{Other: b, Creator: caller, Expiry: s.now().Add(15 * time.Minute).Unix()}
			if s.commitMany(map[string]*slot{a: first, b: second}) != nil {
				w.WriteHeader(503)
				return
			}
		} else if first == nil || second == nil || first.Pair == nil || first.Pair.Creator != caller {
			w.WriteHeader(409)
			return
		}
	} else {
		if first == nil || second == nil || first.Pair == nil || first.Pair.Creator == caller ||
			(first.Pair.Claim != "" && first.Pair.Claim != caller) {
			w.WriteHeader(404)
			return
		}
		if s.access != nil && s.access.Devices[first.Pair.Creator].State != "active" {
			w.WriteHeader(403)
			return
		}
		if first.Pair.Claim == "" {
			if s.full(caller) {
				w.WriteHeader(429)
				return
			}
			pair := *first.Pair
			pair.Claim = caller
			clone := *first
			clone.Pair = &pair
			other := *second
			other.ReadID = caller
			clone.WriteID = caller
			if s.commitMany(map[string]*slot{a: &clone, b: &other}) != nil {
				w.WriteHeader(503)
				return
			}
		}
		a, b = b, a
	}
	w.Header().Set("Content-Type", "text/plain")
	_, _ = w.Write([]byte("spr1." + a + "." + derive(a+"/read") + "." + b + "." + derive(b+"/write")))
}

func (s *spool) full(id string) bool {
	if s.access == nil {
		return false
	}
	n := 0
	for _, box := range s.slots {
		if box.ReadID == id {
			n++
		}
	}
	return n >= s.access.Policy.Pairs
}
