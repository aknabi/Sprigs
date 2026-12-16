package main

import (
	"context"
	"errors"
	"log"
	"net/http"
	"net/url"
	"os"
	"strings"
	"time"

	"github.com/coreos/go-oidc/v3/oidc"
	"golang.org/x/oauth2"
)

// Separate relying party and subject allowlist. Membership providers never
// grant console access. Only a verified owner can attach an existing user.
type workConfig struct{ Issuer, ClientID, ClientSecret string }
type workProvider struct {
	binding  string
	oauth    oauth2.Config
	verifier *oidc.IDTokenVerifier
}
type workFlow struct {
	Nonce, Verifier, Browser, User string
	Until                          int64
}

const flowCookie = "__Host-sprigs-admin"
const callbackPath = "/v3/console/callback"

func (s *spool) configureWork(file string) {
	info, err := os.Lstat(file)
	if os.IsNotExist(err) {
		return
	}
	var cfg workConfig
	if err != nil || !info.Mode().IsRegular() || info.Mode().Perm()&0077 != 0 || info.Size() > 16384 || nameFile(file, &cfg) != nil {
		log.Print("Work sign-in disabled. Check private admin-oidc.json.")
		return
	}
	p, err := discoverWork(context.Background(), cfg)
	if err != nil {
		log.Print("Work sign-in unavailable. Verify issuer and configuration.")
		return
	}
	s.console.work = p
}

func secureEndpoint(address string) bool {
	u, e := url.Parse(address)
	return e == nil && u.Scheme == "https" && u.Hostname() != "" && u.User == nil && u.Fragment == ""
}
func discoverWork(ctx context.Context, cfg workConfig) (*workProvider, error) {
	if !secureEndpoint(cfg.Issuer) || cfg.ClientID == "" || cfg.ClientSecret == "" {
		return nil, errors.New("invalid work provider")
	}
	ctx, cancel := context.WithTimeout(ctx, 8*time.Second)
	defer cancel()
	provider, err := oidc.NewProvider(ctx, cfg.Issuer)
	if err != nil {
		return nil, err
	}
	endpoints := provider.Endpoint()
	var discovery struct {
		JWKS string `json:"jwks_uri"`
	}
	if provider.Claims(&discovery) != nil || !secureEndpoint(discovery.JWKS) || !secureEndpoint(endpoints.AuthURL) || !secureEndpoint(endpoints.TokenURL) {
		return nil, errors.New("invalid endpoints")
	}
	return &workProvider{
		binding:  hash([]byte(cfg.Issuer + "\x00" + cfg.ClientID)),
		oauth:    oauth2.Config{ClientID: cfg.ClientID, ClientSecret: cfg.ClientSecret, Endpoint: endpoints, Scopes: []string{oidc.ScopeOpenID}},
		verifier: provider.Verifier(&oidc.Config{ClientID: cfg.ClientID}),
	}, nil
}
func setWorkCookie(w http.ResponseWriter, value string, seconds int) {
	http.SetCookie(w, &http.Cookie{Name: flowCookie, Value: value, Path: "/", Secure: true, HttpOnly: true, SameSite: http.SameSiteLaxMode, MaxAge: seconds})
}
func (s *spool) workAction(w http.ResponseWriter, r *http.Request, cmd securityCommand, now int64) {
	c := s.console
	if c.work == nil || s.access.Console == nil || r.TLS == nil {
		w.WriteHeader(403)
		return
	}
	if cmd.Action == "workStart" {
		if len(c.flows) >= 128 {
			w.WriteHeader(429)
			return
		}
		state, browser := token(), token()
		f := workFlow{Nonce: token(), Verifier: oauth2.GenerateVerifier(), Browser: hash([]byte(browser)), Until: now + 300}
		c.flows[state] = f
		setWorkCookie(w, browser, 300)
		conf := c.work.oauth
		conf.RedirectURL = c.origin + callbackPath
		link := conf.AuthCodeURL(state, oidc.Nonce(f.Nonce), oauth2.S256ChallengeOption(f.Verifier))
		respond(w, 200, map[string]string{"url": link})
		return
	}
	cookie, err := r.Cookie(flowCookie)
	if err != nil {
		w.WriteHeader(403)
		return
	}
	key := hash([]byte(cookie.Value))
	flow, ok := c.flows[key]
	delete(c.flows, key)
	setWorkCookie(w, "", -1)
	u, found := s.access.Console.Users[flow.User]
	if !ok || !found || flow.User == "" || u.Provider != c.work.binding || u.Subject == "" {
		w.WriteHeader(403)
		return
	}
	d := s.access.copy()
	d.recordBy(u.Name, now, "admin.login", "", "oidc")
	if s.access.save(d) != nil {
		w.WriteHeader(503)
		return
	}
	respond(w, 200, map[string]string{"session": c.createSession(u.ID, "", "SSO", now)})
}
func (s *spool) workCallback(w http.ResponseWriter, r *http.Request) {
	c := s.console
	if r.Method != "GET" || r.TLS == nil || c == nil || c.work == nil {
		http.NotFound(w, r)
		return
	}
	q := r.URL.Query()
	state, code := q.Get("state"), q.Get("code")
	cookie, err := r.Cookie(flowCookie)
	fail := func() { http.Redirect(w, r, "/ui/admin.html?denied", 303) }
	if err != nil || len(q["state"]) != 1 || len(q["code"]) != 1 || len(code) > 4096 || code == "" {
		fail()
		return
	}
	s.mu.Lock()
	now := s.now().Unix()
	f, ok := c.flows[state]
	if !ok || f.User != "" || f.Until <= now || f.Browser != hash([]byte(cookie.Value)) || c.origin != "https://"+r.Host {
		s.mu.Unlock()
		fail()
		return
	}
	// Consume state before network I/O. Revocation clears in-flight exchanges.
	delete(c.flows, state)
	pending := token()
	c.flows[pending] = workFlow{Until: f.Until}
	conf := c.work.oauth
	conf.RedirectURL = c.origin + callbackPath
	s.mu.Unlock()
	ctx, cancel := context.WithTimeout(r.Context(), 8*time.Second)
	defer cancel()
	subject, err := c.work.exchange(ctx, conf, code, f)
	s.mu.Lock()
	defer s.mu.Unlock()
	_, live := c.flows[pending]
	delete(c.flows, pending)
	now = s.now().Unix()
	if !live || err != nil || now >= f.Until {
		fail()
		return
	}
	for _, u := range s.access.Console.Users {
		if u.Provider == c.work.binding && u.Subject == subject {
			receipt := token()
			c.flows[hash([]byte(receipt))] = workFlow{User: u.ID, Until: now + 60}
			setWorkCookie(w, receipt, 60)
			http.Redirect(w, r, "/ui/admin.html?work", 303)
			return
		}
	}
	fail()
}
func (p *workProvider) exchange(ctx context.Context, conf oauth2.Config, code string, f workFlow) (string, error) {
	t, err := conf.Exchange(ctx, code, oauth2.VerifierOption(f.Verifier))
	if err != nil {
		return "", err
	}
	raw, _ := t.Extra("id_token").(string)
	id, err := p.verifier.Verify(ctx, raw)
	if err != nil || id.Nonce != f.Nonce || strings.TrimSpace(id.Subject) == "" {
		return "", errors.New("invalid identity")
	}
	var claims struct {
		Party string `json:"azp"`
	}
	if id.Claims(&claims) != nil || (claims.Party != "" || len(id.Audience) > 1) && claims.Party != conf.ClientID {
		return "", errors.New("invalid authorized party")
	}
	return id.Subject, nil
}
