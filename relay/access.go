package main

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"errors"
	"net"
	"net/http"
	"net/mail"
	"os"
	"path/filepath"
	"strings"
)

// Admission and message delivery share a lock. A revocation applies to the next
// operation on an existing mailbox, including an upload waiting for its body.
type member struct {
	Name    string `json:"name"`
	State   string `json:"state"`
	Via     string `json:"via"`
	Subject string `json:"subject,omitempty"`
	Joined  int64  `json:"joined"`
}
type invitation struct {
	Email   string `json:"email,omitempty"`
	Target  string `json:"target,omitempty"`
	Sponsor string `json:"sponsor,omitempty"`
	Until   int64  `json:"until"`
}
type policy struct {
	Name    string   `json:"name"`
	Methods []string `json:"methods"`
	Review  bool     `json:"review"`
	Members int      `json:"members"`
	Pairs   int      `json:"pairs"`
	Hours   int      `json:"hours"`
}
type registry struct {
	Policy  policy                `json:"policy"`
	Devices map[string]member     `json:"devices"`
	Invites map[string]invitation `json:"invitations"`
}
type lease struct {
	ID    string
	Until int64
}
type admission struct {
	registry
	path                 string
	sessions, challenges map[string]lease
	attempts             map[string]int
	window               int64
	providers            map[string]*provider
	flows                map[string]login
	verified             map[string]confirmation
	codes                map[string]otp
	mailer               func(string, string) error
}
type enroll struct {
	Key       string `json:"key"`
	Nonce     string `json:"nonce"`
	Signature string `json:"signature"`
	Name      string `json:"name"`
	Mode      string `json:"mode"`
	Ticket    string `json:"ticket"`
	Identity  string `json:"identity"`
	Proof     string `json:"proof"`
	Email     string `json:"email"`
	Code      string `json:"code"`
}

