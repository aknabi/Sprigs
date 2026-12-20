package registry

import (
	"encoding/json"
	"errors"
	"io"
	"net"
	"net/http"
	"sync"
	"time"
)

// ServerOptions bounds the registry API. Zero values take the defaults.
type ServerOptions struct {
	ReadsPerMinute  int   // per client address, default 60
	ReadBurst       int   // default 30
	WritesPerMinute int   // challenges, claims, updates and renewals, default 6
	WriteBurst      int   // default 6
	MaxClients      int   // tracked client addresses, default 4096
	MaxBody         int64 // request body bytes, default 4096
}

// Handler serves the registry API. Reads are public. Every write carries the
// owner's signature over a registry challenge, so the API needs no accounts
// or passwords. Operator functions (rotation, backup, audit) are not exposed.
//
//	GET  /v1/availability?label=   advisory availability
//	GET  /v1/claim?label=          state of the claim holding a label
//	GET  /v1/binding?label=        current signed binding of an active name
//	GET  /v1/keys                  trusted registry signing keys
//	POST /v1/challenge             {owner, action}
//	POST /v1/claim                 signed ClaimStatement fields
//	POST /v1/update, /v1/renew     signed ChangeStatement fields
func Handler(r *Registry, opt ServerOptions) http.Handler {
	def := func(v *int, d int) {
		if *v <= 0 {
			*v = d
		}
	}
	def(&opt.ReadsPerMinute, 60)
	def(&opt.ReadBurst, 30)
	def(&opt.WritesPerMinute, 6)
	def(&opt.WriteBurst, 6)
	def(&opt.MaxClients, 4096)
	if opt.MaxBody <= 0 {
		opt.MaxBody = 4096
	}
	h := &api{r: r, opt: opt,
		reads:  newLimiter(r.cfg.Now, opt.ReadsPerMinute, opt.ReadBurst, opt.MaxClients),
		writes: newLimiter(r.cfg.Now, opt.WritesPerMinute, opt.WriteBurst, opt.MaxClients)}
	mux := http.NewServeMux()
	mux.HandleFunc("GET /v1/availability", h.read(h.availability))
	mux.HandleFunc("GET /v1/claim", h.read(h.claimState))
	mux.HandleFunc("GET /v1/binding", h.read(h.binding))
	mux.HandleFunc("GET /v1/keys", h.read(h.keys))
	mux.HandleFunc("POST /v1/challenge", h.write(h.challenge))
	mux.HandleFunc("POST /v1/claim", h.write(h.claim))
	mux.HandleFunc("POST /v1/update", h.write(h.change(ActionUpdate)))
	mux.HandleFunc("POST /v1/renew", h.write(h.change(ActionRenew)))
	return mux
}

type api struct {
	r             *Registry
	opt           ServerOptions
	reads, writes *limiter
}

type handlerFunc func(w http.ResponseWriter, req *http.Request) (any, error)

func client(req *http.Request) string {
	host, _, err := net.SplitHostPort(req.RemoteAddr)
	if err != nil {
		return req.RemoteAddr
	}
	return host
}

func (h *api) read(f handlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, req *http.Request) {
		if !h.reads.allow(client(req)) {
			reply(w, nil, ErrThrottled)
			return
		}
		v, err := f(w, req)
		reply(w, v, err)
	}
}

func (h *api) write(f handlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, req *http.Request) {
		if !h.writes.allow(client(req)) {
			reply(w, nil, ErrThrottled)
			return
		}
		req.Body = http.MaxBytesReader(w, req.Body, h.opt.MaxBody)
		v, err := f(w, req)
		reply(w, v, err)
	}
}

var errRequest = errors.New("registry: malformed request")

func decode(req *http.Request, v any) error {
	data, err := io.ReadAll(req.Body)
	var tooLarge *http.MaxBytesError
	if errors.As(err, &tooLarge) {
		return tooLarge
	}
	if err != nil || strictJSON(data, v) != nil {
		return errRequest
	}
	return nil
}

// ClaimView is the API form of a claim. Times are Unix milliseconds.
type ClaimView struct {
	Label           string   `json:"label"`
	Owner           string   `json:"owner"`
	Addresses       []string `json:"addresses"`
	Target          []string `json:"target,omitempty"`
	State           string   `json:"state"`
	Step            string   `json:"step"`
	BindingRevision int64    `json:"binding_revision"`
	Deadline        int64    `json:"deadline,omitempty"`
	Expires         int64    `json:"expires,omitempty"`
	Retry           bool     `json:"retry,omitempty"`
}

func view(c Claim) ClaimView {
	v := ClaimView{Label: c.Label, Owner: c.Owner, Addresses: c.Addresses, Target: c.Target, State: c.State,
		Step: c.Step, BindingRevision: c.BindingRevision, Retry: c.Retry}
	if c.State == StatePending || updating(c.Step) {
		v.Deadline = c.Deadline.UnixMilli()
	}
	if !c.Expires.IsZero() {
		v.Expires = c.Expires.UnixMilli()
	}
	return v
}

func (h *api) availability(w http.ResponseWriter, req *http.Request) (any, error) {
	a, err := h.r.Availability(req.URL.Query().Get("label"))
	if err != nil {
		return nil, err
	}
	return map[string]string{"label": a.Label, "status": a.Status}, nil
}

func (h *api) claimState(w http.ResponseWriter, req *http.Request) (any, error) {
	c, err := h.r.Lookup(req.URL.Query().Get("label"))
	if err != nil {
		return nil, err
	}
	return view(c), nil
}

