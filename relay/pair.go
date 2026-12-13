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
	Expiry                int64
}

var invitationPattern = regexp.MustCompile("^[A-HJ-NP-Z2-9]{12}$")
var claimantPattern = regexp.MustCompile("^[A-Za-z0-9_-]{43}$")

func (s *spool) capacity() int {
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
	first, second := s.slots[a], s.slots[b]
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
			if len(s.slots)+2 > s.capacity() {
				w.WriteHeader(429)
				return
			}
			makeSlot := func(id string) *slot {
				return &slot{
					Reader: hash([]byte(derive(id + "/read"))), Writer: hash([]byte(derive(id + "/write"))), Owner: hash([]byte(derive(id + "/owner"))),
				}
			}
			first, second = makeSlot(a), makeSlot(b)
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
		if first.Pair.Claim == "" {
			pair := *first.Pair
			pair.Claim = caller
			clone := *first
			clone.Pair = &pair
			if s.commit(a, &clone) != nil {
				w.WriteHeader(503)
				return
			}
		}
		a, b = b, a
	}
	w.Header().Set("Content-Type", "text/plain")
	_, _ = w.Write([]byte("spr1." + a + "." + derive(a+"/read") + "." + b + "." + derive(b+"/write")))
}
