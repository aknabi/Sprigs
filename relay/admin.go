package main

import (
	"encoding/json"
	"io"
	"net/http"
	"net/mail"
	"sort"
	"strings"
	"unicode"
)

// A bounded registry history, committed atomically with the change. Never log
// bearer credentials, mail codes, raw invitations or delivery activity here.
type adminEvent struct {
	Actor  string `json:"actor,omitempty"`
	At     int64  `json:"at"`
	Kind   string `json:"kind"`
	Ref    string `json:"ref,omitempty"`
	Detail string `json:"detail,omitempty"`
}

const eventLimit = 150

func (d *registry) record(now int64, kind, ref, detail string) {
	d.recordBy("", now, kind, ref, detail)
}
func (d *registry) recordBy(actor string, now int64, kind, ref, detail string) {
	d.Events = append(d.Events, adminEvent{Actor: actor, At: now, Kind: kind, Ref: ref, Detail: detail})
	if len(d.Events) > eventLimit {
		d.Events = d.Events[len(d.Events)-eventLimit:]
	}
}

func validLabel(s string, max int) bool {
	return strings.TrimSpace(s) != "" && len(s) <= max && strings.IndexFunc(s, func(r rune) bool {
		return unicode.IsControl(r) || unicode.In(r, unicode.Bidi_Control)
	}) == -1
}

func (a *admission) issue(w http.ResponseWriter, inv invitation, now int64, actor string) {
	raw := token()
	id := hash([]byte(raw))
	d := a.copy()
	d.Invites[id] = inv
	d.recordBy(actor, now, "issued", id, inv.Sponsor)
	if a.save(d) != nil {
		w.WriteHeader(503)
		return
	}
	respond(w, 201, map[string]any{"ticket": raw, "id": id, "until": inv.Until})
}

func (p policy) fingerprint() string {
	data, _ := json.Marshal(p)
	return hash(data)
}

type adminCommand struct {
	WebRevision                       *uint64
	Endpoint                          string
	PreviousLabel                     *string
	PeerRevision                      string
	Action, ID, Email, Label, Version string
	Policy                            policy
	Hours                             int
}