func (h *api) binding(w http.ResponseWriter, req *http.Request) (any, error) {
	return h.r.Binding(req.URL.Query().Get("label"))
}

func (h *api) keys(w http.ResponseWriter, req *http.Request) (any, error) {
	return map[string]any{"zone": h.r.cfg.Zone, "keys": h.r.SignerKeys()}, nil
}

func (h *api) challenge(w http.ResponseWriter, req *http.Request) (any, error) {
	var in struct {
		Owner  string `json:"owner"`
		Action string `json:"action"`
	}
	if err := decode(req, &in); err != nil {
		return nil, err
	}
	c, err := h.r.Challenge(in.Owner, in.Action)
	if err != nil {
		return nil, err
	}
	return map[string]any{"challenge": c.ID, "action": c.Action, "expires": c.Expires.UnixMilli()}, nil
}

func (h *api) claim(w http.ResponseWriter, req *http.Request) (any, error) {
	var in struct {
		Owner     string   `json:"owner"`
		Label     string   `json:"label"`
		Addresses []string `json:"addresses"`
		Challenge string   `json:"challenge"`
		Signature string   `json:"signature"`
	}
	if err := decode(req, &in); err != nil {
		return nil, err
	}
	c, err := h.r.Claim(ClaimRequest(in))
	if err != nil {
		return nil, err
	}
	return view(c), nil
}

func (h *api) change(action string) handlerFunc {
	return func(w http.ResponseWriter, req *http.Request) (any, error) {
		var in struct {
			Owner     string   `json:"owner"`
			Label     string   `json:"label"`
			Addresses []string `json:"addresses"`
			Revision  int64    `json:"revision"`
			Challenge string   `json:"challenge"`
			Signature string   `json:"signature"`
		}
		if err := decode(req, &in); err != nil {
			return nil, err
		}
		f := h.r.Update
		if action == ActionRenew {
			f = h.r.Renew
		}
		c, err := f(ChangeRequest(in))
		if err != nil {
			return nil, err
		}
		return view(c), nil
	}
}

// Stable error codes and statuses. Internal errors are not described.
var errorCodes = []struct {
	err    error
	status int
	code   string
}{
	{errRequest, 400, "malformed"},
	{ErrKey, 400, "invalid_key"},
	{ErrAddresses, 400, "invalid_addresses"},
	{ErrLabelEmpty, 400, "invalid_label"},
	{ErrLabelLength, 400, "invalid_label"},
	{ErrLabelCharacters, 400, "invalid_label"},
	{ErrLabelDot, 400, "invalid_label"},
	{ErrLabelStart, 400, "invalid_label"},
	{ErrLabelHyphen, 400, "invalid_label"},
	{ErrLabelReserved, 400, "reserved_label"},
	{ErrSignature, 401, "bad_signature"},
	{ErrChallenge, 401, "bad_challenge"},
	{ErrExpired, 401, "challenge_expired"},
	{ErrReplay, 401, "challenge_replayed"},
	{ErrOwner, 403, "not_owner"},
	{ErrNotFound, 404, "not_found"},
	{ErrConflict, 409, "taken"},
	{ErrBusy, 409, "busy"},
	{ErrQuarantined, 409, "quarantined"},
	{ErrNotActive, 409, "not_active"},
	{ErrStale, 409, "stale_revision"},
	{ErrThrottled, 429, "throttled"},
	{ErrNotReconciled, 503, "not_ready"},
	{ErrClosed, 503, "not_ready"},
}

func reply(w http.ResponseWriter, v any, err error) {
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	if err == nil {
		json.NewEncoder(w).Encode(v)
		return
	}
	status, code := 500, "internal"
	var tooLarge *http.MaxBytesError
	if errors.As(err, &tooLarge) {
		status, code = 413, "too_large"
	}
	for _, e := range errorCodes {
		if errors.Is(err, e.err) {
			status, code = e.status, e.code
			break
		}
	}
	if status == 429 {
		w.Header().Set("Retry-After", "60")
	}
	w.WriteHeader(status)
	json.NewEncoder(w).Encode(map[string]string{"error": code})
}

// limiter is a token bucket per client address with a bounded table. When the
// table is full, clients whose buckets have refilled are forgotten; if none
// has, new clients are refused until one does.
type limiter struct {
	mu      sync.Mutex
	now     func() time.Time
	every   time.Duration
	burst   float64
	max     int
	buckets map[string]*bucket
}

type bucket struct {
	tokens float64
	at     time.Time
}

func newLimiter(now func() time.Time, perMinute, burst, max int) *limiter {
	return &limiter{now: now, every: time.Minute / time.Duration(perMinute), burst: float64(burst), max: max, buckets: map[string]*bucket{}}
}

func (l *limiter) refill(b *bucket, now time.Time) {
	b.tokens = min(l.burst, b.tokens+float64(now.Sub(b.at))/float64(l.every))
	b.at = now
}

func (l *limiter) allow(key string) bool {
	l.mu.Lock()
	defer l.mu.Unlock()
	now := l.now()
	b := l.buckets[key]
	if b == nil {
		if len(l.buckets) >= l.max {
			for k, other := range l.buckets {
				if l.refill(other, now); other.tokens >= l.burst {
					delete(l.buckets, k)
				}
			}
			if len(l.buckets) >= l.max {
				return false
			}
		}
		b = &bucket{tokens: l.burst, at: now}
		l.buckets[key] = b
	}
	l.refill(b, now)
	if b.tokens < 1 {
		return false
	}
	b.tokens--
	return true
}
