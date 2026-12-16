package main

import (
	"maps"
	"net/http"
	"strings"
)

func (c *consoleService) revokeGrants(user string) {
	maps.DeleteFunc(c.grants, func(_ string, v adminGrant) bool { return v.User == user || v.Issuer == user })
}

// A new administrator reserves one account. Adding a key to an existing
// account reserves only a credential slot on that account.
func (c *consoleService) canInvite(d *adminDirectory, name string) bool {
	if len(c.grants) >= maxAdminGrants {
		return false
	}
	reserved := len(d.Users)
	for _, g := range c.grants {
		if strings.EqualFold(g.Name, name) {
			return false
		}
		if _, exists := d.Users[g.User]; !exists {
			reserved++
		}
	}
	return reserved < maxAdministrators
}

func (c *consoleService) canAddKey(actor adminUser) bool {
	if len(c.grants) >= maxAdminGrants {
		return false
	}
	reserved := len(actor.Keys)
	for _, g := range c.grants {
		if g.User == actor.ID {
			reserved++
		}
	}
	return reserved < maxAdminKeys
}

// All edits below are made to a private copy under the spool lock.
func (d *adminDirectory) changeAccount(actor adminUser, cmd securityCommand, work *workProvider) bool {
	u, ok := d.Users[cmd.ID]
	if !ok || (actor.ID == u.ID && cmd.Action != "workAccount") {
		return false
	}
	switch cmd.Action {
	case "removeAdmin":
		delete(d.Users, u.ID)
	case "changeRole":
		if !validRole(cmd.Role) || cmd.Role == u.Role {
			return false
		}
		u.Role = cmd.Role
		d.Users[u.ID] = u
	case "workAccount":
		u.Provider = ""
		if cmd.Subject != "" {
			if work == nil || !validLabel(cmd.Subject, 255) {
				return false
			}
			for _, other := range d.Users {
				if other.ID != u.ID && other.Subject == cmd.Subject && other.Provider == work.binding {
					return false
				}
			}
			u.Provider = work.binding
		}
		u.Subject = cmd.Subject
		d.Users[u.ID] = u
	default:
		return false
	}
	return d.owners() > 0
}

func (d *adminDirectory) changeKey(ss *adminSession, cmd securityCommand) bool {
	u, ok := d.Users[cmd.ID]
	if !ok || (ss.User != u.ID && d.Users[ss.User].Role != "owner") {
		return false
	}
	key, ok := u.Keys[cmd.Code]
	if !ok {
		return false
	}
	u.Keys = maps.Clone(u.Keys)
	switch cmd.Action {
	case "renameKey":
		if !validLabel(cmd.Label, 48) {
			return false
		}
		key.Label = cmd.Label
		u.Keys[cmd.Code] = key
	case "removeKey":
		if len(u.Keys) <= 1 || ss.Key == cmd.Code {
			return false
		}
		delete(u.Keys, cmd.Code)
	default:
		return false
	}
	d.Users[u.ID] = u
	return true
}

func (s *spool) manageAdmins(w http.ResponseWriter, cmd securityCommand, ss *adminSession, now int64) {
	c := s.console
	d := s.access.copy()
	d.Console = d.Console.clone()
	users := d.Console.Users
	actor := users[ss.User]
	owner := actor.Role == "owner"
	u := users[cmd.ID]
	deny := func() { securityError(w, 409, "cannotChange") }
	result := map[string]any{"ok": true}
	var grant *adminGrant
	var end string
	ref := cmd.ID
	switch cmd.Action {
	case "newAdmin":
		if !owner || !adminName.MatchString(cmd.Name) || !validRole(cmd.Role) || d.Console.hasName(cmd.Name) {
			securityError(w, 400, "badName")
			return
		}
		if !c.canInvite(d.Console, cmd.Name) {
			deny()
			return
		}
		grant = &adminGrant{User: token(), Role: cmd.Role, Name: cmd.Name, Issuer: ss.User, Until: now + adminGrantLifetime}
		ref = cmd.Name
	case "addKey":
		if !c.canAddKey(actor) {
			deny()
			return
		}
		grant = &adminGrant{User: actor.ID, Role: actor.Role, Name: actor.Name, Issuer: ss.User, Until: now + adminGrantLifetime}
		ref = actor.Name
	case "cancelGrant":
		g, ok := c.grants[cmd.ID]
		if !ok || !owner && g.User != ss.User {
			deny()
			return
		}
		ref = g.Name
	case "changeRole", "removeAdmin", "workAccount":
		if !owner || !d.Console.changeAccount(actor, cmd, c.work) {
			deny()
			return
		}
		ref = u.Name
	case "renameKey", "removeKey":
		if !d.Console.changeKey(ss, cmd) {
			deny()
			return
		}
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
	// Revoke sessions and pending links only after the registry commit succeeds.
	switch cmd.Action {
	case "changeRole", "removeAdmin", "workAccount":
		c.invalidate(u.ID)
	case "removeKey":
		maps.DeleteFunc(c.sessions, func(_ string, v *adminSession) bool { return v.User == u.ID && v.Key == cmd.Code })
		c.revokeGrants(u.ID)
	case "endSession":
		delete(c.sessions, end)
	case "cancelGrant":
		delete(c.grants, cmd.ID)
	}
	if grant != nil {
		c.grant(w, *grant)
		return
	}
	respond(w, 200, result)
}
