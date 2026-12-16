package main

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"errors"
	"example.org/messenger/relay/push"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strings"
)

// Admission and message delivery share a lock. A revocation applies to the next
// operation on an existing mailbox, including an upload waiting for its body.
type member struct {
	Label         string `json:"label,omitempty"`
	Sponsor       string `json:"sponsor,omitempty"`
	VerifiedEmail string `json:"verifiedEmail,omitempty"`
	Name          string `json:"name"`
	State         string `json:"state"`
	Via           string `json:"via"`
	Subject       string `json:"subject,omitempty"`
	Joined        int64  `json:"joined"`
}
type invitation struct {
	Label   string `json:"label,omitempty"`
	Email   string `json:"email,omitempty"`
	Target  string `json:"target,omitempty"`
	Sponsor string `json:"sponsor,omitempty"`
	Until   int64  `json:"until"`
}
type policy struct {
	TransferGiB   *int     `json:"transferGiB,omitempty"`
	RequireTicket bool     `json:"requireTicket,omitempty"`
	Name          string   `json:"name"`
	Methods       []string `json:"methods"`
	Review        bool     `json:"review"`
	Members       int      `json:"members"`
	Pairs         int      `json:"pairs"`
	Hours         int      `json:"hours"`
}
type registry struct {
	Console      *adminDirectory       `json:"console,omitempty"`
	Installation *installation         `json:"installation,omitempty"`
	Pauses       map[string]string     `json:"peerPauses,omitempty"`
	PeerChanges  uint64                `json:"peerChanges,omitempty"`
	Push         map[string]push.Lease `json:"push,omitempty"`
	Events       []adminEvent          `json:"events,omitempty"`
	Policy       policy                `json:"policy"`
	Devices      map[string]member     `json:"devices"`
	Invites      map[string]invitation `json:"invitations"`
}
type lease struct {
	ID    string
	Until int64
}
type admission struct {
	started    int64
	mailFailed bool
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
		started:  s.now().Unix(),
		registry: registry{Policy: policy{Name: name, Methods: strings.Split(methods, ","), Members: 100, Pairs: 32, Hours: 168}, Devices: map[string]member{}, Invites: map[string]invitation{}},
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
	for key, origin := range a.Pauses {
		if !canonical(key, 32) || origin == "" {
			return errors.New("invalid paused peer registry")
		}
	}
	if s.names != nil {
		s.names.peers.install(a.Pauses)
	}
	s.access = a
	s.invites = true
	return a.save(a.registry)
}
func (a *admission) validPolicy(p policy) bool {
	if p.TransferGiB != nil && (*p.TransferGiB < 0 || *p.TransferGiB > 1<<22) {
		return false
	}
	if !validLabel(p.Name, 80) || p.Members < 1 || p.Members > 10000 || p.Pairs < 1 || p.Pairs > 512 || p.Hours < 1 || p.Hours > 720 || len(p.Methods) > 20 {
		return false
	}
	seen := map[string]bool{}
	for _, method := range p.Methods {
		if seen[method] {
			return false
		}
		seen[method] = true
		switch method {
		case "open", "manual", "invite", "trusted":
			if p.RequireTicket {
				return false
			}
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
func (a *admission) atCapacity() bool {
	count := 0
	for _, m := range a.Devices {
		if m.State != "revoked" {
			count++
		}
	}
	return count >= a.Policy.Members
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
	d := registry{Console: a.Console, Installation: a.Installation, Policy: a.Policy, Devices: make(map[string]member), Invites: make(map[string]invitation), Events: append([]adminEvent(nil), a.Events...)}
	d.PeerChanges = a.PeerChanges
	d.Pauses = make(map[string]string, len(a.Pauses))
	for k, v := range a.Pauses {
		d.Pauses[k] = v
	}
	d.Push = make(map[string]push.Lease, len(a.Push))
	for k, v := range a.Push {
		d.Push[k] = v
	}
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
	if _, known := a.attempts[ip]; !known && len(a.attempts) >= 4096 {
		w.WriteHeader(429)
		return
	}
	a.attempts[ip]++
	if a.attempts[ip] > 180 || len(a.challenges) > 4096 {
		w.WriteHeader(429)
		return
	}
	switch r.URL.Path {
	case "/v3/nonce":
		n := token()
		a.challenges[n] = lease{"", now + 90}
		ticketMethods := []string{}
		for _, method := range a.Policy.Methods {
			p := a.providers[method]
			if method == "invite" || method == "trusted" || a.Policy.RequireTicket || (p != nil && p.RequireInvite) {
				ticketMethods = append(ticketMethods, method)
			}
		}
		respond(w, 200, map[string]any{"nonce": n, "name": a.Policy.Name, "methods": a.Policy.Methods, "review": a.Policy.Review, "ticketMethods": ticketMethods})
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
			if !validLabel(input.Name, 120) || !a.allows(input.Mode) {
				w.WriteHeader(403)
				return
			}
			if a.atCapacity() {
				w.WriteHeader(429)
				return
			}
			m = member{Name: input.Name, State: "active", Via: input.Mode, Joined: now}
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
				m.Label = inv.Label
				m.Sponsor = inv.Sponsor
				d.record(now, "redeemed", h, id)
			}
			if (a.Policy.RequireTicket && inv.Until == 0) || (inv.Until != 0 && (input.Mode == "manual" || input.Mode == "open")) {
				w.WriteHeader(403)
				return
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
				if input.Mode == "email" && inv.Email != "" && !strings.EqualFold(inv.Email, input.Email) {
					w.WriteHeader(403)
					return
				}
				if p := a.providers[input.Mode]; p != nil && p.RequireInvite && inv.Until == 0 {
					w.WriteHeader(403)
					return
				}
				who, ok := s.verifyExternal(w, id, input, now)
				if !ok {
					return
				}
				if inv.Email != "" && (!who.Verified || !strings.EqualFold(inv.Email, who.Email)) {
					w.WriteHeader(403)
					return
				}
				if who.Verified {
					m.VerifiedEmail = who.Email
				}
				m.Subject = who.Subject
			}
			d.Devices[id] = m
			kind := "joined"
			if m.State == "pending" {
				kind = "requested"
			}
			d.record(now, kind, id, input.Mode)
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
		if sponsor == "" || !a.allows("trusted") || err != nil || len(key) != 91 || a.atCapacity() || len(a.Invites) >= a.Policy.Members*2 {
			w.WriteHeader(403)
			return
		}
		a.issue(w, invitation{Target: hash(key), Sponsor: sponsor, Until: now + 86400}, now, "")
	default:
		w.WriteHeader(404)
	}
}
