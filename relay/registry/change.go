package registry

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"net/url"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"time"
)

// Files inside a registry data directory. The DNS provider's records are not
// part of the registry's state and are not backed up.
const (
	DatabaseFile = "registry.sqlite"
	KeyringFile  = "signing/keyring.json"
)

// restoreGap is added to every revision when a restored database is first
// reconciled, so bindings issued after the backup can never be repeated with
// different content.
const restoreGap = 1 << 20

// Update asks to move an active name to new addresses. It returns at once with
// the update pending; the old binding stays valid and current until every new
// address proves possession of the owner key, DNS is changed and the hostname
// check passes. A failed or expired update restores the old DNS.
func (r *Registry) Update(req ChangeRequest) (Claim, error) {
	return r.change(ActionUpdate, req)
}

// Renew issues a new binding with the same addresses and a later expiry.
func (r *Registry) Renew(req ChangeRequest) (Claim, error) {
	return r.change(ActionRenew, req)
}

func (r *Registry) change(action string, req ChangeRequest) (Claim, error) {
	label, err := Canonical(req.Label)
	if err != nil {
		return Claim{}, err
	}
	if !validKey(req.Owner) {
		return Claim{}, ErrKey
	}
	var addrs []string
	if action == ActionUpdate {
		if addrs, err = CanonicalAddresses(req.Addresses); err != nil {
			return Claim{}, err
		}
	} else if len(req.Addresses) != 0 {
		return Claim{}, ErrAddresses
	}
	st := ChangeStatement{Action: action, Zone: r.cfg.Zone, Owner: req.Owner, Label: label, Addresses: addrs, Revision: req.Revision, Challenge: req.Challenge}
	if !verify(req.Owner, st.Bytes(), req.Signature) {
		return Claim{}, ErrSignature
	}
	if err := r.checkWritable(); err != nil {
		return Claim{}, err
	}
	tx, err := r.db.Begin()
	if err != nil {
		return Claim{}, err
	}
	defer tx.Rollback()
	now := r.now()
	var chOwner, chAction string
	var chExpires int64
	var used sql.NullInt64
	err = tx.QueryRow("SELECT owner,action,expires,claim FROM challenges WHERE id=?", req.Challenge).Scan(&chOwner, &chAction, &chExpires, &used)
	if errors.Is(err, sql.ErrNoRows) || err == nil && (chOwner != req.Owner || chAction != action) {
		return Claim{}, ErrChallenge
	}
	if err != nil {
		return Claim{}, err
	}
	var leased sql.NullString
	c, err := scanClaim(tx.QueryRow("SELECT "+claimColumns+",lease FROM claims WHERE label=? AND state!='abandoned'", label), &leased)
	if err != nil {
		return Claim{}, err
	}
	if used.Valid {
		// The owner signed this exact request and it was applied: report the
		// current state and change nothing.
		if used.Int64 == c.ID && c.Owner == req.Owner {
			c.Retry = true
			return c, nil
		}
		return Claim{}, ErrReplay
	}
	switch {
	case now >= chExpires:
		return Claim{}, ErrExpired
	case c.Owner != req.Owner:
		return Claim{}, ErrOwner
	case c.State == StateExpiring || c.State == StateQuarantined:
		return Claim{}, ErrQuarantined
	case c.State != StateActive || c.Step != StepNone || leased.Valid || now >= c.Expires.UnixMilli():
		return Claim{}, ErrNotActive
	case req.Revision != c.BindingRevision:
		return Claim{}, ErrStale
	}
	if _, err = tx.Exec("UPDATE challenges SET claim=? WHERE id=?", c.ID, req.Challenge); err != nil {
		return Claim{}, err
	}
	if action == ActionUpdate {
		target, _ := json.Marshal(addrs)
		_, err = tx.Exec(`UPDATE claims SET target=?, step='update-verify', verified=0, token=?, deadline=?, attempts=0,
			next_attempt=?, last_error='', revision=revision+1 WHERE id=?`,
			string(target), randomID(), now+r.cfg.ReservationTTL.Milliseconds(), now, c.ID)
		if err == nil {
			err = audit(tx, now, c.ID, "update requested", strings.Join(addrs, ","))
		}
	} else {
		expires := max(c.Expires.UnixMilli(), now+r.cfg.BindingTTL.Milliseconds())
		if err = r.issue(tx, c, c.Addresses, c.Revision+1, expires); err == nil {
			_, err = tx.Exec("UPDATE claims SET revision=revision+1 WHERE id=?", c.ID)
		}
		if err == nil {
			err = audit(tx, now, c.ID, "renewed", fmt.Sprint(expires))
		}
	}
	if err != nil {
		return Claim{}, err
	}
	if c, err = scanClaim(tx.QueryRow("SELECT "+claimColumns+" FROM claims WHERE id=?", c.ID)); err != nil {
		return Claim{}, err
	}
	return c, tx.Commit()
}

