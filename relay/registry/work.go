package registry

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"slices"
	"time"
)

var (
	errProof      = errors.New("registry: endpoint answered without a valid proof for the claim owner")
	errNotVisible = errors.New("registry: published addresses are not visible through the resolver yet")
)

// task is one leased unit of pending work, read in one transaction and
// committed in another. No lock is held while the provider or probe runs.
type task struct {
	claim Claim
	token string
	lease string
}

// Step runs at most one due work item and reports whether it found one. It
// never sleeps: callers schedule it. Several goroutines may call it at once;
// each item is leased to one caller, and a result whose lease is gone is
// discarded. While any Step runs, Close returns ErrInProgress. With
// ReconcileBeforeWrites, Step returns ErrNotReconciled until Reconcile succeeds.
func (r *Registry) Step(ctx context.Context) (bool, error) {
	end, err := r.begin(true)
	if err != nil {
		return false, err
	}
	defer end()
	t, ok, err := r.lease()
	if err != nil || !ok {
		return ok, err
	}
	if t.lease == "" { // settled without external work
		return true, nil
	}
	defer r.done(t.claim.Label)
	opErr := r.perform(ctx, t)
	return true, r.settle(t, opErr)
}

func (r *Registry) busy(label string) bool {
	r.mu.Lock()
	defer r.mu.Unlock()
	return r.inflight[label]
}

func (r *Registry) done(label string) {
	r.mu.Lock()
	defer r.mu.Unlock()
	delete(r.inflight, label)
}

// lease picks the next due item whose label has no call in flight in this
// process, even if that call's database lease has expired. Transitions that
// need no external call happen here: a pending claim past its deadline is
// abandoned, an active name past its binding expiry starts expiring, and an
// update past its deadline is aborted. Each only once any earlier call for the
// label has returned.
func (r *Registry) lease() (task, bool, error) {
	tx, err := r.db.Begin()
	if err != nil {
		return task{}, false, err
	}
	defer tx.Rollback()
	now := r.now()
	var t task
	var published, moved int
	rows, err := tx.Query(`SELECT `+claimColumns+`,token,published,moved FROM claims
		WHERE next_attempt<=? AND (lease IS NULL OR lease_until<=?) AND
		  (state IN ('pending','abandoning','expiring') OR (state='active' AND (step!='none' OR binding_expires<=?)))
		ORDER BY next_attempt,id`, now, now, now)
	if err != nil {
		return task{}, false, err
	}
	found := false
	for rows.Next() {
		if t.claim, err = scanClaim(rows, &t.token, &published, &moved); err != nil {
			rows.Close()
			return task{}, false, err
		}
		if !r.busy(t.claim.Label) {
			found = true
			break
		}
	}
	if err = errors.Join(rows.Err(), rows.Close()); err != nil || !found {
		return task{}, false, err
	}
	c := t.claim
	switch {
	case c.State == StatePending && now >= c.Deadline.UnixMilli():
		err = abandon(tx, now, c.ID, published != 0, "deadline passed")
	case c.State == StateActive && now >= c.Expires.UnixMilli():
		err = expire(tx, now, c.ID)
	case c.State == StateActive && updating(c.Step) && now >= c.Deadline.UnixMilli():
		err = abortUpdate(tx, now, c.ID, moved != 0, "update deadline passed")
	default:
		t.lease = randomID()
	}
	if err != nil {
		return task{}, false, err
	}
	if t.lease == "" {
		return t, true, tx.Commit()
	}
	// Lease calls are serialized by the write transaction, so checking and
	// marking the label here cannot race another lease.
	r.mu.Lock()
	r.inflight[c.Label] = true
	r.mu.Unlock()
	committed := false
	defer func() {
		if !committed {
			r.done(c.Label)
		}
	}()
	// Mark DNS as possibly written before the provider is called, so a crash
	// or lost response always leads to cleanup or restoration later.
	if _, err = tx.Exec(`UPDATE claims SET lease=?, lease_until=?, published=published OR step='publish',
		moved=moved OR step='update-publish' WHERE id=?`,
		t.lease, now+r.cfg.LeaseTTL.Milliseconds(), c.ID); err != nil {
		return task{}, false, err
	}
	if err = tx.Commit(); err != nil {
		return task{}, false, err
	}
	committed = true
	return t, true, nil
}

func abandon(tx *sql.Tx, now, id int64, published bool, why string) error {
	q := "UPDATE claims SET state='abandoned', step='none', attempts=0, next_attempt=?, lease=NULL, lease_until=NULL, revision=revision+1 WHERE id=? AND state='pending'"
	event := "abandoned"
	if published {
		q = "UPDATE claims SET state='abandoning', step='cleanup', attempts=0, next_attempt=?, lease=NULL, lease_until=NULL, revision=revision+1 WHERE id=? AND state='pending'"
		event = "abandoning"
	}
	return transition(tx, now, id, q, event, why)
}

