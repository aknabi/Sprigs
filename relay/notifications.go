package main

import (
	"context"
	"encoding/json"
	"io"
	"net/http"
	"time"

	"example.org/messenger/relay/push"
)

// All state except provider I/O belongs to the spool lock. The queue contains
// only device IDs. Resolve the current lease at dispatch, after coalescing.
type webDelivery struct {
	Accepted     int64 `json:"accepted"`
	Failed       int64 `json:"failed"`
	Retired      int64 `json:"retired"`
	Dropped      int64 `json:"dropped"`
	LastAccepted int64 `json:"lastAccepted"`
	LastFailure  int64 `json:"lastFailure"`
	Tests        int64 `json:"tests"`
	TestAccepted int64 `json:"testAccepted"`
}
type notifications struct {
	web                   webDelivery
	testAfter             int64
	service               *push.Gateway
	queue                 chan string
	pending               map[string]bool
	simulated             map[string]string
	sent, failed, dropped int64
}

func (s *spool) enablePush(g *push.Gateway, ctx context.Context) {
	n := &notifications{service: g, queue: make(chan string, 512), pending: map[string]bool{}, simulated: map[string]string{}}
	s.push = n
	for i := 0; i < 4; i++ {
		go func() {
			for {
				select {
				case <-ctx.Done():
					return
				case id := <-n.queue:
					s.deliverHint(ctx, id)
				}
			}
		}()
	}
}
func (s *spool) queueHint(id string) {
	n := s.push
	if n == nil || n.service == nil || n.pending[id] || s.access.Push[id].Until <= s.now().Unix() {
		return
	}
	select {
	case n.queue <- id:
		n.pending[id] = true
	default:
		n.dropped++
		if s.access.Push[id].Provider == "web" {
			n.web.Dropped++
		}
	}
}
func (s *spool) deliverHint(ctx context.Context, id string) {
	s.mu.Lock()
	n := s.push
	delete(n.pending, id)
	l := s.access.Push[id]
	g := n.service
	if g == nil || s.access.Devices[id].State != "active" || l.Until <= s.now().Unix() {
		s.mu.Unlock()
		return
	}
	s.mu.Unlock()
	result := g.Send(ctx, l.Target)
	s.mu.Lock()
	defer s.mu.Unlock()
	// In-flight failures must never delete a newer registration.
	if s.access.Push[id] != l || n.service != g {
		return
	}
	if l.Provider == "web" {
		switch result {
		case push.Sent:
			n.web.Accepted++
			n.web.LastAccepted = s.now().Unix()
		case push.Gone:
			n.web.Retired++
		default:
			n.web.Failed++
			n.web.LastFailure = s.now().Unix()
		}
	}
	switch result {
	case push.Sent:
		n.sent++
		if l.Provider == "simulated" {
			n.simulated[id] = token()
		}
	case push.Gone:
		d := s.access.copy()
		delete(d.Push, id)
		if s.access.save(d) != nil {
			n.failed++
		}
	default:
		n.failed++
	}
}

func (s *spool) pushAPI(w http.ResponseWriter, r *http.Request) {
	if r.URL.RawQuery != "" || r.Method != "GET" && r.Method != "POST" && r.Method != "DELETE" {
		w.WriteHeader(400)
		return
	}
	var dest push.Target
	if r.Method == "POST" {
		d := json.NewDecoder(http.MaxBytesReader(w, r.Body, 4096))
		d.DisallowUnknownFields()
		if d.Decode(&dest) != nil || d.Decode(&struct{}{}) != io.EOF {
			w.WriteHeader(400)
			return
		}
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	now := s.now().Unix()
	id := s.access.session(r, now)
	if id == "" {
		w.WriteHeader(401)
		return
	}
	n := s.push
	if r.Method != "DELETE" && (n == nil || n.service == nil) {
		w.WriteHeader(404)
		return
	}
	if r.Method == "GET" {
		registered := ""
		if l := s.access.Push[id]; l.Until > now && n.service.Valid(l.Target) {
			registered = l.Provider
		}
		result := map[string]any{"key": n.service.PublicKey(), "registered": registered}
		if n.service.Supports("simulated") {
			result["revision"] = n.simulated[id]
		}
		respond(w, 200, result)
		return
	}
	old := s.access.Push[id]
	if r.Method == "POST" {
		if !n.service.Valid(dest) {
			w.WriteHeader(400)
			return
		}
		if old.Target == dest && old.Until > now+int64(6*24*time.Hour/time.Second) {
			w.WriteHeader(204)
			return
		}
	} else if old.Provider == "" {
		w.WriteHeader(204)
		return
	}
	d := s.access.copy()
	if r.Method == "DELETE" {
		delete(d.Push, id)
	} else {
		d.Push[id] = push.Lease{Target: dest, Until: now + 7*86400}
	}
	if s.access.save(d) != nil {
		w.WriteHeader(503)
		return
	}
	if n != nil && old.Target != dest {
		delete(n.simulated, id)
	}
	w.WriteHeader(204)
}

func (s *spool) expirePush(now int64) error {
	var changed *registry
	for id, l := range s.access.Push {
		if l.Until <= now || s.access.Devices[id].State != "active" {
			if changed == nil {
				d := s.access.copy()
				changed = &d
			}
			delete(changed.Push, id)
			if s.push != nil {
				delete(s.push.simulated, id)
			}
		}
	}
	if changed != nil {
		return s.access.save(*changed)
	}
	return nil
}
