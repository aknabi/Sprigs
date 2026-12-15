package main

import (
	"bytes"
	"context"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"time"
)

// A slot is either a normal mailbox, a federated inbox (local reader),
// or a durable outbox (local writer). Stored records are immutable.
func (s *spool) enqueueLocked(slotID, id string, body []byte, media string, deadline int64, blob []byte) int {
	clone := *s.slots[slotID]
	messages := clone.Messages
	digest := hash(body)
	for _, e := range messages {
		if e.ID == id {
			if e.Digest != digest || e.Media != media {
				return 409
			}
			return 204
		}
	}
	if s.invites && len(messages) >= 256 {
		kept := make([]record, 0, len(messages))
		for i, e := range messages {
			if len(e.Bytes) > 0 || i >= len(messages)-128 {
				kept = append(kept, e)
			}
		}
		messages = kept
	}
	if (!s.invites && len(messages) >= 32) || len(messages) >= 256 {
		return 429
	}
	outgoing := clone.Remote != nil && clone.WriteID != ""
	if outgoing {
		if s.federation == nil || !s.names.authorizes(*clone.Remote, "") {
			return 503
		}
		if media != "" {
			st, err := os.Stat(s.mediaPath(media))
			if err != nil || !st.Mode().IsRegular() || st.Size() > mediaLimit {
				return 410
			}
		}
	}
	if !s.queueFits(&clone, len(body)) {
		if clone.Remote != nil {
			s.names.peers.limited(clone.Remote.Node, s.now().Unix())
		}
		return 429
	}
	if len(blob) > 0 {
		if status := s.saveMediaLocked(media, blob, clone.Remote.Node); status != 201 && status != 204 {
			return status
		}
	}
	ttl := lifetime
	if s.access != nil {
		ttl = time.Duration(s.access.Policy.Hours) * time.Hour
	}
	until := s.now().Add(ttl).Unix()
	if deadline > 0 {
		until = min(until, deadline)
	}
	clone.Messages = append(messages, record{ID: id, Bytes: body, Digest: digest, Until: until, Media: media})
	if s.commit(slotID, &clone) != nil {
		return 503
	}
	if outgoing {
		s.federation.notify()
	} else {
		s.signal(clone.ReadID)
		s.queueHint(clone.ReadID)
	}
	return 201
}

// Limit live payloads across all mailboxes. Acknowledged retry markers
// remain subject to the existing per-mailbox count and expiry bounds.
func (s *spool) queueFits(dest *slot, size int) bool {
	if s.access == nil {
		return true
	}
	total, remote, peer := size, size, size
	for _, box := range s.slots {
		for _, m := range box.Messages {
			total += len(m.Bytes)
			if dest.Remote != nil && box.Remote != nil {
				remote += len(m.Bytes)
				if dest.Remote.Node == box.Remote.Node {
					peer += len(m.Bytes)
				}
			}
		}
	}
	return total <= 64<<20 && (dest.Remote == nil || remote <= 32<<20 && peer <= 8<<20)
}

func (s *spool) mediaPath(digest string) string {
	return filepath.Join(filepath.Dir(s.file), "attachments", digest)
}

// Membership comes exclusively from the verified, unexpired delegation.
// Existing pairs do not depend on fresh handle snapshots or a live writer.
func (d *nameDirectory) chatPolicy(remote remoteRoute) (delegation, bool) {
	d.mu.Lock()
	defer d.mu.Unlock()
	p := d.trusted.current()
	return p, d.shared && p.Federation && p.Network == remote.Network && p.Expires > d.now() &&
		p.Nodes[d.self] != "" && remote.Node != d.self && p.Nodes[remote.Node] != "" && !d.peers.blocked(remote.Node, p.Nodes[remote.Node])
}
func (d *nameDirectory) authorizes(remote remoteRoute, policy string) bool {
	p, ok := d.chatPolicy(remote)
	return ok && (policy == "" || p.id() == policy)
}

// The signature covers the direction, pair, sender account, payload digests,
// expiry and current policy. Neither the destination nor a URL is caller-chosen.
type transit struct {
	Policy, From, To, Account, Slot, Other, Nonce string
	Until                                         int64
	ID, Digest, Media                             string
	Length                                        int
	Expires                                       int64
}
type transitReceipt struct {
	Request string
	Status  int
}

