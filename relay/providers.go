package main

import (
	"context"
	"crypto/rand"
	"crypto/tls"
	"encoding/json"
	"errors"
	"fmt"
	"math/big"
	"net"
	"net/http"
	"net/mail"
	"net/smtp"
	"net/url"
	"os"
	"strings"
	"time"

	"github.com/coreos/go-oidc/v3/oidc"
	"golang.org/x/oauth2"
)

type provider struct {
	Issuer, ClientID, SecretEnv, Origin string
	RequireInvite                       bool
	Subjects                            []string
	config                              oauth2.Config
	verifier                            *oidc.IDTokenVerifier
}
type identity struct {
	Subject, Email string
	Verified       bool
	Until          int64
}
type confirmation struct {
	identity
	Receipt otp
}
type login struct {
	Device, Mode, Nonce, Verifier string
	Until                         int64
}
type otp struct {
	Digest   string
	Attempts int
	Until    int64
}

func (a *admission) configure() error {
	if file := os.Getenv("RELAY_PROVIDERS"); file != "" {
		data, err := os.ReadFile(file)
		if err != nil {
			return err
		}
		if err = json.Unmarshal(data, &a.providers); err != nil {
			return err
		}
		for name, p := range a.providers {
			if p == nil || !strings.HasPrefix(name, "oidc-") || len(name) > 64 || !strings.HasPrefix(p.Issuer, "https://") || p.ClientID == "" || os.Getenv(p.SecretEnv) == "" {
				return errors.New("invalid OIDC configuration")
			}
			u, err := url.Parse(p.Origin)
			if err != nil || u.Scheme != "https" || u.Host == "" || u.User != nil || p.Origin != "https://"+u.Host {
				return errors.New("invalid callback origin")
			}
			ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
			issuer, err := oidc.NewProvider(ctx, p.Issuer)
			cancel()
			if err != nil {
				return err
			}
			p.verifier = issuer.Verifier(&oidc.Config{ClientID: p.ClientID})
			p.config = oauth2.Config{ClientID: p.ClientID, ClientSecret: os.Getenv(p.SecretEnv), Endpoint: issuer.Endpoint(), Scopes: []string{"openid", "email"}, RedirectURL: p.Origin + "/v3/callback"}
		}
	}
	if addr := os.Getenv("RELAY_SMTP"); addr != "" {
		from := os.Getenv("RELAY_FROM")
		host, _, err := net.SplitHostPort(addr)
		if err != nil || from == "" {
			return errors.New("set RELAY_SMTP host:port and RELAY_FROM")
		}
		a.mailer = func(to, code string) error {
			conn, err := tls.DialWithDialer(&net.Dialer{Timeout: 8 * time.Second}, "tcp", addr, &tls.Config{ServerName: host, MinVersion: tls.VersionTLS12})
			if err != nil {
				return err
			}
			defer conn.Close()
			conn.SetDeadline(time.Now().Add(12 * time.Second))
			c, err := smtp.NewClient(conn, host)
			if err != nil {
				return err
			}
			defer c.Close()
			if user := os.Getenv("RELAY_SMTP_USER"); user != "" {
				if err = c.Auth(smtp.PlainAuth("", user, os.Getenv("RELAY_SMTP_PASSWORD"), host)); err != nil {
					return err
				}
			}
			if err = c.Mail(from); err != nil {
				return err
			}
			if err = c.Rcpt(to); err != nil {
				return err
			}
			w, err := c.Data()
			if err != nil {
				return err
			}
			if _, err = fmt.Fprintf(w, "From: %s\r\nTo: %s\r\nSubject: Sprigs verification\r\n\r\nYour code is %s. It expires in 10 minutes. Never share this code.\r\n", from, to, code); err != nil {
				return err
			}
			return w.Close()
		}
	}
	return nil
}

