// Package push sends an empty hint. It has no mailbox capability and never
// accepts a notification body, a sender, or routing instructions from a peer.
package push

import (
	"bytes"
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"encoding/pem"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"regexp"
	"strings"
	"sync"
	"time"

	"golang.org/x/oauth2"
	"golang.org/x/oauth2/jwt"
)

type Target struct {
	Provider string `json:"provider"`
	Token    string `json:"token"`
}
type Lease struct {
	Target
	Until int64
}
type APNS struct {
	Team, KeyID, Topic, KeyFile string
	Sandbox                     bool
}
type Config struct {
	Clients                []Client
	APNS                   *APNS
	FirebaseFile           string
	WebHosts, UnifiedHosts []string
	VAPIDFile, Subject     string
	Simulated              bool
	// Forward mode deliberately has no provider secrets.
	Forward, Secret, PublicVAPID string
	Providers                    []string
}

type Gateway struct {
	cfg          Config
	client       *http.Client
	apple, vapid *ecdsa.PrivateKey
	project      string
	auth         oauth2.TokenSource
	allowed      map[string]bool
	mu           sync.Mutex
	appleJWT     string
	webTokens    map[string]webToken
	renew        time.Time
}

var invalid = errors.New("invalid push configuration")
var raw = base64.RawURLEncoding

func private(path string) ([]byte, error) {
	info, err := os.Stat(path)
	if err != nil || !info.Mode().IsRegular() || info.Mode().Perm()&0077 != 0 || info.Size() > 65536 {
		return nil, errors.New("push files must be private regular files")
	}
	return os.ReadFile(path)
}
func readEC(path string) (*ecdsa.PrivateKey, error) {
	b, err := private(path)
	if err != nil {
		return nil, err
	}
	p, _ := pem.Decode(b)
	if p == nil {
		return nil, invalid
	}
	k, err := x509.ParsePKCS8PrivateKey(p.Bytes)
	ec, ok := k.(*ecdsa.PrivateKey)
	if err != nil || !ok || ec.Curve != elliptic.P256() {
		return nil, invalid
	}
	return ec, nil
}
func Open(path string) (*Gateway, error) {
	data, err := private(path)
	if err != nil {
		return nil, err
	}
	var c Config
	d := json.NewDecoder(bytes.NewReader(data))
	d.DisallowUnknownFields()
	if d.Decode(&c) != nil || d.Decode(&struct{}{}) != io.EOF {
		return nil, invalid
	}
	return New(c)
}

var ident = regexp.MustCompile("^[A-Za-z0-9._-]{1,200}$")

