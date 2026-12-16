package main

import (
	"errors"
	"maps"
	"net/http"

	"github.com/go-webauthn/webauthn/protocol"
	"github.com/go-webauthn/webauthn/webauthn"
)

func newAdminWebAuthn(host, origin string) (*webauthn.WebAuthn, error) {
	return webauthn.New(&webauthn.Config{RPID: host, RPOrigins: []string{origin}, RPDisplayName: "Sprigs administration",
		AuthenticatorSelection: protocol.AuthenticatorSelection{UserVerification: protocol.VerificationRequired}})
}
func (u adminUser) WebAuthnID() []byte          { return []byte(u.ID) }
func (u adminUser) WebAuthnName() string        { return u.Name }
func (u adminUser) WebAuthnDisplayName() string { return u.Name }
func (u adminUser) WebAuthnCredentials() []webauthn.Credential {
	var list []webauthn.Credential
	for _, k := range u.Keys {
		list = append(list, k.Key)
	}
	return list
}

type adminChallenge struct {
	Kind, User, Grant, Label, Session, Intent string
	Until                                     int64
	Data                                      *webauthn.SessionData
	Pending                                   *webauthn.Credential
}

func (c *consoleService) challenge(w http.ResponseWriter, ch adminChallenge, options any) {
	id := token()
	c.challenges[id] = ch
	respond(w, 200, map[string]any{"challenge": id, "options": options})
}

func (s *spool) beginPasskey(w http.ResponseWriter, cmd securityCommand, ss *adminSession, now int64) {
	c := s.console
	d := s.access.Console
	if len(c.challenges) >= 256 {
		w.WriteHeader(429)
		return
	}
	var options any
	var err error
	ch := adminChallenge{Kind: cmd.Action, Until: now + adminChallengeLifetime}
	deny := func() { securityError(w, 400, "invalidPasskey") }
	switch cmd.Action {
	case "beginJoin", "beginRecover":
		if !validLabel(cmd.Label, 48) || !canonical(cmd.Code, 32) {
			deny()
			return
		}
		ch.Grant = hash([]byte(cmd.Code))
		ch.Label = cmd.Label
		var u adminUser
		if cmd.Action == "beginRecover" {
			if d == nil {
				deny()
				return
			}
			for _, user := range d.Users {
				if recoveryMatches(user, cmd.Code) {
					u = user
				}
			}
			if u.ID == "" {
				deny()
				return
			}
		} else {
			g, ok := c.grants[ch.Grant]
			if !ok {
				deny()
				return
			}
			u = adminUser{ID: g.User, Name: g.Name, Role: g.Role}
			if d != nil {
				if existing, found := d.Users[g.User]; found {
					u = existing
				}
			}
		}
		ch.User = u.ID
		options, ch.Data, err = c.passkeys.BeginRegistration(u, webauthn.WithResidentKeyRequirement(protocol.ResidentKeyRequirementRequired), webauthn.WithExclusions(webauthn.Credentials(u.WebAuthnCredentials()).CredentialDescriptors()))
	case "beginLogin":
		if d == nil {
			deny()
			return
		}
		options, ch.Data, err = c.passkeys.BeginDiscoverableLogin(webauthn.WithUserVerification(protocol.VerificationRequired))
	case "beginStep":
		if ss == nil || cmd.Intent == "" || len(cmd.Intent) > 8192 {
			deny()
			return
		}
		ch.Session = ss.ID
		ch.User = ss.User
		ch.Intent = hash([]byte(cmd.Intent))
		options, ch.Data, err = c.passkeys.BeginLogin(d.Users[ss.User], webauthn.WithUserVerification(protocol.VerificationRequired))
	default:
		deny()
		return
	}
	if err != nil {
		deny()
		return
	}
	c.challenge(w, ch, options)
}
func (s *spool) finishPasskey(w http.ResponseWriter, cmd securityCommand, ss *adminSession, now int64) {
	c := s.console
	ch, ok := c.challenges[cmd.ID]
	delete(c.challenges, cmd.ID)
	deny := func() { securityError(w, 400, "invalidPasskey") }
	if !ok || ch.Until <= now {
		deny()
		return
	}
	d := s.access.copy()
	if ch.Kind == "beginJoin" || ch.Kind == "beginRecover" {
		s.finishEnrollment(w, ch, cmd, now)
		return
	}
	if d.Console == nil {
		deny()
		return
	}
	parsed, err := protocol.ParseCredentialRequestResponseBytes(cmd.Credential)
	if err != nil {
		deny()
		return
	}
	var user adminUser
	var credential *webauthn.Credential
	if ch.Kind == "beginStep" {
		if ss == nil || ss.ID != ch.Session || ss.User != ch.User {
			deny()
			return
		}
		user = d.Console.Users[ch.User]
		credential, err = c.passkeys.ValidateLogin(user, *ch.Data, parsed)
	} else {
		lookup := func(rawID, handle []byte) (webauthn.User, error) {
			u, found := d.Console.Users[string(handle)]
			if !found {
				return nil, errors.New("unknown handle")
			}
			user = u
			return u, nil
		}
		credential, err = c.passkeys.ValidateDiscoverableLogin(lookup, *ch.Data, parsed)
	}
	if err != nil || credential.Authenticator.CloneWarning {
		deny()
		return
	}
	id := hash(credential.ID)
	k, ok := user.Keys[id]
	if !ok {
		deny()
		return
	}
	k.Key = *credential
	k.Used = now
	user.Keys = maps.Clone(user.Keys)
	user.Keys[id] = k
	d.Console = d.Console.clone()
	d.Console.Users[user.ID] = user
	if ch.Kind == "beginLogin" {
		d.recordBy(user.Name, now, "admin.login", "", "passkey")
	}
	if s.access.save(d) != nil {
		securityError(w, 503, "storage")
		return
	}
	if ch.Kind == "beginStep" {
		ss.Proof = ch.Intent
		ss.ProofUntil = now + 60
		respond(w, 200, map[string]bool{"ok": true})
		return
	}
	respond(w, 200, map[string]string{"session": c.createSession(user.ID, id, k.Label, now)})
}

