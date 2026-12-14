package main

import (
	"net/http"
	"time"
)

// Per-device invalidation hint. It confers no mailbox authority and carries
// no slot, sender, payload, topic or count. The caller must fetch normally.
type wakeSignal struct {
	version string
	changed chan struct{}
	waiting int
}

func (s *spool) signal(id string) {
	if id == "" || s.access == nil {
		return
	}
	if wait := s.signals[id]; wait != nil {
		close(wait.changed)
		wait.version = token()
		wait.changed = make(chan struct{})
	}
}
func (s *spool) waitForChange(w http.ResponseWriter, r *http.Request) {
	if r.Method != "GET" || r.URL.RawQuery != "" || len(r.Header.Values("X-Revision")) > 1 {
		w.WriteHeader(400)
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	id := s.access.session(r, s.now().Unix())
	if id == "" {
		w.WriteHeader(401)
		return
	}
	if s.signals == nil {
		s.signals = make(map[string]*wakeSignal)
	}
	hint := s.signals[id]
	if hint == nil {
		hint = &wakeSignal{version: token(), changed: make(chan struct{})}
		s.signals[id] = hint
	}
	if hint.waiting >= 2 {
		w.WriteHeader(429)
		return
	}
	if r.Header.Get("X-Revision") == hint.version {
		hint.waiting++
		changed := hint.changed
		s.mu.Unlock()
		select {
		case <-changed:
		case <-r.Context().Done():
		case <-time.After(10 * time.Second):
		}
		s.mu.Lock()
		hint.waiting--
		if s.access.session(r, s.now().Unix()) != id {
			w.WriteHeader(401)
			return
		}
	}
	w.Header().Set("X-Revision", hint.version)
	w.WriteHeader(204)
}
