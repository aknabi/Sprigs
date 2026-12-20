package registry

import (
	"context"
	"crypto/rand"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"sync"
	"time"

	_ "github.com/ncruces/go-sqlite3/driver"
)

var (
	ErrChallenge  = errors.New("registry: unknown challenge or challenge issued for another owner or action")
	ErrExpired    = errors.New("registry: challenge expired")
	ErrReplay     = errors.New("registry: challenge already used for a different request")
	ErrConflict   = errors.New("registry: name taken")
	ErrBusy       = errors.New("registry: name is being released, try again later")
	ErrNotFound   = errors.New("registry: no claim for this name")
	ErrConfig     = errors.New("registry: invalid configuration")
	ErrZone       = errors.New("registry: database belongs to a different zone")
	ErrInProgress = errors.New("registry: work is in progress, close again after Step returns")
	ErrClosed     = errors.New("registry: closed")
)

// DNS is the provider adapter for the managed zone. Implementations must be
// idempotent: repeating Upsert with the same record leaves one record set and
// Delete of a missing name succeeds. Name is always a direct child of the zone.
type DNS interface {
	Upsert(ctx context.Context, name string, addresses []string) error
	Delete(ctx context.Context, name string) error
}

// Prober asks the registering relay to sign a probe statement. In 1A only test
// fakes implement it. The 1B implementation dials port 443 with outbound
// safeguards; the registry verifies the returned signature itself.
type Prober interface {
	Probe(ctx context.Context, p ProbeStatement) (signature string, err error)
}

type Config struct {
	Zone   string // managed zone, e.g. "names.example"
	Now    func() time.Time
	DNS    DNS
	Prober Prober

	ChallengeTTL   time.Duration // default 5 minutes
	ReservationTTL time.Duration // pending claim deadline, default 30 minutes
	LeaseTTL       time.Duration // in-flight work lease, default 2 minutes
	RetryBase      time.Duration // first retry delay, default 10 seconds
	RetryCap       time.Duration // largest retry delay, default 10 minutes
	MaxAttempts    int           // failures per forward step before abandoning, default 6
}

// Claim states. Pending claims carry work. Only pending claims can be
// abandoned. Active names are never released automatically.
const (
	StatePending    = "pending"
	StateActive     = "active"
	StateAbandoning = "abandoning" // DNS cleanup outstanding, label still held
	StateAbandoned  = "abandoned"  // history only, label free again
)

// Work steps.
const (
	StepVerify  = "verify"  // probe the proposed addresses before DNS
	StepPublish = "publish" // write the desired DNS record
	StepConfirm = "confirm" // probe by hostname after publication
	StepCleanup = "cleanup" // remove DNS that may have been published
	StepNone    = "none"
)

type Claim struct {
	ID        int64
	Label     string
	Owner     string
	Addresses []string
	State     string
	Step      string
	Revision  int64
	Created   time.Time
	Deadline  time.Time // pending only; never extended
	Activated time.Time // zero unless the name was activated
	Attempts  int
	LastError string
	// Retry is set when Claim returned an existing claim without changing it.
	Retry bool
}

type Challenge struct {
	ID      string
	Owner   string
	Action  string
	Expires time.Time
}

type ClaimRequest struct {
	Owner     string
	Label     string
	Addresses []string
	Challenge string
	Signature string
}

type Registry struct {
	db  *sql.DB
	cfg Config

	// Labels with a provider or probe call in flight in this process. While a
	// label is here no other work for it starts, so a call that outlives its
	// lease cannot land after cleanup or after a new owner publishes.
	mu       sync.Mutex
	inflight map[string]bool
	steps    int  // Steps between start and return
	closed   bool // set by a successful Close; no Step starts afterwards
}

