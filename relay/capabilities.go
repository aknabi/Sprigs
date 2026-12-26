package main

import (
	"net/http"
	"sort"
)

// Public, read-only hints. No device, enrollment challenge or directory lookup.
// Directory membership and permission to forward private mail are distinct.
type capabilities struct {
	Push      []string `json:"push"`
	Directory string   `json:"directory"`
	Peers     []string `json:"peers"`
	Chat      string   `json:"chat"`
	// Reusable contact invitations. Older relays omit this.
	Contacts bool `json:"contacts,omitempty"`
}

func (s *spool) pushProviders() []string {
	providers := []string{}
	if s.push != nil {
		for _, name := range []string{"apns", "fcm", "unified", "web", "simulated"} {
			if s.push.service.Supports(name) {
				providers = append(providers, name)
			}
		}
	}
	return providers
}

func (s *spool) describe(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet || r.URL.RawQuery != "" {
		w.WriteHeader(http.StatusBadRequest)
		return
	}
	s.mu.Lock()
	providers := s.pushProviders()
	s.mu.Unlock()
	result := capabilities{Push: providers, Directory: "off", Peers: []string{}, Chat: "same-relay", Contacts: s.access != nil}
	if d := s.names; d != nil {
		d.mu.Lock()
		switch {
		case !d.live() || d.shared && d.trusted.current().Expires <= d.now():
			result.Directory = "stale"
		case !d.shared:
			result.Directory = "local"
		default:
			result.Directory = "shared"
			if d.trusted.current().Federation {
				result.Chat = "federated"
			}
			// Only public origins already in the current signed policy. No
			// usernames, URLs supplied by a caller or outbound reachability checks.
			for id, origin := range d.trusted.current().Nodes {
				if id != d.self && !d.peers.blocked(id, origin) {
					result.Peers = append(result.Peers, origin)
				}
			}
		}
		d.mu.Unlock()
		sort.Strings(result.Peers)
	}
	respond(w, http.StatusOK, result)
}