func New(c Config) (*Gateway, error) {
	if len(c.Clients) > 0 && (c.Simulated || c.Forward != "") {
		return nil, invalid
	}
	if c.Simulated && (c.APNS != nil || c.FirebaseFile != "" || len(c.WebHosts) > 0 || len(c.UnifiedHosts) > 0) {
		return nil, invalid
	}
	g := &Gateway{cfg: c, allowed: map[string]bool{}, client: &http.Client{
		Timeout: 8 * time.Second, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
	}}
	var err error
	if c.Forward != "" {
		u, e := url.Parse(c.Forward)
		if e != nil || u.Host == "" || u.User != nil || u.Path != "/wake" || u.RawQuery != "" || u.Fragment != "" ||
			!(u.Scheme == "https" || u.Scheme == "http" && u.Hostname() == "127.0.0.1") || len(c.Secret) < 32 || len(c.Providers) == 0 ||
			c.APNS != nil || c.FirebaseFile != "" || c.VAPIDFile != "" || c.Simulated {
			return nil, invalid
		}
		for _, v := range c.Providers {
			switch v {
			case "apns", "fcm", "web", "unified":
				g.allowed[v] = true
			default:
				return nil, invalid
			}
		}
		if g.allowed["web"] {
			b, e := raw.DecodeString(c.PublicVAPID)
			if e != nil || len(b) != 65 || b[0] != 4 {
				return nil, invalid
			}
		}
		return g, nil
	}
	if c.Simulated {
		g.allowed["simulated"] = true
	}
	if a := c.APNS; a != nil {
		if !ident.MatchString(a.KeyID) || !ident.MatchString(a.Team) || !ident.MatchString(a.Topic) {
			return nil, invalid
		}
		if g.apple, err = readEC(a.KeyFile); err != nil {
			return nil, err
		}
		g.allowed["apns"] = true
	}
	if c.FirebaseFile != "" {
		b, e := private(c.FirebaseFile)
		if e != nil {
			return nil, e
		}
		var account struct {
			Email   string `json:"client_email"`
			Key     string `json:"private_key"`
			Project string `json:"project_id"`
		}
		if json.Unmarshal(b, &account) != nil || !ident.MatchString(account.Project) || account.Email == "" || account.Key == "" {
			return nil, invalid
		}
		g.project = account.Project
		cfg := jwt.Config{Email: account.Email, PrivateKey: []byte(account.Key), Scopes: []string{"https://www.googleapis.com/auth/firebase.messaging"}, TokenURL: "https://oauth2.googleapis.com/token"}
		g.auth = cfg.TokenSource(context.WithValue(context.Background(), oauth2.HTTPClient, g.client))
		g.allowed["fcm"] = true
	}
	if len(c.WebHosts) > 0 {
		if !strings.HasPrefix(c.Subject, "mailto:") || !strings.Contains(c.Subject, "@") {
			return nil, invalid
		}
		if g.vapid, err = readEC(c.VAPIDFile); err != nil {
			return nil, err
		}
		pub, e := g.vapid.PublicKey.ECDH()
		if e != nil {
			return nil, invalid
		}
		g.cfg.PublicVAPID = raw.EncodeToString(pub.Bytes())
		g.allowed["web"] = true
		g.webTokens = make(map[string]webToken)
	}
	if len(c.UnifiedHosts) > 0 {
		g.allowed["unified"] = true
	}
	if len(c.Clients) > 0 {
		if _, err := g.grants(); err != nil {
			return nil, err
		}
	}
	if len(g.allowed) == 0 {
		return nil, invalid
	}
	return g, nil
}
func (g *Gateway) Supports(name string) bool { return g != nil && g.allowed[name] }
func (g *Gateway) PublicKey() string {
	if !g.Supports("web") {
		return ""
	}
	return g.cfg.PublicVAPID
}

var appleToken = regexp.MustCompile("^[0-9a-f]{64,200}$")
var firebaseToken = regexp.MustCompile("^[a-zA-Z0-9:_-]{32,}$")

func (g *Gateway) Valid(t Target) bool {
	if !g.Supports(t.Provider) || len(t.Token) > 2048 {
		return false
	}
	switch t.Provider {
	case "simulated":
		return len(t.Token) == 43 && firebaseToken.MatchString(t.Token)
	case "fcm":
		return firebaseToken.MatchString(t.Token)
	case "apns":
		return appleToken.MatchString(t.Token) && len(t.Token)%2 == 0
	case "web", "unified":
		u, err := url.Parse(t.Token)
		if err != nil || u.Scheme != "https" || u.User != nil || u.Fragment != "" || u.Host == "" || len(u.Path) < 2 || strings.ContainsAny(t.Token, "\r\n\\") {
			return false
		}
		if g.cfg.Forward != "" {
			return true
		} // Only the configured gateway will dereference it.
		list := g.cfg.WebHosts
		if t.Provider == "unified" {
			list = g.cfg.UnifiedHosts
		}
		for _, host := range list {
			if host == u.Host {
				return true
			}
		}
	}
	return false
}