// Confirm a new credential can actually sign before replacing any existing
// access, including the first owner and emergency recovery.
func (s *spool) finishEnrollment(w http.ResponseWriter, ch adminChallenge, cmd securityCommand, now int64) {
	c := s.console
	d := s.access.copy()
	if d.Console == nil {
		d.Console = &adminDirectory{Origin: c.origin, Users: map[string]adminUser{}}
	} else {
		d.Console = d.Console.clone()
	}
	users := d.Console.Users
	u, exists := users[ch.User]
	deny := func() { securityError(w, 400, "invalidPasskey") }
	recovery := ch.Kind == "beginRecover"
	if recovery {
		if !exists || u.Recovery == "" || u.Recovery != ch.Grant {
			deny()
			return
		}
	} else {
		g, ok := c.grants[ch.Grant]
		if !ok || g.User != ch.User || g.Until <= now {
			deny()
			return
		}
		if !exists {
			if d.Console.hasName(g.Name) || len(users) >= maxAdministrators {
				deny()
				return
			}
			u = adminUser{ID: g.User, Name: g.Name, Role: g.Role}
		} else if g.Issuer != u.ID || len(u.Keys) >= maxAdminKeys {
			deny()
			return
		}
	}
	if ch.Pending == nil {
		parsed, err := protocol.ParseCredentialCreationResponseBytes(cmd.Credential)
		if err != nil {
			deny()
			return
		}
		key, err := c.passkeys.CreateCredential(u, *ch.Data, parsed)
		if err != nil || !key.Flags.UserVerified {
			deny()
			return
		}
		ch.Pending = key
		u.Keys = map[string]adminKey{hash(key.ID): {Key: *key}}
		opts, data, err := c.passkeys.BeginLogin(u, webauthn.WithUserVerification(protocol.VerificationRequired))
		if err != nil {
			deny()
			return
		}
		ch.Data = data
		ch.Until = now + adminChallengeLifetime
		c.challenge(w, ch, opts)
		return
	}
	parsed, err := protocol.ParseCredentialRequestResponseBytes(cmd.Credential)
	if err != nil {
		deny()
		return
	}
	id := hash(ch.Pending.ID)
	for _, other := range users {
		if _, found := other.Keys[id]; found {
			deny()
			return
		}
	}
	proof := u
	proof.Keys = map[string]adminKey{id: {Key: *ch.Pending}}
	key, err := c.passkeys.ValidateLogin(proof, *ch.Data, parsed)
	if err != nil || key.Authenticator.CloneWarning {
		deny()
		return
	}
	result := map[string]any{}
	event := "admin.addedKey"
	if !exists || recovery {
		raw := token()
		u.Recovery = hash([]byte(raw))
		result["recovery"] = raw
		u.Subject = ""
		u.Provider = ""
		u.Keys = map[string]adminKey{}
		event = "admin.enrolled"
		if recovery {
			event = "admin.recovered"
		}
	} else {
		u.Keys = maps.Clone(u.Keys)
	}
	u.Keys[id] = adminKey{Label: ch.Label, Key: *key, Created: now, Used: now}
	users[u.ID] = u
	d.recordBy(u.Name, now, event, "", u.Role)
	if s.access.save(d) != nil {
		securityError(w, 503, "storage")
		return
	}
	if recovery {
		c.invalidate(u.ID)
	} else {
		delete(c.grants, ch.Grant)
	}
	result["session"] = c.createSession(u.ID, id, ch.Label, now)
	respond(w, 200, result)
}
