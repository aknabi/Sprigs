package main

import (
	"context"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/coreos/go-oidc/v3/oidc"
	"github.com/golang-jwt/jwt/v5"
)

func testConsole(t *testing.T) (*spool, string, *int64) {
	t.Helper()
	now := time.Now().Unix()
	key := token()
	s, err := openSpool(t.TempDir(), key)
	if err != nil {
		t.Fatal(err)
	}
	s.now = func() time.Time { return time.Unix(now, 0) }
	s.separateAdmin = true
	if err = s.manage("Family", "invite"); err != nil {
		t.Fatal(err)
	}
	if err = s.openConsole("chat.example.test"); err != nil {
		t.Fatal(err)
	}
	return s, key, &now
}
func securityRequest(s *spool, route, origin, secret, body string) *httptest.ResponseRecorder {
	r := httptest.NewRequest("POST", origin+route, strings.NewReader(body))
	r.Header.Set("Content-Type", "application/json")
	r.Header.Set("Origin", origin)
	if secret != "" {
		r.Header.Set("Authorization", "Bearer "+secret)
	}
	w := httptest.NewRecorder()
	s.managementOnly(w, r)
	return w
}
func TestConsoleBootstrap(t *testing.T) {
	s, key, _ := testConsole(t)
	const origin = "http://127.0.0.1:8791"
	const route = "/v3/console"
	const start = `{"action":"bootstrap","name":"Alex","domain":"manage.example.test","terms":true}`
	for _, tt := range []struct {
		origin, key, body string
		status            int
	}{
		{origin, token(), start, 403},
		{"https://manage.example.test", key, start, 403},
		{origin, key, strings.Replace(start, "manage.", "chat.", 1), 400},
		{origin, key, strings.Replace(start, "true", "false", 1), 400},
		{origin, key, start, 201},
	} {
		if got := securityRequest(s, route, tt.origin, tt.key, tt.body).Code; got != tt.status {
			t.Fatalf("status %d want %d", got, tt.status)
		}
	}
	if s.console.site.Load().host != "manage.example.test" || len(s.console.grants) != 1 {
		t.Fatal("dedicated origin missing")
	}
	if securityRequest(s, "/v3/admin", "https://manage.example.test", key, `{"action":"status"}`).Code != 403 {
		t.Fatal("bootstrap token accepted over HTTPS")
	}
}
func TestConsoleSessions(t *testing.T) {
	s, key, now := testConsole(t)
	const origin = "https://manage.example.test"
	c := s.console
	if err := c.configure(origin); err != nil {
		t.Fatal(err)
	}
	owner := adminUser{ID: token(), Name: "Alex", Role: "owner", Recovery: hash([]byte(token()))}
	viewer := adminUser{ID: token(), Name: "Pat", Role: "viewer"}
	s.access.Console = &adminDirectory{origin, map[string]adminUser{owner.ID: owner, viewer.ID: viewer}}
	login := func(u adminUser) string { return c.createSession(u.ID, token(), "Phone", *now) }
	raw := login(owner)
	other := login(viewer)
	const status = `{"action":"status"}`
	const cleanup = `{"action":"cleanup"}`
	admin := func(raw, body string) int { return securityRequest(s, "/v3/admin", origin, raw, body).Code }
	if admin(key, status) != 403 || admin(raw, status) != 200 || admin(other, cleanup) != 403 || admin(raw, cleanup) != 428 {
		t.Fatal("wrong grants")
	}
	const alreadyInitialized = `{"action":"initialize"}`
	if admin(raw, alreadyInitialized) != 400 || admin(other, alreadyInitialized) != 403 {
		t.Fatal("initial setup must stay closed and preserve the operator protocol")
	}
	for _, action := range []string{"suspend", "resume", "revoke", "policy", "cleanup", "pausePeer", "resumePeer"} {
		body := fmt.Sprintf(`{"action":%q}`, action)
		if admin(raw, body) != 428 || admin(other, body) != 403 {
			t.Errorf("%s must require an owner session with a fresh passkey", action)
		}
	}
	if strings.Contains(securityRequest(s, "/v3/admin", origin, raw, status).Body.String(), owner.Recovery) {
		t.Fatal("recovery digest exposed")
	}
	if securityRequest(s, "/v3/admin", "https://chat.example.test", raw, status).Code != 403 {
		t.Fatal("session outside RP origin")
	}
	ss := c.sessions[hash([]byte(raw))]
	ss.Proof = hash([]byte(cleanup))
	ss.ProofUntil = *now + 60
	if admin(raw, `{"action":"policy"}`) != 428 || admin(raw, cleanup) != 200 || admin(raw, cleanup) != 428 {
		t.Fatal("intent proof scope or replay")
	}
	ss.Proof = hash([]byte(cleanup))
	ss.ProofUntil = *now
	if admin(raw, cleanup) != 428 {
		t.Fatal("expired approval")
	}
	*now += 599
	poll := httptest.NewRequest("POST", origin+"/v3/admin", strings.NewReader(status))
	poll.Header.Set("Origin", origin)
	poll.Header.Set("Content-Type", "application/json")
	poll.Header.Set("Authorization", "Bearer "+raw)
	poll.Header.Set("X-Sprigs-Poll", "1")
	w := httptest.NewRecorder()
	s.managementOnly(w, poll)
	*now++
	if w.Code != 200 || admin(raw, status) != 403 {
		t.Fatal("poll extended idle deadline")
	}
	raw = login(owner)
	for range 48 {
		*now += 599
		if admin(raw, status) != 200 {
			t.Fatal("early expiry")
		}
	}
	*now += 48
	if admin(raw, status) != 403 {
		t.Fatal("absolute expiry")
	}
	raw = login(owner)
	if securityRequest(s, "/v3/console", origin, raw, `{"action":"logout"}`).Code != 200 || admin(raw, status) != 403 {
		t.Fatal("logout did not revoke")
	}
	for range 19 {
		login(owner)
	}
	if len(c.sessions) != 16 {
		t.Fatal("session cap")
	}
}