const schema = `
CREATE TABLE claims (
  id INTEGER PRIMARY KEY,
  label TEXT NOT NULL, owner TEXT NOT NULL, addresses TEXT NOT NULL,
  signature TEXT NOT NULL, token TEXT NOT NULL,
  state TEXT NOT NULL CHECK (state IN ('pending','active','abandoning','abandoned')),
  step TEXT NOT NULL CHECK (step IN ('verify','publish','confirm','cleanup','none')),
  revision INTEGER NOT NULL,
  created INTEGER NOT NULL, deadline INTEGER NOT NULL, activated INTEGER,
  verified INTEGER NOT NULL DEFAULT 0,
  published INTEGER NOT NULL DEFAULT 0, -- 1 once a DNS write may have happened
  attempts INTEGER NOT NULL DEFAULT 0, next_attempt INTEGER NOT NULL,
  lease TEXT, lease_until INTEGER, last_error TEXT NOT NULL DEFAULT '',
  CHECK (state NOT IN ('abandoning','abandoned') OR activated IS NULL),
  CHECK (state != 'active' OR activated IS NOT NULL),
  CHECK (step != 'publish' OR verified = 1)
) STRICT;
CREATE UNIQUE INDEX live_label ON claims(label) WHERE state != 'abandoned';
CREATE INDEX due ON claims(next_attempt) WHERE state IN ('pending','abandoning');
CREATE TABLE challenges (
  id TEXT PRIMARY KEY, owner TEXT NOT NULL, action TEXT NOT NULL,
  expires INTEGER NOT NULL, claim INTEGER REFERENCES claims(id)
) STRICT;
CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT NOT NULL) STRICT;
CREATE TABLE audit (
  id INTEGER PRIMARY KEY, at INTEGER NOT NULL, claim INTEGER NOT NULL,
  event TEXT NOT NULL, detail TEXT NOT NULL
) STRICT;
PRAGMA user_version=2;`

var zoneLabel = regexp.MustCompile("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$")

func validZone(zone string) bool {
	parts := strings.Split(zone, ".")
	if len(zone) > 200 || len(parts) < 2 {
		return false
	}
	for _, p := range parts {
		if !zoneLabel.MatchString(p) {
			return false
		}
	}
	return true
}

// Open opens or creates a registry database. The process that opens it is the
// single writer: leases left by an earlier process are released on open.
func Open(path string, cfg Config) (*Registry, error) {
	if cfg.Now == nil || cfg.DNS == nil || cfg.Prober == nil || !validZone(cfg.Zone) {
		return nil, ErrConfig
	}
	for _, d := range []struct {
		v   *time.Duration
		def time.Duration
	}{{&cfg.ChallengeTTL, 5 * time.Minute}, {&cfg.ReservationTTL, 30 * time.Minute},
		{&cfg.LeaseTTL, 2 * time.Minute}, {&cfg.RetryBase, 10 * time.Second}, {&cfg.RetryCap, 10 * time.Minute}} {
		if *d.v == 0 {
			*d.v = d.def
		}
	}
	if cfg.MaxAttempts == 0 {
		cfg.MaxAttempts = 6
	}
	abs, err := filepath.Abs(path)
	if err != nil {
		return nil, err
	}
	f, err := os.OpenFile(abs, os.O_CREATE|os.O_RDWR, 0600)
	if err != nil {
		return nil, err
	}
	if err = f.Close(); err != nil {
		return nil, err
	}
	uri := url.URL{Scheme: "file", Path: abs, RawQuery: "_txlock=immediate&_pragma=foreign_keys(1)&_pragma=busy_timeout(10000)&_pragma=synchronous(FULL)"}
	db, err := sql.Open("sqlite3", uri.String())
	if err != nil {
		return nil, err
	}
	db.SetMaxOpenConns(1)
	if err = initialize(db, cfg.Zone); err != nil {
		db.Close()
		return nil, err
	}
	return &Registry{db: db, cfg: cfg, inflight: map[string]bool{}}, nil
}

// initialize creates the schema or checks that an existing database belongs
// to the configured zone. Every stored claim was signed for that zone, so a
// mismatch is refused before any lease or work is changed.
func initialize(db *sql.DB, zone string) error {
	var journal string
	if err := db.QueryRow("PRAGMA journal_mode=WAL").Scan(&journal); err != nil {
		return err
	}
	if journal != "wal" {
		return errors.New("registry storage requires WAL")
	}
	tx, err := db.Begin()
	if err != nil {
		return err
	}
	defer tx.Rollback()
	var version int
	if err := tx.QueryRow("PRAGMA user_version").Scan(&version); err != nil {
		return err
	}
	switch version {
	case 0:
		if _, err = tx.Exec(schema); err != nil {
			return err
		}
		if _, err = tx.Exec("INSERT INTO meta(key,value) VALUES('zone',?)", zone); err != nil {
			return err
		}
	case 2:
		var stored string
		if err = tx.QueryRow("SELECT value FROM meta WHERE key='zone'").Scan(&stored); err != nil {
			return err
		}
		if stored != zone {
			return ErrZone
		}
		if _, err = tx.Exec("UPDATE claims SET lease=NULL, lease_until=NULL WHERE lease IS NOT NULL"); err != nil {
			return err
		}
	default:
		return errors.New("unsupported registry database version")
	}
	return tx.Commit()
}

