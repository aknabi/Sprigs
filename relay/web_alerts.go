package main

import (
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/x509"
	"encoding/pem"
	"errors"
	"io"
	"log"
	"net/http"
	"net/mail"
	"os"
	"path/filepath"
	"strings"

	"example.org/messenger/relay/push"
)

// The registry holds only settings and the expected public key. An older
// installation has no settings until an owner explicitly enables Web Push.
type webAlerts struct {
	Enabled   bool   `json:"enabled"`
	Contact   string `json:"contact"`
	PublicKey string `json:"publicKey"`
	Revision  uint64 `json:"revision"`
}

func alertContact(email string) bool {
	a, err := mail.ParseAddress(email)
	if err != nil || len(email) > 254 || a.Address != email || strings.ContainsAny(email, "\r\n?#%") {
		return false
	}
	_, domain, ok := strings.Cut(email, "@")
	return ok && validDomain(strings.ToLower(domain))
}

func (s *spool) webGateway(config webAlerts) (*push.Gateway, error) {
	path := filepath.Join(filepath.Dir(s.access.path), "web-push.pem")
	// Never replace a missing or mismatched key behind existing subscriptions.
	info, err := os.Lstat(path)
	if os.IsNotExist(err) && config.PublicKey == "" {
		key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
		if err != nil {
			return nil, err
		}
		der, err := x509.MarshalPKCS8PrivateKey(key)
		if err != nil {
			return nil, err
		}
		if err = replacePrivateFile(path, ".vapid-*", func(w io.Writer) error {
			return pem.Encode(w, &pem.Block{Type: "PRIVATE KEY", Bytes: der})
		}); err != nil {
			return nil, err
		}
	} else if err != nil || !info.Mode().IsRegular() {
		return nil, errors.New("missing private Web Push key")
	}
	g, err := push.New(push.Config{
		VAPIDFile: path, Subject: "mailto:" + config.Contact,
		WebHosts: []string{"fcm.googleapis.com", "jmt17.google.com", "updates.push.services.mozilla.com", "web.push.apple.com"},
	})
	if err != nil {
		return nil, err
	}
	if config.PublicKey != "" && g.PublicKey() != config.PublicKey {
		return nil, errors.New("Web Push key changed")
	}
	return g, nil
}

func (s *spool) restoreWebAlerts(ctx context.Context) {
	cfg := s.access.WebAlerts
	if !cfg.Enabled {
		return
	}
	if cfg.PublicKey != "" && alertContact(cfg.Contact) {
		if g, err := s.webGateway(cfg); err == nil {
			s.enablePush(g, ctx)
			return
		}
	}
	// Preserve the inbox and admin access so the operator can repair a restore.
	log.Print("Browser notifications unavailable. Check the original web-push.pem in the private data directory.")
}

func (s *spool) webControl() string {
	if s.externalPush {
		return "external"
	}
	if s.access.WebAlerts.Enabled && (s.push == nil || s.push.service == nil) {
		return "repair"
	}
	if !s.tlsEnabled && s.publicURL == "" {
		return "local"
	}
	return "dashboard"
}

// Called under s.mu. Publish the new service only after the registry commit.
func (s *spool) changeWebAlerts(w http.ResponseWriter, cmd adminCommand, d registry, actor string, now int64) {
	cfg := &d.WebAlerts
	enabled := cmd.Action == "enableWebPush"
	if s.externalPush || cmd.WebRevision == nil || *cmd.WebRevision != cfg.Revision || (!enabled && !cfg.Enabled) ||
		(enabled && s.webControl() == "local") {
		respond(w, 409, map[string]string{"error": "changed"})
		return
	}
	var gateway *push.Gateway
	if enabled {
		cfg.Contact = strings.TrimSpace(cmd.Email)
		if !alertContact(cfg.Contact) {
			respond(w, 400, map[string]string{"error": "alertContact"})
			return
		}
		var err error
		gateway, err = s.webGateway(*cfg)
		if err != nil {
			respond(w, 503, map[string]string{"error": "alertKey"})
			return
		}
		cfg.PublicKey = gateway.PublicKey()
	}
	cfg.Enabled = enabled
	cfg.Revision++
	d.recordBy(actor, now, cmd.Action, "", "")
	if s.access.save(d) != nil {
		respond(w, 503, map[string]string{"error": "storage"})
		return
	}
	if s.push == nil {
		if enabled {
			s.enablePush(gateway, context.Background())
		}
	} else {
		s.push.service = gateway
	}
	respond(w, 200, map[string]bool{"ok": true})
}

func (s *spool) pushStats(d registry, now int64) map[string]any {
	stats := map[string]any{"enabled": false, "methods": s.pushProviders(), "control": s.webControl(), "revision": d.WebAlerts.Revision}
	n := s.push
	if n == nil {
		return stats
	}
	g := n.service
	active, web := 0, 0
	for id, l := range d.Push {
		if l.Until > now && d.Devices[id].State == "active" && g.Valid(l.Target) {
			active++
			if l.Provider == "web" {
				web++
			}
		}
	}
	stats["enabled"] = g != nil
	stats["registrations"], stats["webRegistrations"] = active, web
	stats["sent"], stats["failed"], stats["dropped"] = n.sent, n.failed, n.dropped
	stats["web"] = n.web
	return stats
}

// Tests use a separate, temporary subscription from the administrator's own
// browser. No device list, stored target, custom text or notification fan-out.
func (s *spool) testWebAlert(w http.ResponseWriter, r *http.Request, cmd adminCommand, now int64) {
	n := s.push
	dest := push.Target{Provider: "web", Token: cmd.Endpoint}
	if n == nil || !n.service.Valid(dest) || cmd.WebRevision == nil || *cmd.WebRevision != s.access.WebAlerts.Revision {
		s.mu.Unlock()
		respond(w, 409, map[string]string{"error": "alertTarget"})
		return
	}
	if n.testAfter > now {
		s.mu.Unlock()
		respond(w, 429, map[string]string{"error": "alertCooldown"})
		return
	}
	n.testAfter = now + 30
	g := n.service
	s.mu.Unlock()
	result, failure := g.TestWeb(r.Context(), dest.Token)
	s.mu.Lock()
	n.web.Tests++
	if result == push.Sent {
		n.web.TestAccepted++
	}
	s.mu.Unlock()
	if result != push.Sent {
		respond(w, 502, map[string]any{"error": "alertFailed", "diagnostic": failure})
		return
	}
	respond(w, 200, map[string]bool{"accepted": true})
}