// External proofs are short lived and scoped to one device and one method.
func (s *spool) verifyExternal(w http.ResponseWriter, id string, in enroll, now int64) (identity, bool) {
	a := s.access
	reject := func() (identity, bool) { w.WriteHeader(403); return identity{}, false }
	if in.Mode == "email" {
		email := strings.ToLower(in.Email)
		parsed, err := mail.ParseAddress(email)
		if err != nil || parsed.Address != email || len(email) > 254 || a.mailer == nil {
			return reject()
		}
		k := hash([]byte(email))
		if in.Code == "" {
			if a.codes[k].Until > now+540 || len(a.codes) > 1024 {
				w.WriteHeader(429)
				return identity{}, false
			}
			n, err := rand.Int(rand.Reader, big.NewInt(100000000))
			if err != nil {
				return reject()
			}
			code := fmt.Sprintf("%08d", n)
			a.codes[k] = otp{hash([]byte(id + code)), 0, now + 600}
			send := a.mailer
			go func() {
				err := send(email, code)
				s.mu.Lock()
				defer s.mu.Unlock()
				if err != nil {
					a.mailFailed = true
					if a.codes[k].Digest == hash([]byte(id+code)) {
						delete(a.codes, k)
					}
				} else {
					a.mailFailed = false
				}
			}()
			respond(w, 202, map[string]string{"status": "email"})
			return identity{}, false
		}
		v := a.codes[k]
		if v.Until <= now || v.Attempts >= 5 {
			return reject()
		}
		if v.Digest != hash([]byte(id+in.Code)) {
			v.Attempts++
			a.codes[k] = v
			return reject()
		}
		delete(a.codes, k)
		return identity{"email:" + email, email, true, now + 60}, true
	}
	p := a.providers[in.Mode]
	if p == nil {
		return reject()
	}
	key := id + "/" + in.Mode
	if in.Code != "" {
		// The authenticated browser hands the final proof to the user. Following
		// a forwarded login URL cannot authorize someone else's device.
		who, ok := a.verified[key]
		if !ok || who.Until <= now || who.Receipt.Attempts >= 5 {
			return reject()
		}
		if who.Receipt.Digest != hash([]byte(id+in.Code)) {
			who.Receipt.Attempts++
			a.verified[key] = who
			return reject()
		}
		delete(a.verified, key)
		return who.identity, true
	}
	if len(a.flows) > 1024 {
		return reject()
	}
	state := token()
	a.flows[state] = login{id, in.Mode, token(), oauth2.GenerateVerifier(), now + 600}
	respond(w, 202, map[string]string{"status": "signin", "url": p.Origin + "/v3/signin?start=" + state, "id": id})
	return identity{}, false
}

func (s *spool) authorize(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Referrer-Policy", "no-referrer")
	r.Body = http.MaxBytesReader(w, r.Body, 16384)
	if r.ParseForm() != nil {
		w.WriteHeader(400)
		return
	}
	start := r.URL.Path == "/v3/signin"
	state := r.Form.Get("state")
	if start {
		state = r.Form.Get("start")
	}
	s.mu.Lock()
	a := s.access
	flow, found := a.flows[state]
	now := s.now().Unix()
	if !found || flow.Until <= now {
		s.mu.Unlock()
		w.WriteHeader(403)
		return
	}
	p := a.providers[flow.Mode]
	delete(a.flows, state)
	if start {
		// Start and callback use independent state values. Bind the browser to the transaction.
		state = token()
		a.flows[state] = flow
		s.mu.Unlock()
		http.SetCookie(w, &http.Cookie{Name: "__Host-Sprigs", Value: state, Secure: true, HttpOnly: true, Path: "/", SameSite: http.SameSiteNoneMode, MaxAge: 600})
		opts := []oauth2.AuthCodeOption{oidc.Nonce(flow.Nonce), oauth2.S256ChallengeOption(flow.Verifier)}
		if p.Issuer == "https://appleid.apple.com" {
			opts = append(opts, oauth2.SetAuthURLParam("response_mode", "form_post"))
		}
		http.Redirect(w, r, p.config.AuthCodeURL(state, opts...), 303)
		return
	}
	s.mu.Unlock()
	cookie, err := r.Cookie("__Host-Sprigs")
	if err != nil || cookie.Value != state || r.Form.Get("code") == "" {
		w.WriteHeader(403)
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 12*time.Second)
	defer cancel()
	t, err := p.config.Exchange(ctx, r.Form.Get("code"), oauth2.VerifierOption(flow.Verifier))
	if err != nil {
		w.WriteHeader(403)
		return
	}
	raw, _ := t.Extra("id_token").(string)
	jwt, err := p.verifier.Verify(ctx, raw)
	if err != nil || jwt.Nonce != flow.Nonce || jwt.Subject == "" {
		w.WriteHeader(403)
		return
	}
	if len(p.Subjects) > 0 {
		approved := false
		for _, v := range p.Subjects {
			if v == jwt.Subject {
				approved = true
			}
		}
		if !approved {
			w.WriteHeader(403)
			return
		}
	}
	var claims struct {
		Email    string `json:"email"`
		Verified any    `json:"email_verified"`
	}
	if jwt.Claims(&claims) != nil {
		w.WriteHeader(403)
		return
	}
	s.mu.Lock()
	n, err := rand.Int(rand.Reader, big.NewInt(100000000))
	if err != nil {
		s.mu.Unlock()
		w.WriteHeader(503)
		return
	}
	code := fmt.Sprintf("%08d", n)
	expiry := s.now().Unix() + 180
	who := identity{jwt.Issuer + "#" + jwt.Subject, claims.Email, claims.Verified == true || claims.Verified == "true", expiry}
	a.verified[flow.Device+"/"+flow.Mode] = confirmation{who, otp{hash([]byte(flow.Device + code)), 0, expiry}}
	s.mu.Unlock()
	w.Header().Set("Content-Type", "text/plain; charset=utf-8")
	w.Header().Set("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'")
	fmt.Fprintf(w, "Your Sprigs code is %s. Enter it only in the app on the device you are adding. Never send it to someone else. The code expires in three minutes.", code)
}