func (s *spool) administer(w http.ResponseWriter, r *http.Request) {
	body, err := io.ReadAll(http.MaxBytesReader(w, r.Body, 8192))
	var cmd adminCommand
	if err != nil || r.Method != "POST" || strings.Split(r.Header.Get("Content-Type"), ";")[0] != "application/json" || json.Unmarshal(body, &cmd) != nil {
		if r.Header.Get("Authorization") == "" {
			w.WriteHeader(403)
		} else {
			w.WriteHeader(400)
		}
		return
	}
	s.mu.Lock()
	a := s.access
	now := s.now().Unix()
	op, session, authorized := s.consoleOperator(r, now)
	permission := op.authorize(cmd.Action)
	if !authorized || permission == adminForbidden {
		s.mu.Unlock()
		w.WriteHeader(403)
		return
	}
	if permission == adminUnknownAction {
		s.mu.Unlock()
		w.WriteHeader(400)
		return
	}
	if session != nil && permission == adminConfirm && !session.consume(body, now) {
		s.mu.Unlock()
		securityError(w, 428, "verify")
		return
	}
	if cmd.Action == "testWebPush" {
		s.testWebAlert(w, r, cmd, now)
		return
	}
	a.cleanup(now)
	d := a.copy()
	if cmd.Action == "status" {
		status := s.operatorStatus(d, now, r.TLS != nil)
		status["operator"] = op
		if op.Role == "owner" {
			if !s.externalPush {
				status["alertEmail"] = a.WebAlerts.Contact
			}
			if s.push != nil {
				status["alertKey"] = s.push.service.PublicKey()
			}
		}
		if s.console != nil {
			status["security"] = s.securityStatus(session)
		}
		s.mu.Unlock()
		if s.traffic != nil {
			status["resources"] = s.resources.latest.Load()
			status["traffic"] = s.traffic.report()
		}
		respond(w, 200, status)
		return
	}
	defer s.mu.Unlock()
	reject := func(status int, code string) { respond(w, status, map[string]string{"error": code}) }
	if cmd.Version != "" && cmd.Version != d.Policy.fingerprint() {
		reject(409, "policyChanged")
		return
	}
	switch cmd.Action {
	case "enableWebPush", "disableWebPush":
		s.changeWebAlerts(w, cmd, d, op.Name, now)
		return
	case "pausePeer", "resumePeer":
		switch s.changePeer(cmd, d, op.Name, now) {
		case 200:
			respond(w, 200, map[string]bool{"ok": true})
		case 503:
			reject(503, "storage")
		default:
			reject(409, "changed")
		}
		return
	case "policy":
		// Older consoles omit this optional target. Only an explicit zero clears it.
		if cmd.Policy.TransferGiB == nil {
			cmd.Policy.TransferGiB = d.Policy.TransferGiB
		}
		cmd.Policy.Name = strings.TrimSpace(cmd.Policy.Name)
		if !a.validPolicy(cmd.Policy) {
			reject(400, "invalidPolicy")
			return
		}
		if cmd.Policy.Methods == nil {
			cmd.Policy.Methods = []string{}
		}
		d.Policy = cmd.Policy
		d.recordBy(op.Name, now, "policy", "", strings.Join(d.Policy.Methods, ","))
	case "invite":
		if a.atCapacity() {
			reject(409, "deviceLimit")
			return
		}
		if len(d.Invites) >= d.Policy.Members*2 {
			reject(429, "inviteLimit")
			return
		}
		cmd.Email = strings.TrimSpace(cmd.Email)
		cmd.Label = strings.TrimSpace(cmd.Label)
		if cmd.Hours == 0 {
			cmd.Hours = 24
		}
		if cmd.Hours < 1 || cmd.Hours > 168 || (cmd.Label != "" && !validLabel(cmd.Label, 80)) {
			reject(400, "invalidInvite")
			return
		}
		verify := a.allows("email")
		for key := range a.providers {
			verify = verify || a.allows(key)
		}
		if !verify && !a.allows("invite") {
			reject(409, "noTickets")
			return
		}
		if cmd.Email != "" {
			if !verify {
				reject(409, "noVerification")
				return
			}
			address, err := mail.ParseAddress(cmd.Email)
			if err != nil || address.Address != cmd.Email || len(cmd.Email) > 254 {
				reject(400, "invalidEmail")
				return
			}
		}
		a.issue(w, invitation{Email: cmd.Email, Label: cmd.Label, Until: now + int64(cmd.Hours)*3600}, now, op.Name)
		return
	case "cancel":
		if _, ok := d.Invites[cmd.ID]; !ok {
			reject(409, "changed")
			return
		}
		delete(d.Invites, cmd.ID)
		d.recordBy(op.Name, now, "cancel", cmd.ID, "")
	case "approve", "deny", "suspend", "resume", "revoke", "label":
		m, ok := d.Devices[cmd.ID]
		if !ok {
			reject(409, "changed")
			return
		}
		switch {
		case cmd.Action == "label", cmd.Action == "approve" && m.State == "pending":
			// An optional nickname and approval share a single registry write.
			// Older callers omit PreviousLabel and keep the invitation label.
			if cmd.Action == "approve" {
				if m.Sponsor != "" && d.Devices[m.Sponsor].State != "active" {
					reject(409, "inactiveSponsor")
					return
				}
				m.State = "active"
				if cmd.PreviousLabel == nil {
					break
				}
				if m.Label != *cmd.PreviousLabel {
					reject(409, "changed")
					return
				}
			}
			label := strings.TrimSpace(cmd.Label)
			if label != "" && !validLabel(label, 80) {
				reject(400, "invalidLabel")
				return
			}
			m.Label = label
		case cmd.Action == "deny" && m.State == "pending":
			m.State = "revoked"
		case cmd.Action == "suspend" && m.State == "active":
			m.State = "suspended"
		case cmd.Action == "resume" && m.State == "suspended":
			m.State = "active"
		case cmd.Action == "revoke" && m.State != "revoked":
			m.State = "revoked"
			for k, i := range d.Invites {
				if i.Sponsor == cmd.ID {
					delete(d.Invites, k)
				}
			}
		default:
			reject(409, "changed")
			return
		}
		d.Devices[cmd.ID] = m
		if m.State != "active" {
			delete(d.Push, cmd.ID)
		}
		d.recordBy(op.Name, now, cmd.Action, cmd.ID, "")
	case "cleanup":
		if s.purgeLocked() != nil {
			reject(503, "storage")
			return
		}
		if _, err := s.mediaUsage(true); err != nil {
			reject(503, "storage")
			return
		}
		s.cleanupFailed = false
		d.recordBy(op.Name, now, "cleanup", "", "")
	default:
		w.WriteHeader(400)
		return
	}
	if a.save(d) != nil {
		reject(503, "storage")
		return
	}
	if cmd.Action == "revoke" || cmd.Action == "suspend" || cmd.Action == "deny" {
		s.signal(cmd.ID)
		delete(s.signals, cmd.ID)
		if s.push != nil {
			delete(s.push.simulated, cmd.ID)
		}
		for k, v := range a.sessions {
			if v.ID == cmd.ID {
				delete(a.sessions, k)
			}
		}
	}
	respond(w, 200, map[string]bool{"ok": true})
}

