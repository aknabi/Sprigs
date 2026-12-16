package main

import (
	"crypto/subtle"
	"encoding/base64"
	"encoding/json"
	"errors"
	"io"
	"maps"
	"net"
	"net/http"
	"net/url"
	"regexp"
	"strings"
	"sync/atomic"

	"github.com/go-webauthn/webauthn/webauthn"
	"github.com/skip2/go-qrcode"
)

// The directory lives in the same atomic registry as the audit log. Never
// return it as part of the device registry, even to an owner. Handles are
// opaque, not display names. All mutations are serialized by spool.mu.
type adminDirectory struct {
	Origin string               `json:"origin"`
	Users  map[string]adminUser `json:"users"`
}
type adminUser struct {
	ID       string              `json:"id"`
	Name     string              `json:"name"`
	Role     string              `json:"role"`
	Recovery string              `json:"recovery,omitempty"`
	Subject  string              `json:"subject,omitempty"`
	Provider string              `json:"provider,omitempty"`
	Keys     map[string]adminKey `json:"keys"`
}
type adminKey struct {
	Label   string              `json:"label"`
	Created int64               `json:"created"`
	Used    int64               `json:"used"`
	Key     webauthn.Credential `json:"credential"`
}

func (d *adminDirectory) clone() *adminDirectory {
	return &adminDirectory{Origin: d.Origin, Users: maps.Clone(d.Users)}
}
func (d *adminDirectory) owners() int {
	n := 0
	for _, u := range d.Users {
		if u.Role == "owner" {
			n++
		}
	}
	return n
}
func (d *adminDirectory) hasName(name string) bool {
	for _, u := range d.Users {
		if strings.EqualFold(u.Name, name) {
			return true
		}
	}
	return false
}

var adminName = regexp.MustCompile("^[a-zA-Z0-9][a-zA-Z0-9._-]{0,47}$")

func validRole(role string) bool { return role == "owner" || role == "viewer" || role == "registrar" }

type adminSession struct {
	ID, User, Key, Label string
	Created, Active      int64
	Proof                string
	ProofUntil           int64
}
type adminGrant struct {
	User, Name, Role, Issuer string
	Until                    int64
}
type consoleService struct {
	// Only the TLS dispatcher reads this pointer outside the spool lock.
	site       atomic.Pointer[adminSite]
	delivery   string
	origin     string
	passkeys   *webauthn.WebAuthn
	sessions   map[string]*adminSession
	grants     map[string]adminGrant
	challenges map[string]adminChallenge
	work       *workProvider
	flows      map[string]workFlow
}

const adminIdle = 600
const adminLifetime = 8 * 3600

func (s *spool) openConsole(domain string) error {
	d := s.access.Console
	if !s.separateAdmin || s.operators != nil {
		if d != nil {
			return errors.New("passkey administration requires the original dedicated console")
		}
		return nil
	}
	c := &consoleService{delivery: domain, sessions: map[string]*adminSession{}, grants: map[string]adminGrant{}, challenges: map[string]adminChallenge{}, flows: map[string]workFlow{}}
	s.console = c
	if d == nil {
		return nil
	}
	if d.owners() == 0 || len(d.Users) > 128 {
		return errors.New("invalid administrator directory")
	}
	for id, user := range d.Users {
		if id != user.ID || !canonical(id, 32) || !adminName.MatchString(user.Name) || !validRole(user.Role) || len(user.Keys) == 0 {
			return errors.New("invalid administrator")
		}
		for k, key := range user.Keys {
			if hash(key.Key.ID) != k || len(key.Key.PublicKey) == 0 {
				return errors.New("invalid administrator key")
			}
		}
	}
	return c.configure(d.Origin)
}

func (c *consoleService) configure(origin string) error {
	u, err := url.Parse(origin)
	if err != nil || u.User != nil || origin != u.Scheme+"://"+u.Host {
		return errors.New("invalid dashboard address")
	}
	var site *adminSite
	if u.Scheme == "https" && validDomain(u.Host) && c.delivery != "" && c.delivery != u.Host {
		site = &adminSite{host: u.Host}
	} else if u.Scheme != "http" || u.Hostname() != "localhost" || u.Port() == "" {
		return errors.New("use a dedicated dashboard hostname")
	}
	passkeys, err := newAdminWebAuthn(u.Hostname(), origin)
	if err != nil {
		return err
	}
	c.origin, c.passkeys = origin, passkeys
	c.site.Store(site)
	return nil
}