func signed(key *ecdsa.PrivateKey, header, claims map[string]any) (string, error) {
	encode := func(v any) string { b, _ := json.Marshal(v); return raw.EncodeToString(b) }
	input := encode(header) + "." + encode(claims)
	digest := sha256.Sum256([]byte(input))
	r, s, err := ecdsa.Sign(rand.Reader, key, digest[:])
	if err != nil {
		return "", err
	}
	sig := make([]byte, 64)
	r.FillBytes(sig[:32])
	s.FillBytes(sig[32:])
	return input + "." + raw.EncodeToString(sig), nil
}
func (g *Gateway) appleAuth() (string, error) {
	g.mu.Lock()
	defer g.mu.Unlock()
	if time.Now().After(g.renew) {
		a := g.cfg.APNS
		token, err := signed(g.apple, map[string]any{"alg": "ES256", "kid": a.KeyID}, map[string]any{"iss": a.Team, "iat": time.Now().Unix()})
		if err != nil {
			return "", err
		}
		g.appleJWT = token
		g.renew = time.Now().Add(45 * time.Minute)
	}
	return g.appleJWT, nil
}
func (g *Gateway) request(ctx context.Context, t Target) (*http.Request, error) {
	post := func(endpoint string, body any, headers map[string]string) (*http.Request, error) {
		var src io.Reader
		if body != nil {
			b, err := json.Marshal(body)
			if err != nil {
				return nil, err
			}
			src = bytes.NewReader(b)
		}
		r, err := http.NewRequestWithContext(ctx, "POST", endpoint, src)
		if err != nil {
			return nil, err
		}
		if body != nil {
			r.Header.Set("Content-Type", "application/json")
		}
		for k, v := range headers {
			r.Header.Set(k, v)
		}
		return r, nil
	}
	if g.cfg.Forward != "" {
		return post(g.cfg.Forward, t, map[string]string{"Authorization": "Bearer " + g.cfg.Secret})
	}
	switch t.Provider {
	case "apns":
		bearer, e := g.appleAuth()
		if e != nil {
			return nil, e
		}
		host := "api.push.apple.com"
		if g.cfg.APNS.Sandbox {
			host = "api.sandbox.push.apple.com"
		}
		return post("https://"+host+"/3/device/"+t.Token, map[string]any{"aps": map[string]int{"content-available": 1}},
			map[string]string{"authorization": "bearer " + bearer, "apns-push-type": "background", "apns-topic": g.cfg.APNS.Topic, "apns-priority": "5", "apns-collapse-id": "inbox", "apns-expiration": "0"})
	case "fcm":
		auth, e := g.auth.Token()
		if e != nil {
			return nil, e
		}
		return post("https://fcm.googleapis.com/v1/projects/"+g.project+"/messages:send", map[string]any{"message": map[string]any{
			"token": t.Token, "data": map[string]string{"wake": "1"}, "android": map[string]string{"ttl": "60s", "priority": "NORMAL", "collapse_key": "inbox"},
		}}, map[string]string{"Authorization": "Bearer " + auth.AccessToken})
	case "web", "unified":
		headers := map[string]string{"TTL": "60", "Urgency": "normal", "Topic": "inbox"}
		if t.Provider == "web" {
			u, _ := url.Parse(t.Token)
			auth, err := g.webAuth(u.Host, time.Now())
			if err != nil {
				return nil, err
			}
			headers["Authorization"] = "vapid t=" + auth + ", k=" + g.cfg.PublicVAPID
			headers["Topic"] = raw.EncodeToString([]byte("inbox"))
		}
		// An empty RFC 8030 push carries no message body or encryption material.
		return post(t.Token, nil, headers)
	}
	return nil, invalid
}

// Result is deliberately coarse. Provider responses can contain endpoint secrets.
type Result int

const (
	Sent Result = iota
	Gone
	Failed
)

func (g *Gateway) Send(ctx context.Context, t Target) Result {
	result, _ := g.send(ctx, t, false)
	return result
}

// TestWeb sends a single dashboard diagnostic. It never replaces a member's
// wake request and never forwards arbitrary provider text to the dashboard.
func (g *Gateway) TestWeb(ctx context.Context, endpoint string) (Result, TestFailure) {
	return g.send(ctx, Target{Provider: "web", Token: endpoint}, true)
}

