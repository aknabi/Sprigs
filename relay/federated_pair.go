package main

import (
	"crypto/hmac"
	"crypto/sha256"
	"net/http"
	"strings"
)

// Both homes derive the same slot IDs, but issue independent, local-only
// mailbox credentials. A relay never receives the other home's device token.
type remoteRoute struct {
	Network, Node, Account, Other string
}

type remotePair struct {
	mine, theirs, reader, writer, lookup string
	network, node, account, device       string
	create                               bool
}

func (d *nameDirectory) chatEnabled() bool {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.shared && d.trusted.current().Federation && d.trusted.current().Expires > d.now()
}

// Resolve exactly one live introduction in the caller's own inbox. The
// request and its encrypted reply carry the same endpoints in reverse order.
func (s *spool) resolvePair(r *http.Request, code, id string, create bool) (remotePair, int) {
	d := s.names
	device := s.access.session(r, s.now().Unix())
	if device == "" {
		return remotePair{}, 401
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	p := d.trusted.current()
	if !d.shared || !p.Federation || !d.live() {
		return remotePair{}, 403
	}
	account := d.account(device)
	n, ok := d.inbox.Notes[id]
	if !ok || n.To != d.self || n.Recipient != account || n.From == d.self || p.Nodes[n.From] == "" ||
		d.peers.blocked(n.From, p.Nodes[n.From]) || n.Network != p.Network || n.Until <= d.now() || create == (n.Kind == "reply") ||
		d.inbox.Deny[account][n.Account] || d.inbox.Deny[account][n.Sender] {
		return remotePair{}, 404
	}
	request, inviter, guest := n.ID, account, n.Account
	if !create {
		request, inviter, guest = n.Target, n.Account, account
	}
	basis := strings.Join([]string{"Sprigs/federation/pair/v1", p.Network, request, inviter, guest, code}, "/")
	a, b := hash([]byte(basis + "/a"))[:32], hash([]byte(basis + "/b"))[:32]
	if !create {
		a, b = b, a
	}
	derive := func(label string) string {
		mac := hmac.New(sha256.New, []byte(s.admin))
		mac.Write([]byte(label))
		return name64.EncodeToString(mac.Sum(nil))
	}
	return remotePair{mine: a, theirs: b, reader: derive("federation/read/" + a), writer: derive("federation/write/" + b),
		lookup: hash([]byte(derive("pairs/v2/" + code + "/a")))[:32], network: p.Network, node: n.From, account: n.Account, device: device, create: create}, 200
}

func (p remotePair) route(other string) remoteRoute {
	return remoteRoute{Network: p.network, Node: p.node, Account: p.account, Other: other}
}

func (s *spool) checkPair(p remotePair) (bool, int) {
	if s.purgeLocked() != nil {
		return false, 503
	}
	a, b := s.slots[p.mine], s.slots[p.theirs]
	if a != nil || b != nil {
		if a == nil || b == nil || a.Remote == nil || b.Remote == nil || *a.Remote != p.route(p.theirs) || *b.Remote != p.route(p.mine) ||
			a.ReadID != p.device || b.WriteID != p.device || a.Reader != hash([]byte(p.reader)) || b.Writer != hash([]byte(p.writer)) {
			return false, 409
		}
		return true, 200
	}
	if p.create {
		if s.slots[p.lookup] != nil {
			return false, 409
		}
		for _, box := range s.slots {
			if box.Pair != nil && box.Pair.Lookup == p.lookup && box.Pair.Creator == p.device {
				return false, 409
			}
		}
	}
	if s.full(p.device) || len(s.slots)+2 > s.capacity() {
		return false, 429
	}
	return false, 200
}

func (s *spool) federatedPair(w http.ResponseWriter, r *http.Request) {
	code, id := r.Header.Get("X-Invitation"), r.Header.Get("X-Introduction")
	if r.Method != "POST" || r.URL.RawQuery != "" || len(r.Header.Values("X-Invitation")) != 1 ||
		len(r.Header.Values("X-Introduction")) != 1 || !invitationPattern.MatchString(code) || !validID.MatchString(id) {
		w.WriteHeader(400)
		return
	}
	create := r.URL.Path == "/v2/federated-invite"
	s.mu.Lock()
	p, status := s.resolvePair(r, code, id, create)
	if status != 200 {
		s.mu.Unlock()
		w.WriteHeader(status)
		return
	}
	exists, status := s.checkPair(p)
	if !exists && status == 200 && !create {
		d := s.names
		d.mu.Lock()
		allowed := d.limit("chat/"+d.account(p.device), 12)
		d.mu.Unlock()
		if !allowed {
			s.mu.Unlock()
			w.WriteHeader(429)
			return
		}
		// No locks across hosts. A lost receipt can repeat this exact claim.
		s.mu.Unlock()
		status = s.postRemote(r.Context(), p.device, p.theirs, p.route(p.mine), record{})
		s.mu.Lock()
		if status == 200 {
			current, result := s.resolvePair(r, code, id, create)
			if result != 200 || current != p {
				status = 403
			} else {
				exists, status = s.checkPair(p)
			}
		}
	}
	if !exists && status == 200 {
		inbound, outbound := p.route(p.theirs), p.route(p.mine)
		a := &slot{Remote: &inbound, ReadID: p.device, Reader: hash([]byte(p.reader))}
		b := &slot{Remote: &outbound, WriteID: p.device, Writer: hash([]byte(p.writer))}
		if create {
			a.Pair = &pairInfo{Other: p.theirs, Creator: p.device, Expiry: s.now().Unix() + 900, Lookup: p.lookup}
		}
		if s.commitMany(map[string]*slot{p.mine: a, p.theirs: b}) != nil {
			status = 503
		}
	}
	s.mu.Unlock()
	if status != 200 {
		w.WriteHeader(status)
		return
	}
	w.Header().Set("Content-Type", "text/plain")
	_, _ = w.Write([]byte("sprf." + p.mine + "." + p.reader + "." + p.theirs + "." + p.writer))
}