func TestConsoleAdminChanges(t *testing.T) {
	s, _, now := testConsole(t)
	c := s.console
	if err := c.configure("https://manage.example.test"); err != nil {
		t.Fatal(err)
	}
	a := adminUser{ID: token(), Name: "Alex", Role: "owner"}
	b := adminUser{ID: token(), Name: "Petra", Role: "registrar"}
	s.access.Console = &adminDirectory{c.origin, map[string]adminUser{a.ID: a, b.ID: b}}
	change := func(u adminUser, cmd securityCommand) int {
		raw := c.createSession(u.ID, token(), "Phone", *now)
		bytes, _ := json.Marshal(cmd)
		ss := c.sessions[hash([]byte(raw))]
		ss.Proof = hash(bytes)
		ss.ProofUntil = *now + 60
		return securityRequest(s, "/v3/console", c.origin, raw, string(bytes)).Code
	}
	if change(a, securityCommand{Action: "removeAdmin", ID: a.ID}) == 200 || change(b, securityCommand{Action: "changeRole", ID: b.ID, Role: "owner"}) == 200 {
		t.Fatal("owner protection")
	}
	if change(a, securityCommand{Action: "newAdmin", Name: "Lily", Role: "viewer"}) != 201 {
		t.Fatal("grant")
	}
	for k := range c.grants {
		if change(a, securityCommand{Action: "cancelGrant", ID: k}) != 200 {
			t.Fatal("cancel grant")
		}
	}
	if len(c.grants) != 0 {
		t.Fatal("grant survived cancellation")
	}
}