func (s *spool) manage(name, methods string) error {
	a := &admission{
		registry: registry{policy{name, strings.Split(methods, ","), false, 100, 32, 168}, map[string]member{}, map[string]invitation{}},
		path:     filepath.Join(filepath.Dir(s.file), "members.json"),
		sessions: map[string]lease{}, challenges: map[string]lease{}, attempts: map[string]int{},
		flows: map[string]login{}, verified: map[string]confirmation{}, codes: map[string]otp{},
		providers: map[string]*provider{},
	}
	data, err := os.ReadFile(a.path)
	if err == nil {
		if err = json.Unmarshal(data, &a.registry); err != nil {
			return err
		}
	} else if !os.IsNotExist(err) {
		return err
	}
	if a.Devices == nil || a.Invites == nil {
		return errors.New("invalid registry")
	}
	if err = a.configure(); err != nil {
		return err
	}
	if !a.validPolicy(a.Policy) {
		return errors.New("invalid policy or missing identity provider")
	}
	s.access = a
	s.invites = true
	return a.save(a.registry)
}
func (a *admission) validPolicy(p policy) bool {
	if strings.TrimSpace(p.Name) == "" || len(p.Name) > 80 || p.Members < 1 || p.Members > 10000 || p.Pairs < 1 || p.Pairs > 512 || p.Hours < 1 || p.Hours > 720 || len(p.Methods) > 20 {
		return false
	}
	for _, method := range p.Methods {
		switch method {
		case "open", "manual", "invite", "trusted":
		case "email":
			if a.mailer == nil {
				return false
			}
		default:
			if a.providers[method] == nil {
				return false
			}
		}
	}
	return true
}
func (a *admission) allows(method string) bool {
	for _, m := range a.Policy.Methods {
		if method == m {
			return true
		}
	}
	return false
}
func (a *admission) copy() registry {
	d := registry{a.Policy, make(map[string]member), make(map[string]invitation)}
	for k, v := range a.Devices {
		d.Devices[k] = v
	}
	for k, v := range a.Invites {
		d.Invites[k] = v
	}
	return d
}
func (a *admission) save(d registry) error {
	f, err := os.CreateTemp(filepath.Dir(a.path), ".registry-")
	if err != nil {
		return err
	}
	defer os.Remove(f.Name())
	err = json.NewEncoder(f).Encode(d)
	if err == nil {
		err = f.Sync()
	}
	if e := f.Close(); err == nil {
		err = e
	}
	if err == nil {
		err = os.Rename(f.Name(), a.path)
	}
	if err == nil {
		a.registry = d
	}
	return err
}
func respond(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	if status != 204 {
		json.NewEncoder(w).Encode(v)
	}
}
func readJSON(r *http.Request, w http.ResponseWriter, v any) bool {
	if r.Method != "POST" || strings.Split(r.Header.Get("Content-Type"), ";")[0] != "application/json" || json.NewDecoder(http.MaxBytesReader(w, r.Body, 8192)).Decode(v) != nil {
		w.WriteHeader(400)
		return false
	}
	return true
}
func verifiedKey(pub, text, proof string) string {
	der, err := base64.RawURLEncoding.DecodeString(pub)
	if err != nil || len(der) != 91 {
		return ""
	}
	pk, err := x509.ParsePKIXPublicKey(der)
	if err != nil {
		return ""
	}
	key, ok := pk.(*ecdsa.PublicKey)
	if !ok || key.Curve != elliptic.P256() {
		return ""
	}
	sig, err := base64.RawURLEncoding.DecodeString(proof)
	if err != nil {
		return ""
	}
	h := sha256.Sum256([]byte(text))
	if !ecdsa.VerifyASN1(key, h[:], sig) {
		return ""
	}
	return hash(der)
}
func (a *admission) cleanup(now int64) {
	for _, set := range []map[string]lease{a.sessions, a.challenges} {
		for k, v := range set {
			if v.Until <= now {
				delete(set, k)
			}
		}
	}
	for k, v := range a.flows {
		if v.Until <= now {
			delete(a.flows, k)
		}
	}
	for k, v := range a.verified {
		if v.Until <= now {
			delete(a.verified, k)
		}
	}
	for k, v := range a.codes {
		if v.Until <= now {
			delete(a.codes, k)
		}
	}
	for k, v := range a.Invites {
		if v.Until <= now {
			delete(a.Invites, k)
		}
	}
}
func (a *admission) session(r *http.Request, now int64) string {
	if len(r.Header.Values("X-Device")) != 1 {
		return ""
	}
	grant := a.sessions[hash([]byte(r.Header.Get("X-Device")))]
	if grant.Until <= now || a.Devices[grant.ID].State != "active" {
		return ""
	}
	return grant.ID
}
func (s *spool) control(w http.ResponseWriter, r *http.Request) {
	a := s.access
	if r.URL.Path == "/v3/signin" || r.URL.Path == "/v3/callback" {
		s.authorize(w, r)
		return
	}
	var input enroll
	if !readJSON(r, w, &input) {
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	now := s.now().Unix()
	a.cleanup(now)
	if now/60 != a.window {
		a.window = now / 60
		a.attempts = map[string]int{}
	}
	ip, _, _ := net.SplitHostPort(r.RemoteAddr)
	a.attempts[ip]++
	if a.attempts[ip] > 180 || len(a.challenges) > 4096 {
		w.WriteHeader(429)
		return
	}
	switch r.URL.Path {
	case "/v3/nonce":
		n := token()
		a.challenges[n] = lease{"", now + 90}
		respond(w, 200, map[string]any{"nonce": n, "name": a.Policy.Name, "methods": a.Policy.Methods, "review": a.Policy.Review})
	case "/v3/session":
		challenge := a.challenges[input.Nonce]
		delete(a.challenges, input.Nonce)
		if challenge.Until <= now {
			w.WriteHeader(403)
			return
		}
		id := verifiedKey(input.Key, "Sprigs/access/v1/"+input.Nonce, input.Signature)
		if id == "" {
			w.WriteHeader(403)
			return
		}
		m, found := a.Devices[id]
		if !found {
			if strings.TrimSpace(input.Name) == "" || len(input.Name) > 120 || !a.allows(input.Mode) {
				w.WriteHeader(403)
				return
			}
			count := 0
			for _, p := range a.Devices {
				if p.State != "revoked" {
					count++
				}
			}
			if count >= a.Policy.Members {
				w.WriteHeader(429)
				return
			}
			m = member{input.Name, "active", input.Mode, "", now}
			if a.Policy.Review || input.Mode == "manual" {
				m.State = "pending"
			}
			d := a.copy()
			var inv invitation
			if input.Ticket != "" {
				h := hash([]byte(input.Ticket))
				inv = d.Invites[h]
				if inv.Until <= now {
					w.WriteHeader(403)
					return
				}
				delete(d.Invites, h)
			}
			if inv.Target != "" && input.Mode != "trusted" || inv.Email != "" && (input.Mode == "invite" || input.Mode == "open" || input.Mode == "manual" || input.Mode == "trusted") {
				w.WriteHeader(403)
				return
			}
			switch input.Mode {
			case "invite":
				if inv.Until == 0 || inv.Target != "" {
					w.WriteHeader(403)
					return
				}
			case "trusted":
				if inv.Target == "" || d.Devices[inv.Sponsor].State != "active" || verifiedKey(input.Identity, "Sprigs/sponsor/v1/"+input.Ticket+"/"+input.Key, input.Proof) != inv.Target {
					w.WriteHeader(403)
					return
				}
				m.Subject = inv.Target
			case "manual", "open":
			default:
				who, ok := s.verifyExternal(w, id, input, now)
				if !ok {
					return
				}
				if inv.Email != "" && (!who.Verified || !strings.EqualFold(inv.Email, who.Email)) {
					w.WriteHeader(403)
					return
				}
				if a.providers[input.Mode] != nil && a.providers[input.Mode].RequireInvite && inv.Until == 0 {
					w.WriteHeader(403)
					return
				}
				m.Subject = who.Subject
			}
			d.Devices[id] = m
			if a.save(d) != nil {
				w.WriteHeader(503)
				return
			}
		}
		if m.State == "pending" {
			respond(w, 202, map[string]string{"status": "pending", "id": id})
			return
		}
		if m.State != "active" {
			w.WriteHeader(403)
			return
		}
		session := token()
		a.sessions[hash([]byte(session))] = lease{id, now + 900}
		respond(w, 200, map[string]string{"session": session, "id": id, "status": "active"})
	case "/v3/sponsor":
		sponsor := a.session(r, now)
		key, err := base64.RawURLEncoding.DecodeString(input.Identity)
		if sponsor == "" || !a.allows("trusted") || err != nil || len(key) != 91 || len(a.Invites) >= a.Policy.Members*2 {
			w.WriteHeader(403)
			return
		}
		a.issue(w, invitation{Target: hash(key), Sponsor: sponsor, Until: now + 86400})
	default:
		w.WriteHeader(404)
	}
}
func (a *admission) issue(w http.ResponseWriter, inv invitation) {
	raw := token()
	d := a.copy()
	d.Invites[hash([]byte(raw))] = inv
	if a.save(d) != nil {
		w.WriteHeader(503)
		return
	}
	respond(w, 201, map[string]string{"ticket": raw})
}
func (s *spool) administer(w http.ResponseWriter, r *http.Request) {
	raw, _ := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
	if !strings.HasPrefix(r.Header.Get("Authorization"), "Bearer ") || hash([]byte(raw)) != s.admin {
		w.WriteHeader(403)
		return
	}
	var cmd struct {
		Action, ID, Email string
		Policy            policy
	}
	if !readJSON(r, w, &cmd) {
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	a := s.access
	now := s.now().Unix()
	a.cleanup(now)
	d := a.copy()
	switch cmd.Action {
	case "status":
		options := []string{"open", "manual", "invite", "trusted"}
		if a.mailer != nil {
			options = append(options, "email")
		}
		for k := range a.providers {
			options = append(options, k)
		}
		respond(w, 200, map[string]any{"registry": d, "options": options, "slots": len(s.slots)})
		return
	case "policy":
		if !a.validPolicy(cmd.Policy) {
			w.WriteHeader(400)
			return
		}
		d.Policy = cmd.Policy
	case "invite":
		if len(a.Invites) >= a.Policy.Members*2 {
			w.WriteHeader(429)
			return
		}
		if cmd.Email != "" {
			address, err := mail.ParseAddress(cmd.Email)
			if err != nil || address.Address != cmd.Email {
				w.WriteHeader(400)
				return
			}
		}
		a.issue(w, invitation{Email: cmd.Email, Until: now + 86400})
		return
	case "cancel":
		delete(d.Invites, cmd.ID)
	case "approve", "revoke":
		m, ok := d.Devices[cmd.ID]
		if !ok || cmd.Action == "approve" && m.State != "pending" {
			w.WriteHeader(409)
			return
		}
		m.State = "revoked"
		if cmd.Action == "approve" {
			m.State = "active"
		}
		d.Devices[cmd.ID] = m
	default:
		w.WriteHeader(400)
		return
	}
	if a.save(d) != nil {
		w.WriteHeader(503)
		return
	}
	respond(w, 200, map[string]bool{"ok": true})
}