type providerInfo struct {
	RequireInvite bool `json:"requireInvite"`
	Restricted    bool `json:"restricted"`
}

func (s *spool) operatorStatus(d registry, now int64, tls bool) map[string]any {
	stats := s.pushStats(d, now)
	d.Push = nil
	d.WebAlerts = webAlerts{}
	a := s.access
	options := []string{"invite", "trusted", "manual", "open"}
	if a.mailer != nil {
		options = append(options, "email")
	}
	providers := map[string]providerInfo{}
	names := []string{}
	for name, p := range a.providers {
		names = append(names, name)
		providers[name] = providerInfo{p.RequireInvite, len(p.Subjects) > 0}
	}
	sort.Strings(names)
	options = append(options, names...)
	sessions := map[string]bool{}
	for _, v := range a.sessions {
		if d.Devices[v.ID].State == "active" {
			sessions[v.ID] = true
		}
	}
	connections := map[string]int{}
	queued, full, expired, unclaimed := 0, 0, 0, 0
	var queuedBytes int64
	var forwarding int
	byPeer := map[string]int{}
	for _, box := range s.slots {
		if box.ReadID != "" {
			connections[box.ReadID]++
		}
		if box.Pair != nil && box.Pair.Claim == "" {
			unclaimed++
		}
		live := 0
		lastAck := -1
		for _, e := range box.Messages {
			if e.Until <= now {
				expired++
				continue
			}
			if len(e.Bytes) > 0 {
				queued++
				if box.Remote != nil && box.WriteID != "" {
					forwarding++
					byPeer[box.Remote.Node]++
				}
				queuedBytes += int64(len(e.Bytes))
			} else if lastAck < 0 {
				lastAck = live
			}
			live++
		}
		// Delivery can discard old retry markers once the queue reaches 256.
		if live >= 256 && (lastAck < 0 || lastAck >= live-128) {
			full++
		}
	}
	media, err := s.mediaUsage(false)
	used, limit := s.budget.totals(s.now())
	directoryState, checkpoint := "disabled", ""
	var directoryExpiry, snapshotUsed, snapshotLimit int64
	var peers []peerReport
	var revision string
	if s.names != nil {
		directoryState, checkpoint = s.names.status(), s.names.summary()
		directoryExpiry = s.names.expiry()
		if s.names.shared {
			peers, revision = s.names.peerReports(d, byPeer, now)
			snapshotUsed, snapshotLimit = s.names.snapshotBudget.totals(s.now())
		}
	}
	d.Pauses = nil
	d.Installation = nil
	d.Console = nil
	return map[string]any{
		"snapshotUsed": snapshotUsed, "snapshotLimit": snapshotLimit,
		"declined": s.publicIngress.declined.Load(), "peers": peers, "peerRevision": revision,
		"federation": s.names != nil && s.names.chatEnabled(), "directory": directoryState, "directoryExpiry": directoryExpiry, "checkpoint": checkpoint,
		"push": stats, "publicURL": s.publicURL, "registry": d, "options": options, "providers": providers, "version": d.Policy.fingerprint(),
		"slots": len(s.slots), "capacity": s.capacity(), "unclaimed": unclaimed, "connections": connections,
		"forwarding": forwarding, "queued": queued, "queuedBytes": queuedBytes, "expired": expired, "full": full,
		"mediaTransferred": used, "mediaTransferLimit": limit, "media": media.mediaTotals, "mediaLimit": s.mediaCapacity(), "storageError": err != nil || s.cleanupFailed,
		"tls": tls || s.tlsEnabled, "sessions": len(sessions), "now": now, "started": a.started,
		"mailError": a.mailFailed, "isolated": s.separateAdmin,
	}
}
