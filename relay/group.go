package main

import (
	"encoding/json"
	"io"
	"net/http"
	"time"
)

// A group route is delivery-only. There is deliberately no per-recipient PUT,
// shared mailbox secret or authority to contact another member directly.
type groupRoute struct {
	ID, Owner    string
	PendingUntil int64
	Epoch        uint64
	LastCommit   string
}

type groupRequest struct {
	Action, Group, Target, ID string
	Epoch                     uint64
	Wire, Welcome             string
}

func (s *spool) groupAPI(w http.ResponseWriter, r *http.Request) {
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
	var input groupRequest
	decoder := json.NewDecoder(http.MaxBytesReader(w, r.Body, 180000))
	decoder.DisallowUnknownFields()
	if decoder.Decode(&input) != nil || decoder.Decode(&struct{}{}) != io.EOF || !canonical(input.Group, 32) {
		w.WriteHeader(400)
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.access.session(r, s.now().Unix()) != actor {
		w.WriteHeader(401)
		return
	}
	if err := s.purgeLocked(); err != nil {
		w.WriteHeader(503)
		return
	}
	status, body := s.groupChange(actor, input)
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	if body != nil {
		json.NewEncoder(w).Encode(body)
	}
}

func (s *spool) groupChange(actor string, q groupRequest) (int, any) {
	boxes := map[string]*slot{}
	var root, mine string
	for id, b := range s.slots {
		if b.Group == nil || b.Group.ID != q.Group {
			continue
		}
		boxes[id] = b
		if b.ReadID == b.Group.Owner {
			root = id
		}
		if b.ReadID == actor {
			mine = id
		}
	}
	now := s.now().Unix()
	save := func(changes map[string]*slot) (int, any) {
		if err := s.commitMany(changes); err != nil {
			return 503, nil
		}
		return 204, nil
	}
	if q.Action == "create" || q.Action == "offer" {
		if !canonical(q.Target, 32) {
			return 400, nil
		}
		id := hash([]byte("group/v4/" + q.Group + "/" + q.Target))[:32]
		create := q.Action == "create"
		if mine != "" {
			if mine == id && create == (root == mine) {
				return 204, nil
			}
			return 409, nil
		}
		g := &groupRoute{ID: q.Group, Owner: actor}
		if create {
			if len(boxes) != 0 {
				return 409, nil
			}
		} else {
			if root == "" {
				return 403, nil
			}
			g.Owner = boxes[root].ReadID
			// The applicant must already have an owner channel and explicitly opt in.
			paired := false
			for _, b := range s.slots {
				if b.Group == nil && b.Remote == nil && b.ReadID == actor && b.WriteID == g.Owner {
					paired = true
					break
				}
			}
			if !paired {
				return 403, nil
			}
			g.PendingUntil = now + 900
		}
		if len(boxes) >= 21 || s.full(actor) || len(s.slots) >= s.capacity() {
			return 429, nil
		}
		if s.slots[id] != nil {
			return 409, nil
		}
		return save(map[string]*slot{id: {ReadID: actor, Group: g}})
	}
	if root == "" || mine == "" {
		return 403, nil
	}
	self := boxes[mine]
	owner := boxes[root].Group
	if q.Action == "close" && root == mine {
		for id := range boxes {
			boxes[id] = nil
		}
		return save(boxes)
	}
	if q.Action == "withdraw" && self.Group.PendingUntil != 0 {
		return save(map[string]*slot{mine: nil})
	}
	if self.Group.PendingUntil != 0 {
		return 403, nil
	}
	switch q.Action {
	case "read":
		if e, ok := firstLive(self, now); ok {
			return 200, map[string]string{"id": e.ID, "wire": name64.EncodeToString(e.Bytes)}
		}
		return 204, nil
	case "ack":
		if !validID.MatchString(q.ID) {
			return 400, nil
		}
		for i, e := range self.Messages {
			if e.ID == q.ID && e.Bytes != nil {
				clone := *self
				clone.Messages = append([]record(nil), self.Messages...)
				clone.Messages[i].Bytes = nil
				return save(map[string]*slot{mine: &clone})
			}
		}
		return 204, nil
	}
	if !validID.MatchString(q.ID) {
		return 400, nil
	}
	payload, err := name64.DecodeString(q.Wire)
	if err != nil || len(payload) == 0 || len(payload) > maxBytes {
		return 400, nil
	}
	changes := map[string]*slot{}
	target := hash([]byte("group/v4/" + q.Group + "/" + q.Target))[:32]
	var welcome []byte
	switch q.Action {
	case "add", "remove", "rotate":
		if root != mine {
			return 403, nil
		}
		operation, _ := json.Marshal(q)
		fingerprint := hash(operation)
		if owner.LastCommit == fingerprint {
			return 204, nil
		}
		if q.Epoch != owner.Epoch+1 {
			return 409, nil
		}
		if q.Action != "rotate" {
			b := boxes[target]
			if b == nil || target == root || (b.Group.PendingUntil > now) != (q.Action == "add") {
				return 403, nil
			}
			if q.Action == "remove" {
				changes[target] = nil
			} else {
				if s.access.Devices[b.ReadID].State != "active" {
					return 403, nil
				}
				welcome, err = name64.DecodeString(q.Welcome)
				if err != nil || len(welcome) == 0 || len(welcome) > maxBytes {
					return 400, nil
				}
			}
		}
		clone, updated := *self, *owner
		updated.LastCommit = fingerprint
		updated.Epoch = q.Epoch
		clone.Group = &updated
		changes[root] = &clone
	case "send":
		if owner.Epoch != q.Epoch {
			return 409, nil
		}
	default:
		return 400, nil
	}
	// Check the whole batch before writing a single recipient's mailbox.
	bytes := 0
	destinations := []string{}
	for id, box := range boxes {
		joining := q.Action == "add" && id == target
		if id == mine || (q.Action == "remove" && id == target) || (box.Group.PendingUntil != 0 && !joining) {
			continue
		}
		if s.access.Devices[box.ReadID].State == "revoked" {
			if q.Action == "remove" {
				continue
			}
			return 409, nil
		}
		body := payload
		clone := *box
		if joining {
			g := *box.Group
			g.PendingUntil = 0
			clone.Group = &g
			body = welcome
		}
		digest := hash(body)
		duplicate := false
		for _, e := range box.Messages {
			if e.ID == q.ID {
				if e.Digest != digest {
					return 409, nil
				}
				duplicate = true
			}
		}
		if duplicate {
			continue
		}
		records := box.Messages
		if len(records) >= 256 {
			records = nil
			for i, e := range box.Messages {
				if e.Bytes != nil || i >= 128 {
					records = append(records, e)
				}
			}
			if len(records) >= 256 {
				return 429, nil
			}
		}
		until := now + int64(s.access.Policy.Hours)*int64(time.Hour/time.Second)
		clone.Messages = append(append([]record(nil), records...), record{ID: q.ID, Bytes: body, Digest: digest, Until: until})
		bytes += len(body)
		destinations = append(destinations, box.ReadID)
		changes[id] = &clone
	}
	if len(changes) == 0 {
		return 204, nil
	}
	if !s.queueFits(self, bytes) {
		return 429, nil
	}
	if status, _ := save(changes); status != 204 {
		return status, nil
	}
	for _, to := range destinations {
		s.signal(to)
		s.queueHint(to)
	}
	return 201, nil
}