func (m transit) receipt(status int) transitReceipt {
	return transitReceipt{hash(signingBytes("transit", m)), status}
}
func (m transit) claim() bool { return m.ID == "" }
func (m transit) valid(now int64) bool {
	if m.Until <= now || m.Until > now+60 || !canonical(m.Nonce, 32) || !canonical(m.Account, 32) ||
		!validID.MatchString(m.Slot) || !validID.MatchString(m.Other) || m.Slot == m.Other {
		return false
	}
	if m.claim() {
		return m.Digest == "" && m.Media == "" && m.Length == 0 && m.Expires == 0
	}
	return validID.MatchString(m.ID) && mediaName.MatchString(m.Digest) &&
		(m.Media == "" || mediaName.MatchString(m.Media)) && m.Length > 0 && m.Length <= maxBytes &&
		m.Expires > now && m.Expires <= now+720*3600+60
}

func (s *spool) postRemote(ctx context.Context, device, slotID string, route remoteRoute, e record) int {
	d := s.names
	p, ok := d.chatPolicy(route)
	if !ok {
		return 503
	}
	m := transit{Policy: p.id(), From: d.self, To: route.Node, Account: d.account(device), Slot: slotID, Other: route.Other,
		Nonce: token(), Until: d.now() + 45, ID: e.ID, Digest: e.Digest, Length: len(e.Bytes), Media: e.Media, Expires: e.Until}
	if !m.valid(d.now()) {
		return 503
	}
	size := int64(len(e.Bytes))
	if e.Media != "" {
		st, err := os.Stat(s.mediaPath(e.Media))
		if err != nil || !st.Mode().IsRegular() || st.Size() > mediaLimit {
			return 503
		}
		size += st.Size()
	}
	permit, status := d.peers.begin(ctx, route.Node, p.Nodes[route.Node], outgoingMail, size, d.now())
	if status != 200 {
		return status
	}
	attempted, authenticated := false, false
	defer func() { permit.finish(d.now(), attempted, authenticated) }()
	body := e.Bytes
	if e.Media != "" {
		payload, err := s.outboundMedia(e.Media, route.Node)
		if err != nil {
			return 503
		}
		body = append(bytes.Clone(body), payload...)
	}
	req, err := http.NewRequestWithContext(permit.ctx, "POST", p.Nodes[route.Node]+"/federation/v1/forward", bytes.NewReader(body))
	if err != nil {
		return 503
	}
	req.Header.Set("Content-Type", "application/octet-stream")
	req.Header.Set("Sprigs-Transit", name64.EncodeToString(marshal(m)))
	req.Header.Set("Sprigs-Proof", nameSign(d.key, "transit", m))
	attempted = true
	res, err := d.client.Do(req)
	if err != nil {
		return 503
	}
	defer res.Body.Close()
	if !nameVerify(route.Node, "transit-receipt", m.receipt(res.StatusCode), res.Header.Get("Sprigs-Receipt")) {
		return 503
	}
	authenticated = true
	switch res.StatusCode {
	case 200, 403, 404, 409, 429:
		return res.StatusCode
	}
	return 503
}

func (s *spool) outboundMedia(key, peer string) ([]byte, error) {
	f, err := os.Open(s.mediaPath(key))
	if err != nil {
		return nil, err
	}
	defer f.Close()
	st, err := f.Stat()
	s.mu.Lock()
	ttl := time.Duration(s.access.Policy.Hours) * time.Hour
	s.mu.Unlock()
	if err != nil || !st.Mode().IsRegular() || st.Size() > mediaLimit || !st.ModTime().Add(ttl).After(s.now()) {
		return nil, errTrust
	}
	data, err := io.ReadAll(io.LimitReader(f, mediaLimit+1))
	if err != nil || len(data) > mediaLimit || hash(data) != key {
		return nil, errTrust
	}
	if s.budget.reserveFor(s.now(), int64(len(data)), peer) != 200 {
		s.names.peers.limited(peer, s.now().Unix())
		return nil, errTrust
	}
	return data, nil
}