// expire starts removing an active name whose binding has expired. It ends in
// quarantine, never in a free label.
func expire(tx *sql.Tx, now, id int64) error {
	return transition(tx, now, id, `UPDATE claims SET state='expiring', step='cleanup', target=NULL, moved=0, attempts=0,
		next_attempt=?, lease=NULL, lease_until=NULL, revision=revision+1 WHERE id=? AND state='active'`, "expiring", "binding expired")
}

// abortUpdate keeps the old binding. If DNS may already point at the new
// addresses, the old ones are restored first.
func abortUpdate(tx *sql.Tx, now, id int64, moved bool, why string) error {
	step := "none"
	if moved {
		step = "restore"
	}
	return transition(tx, now, id, `UPDATE claims SET step='`+step+`', target=NULL, verified=1, attempts=0,
		next_attempt=?, lease=NULL, lease_until=NULL, revision=revision+1 WHERE id=? AND state='active'`, "update aborted", why)
}

func transition(tx *sql.Tx, now, id int64, q, event, why string) error {
	res, err := tx.Exec(q, now, id)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n != 1 {
		return fmt.Errorf("registry: %s refused in the current state", event)
	}
	return audit(tx, now, id, event, why)
}

// probeAll asks every address for a fresh signature by the owner key. For a
// hostname round the resolver must first return exactly these addresses.
func (r *Registry) probeAll(ctx context.Context, t task, addrs []string, host string) error {
	if host != "" {
		got, err := r.cfg.Resolver.Resolve(ctx, host)
		if err != nil {
			return err
		}
		if got, err = CanonicalAddresses(got); err != nil || !slices.Equal(got, addrs) {
			return errNotVisible
		}
	}
	for _, a := range addrs {
		p := ProbeStatement{Action: "probe", Zone: r.cfg.Zone, Owner: t.claim.Owner, Label: t.claim.Label,
			Addresses: addrs, Address: a, Host: host, Token: t.token}
		sig, err := r.cfg.Prober.Probe(ctx, p)
		if err != nil {
			return fmt.Errorf("%s: %w", a, err)
		}
		if !verify(t.claim.Owner, p.Bytes(), sig) {
			return fmt.Errorf("%s: %w", a, errProof)
		}
	}
	return nil
}

func (r *Registry) perform(ctx context.Context, t task) error {
	ctx, cancel := context.WithTimeout(ctx, r.cfg.OpTimeout)
	defer cancel()
	host := r.Host(t.claim.Label)
	c := t.claim
	switch c.Step {
	case StepVerify:
		return r.probeAll(ctx, t, c.Addresses, "")
	case StepPublish, StepRestore:
		return r.cfg.DNS.Upsert(ctx, host, c.Addresses)
	case StepConfirm:
		return r.probeAll(ctx, t, c.Addresses, host)
	case StepCleanup:
		return r.cfg.DNS.Delete(ctx, host)
	case StepUpdateVerify:
		return r.probeAll(ctx, t, c.Target, "")
	case StepUpdatePublish:
		return r.cfg.DNS.Upsert(ctx, host, c.Target)
	case StepUpdateConfirm:
		return r.probeAll(ctx, t, c.Target, host)
	}
	return fmt.Errorf("registry: unexpected step %q", c.Step)
}

func (r *Registry) backoff(attempts int) time.Duration {
	d := r.cfg.RetryBase
	for i := 1; i < attempts && d < r.cfg.RetryCap; i++ {
		d *= 2
	}
	return min(d, r.cfg.RetryCap)
}

// issue signs a binding for c at the given addresses and revision and stores
// it in the same transaction as the state change that produced it.
func (r *Registry) issue(tx *sql.Tx, c Claim, addrs []string, revision, expires int64) error {
	now := r.cfg.Now()
	b := Binding{Version: 1, Zone: r.cfg.Zone, Label: c.Label, Host: r.Host(c.Label), Owner: c.Owner,
		Addresses: addrs, Revision: revision, Issued: now.UnixMilli(), Expires: expires}
	sig, err := r.cfg.Signer.sign(now, &b)
	if err != nil {
		return err
	}
	data, _ := json.Marshal(SignedBinding{Binding: b, Signature: sig})
	_, err = tx.Exec("UPDATE claims SET binding=?, binding_revision=?, binding_expires=? WHERE id=?", string(data), revision, expires, c.ID)
	return err
}