// Binding returns the current signed binding of an active name.
func (r *Registry) Binding(input string) (SignedBinding, error) {
	label, err := Canonical(input)
	if err != nil {
		return SignedBinding{}, err
	}
	var data string
	err = r.db.QueryRow("SELECT binding FROM claims WHERE label=? AND state='active'", label).Scan(&data)
	if errors.Is(err, sql.ErrNoRows) {
		return SignedBinding{}, ErrNotFound
	}
	if err != nil {
		return SignedBinding{}, err
	}
	var sb SignedBinding
	return sb, json.Unmarshal([]byte(data), &sb)
}

// SignerKeys lists the registry keys relying parties should trust now.
func (r *Registry) SignerKeys() []SignerKey { return r.cfg.Signer.Public(r.cfg.Now()) }

// RotateSigner makes a new signing key current. The previous key stays
// published for BindingTTL so every binding it signed still verifies until it
// expires; renewals and updates are signed by the new key.
func (r *Registry) RotateSigner(life time.Duration) error {
	if life <= r.cfg.BindingTTL {
		return ErrConfig
	}
	return r.cfg.Signer.rotate(r.cfg.Now(), r.cfg.BindingTTL, life)
}

// AuditEntry is one operational audit record. Audit data is operator-only:
// it is read locally from the registry, never served over the API.
type AuditEntry struct {
	At     time.Time
	Event  string
	Detail string
}

func (r *Registry) Audit(input string) ([]AuditEntry, error) {
	label, err := Canonical(input)
	if err != nil {
		return nil, err
	}
	rows, err := r.db.Query(`SELECT a.at,a.event,a.detail FROM audit a JOIN claims c ON c.id=a.claim
		WHERE c.label=? ORDER BY a.id`, label)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []AuditEntry
	for rows.Next() {
		var e AuditEntry
		var at int64
		if err := rows.Scan(&at, &e.Event, &e.Detail); err != nil {
			return nil, err
		}
		e.At = time.UnixMilli(at)
		out = append(out, e)
	}
	return out, rows.Err()
}