func (s *spool) receiveRemote(w http.ResponseWriter, r *http.Request) {
	d := s.names
	var m transit
	raw, err := name64.DecodeString(r.Header.Get("Sprigs-Transit"))
	if r.Method != "POST" || r.URL.RawQuery != "" || r.Header.Get("Content-Type") != "application/octet-stream" ||
		len(r.Header.Values("Sprigs-Transit")) != 1 || len(r.Header.Values("Sprigs-Proof")) != 1 || err != nil ||
		len(raw) > 2048 || decodeNames(raw, &m) != nil || !m.valid(d.now()) || m.To != d.self ||
		!canonical(m.From, 32) {
		w.WriteHeader(403)
		return
	}
	d.mu.Lock()
	p := d.trusted.current()
	ok := d.shared && p.Federation && p.Expires > d.now() && p.Nodes[m.From] != "" && m.From != d.self && !d.peers.blocked(m.From, p.Nodes[m.From])
	d.mu.Unlock()
	if !ok || p.id() != m.Policy || !nameVerify(m.From, "transit", m, r.Header.Get("Sprigs-Proof")) {
		w.WriteHeader(403)
		return
	}
	limit := m.Length
	if m.Media != "" {
		limit += mediaLimit
	}
	size := r.ContentLength
	if size < 0 {
		size = int64(limit)
	}
	if size < int64(m.Length) || size > int64(limit) {
		w.WriteHeader(400)
		return
	}
	permit, status := d.peers.begin(r.Context(), m.From, p.Nodes[m.From], incomingMail, size, d.now())
	if status != 200 {
		w.WriteHeader(status)
		return
	}
	defer permit.finish(0, false, false)
	select {
	case s.federation.incoming <- struct{}{}:
		defer func() { <-s.federation.incoming }()
	default:
		w.WriteHeader(429)
		return
	}
	// Check the route before accepting any large upload and again after reading.
	s.mu.Lock()
	status = s.allowRemote(m)
	s.mu.Unlock()
	if status == 200 {
		payload, err := io.ReadAll(http.MaxBytesReader(w, r.Body, int64(limit)))
		if err != nil || len(payload) < m.Length || !m.claim() && hash(payload[:m.Length]) != m.Digest ||
			m.Media != "" && (len(payload) < m.Length+29 || hash(payload[m.Length:]) != m.Media) {
			status = 400
		} else {
			s.mu.Lock()
			if permit.ctx.Err() != nil {
				status = 403
			} else {
				status = s.applyRemote(m, payload)
			}
			s.mu.Unlock()
		}
	}
	w.Header().Set("Sprigs-Receipt", nameSign(d.key, "transit-receipt", m.receipt(status)))
	w.WriteHeader(status)
}

// Caller holds s.mu. No remote request can create a mailbox or authorize
// another connection. Only the exact node and account bound at pairing may send.
func (s *spool) allowRemote(m transit) int {
	box := s.slots[m.Slot]
	if box == nil || box.Remote == nil || box.ReadID == "" || s.access.Devices[box.ReadID].State != "active" {
		return 404
	}
	remote := *box.Remote
	if remote.Other != m.Other || remote.Node != m.From || remote.Account != m.Account ||
		!m.valid(s.now().Unix()) || !s.names.authorizes(remote, m.Policy) {
		return 403
	}
	if m.claim() {
		if box.Pair == nil || box.Pair.Claim == "" && box.Pair.Expiry <= s.now().Unix() {
			return 404
		}
	} else if box.Pair != nil && box.Pair.Claim == "" {
		return 403
	}
	return 200
}

func (s *spool) applyRemote(m transit, payload []byte) int {
	if status := s.allowRemote(m); status != 200 {
		return status
	}
	if m.claim() {
		clone := *s.slots[m.Slot]
		pair := *clone.Pair
		if pair.Claim != "" {
			return 200
		}
		pair.Claim = m.Account
		clone.Pair = &pair
		if s.commit(m.Slot, &clone) != nil {
			return 503
		}
		s.federation.notify()
		return 200
	}
	if s.purgeLocked() != nil {
		return 503
	}
	status := s.enqueueLocked(m.Slot, m.ID, bytes.Clone(payload[:m.Length]), m.Media, m.Expires, payload[m.Length:])
	if status == 201 || status == 204 {
		return 200
	}
	return status
}