func (g *Gateway) send(ctx context.Context, t Target, test bool) (Result, TestFailure) {
	if !g.Valid(t) {
		return Failed, TestFailure{Kind: "address"}
	}
	if t.Provider == "simulated" {
		return Sent, TestFailure{}
	}
	req, err := g.request(ctx, t)
	if err != nil {
		return Failed, TestFailure{Kind: "prepare"}
	}
	if test && g.cfg.Forward == "" {
		req.Header.Del("Topic")
		req.Header.Set("Urgency", "high")
	}
	response, err := g.client.Do(req)
	if err != nil {
		if test {
			return Failed, connectionFailure(err)
		}
		return Failed, TestFailure{}
	}
	defer response.Body.Close()
	b, _ := io.ReadAll(io.LimitReader(response.Body, 8192))
	result := deliveryResult(t.Provider, response.StatusCode, b)
	if test && result != Sent {
		return result, providerFailure(req.URL.Hostname(), response.StatusCode, b, g.cfg.Forward != "")
	}
	return result, TestFailure{}
}

// Only an explicit permanent failure can retire a saved endpoint. A provider's
// human-readable error message may mention a token error for other reasons.
func deliveryResult(provider string, status int, body []byte) Result {
	switch {
	case status >= 200 && status < 300:
		return Sent
	case status == http.StatusGone:
		return Gone
	case status == http.StatusNotFound && (provider == "web" || provider == "unified"):
		return Gone
	case status == http.StatusNotFound && provider == "fcm":
		var reply struct {
			Error struct {
				Details []struct {
					ErrorCode string `json:"errorCode"`
				} `json:"details"`
			} `json:"error"`
		}
		if json.Unmarshal(body, &reply) == nil {
			for _, detail := range reply.Error.Details {
				if detail.ErrorCode == "UNREGISTERED" {
					return Gone
				}
			}
		}
	case status == http.StatusBadRequest && provider == "apns":
		var reply struct {
			Reason string `json:"reason"`
		}
		if json.Unmarshal(body, &reply) == nil && reply.Reason == "BadDeviceToken" {
			return Gone
		}
	}
	return Failed
}

// Handler is only for a private gateway. Never accept arbitrary notification text.
func (g *Gateway) Handler() (http.Handler, error) {
	grants, err := g.grants()
	if err != nil {
		return nil, invalid
	}
	limit := make(chan struct{}, 16)
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		client := authorize(r, grants)
		if r.Method != "POST" || r.URL.RequestURI() != "/wake" || client == nil {
			w.WriteHeader(403)
			return
		}
		if !client.enter(time.Now()) {
			w.WriteHeader(429)
			return
		}
		defer client.leave()
		select {
		case limit <- struct{}{}:
			defer func() { <-limit }()
		default:
			w.WriteHeader(429)
			return
		}
		var t Target
		d := json.NewDecoder(http.MaxBytesReader(w, r.Body, 4096))
		d.DisallowUnknownFields()
		if d.Decode(&t) != nil || d.Decode(&struct{}{}) != io.EOF || !g.Valid(t) {
			w.WriteHeader(400)
			return
		}
		if !client.providers[t.Provider] {
			w.WriteHeader(403)
			return
		}
		switch g.Send(r.Context(), t) {
		case Sent:
			w.WriteHeader(204)
		case Gone:
			w.WriteHeader(410)
		default:
			w.WriteHeader(502)
		}
	}), nil
}
func Serve(path, listen string) error {
	if !strings.HasPrefix(listen, "127.0.0.1:") {
		return fmt.Errorf("bind the private gateway on IPv4 loopback")
	}
	g, err := Open(path)
	if err != nil {
		return err
	}
	h, err := g.Handler()
	if err != nil {
		return err
	}
	return (&http.Server{Addr: listen, Handler: h, ReadHeaderTimeout: 5 * time.Second, ReadTimeout: 10 * time.Second, WriteTimeout: 20 * time.Second, IdleTimeout: 30 * time.Second, MaxHeaderBytes: 8192}).ListenAndServe()
}