// Exercise discovery, issuer-signed tokens, the real PKCE exchange and the
// single-use browser receipt. The test provider only knows synthetic subjects.
func TestWorkSignIn(t *testing.T) {
	s, _, now := testConsole(t)
	c := s.console
	const origin = "https://manage.example.test"
	if err := c.configure(origin); err != nil {
		t.Fatal(err)
	}
	signer, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatal(err)
	}
	var provider *httptest.Server
	var exchanges sync.Map
	type claims struct{ nonce, sub, challenge string }
	provider = httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		switch r.URL.Path {
		case "/.well-known/openid-configuration":
			respond(w, 200, map[string]string{"issuer": provider.URL, "authorization_endpoint": provider.URL + "/authorize", "token_endpoint": provider.URL + "/token", "jwks_uri": provider.URL + "/keys"})
		case "/keys":
			respond(w, 200, map[string]any{"keys": []any{map[string]string{"kty": "RSA", "kid": "one", "use": "sig", "alg": "RS256", "n": base64.RawURLEncoding.EncodeToString(signer.N.Bytes()), "e": "AQAB"}}})
		case "/token":
			auth, ok := exchanges.LoadAndDelete(r.FormValue("code"))
			if !ok {
				w.WriteHeader(403)
				return
			}
			a := auth.(claims)
			digest := sha256.Sum256([]byte(r.FormValue("code_verifier")))
			if a.challenge != base64.RawURLEncoding.EncodeToString(digest[:]) || r.FormValue("redirect_uri") != origin+callbackPath {
				w.WriteHeader(403)
				return
			}
			jwtToken := jwt.NewWithClaims(jwt.SigningMethodRS256, jwt.MapClaims{"sub": a.sub, "aud": "admin-client", "iss": provider.URL, "nonce": a.nonce, "exp": *now + 60, "iat": *now})
			jwtToken.Header["kid"] = "one"
			signed, _ := jwtToken.SignedString(signer)
			respond(w, 200, map[string]string{"access_token": "sample", "token_type": "Bearer", "id_token": signed})
		default:
			w.WriteHeader(404)
		}
	}))
	defer provider.Close()
	ctx := oidc.ClientContext(context.Background(), provider.Client())
	c.work, err = discoverWork(ctx, workConfig{provider.URL, "admin-client", "test-secret"})
	if err != nil {
		t.Fatal(err)
	}
	a := adminUser{ID: token(), Name: "Alex", Role: "owner", Subject: "corporate-id", Provider: c.work.binding}
	s.access.Console = &adminDirectory{origin, map[string]adminUser{a.ID: a}}
	for _, test := range []string{"bad nonce", "unassigned", "wrong browser", "assigned"} {
		start := securityRequest(s, "/v3/console", origin, "", `{"action":"workStart"}`)
		var data map[string]string
		if json.Unmarshal(start.Body.Bytes(), &data) != nil {
			t.Fatal("work start")
		}
		link, _ := url.Parse(data["url"])
		q := link.Query()
		code := token()
		auth := claims{q.Get("nonce"), a.Subject, q.Get("code_challenge")}
		if test == "bad nonce" {
			auth.nonce = token()
		}
		if test == "unassigned" {
			auth.sub = "other"
		}
		exchanges.Store(code, auth)
		uri := fmt.Sprintf("%s%s?state=%s&code=%s", origin, callbackPath, q.Get("state"), code)
		callback := httptest.NewRequestWithContext(ctx, "GET", uri, nil)
		if test != "wrong browser" {
			callback.AddCookie(start.Result().Cookies()[0])
		}
		w := httptest.NewRecorder()
		s.managementOnly(w, callback)
		if test != "assigned" {
			if w.Header().Get("Location") != "/ui/admin.html?denied" {
				t.Fatal(test)
			}
			continue
		}
		if w.Header().Get("Location") != "/ui/admin.html?work" {
			t.Fatal("corporate login failed")
		}
		receipt := w.Result().Cookies()[0]
		if !receipt.HttpOnly || !receipt.Secure || receipt.SameSite != http.SameSiteLaxMode {
			t.Fatal("cookie protections")
		}
		for _, want := range []int{200, 403} {
			r := httptest.NewRequest("POST", origin+"/v3/console", strings.NewReader(`{"action":"workFinish"}`))
			r.AddCookie(receipt)
			r.Header.Set("Content-Type", "application/json")
			r.Header.Set("Origin", origin)
			reply := httptest.NewRecorder()
			s.managementOnly(reply, r)
			if reply.Code != want {
				t.Fatalf("receipt result %d", reply.Code)
			}
		}
	}
	if len(c.sessions) != 1 {
		t.Fatal("unexpected corporate sessions")
	}
}

func TestPendingEnrollmentCapacity(t *testing.T) {
	s, _, _ := testConsole(t)
	c := s.console
	d := &adminDirectory{Users: map[string]adminUser{}}
	for range maxAdministrators - 2 {
		id := token()
		d.Users[id] = adminUser{ID: id}
	}
	actor := adminUser{ID: token(), Name: "Alex", Keys: map[string]adminKey{}}
	for range maxAdminKeys - 1 {
		actor.Keys[token()] = adminKey{}
	}
	if !c.canAddKey(actor) {
		t.Fatal("final key slot unavailable")
	}
	// A grant for an existing account reserves a key, not another person.
	d.Users[actor.ID] = actor
	c.grants[token()] = adminGrant{User: actor.ID, Name: actor.Name}
	if c.canAddKey(actor) || !c.canInvite(d, "Petra") {
		t.Fatal("incorrect reservation")
	}
	c.grants[token()] = adminGrant{User: token(), Name: "Petra"}
	if c.canInvite(d, "Pat") {
		t.Fatal("oversubscribed team")
	}
}

func TestAdminWriteFailurePreservesAccess(t *testing.T) {
	s, _, now := testConsole(t)
	c := s.console
	if err := c.configure("https://manage.example.test"); err != nil {
		t.Fatal(err)
	}
	owner := adminUser{ID: token(), Name: "Alex", Role: "owner"}
	viewer := adminUser{ID: token(), Name: "Petra", Role: "viewer"}
	s.access.Console = &adminDirectory{c.origin, map[string]adminUser{owner.ID: owner, viewer.ID: viewer}}
	raw := c.createSession(owner.ID, token(), "Phone", *now)
	other := c.createSession(viewer.ID, token(), "Tablet", *now)
	ss := c.sessions[hash([]byte(raw))]
	body, _ := json.Marshal(securityCommand{Action: "removeAdmin", ID: viewer.ID})
	ss.Proof, ss.ProofUntil = hash(body), *now+60
	s.access.path = t.TempDir() // A directory cannot be replaced with a registry file.
	if got := securityRequest(s, "/v3/console", c.origin, raw, string(body)).Code; got != 503 {
		t.Fatal(got)
	}
	if _, ok := s.access.Console.Users[viewer.ID]; !ok || c.sessions[hash([]byte(other))] == nil || len(s.access.Events) != 0 {
		t.Fatal("failed commit changed account, session or audit history")
	}
}