func (c *consoleService) expire(now int64) {
	for k, v := range c.sessions {
		if now >= v.Created+adminLifetime || now >= v.Active+adminIdle {
			delete(c.sessions, k)
		}
	}
	for k, v := range c.grants {
		if now >= v.Until {
			delete(c.grants, k)
		}
	}
	for k, v := range c.challenges {
		if now >= v.Until {
			delete(c.challenges, k)
		}
	}
	for k, v := range c.flows {
		if now >= v.Until {
			delete(c.flows, k)
		}
	}
}
func (c *consoleService) invalidate(user string) {
	for k, v := range c.sessions {
		if v.User == user {
			delete(c.sessions, k)
		}
	}
	for k, v := range c.grants {
		if v.User == user || v.Issuer == user {
			delete(c.grants, k)
		}
	}
	// Don't let an in-flight sign-in succeed after an account change.
	clear(c.challenges)
	clear(c.flows)
}
func (c *consoleService) createSession(user, key, label string, now int64) string {
	var oldest string
	count := 0
	for k, v := range c.sessions {
		if v.User == user {
			count++
			if oldest == "" || v.Created < c.sessions[oldest].Created {
				oldest = k
			}
		}
	}
	if count >= 16 {
		delete(c.sessions, oldest)
	}
	raw := token()
	c.sessions[hash([]byte(raw))] = &adminSession{ID: token(), User: user, Key: key, Label: label, Created: now, Active: now}
	return raw
}
func (a *adminSession) consume(body []byte, now int64) bool {
	if a == nil || now >= a.ProofUntil || a.Proof != hash(body) {
		return false
	}
	a.Proof = ""
	a.ProofUntil = 0
	return true
}
func (s *spool) consoleOperator(r *http.Request, now int64) (operator, *adminSession, bool) {
	raw, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
	if !ok || len(r.Header.Values("Authorization")) != 1 || r.URL.RawQuery != "" {
		return operator{}, nil, false
	}
	if s.access.Console == nil {
		// A bootstrap token or legacy operator file must never work on the phone site.
		if s.console != nil && r.TLS != nil {
			return operator{}, nil, false
		}
		op, valid := s.authenticateOperator(raw)
		return op, nil, valid
	}
	c := s.console
	if c == nil || !sameConsole(r, c.origin) {
		return operator{}, nil, false
	}
	c.expire(now)
	ss := c.sessions[hash([]byte(raw))]
	if ss == nil {
		return operator{}, nil, false
	}
	u, ok := s.access.Console.Users[ss.User]
	if !ok {
		return operator{}, nil, false
	}
	if r.Header.Get("X-Sprigs-Poll") != "1" {
		ss.Active = now
	}
	return operator{Name: u.Name, Role: u.Role}, ss, true
}
func sameConsole(r *http.Request, origin string) bool {
	scheme := "http://"
	if r.TLS != nil {
		scheme = "https://"
	}
	return origin == scheme+r.Host && len(r.Header.Values("Origin")) == 1 && r.Header.Get("Origin") == origin
}
func (s *spool) securityStatus(ss *adminSession) map[string]any {
	c := s.console
	if ss == nil {
		return map[string]any{"bootstrap": true, "phone": c.delivery != ""}
	}
	d := s.access.Console
	owner := d.Users[ss.User].Role == "owner"
	users := []any{}
	sessions := []any{}
	pending := []any{}
	for id, u := range d.Users {
		if !owner && id != ss.User {
			continue
		}
		keys := []any{}
		for k, v := range u.Keys {
			keys = append(keys, map[string]any{"id": k, "label": v.Label, "created": v.Created, "used": v.Used, "current": id == ss.User && ss.Key == k})
		}
		users = append(users, map[string]any{"id": id, "name": u.Name, "role": u.Role, "keys": keys, "work": c.work != nil && u.Provider == c.work.binding && u.Subject != ""})
	}
	for _, v := range c.sessions {
		if owner || v.User == ss.User {
			sessions = append(sessions, map[string]any{"id": v.ID, "user": v.User, "label": v.Label, "active": v.Active, "until": v.Created + adminLifetime, "current": v.ID == ss.ID})
		}
	}
	for k, g := range c.grants {
		if owner || g.User == ss.User {
			pending = append(pending, map[string]any{"id": k, "name": g.Name, "role": g.Role, "until": g.Until})
		}
	}
	return map[string]any{"user": ss.User, "users": users, "sessions": sessions, "pending": pending, "work": c.work != nil, "origin": d.Origin}
}