// Close refuses with ErrInProgress while any Step is running, so a successful
// Close never leaves a provider or probe call behind for the next writer to
// race. It does not wait: retry after the running Steps return. Steps called
// after a successful Close return ErrClosed. Closing twice returns nil.
func (r *Registry) Close() error {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.closed {
		return nil
	}
	if r.steps > 0 {
		return ErrInProgress
	}
	r.closed = true
	return r.db.Close()
}

func (r *Registry) now() int64 { return r.cfg.Now().UnixMilli() }

func randomID() string {
	b := make([]byte, 24)
	rand.Read(b)
	return b64.EncodeToString(b)
}

// Host returns the DNS name a label is published under.
func (r *Registry) Host(label string) string { return label + "." + r.cfg.Zone }

// Challenge issues a single-use, expiring challenge bound to one owner key and
// action. It is persisted so a restart does not invalidate it.
func (r *Registry) Challenge(owner, action string) (Challenge, error) {
	if !validKey(owner) {
		return Challenge{}, ErrKey
	}
	if action != ActionClaim {
		return Challenge{}, ErrChallenge
	}
	now := r.now()
	c := Challenge{ID: randomID(), Owner: owner, Action: action, Expires: time.UnixMilli(now + r.cfg.ChallengeTTL.Milliseconds())}
	_, err := r.db.Exec("INSERT INTO challenges(id,owner,action,expires) VALUES(?,?,?,?)", c.ID, owner, action, c.Expires.UnixMilli())
	return c, err
}

// Availability is advisory: it reserves nothing and can change before a claim.
type Availability struct {
	Label  string // canonical form when valid
	Status string // "available", "taken", "busy" or "invalid"
	Reason error  // label rule for "invalid"
}

func (r *Registry) Availability(input string) (Availability, error) {
	label, err := Canonical(input)
	if err != nil {
		return Availability{Status: "invalid", Reason: err}, nil
	}
	h, err := holder(r.db, label)
	if err != nil {
		return Availability{}, err
	}
	return Availability{Label: label, Status: h.status(r.now())}, nil
}

// held describes whoever currently holds a label. Availability and Claim both
// decide through status so they cannot disagree.
type held struct {
	claim     Claim
	found     bool
	signature string
	published bool
	leased    bool
}

func holder(q interface {
	QueryRow(string, ...any) *sql.Row
}, label string) (held, error) {
	var h held
	var lease sql.NullString
	var published int
	c, err := scanClaim(q.QueryRow("SELECT "+claimColumns+",signature,published,lease FROM claims WHERE label=? AND state!='abandoned'", label), &h.signature, &published, &lease)
	if errors.Is(err, ErrNotFound) {
		return h, nil
	}
	h.claim, h.found, h.published, h.leased = c, true, published != 0, lease.Valid
	return h, err
}

// status is "available", "busy" (an expired attempt still has DNS cleanup
// outstanding) or "taken".
func (h held) status(now int64) string {
	switch {
	case !h.found:
		return "available"
	case h.claim.State == StateAbandoning:
		return "busy"
	case h.claim.State == StatePending && now >= h.claim.Deadline.UnixMilli():
		if h.published || h.leased {
			return "busy"
		}
		return "available"
	}
	return "taken"
}

const claimColumns = "id,label,owner,addresses,state,step,revision,created,deadline,activated,attempts,last_error"

type scanner interface{ Scan(...any) error }

func scanClaim(row scanner, extra ...any) (Claim, error) {
	var c Claim
	var addrs string
	var created, deadline int64
	var activated sql.NullInt64
	err := row.Scan(append([]any{&c.ID, &c.Label, &c.Owner, &addrs, &c.State, &c.Step, &c.Revision,
		&created, &deadline, &activated, &c.Attempts, &c.LastError}, extra...)...)
	if errors.Is(err, sql.ErrNoRows) {
		return c, ErrNotFound
	}
	if err != nil {
		return c, err
	}
	if err = json.Unmarshal([]byte(addrs), &c.Addresses); err != nil {
		return c, err
	}
	c.Created, c.Deadline = time.UnixMilli(created), time.UnixMilli(deadline)
	if activated.Valid {
		c.Activated = time.UnixMilli(activated.Int64)
	}
	return c, nil
}

