package main

import (
	"fmt"
	"sort"
)

type peerReport struct {
	Key     string `json:"key"`
	Origin  string `json:"origin"`
	Writer  bool   `json:"writer"`
	State   string `json:"state"`
	Queued  int    `json:"queued"`
	Denied  int64  `json:"denied"`
	RetryAt int64  `json:"retryAt,omitempty"`
}

func peerRevision(p delegation, r registry) string {
	return fmt.Sprintf("%s/%d", p.id(), r.PeerChanges)
}

// Caller holds the spool lock. The action and the actor's audit entry share
// one publication. Never publish a memory-only pause or resume on I/O error.
func (s *spool) changePeer(cmd adminCommand, r registry, actor string, now int64) int {
	d := s.names
	if d == nil || !d.shared {
		return 400
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	p := d.trusted.current()
	if cmd.PeerRevision != peerRevision(p, r) || cmd.ID == d.self {
		return 409
	}
	if cmd.Action == "pausePeer" {
		origin := p.Nodes[cmd.ID]
		if origin == "" || d.peers.blocked(cmd.ID, origin) || len(r.Pauses) >= 256 {
			return 409
		}
		r.Pauses[cmd.ID] = origin
	} else {
		if r.Pauses[cmd.ID] == "" {
			return 409
		}
		delete(r.Pauses, cmd.ID)
	}
	r.PeerChanges++
	r.recordBy(actor, now, cmd.Action, cmd.ID, "")
	if err := s.access.save(r); err != nil {
		return 503
	}
	d.peers.install(r.Pauses)
	if s.federation != nil {
		s.federation.notify()
	}
	return 200
}

func (d *nameDirectory) peerReports(r registry, queued map[string]int, now int64) ([]peerReport, string) {
	d.mu.Lock()
	defer d.mu.Unlock()
	p := d.trusted.current()
	c := &d.peers
	c.mu.Lock()
	defer c.mu.Unlock()
	reports := []peerReport{}
	for key, origin := range p.Nodes {
		if key == d.self {
			continue
		}
		item := peerReport{Key: key, Origin: origin, Writer: key == p.Primary, Queued: queued[key], State: "allowed"}
		if st := c.states[key]; st != nil {
			item.Denied = st.denied
			if st.limitedUntil > now {
				item.State = "limited"
			}
			if st.retryAt != 0 {
				item.State = "backoff"
				item.RetryAt = st.retryAt
			}
		}
		if c.blockedLocked(key, origin) {
			item.State = "held"
		}
		if r.Pauses[key] != "" {
			item.State = "paused"
		}
		reports = append(reports, item)
	}
	// A removed key remains blocked until explicitly cleared by an owner.
	for key, origin := range r.Pauses {
		if p.Nodes[key] == "" {
			reports = append(reports, peerReport{Key: key, Origin: origin, State: "retired", Queued: queued[key]})
		}
	}
	sort.Slice(reports, func(i, j int) bool {
		if reports[i].Origin == reports[j].Origin {
			return reports[i].Key < reports[j].Key
		}
		return reports[i].Origin < reports[j].Origin
	})
	return reports, peerRevision(p, r)
}