// settle records the outcome only if this caller still holds the lease.
// Deadlines and binding expiry are checked again at commit time: a success
// that arrives after them never activates a name or moves it.
func (r *Registry) settle(t task, opErr error) error {
	tx, err := r.db.Begin()
	if err != nil {
		return err
	}
	defer tx.Rollback()
	now := r.now()
	var lease sql.NullString
	var published, moved int
	c, err := scanClaim(tx.QueryRow("SELECT "+claimColumns+",lease,published,moved FROM claims WHERE id=?", t.claim.ID), &lease, &published, &moved)
	if err != nil {
		return err
	}
	if !lease.Valid || lease.String != t.lease || c.Step != t.claim.Step || c.State != t.claim.State {
		return nil // stale result; another worker or restart owns the item now
	}
	pendingExpired := c.State == StatePending && now >= c.Deadline.UnixMilli()
	nameExpired := c.State == StateActive && now >= c.Expires.UnixMilli()
	updateExpired := c.State == StateActive && updating(c.Step) && now >= c.Deadline.UnixMilli()

	switch {
	case nameExpired:
		err = expire(tx, now, c.ID)
	case opErr == nil && pendingExpired:
		err = abandon(tx, now, c.ID, published != 0, "deadline passed during "+c.Step)
	case opErr == nil && updateExpired:
		err = abortUpdate(tx, now, c.ID, moved != 0, "update deadline passed during "+c.Step)
	case opErr == nil:
		err = r.advance(tx, c, now)
	default:
		err = r.failed(tx, c, now, opErr, published != 0, moved != 0, pendingExpired || updateExpired)
	}
	if err != nil {
		return err
	}
	return tx.Commit()
}

func (r *Registry) advance(tx *sql.Tx, c Claim, now int64) error {
	var q string
	switch c.Step {
	case StepVerify:
		q = "UPDATE claims SET verified=1, step='publish'"
	case StepPublish:
		q = "UPDATE claims SET published=1, step='confirm'"
	case StepConfirm:
		if err := r.issue(tx, c, c.Addresses, c.Revision+1, now+r.cfg.BindingTTL.Milliseconds()); err != nil {
			return err
		}
		q = "UPDATE claims SET state='active', step='none', activated=" + fmt.Sprint(now)
	case StepCleanup:
		q = "UPDATE claims SET state=CASE state WHEN 'expiring' THEN 'quarantined' ELSE 'abandoned' END, step='none', published=0"
	case StepUpdateVerify:
		q = "UPDATE claims SET verified=1, step='update-publish'"
	case StepUpdatePublish:
		q = "UPDATE claims SET moved=1, step='update-confirm'"
	case StepUpdateConfirm:
		// The new endpoint has proved possession: only now does the binding change.
		if err := r.issue(tx, c, c.Target, c.Revision+1, c.Expires.UnixMilli()); err != nil {
			return err
		}
		q = "UPDATE claims SET addresses=target, target=NULL, moved=0, step='none'"
	case StepRestore:
		q = "UPDATE claims SET moved=0, step='none'"
	}
	if _, err := tx.Exec(q+", attempts=0, next_attempt=?, last_error='', lease=NULL, lease_until=NULL, revision=revision+1 WHERE id=?", now, c.ID); err != nil {
		return err
	}
	return audit(tx, now, c.ID, c.Step+" done", "")
}

// failed counts a failed attempt. Forward steps give up after MaxAttempts or
// at their deadline: a pending claim is abandoned, an update is aborted and
// the old binding kept. Cleanup and restore keep retrying at the capped delay.
func (r *Registry) failed(tx *sql.Tx, c Claim, now int64, opErr error, published, moved, expired bool) error {
	attempts := c.Attempts + 1
	msg := opErr.Error()
	if len(msg) > 200 {
		msg = msg[:200]
	}
	giveUp := expired || attempts >= r.cfg.MaxAttempts
	why := fmt.Sprintf("%s failed %d times: %s", c.Step, attempts, msg)
	if expired {
		why = "deadline passed: " + msg
	}
	switch {
	case c.State == StatePending && giveUp:
		return abandon(tx, now, c.ID, published, why)
	case updating(c.Step) && giveUp:
		return abortUpdate(tx, now, c.ID, moved, why)
	}
	if _, err := tx.Exec("UPDATE claims SET attempts=?, next_attempt=?, last_error=?, lease=NULL, lease_until=NULL WHERE id=?",
		attempts, now+r.backoff(attempts).Milliseconds(), msg, c.ID); err != nil {
		return err
	}
	return audit(tx, now, c.ID, "retry", c.Step+": "+msg)
}