// Lookup returns the claim currently holding a label (pending, active or
// abandoning).
func (r *Registry) Lookup(input string) (Claim, error) {
	label, err := Canonical(input)
	if err != nil {
		return Claim{}, err
	}
	return scanClaim(r.db.QueryRow("SELECT "+claimColumns+" FROM claims WHERE label=? AND state!='abandoned'", label))
}

func audit(tx *sql.Tx, at, claim int64, event, detail string) error {
	_, err := tx.Exec("INSERT INTO audit(at,claim,event,detail) VALUES(?,?,?,?)", at, claim, event, detail)
	return err
}

// Claim reserves a label for the signing owner and persists the pending DNS
// work in the same transaction. An identical retry returns the stored claim
// without changing it; any other owner gets ErrConflict.
func (r *Registry) Claim(req ClaimRequest) (Claim, error) {
	label, err := Canonical(req.Label)
	if err != nil {
		return Claim{}, err
	}
	addrs, err := CanonicalAddresses(req.Addresses)
	if err != nil {
		return Claim{}, err
	}
	if !validKey(req.Owner) {
		return Claim{}, ErrKey
	}
	st := ClaimStatement{Action: ActionClaim, Zone: r.cfg.Zone, Owner: req.Owner, Label: label, Addresses: addrs, Challenge: req.Challenge}
	if !verify(req.Owner, st.Bytes(), req.Signature) {
		return Claim{}, ErrSignature
	}
	addrJSON, _ := json.Marshal(addrs)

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
	if errors.Is(err, sql.ErrNoRows) || err == nil && (chOwner != req.Owner || chAction != ActionClaim) {
		return Claim{}, ErrChallenge
	}
	if err != nil {
		return Claim{}, err
	}
	if used.Valid {
		// A retry of the very same signed request after a lost response.
		// The signature already proves the owner signed this exact request.
		c, err := scanClaim(tx.QueryRow("SELECT "+claimColumns+" FROM claims WHERE id=?", used.Int64))
		if err != nil {
			return Claim{}, err
		}
		if c.Owner == req.Owner && c.Label == label && slices.Equal(c.Addresses, addrs) && c.State != StateAbandoned {
			c.Retry = true
			return c, nil
		}
		return Claim{}, ErrReplay
	}
	if now >= chExpires {
		return Claim{}, ErrExpired
	}

	h, err := holder(tx, label)
	if err != nil {
		return Claim{}, err
	}
	switch status := h.status(now); {
	case status == "busy":
		return Claim{}, ErrBusy
	case status == "available" && h.found:
		// Abandoned before anything reached DNS: release it in this transaction.
		if _, err = tx.Exec("UPDATE claims SET state='abandoned', step='none', revision=revision+1 WHERE id=?", h.claim.ID); err != nil {
			return Claim{}, err
		}
		if err = audit(tx, now, h.claim.ID, "abandoned", "expired before publication"); err != nil {
			return Claim{}, err
		}
	case status == "taken" && h.claim.Owner == req.Owner && slices.Equal(h.claim.Addresses, addrs):
		// The same owner asks again with a fresh challenge: consume it and
		// change nothing else. The deadline is never extended.
		if _, err = tx.Exec("UPDATE challenges SET claim=? WHERE id=?", h.claim.ID, req.Challenge); err != nil {
			return Claim{}, err
		}
		if err = tx.Commit(); err != nil {
			return Claim{}, err
		}
		h.claim.Retry = true
		return h.claim, nil
	case status == "taken":
		return Claim{}, ErrConflict
	}

	res, err := tx.Exec(`INSERT INTO claims(label,owner,addresses,signature,token,state,step,revision,created,deadline,next_attempt)
		VALUES(?,?,?,?,?,'pending','verify',1,?,?,?)`,
		label, req.Owner, string(addrJSON), req.Signature, randomID(), now, now+r.cfg.ReservationTTL.Milliseconds(), now)
	if err != nil {
		if strings.Contains(err.Error(), "UNIQUE") {
			return Claim{}, ErrConflict
		}
		return Claim{}, err
	}
	id, _ := res.LastInsertId()
	if _, err = tx.Exec("UPDATE challenges SET claim=? WHERE id=?", id, req.Challenge); err != nil {
		return Claim{}, err
	}
	if err = audit(tx, now, id, "claimed", fmt.Sprintf("%s %s", label, strings.Join(addrs, ","))); err != nil {
		return Claim{}, err
	}
	c, err := scanClaim(tx.QueryRow("SELECT "+claimColumns+" FROM claims WHERE id=?", id))
	if err != nil {
		return Claim{}, err
	}
	return c, tx.Commit()
}