// Reconcile compares the zone with the database and repairs DNS before writes
// are enabled. Names with work in progress are left to that work. An active
// name gets exactly its addresses. A record for a name the database does not
// hold is removed, and its label is quarantined first so it can never be
// handed to someone else automatically. After a restore, revisions jump by a
// large gap and active bindings are re-signed at the new revision.
func (r *Registry) Reconcile(ctx context.Context) error {
	lister, ok := r.cfg.DNS.(Lister)
	if !ok {
		return ErrConfig
	}
	end, err := r.begin(false)
	if err != nil {
		return err
	}
	defer end()
	ctx, cancel := context.WithTimeout(ctx, 4*r.cfg.OpTimeout)
	defer cancel()
	records, err := lister.List(ctx)
	if err != nil {
		return err
	}
	type want struct {
		addrs []string
		keep  bool // work in progress owns the record
	}
	desired := map[string]want{}
	tx, err := r.db.Begin()
	if err != nil {
		return err
	}
	defer tx.Rollback()
	now := r.now()
	var restored int
	if err = tx.QueryRow("SELECT count(*) FROM meta WHERE key='restored'").Scan(&restored); err != nil {
		return err
	}
	if restored != 0 {
		if _, err = tx.Exec("UPDATE claims SET revision=revision+? WHERE state!='abandoned'", restoreGap); err != nil {
			return err
		}
	}
	rows, err := tx.Query("SELECT " + claimColumns + " FROM claims WHERE state!='abandoned'")
	if err != nil {
		return err
	}
	var claims []Claim
	for rows.Next() {
		c, err := scanClaim(rows)
		if err != nil {
			rows.Close()
			return err
		}
		claims = append(claims, c)
	}
	if err = errors.Join(rows.Err(), rows.Close()); err != nil {
		return err
	}
	for _, c := range claims {
		host := r.Host(c.Label)
		switch {
		case c.State == StateActive && c.Step == StepNone && now < c.Expires.UnixMilli():
			desired[host] = want{addrs: c.Addresses}
			if restored != 0 {
				if err = r.issue(tx, c, c.Addresses, c.Revision, c.Expires.UnixMilli()); err != nil {
					return err
				}
			}
		case c.State == StateQuarantined:
			desired[host] = want{}
		default:
			desired[host] = want{keep: true}
		}
	}
	for host, addrs := range records {
		if _, known := desired[host]; known {
			continue
		}
		label := strings.TrimSuffix(host, "."+r.cfg.Zone)
		if l, err := Canonical(label); err != nil || l != label {
			continue // the adapter refuses such names; nothing to hold
		}
		data, _ := json.Marshal(addrs)
		res, err := tx.Exec(`INSERT INTO claims(label,owner,addresses,signature,token,state,step,revision,created,deadline,activated,next_attempt)
			VALUES(?,'',?,'','','quarantined','none',?,?,?,?,?)`, label, string(data), restoreGap, now, now, now, now)
		if err != nil {
			return err
		}
		id, _ := res.LastInsertId()
		if err = audit(tx, now, id, "quarantined", "unknown DNS record found during reconciliation"); err != nil {
			return err
		}
		desired[host] = want{}
	}
	if _, err = tx.Exec("DELETE FROM meta WHERE key='restored'"); err != nil {
		return err
	}
	// Quarantine is committed before any DNS change, so a crash in between
	// cannot leave an unknown label free.
	if err = tx.Commit(); err != nil {
		return err
	}
	hosts := make([]string, 0, len(desired))
	for host := range desired {
		hosts = append(hosts, host)
	}
	slices.Sort(hosts)
	for _, host := range hosts {
		w, have := desired[host], records[host]
		switch {
		case w.keep:
		case w.addrs == nil && have != nil:
			err = r.cfg.DNS.Delete(ctx, host)
		case w.addrs != nil && !slices.Equal(w.addrs, have):
			err = r.cfg.DNS.Upsert(ctx, host, w.addrs)
		}
		if err != nil {
			return err
		}
	}
	r.mu.Lock()
	r.writable = true
	r.mu.Unlock()
	return nil
}

// Backup writes a consistent copy of the database and signing keyring to a
// new private directory. The copy is marked so that, when it is opened as a
// registry, Reconcile raises every revision before writes resume.
func (r *Registry) Backup(dest string) error {
	end, err := r.begin(false)
	if err != nil {
		return err
	}
	defer end()
	if _, err := os.Lstat(dest); !errors.Is(err, os.ErrNotExist) {
		return fmt.Errorf("registry: backup destination %s already exists", dest)
	}
	if err = os.MkdirAll(dest, 0700); err != nil {
		return err
	}
	if err = r.cfg.Signer.copyTo(filepath.Join(dest, KeyringFile)); err != nil {
		return err
	}
	db := filepath.Join(dest, DatabaseFile)
	if _, err := r.db.Exec("VACUUM INTO ?", db); err != nil {
		return err
	}
	abs, err := filepath.Abs(db)
	if err != nil {
		return err
	}
	copied, err := sql.Open("sqlite3", (&url.URL{Scheme: "file", Path: abs, RawQuery: "_pragma=synchronous(FULL)"}).String())
	if err != nil {
		return err
	}
	_, err = copied.Exec("INSERT INTO meta(key,value) VALUES('restored','1')")
	if e := copied.Close(); err == nil {
		err = e
	}
	if err != nil {
		return err
	}
	if err = os.Chmod(db, 0600); err != nil {
		return err
	}
	for _, p := range []string{db, dest} {
		f, err := os.Open(p)
		if err != nil {
			return err
		}
		err = f.Sync()
		if e := f.Close(); err == nil {
			err = e
		}
		if err != nil {
			return err
		}
	}
	return nil
}
