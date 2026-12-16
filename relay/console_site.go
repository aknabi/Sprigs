package main

import (
	"crypto/tls"
	"net/http"
	"strings"
	"sync"
)

// Opt-in on a dedicated HTTPS origin. SNI and the HTTP authority must agree.
// Never serve the inbox or its service worker on the passkey origin.
type adminSite struct {
	host   string
	once   sync.Once
	config *tls.Config
}

func (s *spool) attachDashboard(server *http.Server, dir, domain string) {
	base := deploymentTLS(dir, domain)
	server.TLSConfig = base
	base.GetConfigForClient = func(h *tls.ClientHelloInfo) (*tls.Config, error) {
		site := s.console.site.Load()
		if site == nil || !strings.EqualFold(h.ServerName, site.host) {
			return nil, nil
		}
		site.once.Do(func() { site.config = deploymentTLS(dir, site.host) })
		return site.config, nil
	}
	delivery := deploymentOrigin(domain, server.Handler)
	var limits ingress
	dashboard := limits.wrap(http.HandlerFunc(s.managementOnly), true)
	server.Handler = http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		site := s.console.site.Load()
		if r.TLS != nil && site != nil && strings.EqualFold(r.TLS.ServerName, site.host) {
			if !strings.EqualFold(r.Host, site.host) && !strings.EqualFold(r.Host, site.host+":443") {
				w.WriteHeader(421)
				return
			}
			w.Header().Set("Strict-Transport-Security", "max-age=31536000")
			w.Header().Set("Referrer-Policy", "no-referrer")
			dashboard.ServeHTTP(w, r)
			return
		}
		if r.TLS == nil || !strings.EqualFold(r.TLS.ServerName, domain) {
			w.WriteHeader(421)
			return
		}
		delivery.ServeHTTP(w, r)
	})
}