type securityCommand struct {
	Terms                                                        bool
	Action, ID, Role, Name, Label, Code, Domain, Intent, Subject string
	Credential                                                   json.RawMessage
}

func securityError(w http.ResponseWriter, status int, code string) {
	respond(w, status, map[string]string{"error": code})
}
func (s *spool) consoleAPI(w http.ResponseWriter, r *http.Request) {
	if s.console == nil || r.URL.RawQuery != "" || r.Method != "POST" || strings.Split(r.Header.Get("Content-Type"), ";")[0] != "application/json" {
		http.NotFound(w, r)
		return
	}
	var cmd securityCommand
	body, err := io.ReadAll(http.MaxBytesReader(w, r.Body, 64<<10))
	if err != nil || decodeNames(body, &cmd) != nil {
		w.WriteHeader(400)
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	now := s.now().Unix()
	c := s.console
	c.expire(now)
	d := s.access.Console
	op, ss, authorized := s.consoleOperator(r, now)
	if cmd.Action == "options" {
		// Only the private listener may discover the configured sign-in URL.
		reply := map[string]any{"enabled": d != nil, "work": d != nil && c.work != nil, "remote": r.TLS != nil}
		if d != nil && r.TLS == nil {
			reply["origin"] = d.Origin
		}
		respond(w, 200, reply)
		return
	}
	if cmd.Action == "bootstrap" && d == nil && authorized && op.Role == "owner" && r.TLS == nil && sameConsole(r, "http://"+r.Host) {
		_, port, e := net.SplitHostPort(r.Host)
		if e != nil || !adminName.MatchString(cmd.Name) {
			securityError(w, 400, "badName")
			return
		}
		origin := "http://localhost:" + port
		if (cmd.Domain != "") != cmd.Terms {
			securityError(w, 400, "badDomain")
			return
		}
		if cmd.Domain != "" {
			origin = "https://" + strings.ToLower(strings.TrimSpace(cmd.Domain))
		}
		if err := c.configure(origin); err != nil {
			securityError(w, 400, "badDomain")
			return
		}
		clear(c.grants)
		clear(c.challenges)
		c.grant(w, adminGrant{User: token(), Name: cmd.Name, Role: "owner", Until: now + 600})
		return
	}
	if !sameConsole(r, c.origin) {
		w.WriteHeader(403)
		return
	}
	switch cmd.Action {
	case "beginJoin", "beginRecover", "beginLogin", "beginStep":
		s.beginPasskey(w, cmd, ss, now)
		return
	case "finish":
		s.finishPasskey(w, cmd, ss, now)
		return
	case "workStart", "workFinish":
		s.workAction(w, r, cmd, now)
		return
	}
	if ss == nil || !authorized {
		w.WriteHeader(403)
		return
	}
	if cmd.Action == "logout" {
		delete(c.sessions, hash([]byte(strings.TrimPrefix(r.Header.Get("Authorization"), "Bearer "))))
		respond(w, 200, map[string]bool{"ok": true})
		return
	}
	if !ss.consume(body, now) {
		securityError(w, 428, "verify")
		return
	}
	s.manageAdmins(w, cmd, ss, now)
}

func (c *consoleService) grant(w http.ResponseWriter, g adminGrant) {
	secret := token()
	c.grants[hash([]byte(secret))] = g
	link := c.origin + "/ui/admin.html#join=" + secret
	result := map[string]any{"link": link, "until": g.Until}
	if strings.HasPrefix(c.origin, "https://") {
		if png, err := qrcode.Encode(link, qrcode.Medium, 300); err == nil {
			result["qr"] = base64.StdEncoding.EncodeToString(png)
		}
	}
	respond(w, 201, result)
}

func (s *spool) manageAdmins(w http.ResponseWriter, cmd securityCommand, ss *adminSession, now int64) {
	c := s.console
	d := s.access.copy()
	d.Console = d.Console.clone()
	users := d.Console.Users
	actor := users[ss.User]
	owner := actor.Role == "owner"
	u, found := users[cmd.ID]
	deny := func() { securityError(w, 409, "cannotChange") }
	result := map[string]any{"ok": true}
	var grant *adminGrant
	var invalidate, keyToRemove, end string
	ref := cmd.ID
	switch cmd.Action {
	case "newAdmin":
		if !owner || len(users)+len(c.grants) >= 128 || !adminName.MatchString(cmd.Name) || !validRole(cmd.Role) || d.Console.hasName(cmd.Name) {
			securityError(w, 400, "badName")
			return
		}
		for _, g := range c.grants {
			if strings.EqualFold(g.Name, cmd.Name) {
				deny()
				return
			}
		}
		grant = &adminGrant{User: token(), Role: cmd.Role, Name: cmd.Name, Issuer: ss.User, Until: now + 600}
		ref = cmd.Name
	case "addKey":
		if len(actor.Keys) >= 12 || len(c.grants) >= 128 {
			deny()
			return
		}
		grant = &adminGrant{User: actor.ID, Role: actor.Role, Name: actor.Name, Issuer: ss.User, Until: now + 600}
		ref = actor.Name
	case "cancelGrant":
		g, ok := c.grants[cmd.ID]
		if !ok || !owner && g.User != ss.User {
			deny()
			return
		}
		ref = g.Name
	case "changeRole", "removeAdmin", "workAccount":
		if !owner || !found {
			deny()
			return
		}
		ref = u.Name
		if cmd.Action == "workAccount" {
			if cmd.Subject != "" {
				if c.work == nil || !validLabel(cmd.Subject, 255) {
					deny()
					return
				}
				for _, other := range users {
					if other.ID != u.ID && other.Subject == cmd.Subject && other.Provider == c.work.binding {
						deny()
						return
					}
				}
				u.Provider = c.work.binding
			} else {
				u.Provider = ""
			}
			u.Subject = cmd.Subject
			users[u.ID] = u
		} else {
			if u.ID == actor.ID {
				deny()
				return
			}
			if cmd.Action == "changeRole" {
				if !validRole(cmd.Role) || cmd.Role == u.Role {
					deny()
					return
				}
				u.Role = cmd.Role
				users[u.ID] = u
			} else {
				delete(users, u.ID)
			}
			if d.Console.owners() == 0 {
				deny()
				return
			}
		}
		invalidate = u.ID
	case "renameKey", "removeKey":
		if !found || !owner && ss.User != u.ID {
			deny()
			return
		}
		key, ok := u.Keys[cmd.Code]
		if !ok {
			deny()
			return
		}
		u.Keys = maps.Clone(u.Keys)
		if cmd.Action == "renameKey" {
			if !validLabel(cmd.Label, 48) {
				deny()
				return
			}
			key.Label = cmd.Label
			u.Keys[cmd.Code] = key
		} else {
			if len(u.Keys) <= 1 || ss.Key == cmd.Code {
				deny()
				return
			}
			delete(u.Keys, cmd.Code)
			keyToRemove = cmd.Code
		}
		users[u.ID] = u
		ref = u.Name
	case "endSession":
		for k, v := range c.sessions {
			if v.ID == cmd.ID && (owner || v.User == ss.User) {
				end = k
				ref = users[v.User].Name
			}
		}
		if end == "" {
			deny()
			return
		}
	case "rotateRecovery":
		raw := token()
		actor.Recovery = hash([]byte(raw))
		users[ss.User] = actor
		result["recovery"] = raw
		ref = actor.Name
	default:
		deny()
		return
	}
	detail := ""
	if cmd.Action == "changeRole" || cmd.Action == "newAdmin" {
		detail = cmd.Role
	}
	d.recordBy(actor.Name, now, "admin."+cmd.Action, ref, detail)
	if s.access.save(d) != nil {
		securityError(w, 503, "storage")
		return
	}
	if invalidate != "" {
		c.invalidate(invalidate)
	}
	if keyToRemove != "" {
		for k, v := range c.sessions {
			if v.Key == keyToRemove {
				delete(c.sessions, k)
			}
		}
		for k, v := range c.grants {
			if v.User == u.ID || v.Issuer == u.ID {
				delete(c.grants, k)
			}
		}
	}
	if end != "" {
		delete(c.sessions, end)
	}
	if cmd.Action == "cancelGrant" {
		delete(c.grants, cmd.ID)
	}
	if grant != nil {
		c.grant(w, *grant)
		return
	}
	respond(w, 200, result)
}

func recoveryMatches(u adminUser, secret string) bool {
	return u.Recovery != "" && subtle.ConstantTimeCompare([]byte(u.Recovery), []byte(hash([]byte(secret)))) == 1
}
