package registry

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"time"
)

var errProof = errors.New("registry: endpoint answered without a valid proof for the claim owner")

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
// discarded. While any Step runs, Close returns ErrInProgress.
func (r *Registry) Step(ctx context.Context) (bool, error) {
	r.mu.Lock()
	if r.closed {
		r.mu.Unlock()
		return false, ErrClosed
	}
	r.steps++
	r.mu.Unlock()
	defer func() {
		r.mu.Lock()
		r.steps--
		r.mu.Unlock()
	}()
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
// process, even if that call's database lease has expired. A pending claim past
// its deadline never starts forward work: it is abandoned and, if DNS may
// exist, cleaned up, but only once any earlier call for the label returned.
func (r *Registry) lease() (task, bool, error) {
	tx, err := r.db.Begin()
	if err != nil {
		return task{}, false, err
	}
	defer tx.Rollback()
	now := r.now()
	var t task
	var published int
	rows, err := tx.Query(`SELECT `+claimColumns+`,token,published FROM claims
		WHERE state IN ('pending','abandoning') AND next_attempt<=? AND (lease IS NULL OR lease_until<=?)
		ORDER BY next_attempt,id`, now, now)
	if err != nil {
		return task{}, false, err
	}
	found := false
	for rows.Next() {
		if t.claim, err = scanClaim(rows, &t.token, &published); err != nil {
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
	if t.claim.State == StatePending && now >= t.claim.Deadline.UnixMilli() {
		if err = abandon(tx, now, t.claim.ID, published != 0, "deadline passed"); err != nil {
			return task{}, false, err
		}
		return t, true, tx.Commit()
	}
	t.lease = randomID()
	// Lease calls are serialized by the write transaction, so checking and
	// marking the label here cannot race another lease.
	r.mu.Lock()
	r.inflight[t.claim.Label] = true
	r.mu.Unlock()
	committed := false
	defer func() {
		if !committed {
			r.done(t.claim.Label)
		}
	}()
	// Mark DNS as possibly written before the provider is called, so a crash
	// or lost response always leads to cleanup if the claim is later abandoned.
	if _, err = tx.Exec(`UPDATE claims SET lease=?, lease_until=?, published=published OR step='publish' WHERE id=?`,
		t.lease, now+r.cfg.LeaseTTL.Milliseconds(), t.claim.ID); err != nil {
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
	res, err := tx.Exec(q, now, id)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n != 1 {
		return errors.New("registry: only a pending claim can be abandoned")
	}
	return audit(tx, now, id, event, why)
}

func (r *Registry) probe(ctx context.Context, t task, host string) error {
	p := ProbeStatement{Action: "probe", Zone: r.cfg.Zone, Owner: t.claim.Owner, Label: t.claim.Label,
		Addresses: t.claim.Addresses, Host: host, Token: t.token}
	sig, err := r.cfg.Prober.Probe(ctx, p)
	if err != nil {
		return err
	}
	if !verify(t.claim.Owner, p.Bytes(), sig) {
		return errProof
	}
	return nil
}

func (r *Registry) perform(ctx context.Context, t task) error {
	host := r.Host(t.claim.Label)
	switch t.claim.Step {
	case StepVerify:
		return r.probe(ctx, t, "")
	case StepPublish:
		return r.cfg.DNS.Upsert(ctx, host, t.claim.Addresses)
	case StepConfirm:
		return r.probe(ctx, t, host)
	case StepCleanup:
		return r.cfg.DNS.Delete(ctx, host)
	}
	return fmt.Errorf("registry: unexpected step %q", t.claim.Step)
}

func (r *Registry) backoff(attempts int) time.Duration {
	d := r.cfg.RetryBase
	for i := 1; i < attempts && d < r.cfg.RetryCap; i++ {
		d *= 2
	}
	return min(d, r.cfg.RetryCap)
}

// settle records the outcome only if this caller still holds the lease. The
// deadline is checked again at commit time: success that arrives after it
// does not activate the name.
func (r *Registry) settle(t task, opErr error) error {
	tx, err := r.db.Begin()
	if err != nil {
		return err
	}
	defer tx.Rollback()
	now := r.now()
	var lease sql.NullString
	var published int
	c, err := scanClaim(tx.QueryRow("SELECT "+claimColumns+",lease,published FROM claims WHERE id=?", t.claim.ID), &lease, &published)
	if err != nil {
		return err
	}
	if !lease.Valid || lease.String != t.lease || c.Step != t.claim.Step || c.State != t.claim.State {
		return nil // stale result; another worker or restart owns the item now
	}
	expired := c.State == StatePending && now >= c.Deadline.UnixMilli()

	if opErr != nil {
		attempts := c.Attempts + 1
		msg := opErr.Error()
		if len(msg) > 200 {
			msg = msg[:200]
		}
		if expired || c.State == StatePending && attempts >= r.cfg.MaxAttempts {
			why := "deadline passed"
			if !expired {
				why = fmt.Sprintf("%s failed %d times", c.Step, attempts)
			}
			if err = abandon(tx, now, c.ID, published != 0, why); err != nil {
				return err
			}
			return tx.Commit()
		}
		// Cleanup keeps retrying at the capped delay: stale DNS must go.
		if _, err = tx.Exec("UPDATE claims SET attempts=?, next_attempt=?, last_error=?, lease=NULL, lease_until=NULL WHERE id=?",
			attempts, now+r.backoff(attempts).Milliseconds(), msg, c.ID); err != nil {
			return err
		}
		if err = audit(tx, now, c.ID, "retry", c.Step+": "+msg); err != nil {
			return err
		}
		return tx.Commit()
	}

	if expired {
		if err = abandon(tx, now, c.ID, published != 0, "deadline passed during "+c.Step); err != nil {
			return err
		}
		return tx.Commit()
	}
	var q string
	switch c.Step {
	case StepVerify:
		q = "UPDATE claims SET verified=1, step='publish'"
	case StepPublish:
		q = "UPDATE claims SET published=1, step='confirm'"
	case StepConfirm:
		q = "UPDATE claims SET state='active', step='none', activated=" + fmt.Sprint(now)
	case StepCleanup:
		q = "UPDATE claims SET state='abandoned', step='none', published=0"
	}
	if _, err = tx.Exec(q+", attempts=0, next_attempt=?, last_error='', lease=NULL, lease_until=NULL, revision=revision+1 WHERE id=?", now, c.ID); err != nil {
		return err
	}
	if err = audit(tx, now, c.ID, c.Step+" done", ""); err != nil {
		return err
	}
	return tx.Commit()
}
