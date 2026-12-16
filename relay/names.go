package main

import (
	"context"
	"crypto/ed25519"
	"crypto/elliptic"
	"crypto/hmac"
	"crypto/sha256"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"
)

const maxDirectory = 32 << 20
const nameLifetime = 72 * 3600

var handleFormat = regexp.MustCompile("^[a-z][a-z0-9_]{2,23}$")
var reservedNames = map[string]bool{"admin": true, "administrator": true, "sprigs": true, "support": true, "security": true, "moderator": true, "system": true, "root": true, "help": true, "official": true}

func validName(s string) bool { return handleFormat.MatchString(s) && !reservedNames[s] }
func validPoint(point string) bool {
	if !canonical(point, 65) {
		return false
	}
	b, _ := name64.DecodeString(point)
	x, _ := elliptic.Unmarshal(elliptic.P256(), b)
	return x != nil
}

type nameCard struct {
	Network  string `json:"network"`
	Name     string `json:"name"`
	Home     string `json:"home"`
	Account  string `json:"account"`
	Owner    string `json:"owner"`
	Box      string `json:"box"`
	Mode     string `json:"mode"`
	Revision uint64 `json:"revision"`
	Proof    string `json:"proof"`
}

const maxNameCards = 20000

// Both writer updates and mirror snapshots must preserve the identity bound to a handle.
func (c nameCard) sameIdentity(other nameCard) bool {
	return c.Owner == other.Owner && c.Box == other.Box && c.Home == other.Home && c.Account == other.Account
}

func (c nameCard) message() string {
	return strings.Join([]string{"Sprigs/handle/v1", c.Network, c.Name, c.Home, c.Account, c.Owner, c.Box, c.Mode, strconv.FormatUint(c.Revision, 10)}, "/")
}
func (c nameCard) valid(network string) bool {
	return c.Network == network && validName(c.Name) && canonical(c.Home, 32) && canonical(c.Account, 32) && canonical(c.Owner, 91) && validPoint(c.Box) && c.Revision > 0 && c.Revision < 1<<53 &&
		(c.Mode == "closed" || c.Mode == "requests" || c.Mode == "public") && verifiedKey(c.Owner, c.message(), c.Proof) != ""
}

type nameBook struct {
	Policy   string              `json:"policy"`
	Sequence uint64              `json:"sequence"`
	Issued   int64               `json:"issued"`
	Until    int64               `json:"until"`
	Cards    map[string]nameCard `json:"cards"`
}
type nameSnapshot struct {
	Chain     trustChain `json:"chain"`
	Book      nameBook   `json:"book"`
	Signature string     `json:"signature"`
}

func (s nameSnapshot) digest() string { return hash(signingBytes("book", s.Book)) }
func (s nameSnapshot) validate(trusted trustChain) error {
	if err := s.Chain.check(trusted); err != nil {
		return err
	}
	p, b := s.Chain.current(), s.Book
	if b.Policy != p.id() || b.Cards == nil || len(b.Cards) > maxNameCards || b.Sequence == 0 || b.Issued <= 0 || b.Until <= b.Issued || b.Until-b.Issued > nameLifetime || b.Until > p.Expires ||
		!nameVerify(p.Primary, "book", b, s.Signature) {
		return errTrust
	}
	accounts, owners := map[string]bool{}, map[string]bool{}
	for name, c := range b.Cards {
		if name != c.Name || !c.valid(p.Network) || accounts[c.Account] || owners[c.Owner] {
			return errTrust
		}
		accounts[c.Account] = true
		owners[c.Owner] = true
	}
	return nil
}
func (s nameSnapshot) follows(prev nameSnapshot) bool {
	if prev.Book.Sequence == 0 {
		return true
	}
	if s.Book.Sequence <= prev.Book.Sequence {
		return s.Book.Sequence == prev.Book.Sequence && s.digest() == prev.digest()
	}
	for k, c := range prev.Book.Cards {
		next := s.Book.Cards[k]
		if !next.sameIdentity(c) || next.Revision < c.Revision || next.Revision == c.Revision && c != next {
			return false
		}
	}
	return true
}

type nameDirectory struct {
	snapshotBudget                *mediaBudget
	snapshotMinute, snapshotBytes int64
	peers                         peerControls
	mu                            sync.Mutex
	key                           ed25519.PrivateKey
	self, path                    string
	shared                        bool
	trusted                       trustChain
	snapshot                      nameSnapshot
	inbox                         introStore
	byRecipient                   map[string][]string
	byAccount                     map[string]string
	now                           func() int64
	client                        *http.Client
	limits                        map[string]int
	window                        int64
	witness                       int
	encoded                       []byte
}

func (d *nameDirectory) account(device string) string {
	mac := hmac.New(sha256.New, d.key.Seed())
	mac.Write([]byte("Sprigs/account/v1/" + device))
	return name64.EncodeToString(mac.Sum(nil))
}
func (d *nameDirectory) writer() bool { return d.trusted.current().Primary == d.self }
func (d *nameDirectory) live() bool {
	b := d.snapshot.Book
	p := d.trusted.current()
	return b.Sequence > 0 && b.Until > d.now() && b.Issued <= d.now()+60 && b.Policy == p.id() &&
		!d.peers.blocked(p.Primary, p.Nodes[p.Primary])
}
func (d *nameDirectory) installSnapshot(s nameSnapshot, data []byte) {
	d.snapshot = s
	d.encoded = data
	d.byAccount = make(map[string]string)
	for name, c := range s.Book.Cards {
		if c.Home == d.self {
			d.byAccount[c.Account] = name
		}
	}
}
func (d *nameDirectory) save(s nameSnapshot) error {
	data := marshal(s)
	if len(data) > maxDirectory {
		return errors.New("directory snapshot capacity reached")
	}
	if err := writePrivateJSON(filepath.Join(d.path, "snapshot.json"), s); err != nil {
		return err
	}
	d.installSnapshot(s, data)
	d.trusted = s.Chain
	return nil
}
func (d *nameDirectory) publish(cards map[string]nameCard) error {
	p := d.trusted.current()
	if !d.writer() || p.Expires <= d.now() || d.snapshot.Book.Issued > d.now()+60 {
		return errTrust
	}
	if cards == nil {
		cards = map[string]nameCard{}
	}
	b := nameBook{p.id(), d.snapshot.Book.Sequence + 1, d.now(), min(p.Expires, d.now()+nameLifetime), cards}
	return d.save(nameSnapshot{d.trusted, b, nameSign(d.key, "book", b)})
}
func (d *nameDirectory) renew() error {
	if !d.writer() {
		return nil
	}
	b := d.snapshot.Book
	if b.Policy != d.trusted.current().id() || b.Until <= d.now()+24*3600 && b.Until < d.trusted.current().Expires {
		return d.publish(b.Cards)
	}
	return nil
}

func openNames(dir, policy, keyPath, restore string) (*nameDirectory, error) {
	path := filepath.Join(dir, "names")
	shared := policy != ""
	if shared != (keyPath != "") || !shared && restore != "" {
		return nil, errors.New("supply both -directory and -directory-key for a shared network")
	}
	if !shared {
		keyPath = filepath.Join(path, "local.key")
	}
	if err := os.MkdirAll(path, 0700); err != nil {
		return nil, err
	}
	f := filepath.Join(path, "snapshot.json")
	_, err := os.Stat(f)
	fresh := os.IsNotExist(err)
	if err != nil && !fresh {
		return nil, err
	}
	if !shared && fresh {
		if _, err = os.Stat(keyPath); err == nil {
			return nil, errors.New("missing handle snapshot, restore the directory backup")
		}
	}
	key, err := keyFile(keyPath, !shared && fresh)
	if err != nil {
		return nil, err
	}
	d := &nameDirectory{path: path, key: key, self: publicName(key), shared: shared, now: func() int64 { return time.Now().Unix() }, client: &http.Client{
		Timeout: 5 * time.Second, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
		Transport: &http.Transport{MaxIdleConnsPerHost: 2, MaxConnsPerHost: 8, IdleConnTimeout: time.Minute, MaxResponseHeaderBytes: 8192, DisableCompression: true},
	}}
	if shared {
		if err = nameFile(policy, &d.trusted); err != nil {
			return nil, err
		}
		if err = d.trusted.check(nil); err != nil {
			return nil, err
		}
	} else {
		// A local namespace never publishes snapshots or sends peer requests.
		rootSeed := sha256.Sum256(append([]byte("Sprigs/local-only/"), key.Seed()...))
		root := ed25519.NewKeyFromSeed(rootSeed[:])
		pub := publicName(root)
		p := delegation{Network: d.self, Version: 1, Expires: 253402300799, Roots: []string{pub}, Threshold: 1, Primary: d.self, Nodes: map[string]string{d.self: "http://127.0.0.1:8787"}}
		d.trusted = trustChain{{p, map[string]string{pub: nameSign(root, "root", p)}}}
	}
	if !fresh || restore != "" {
		if restore != "" && !fresh {
			return nil, errors.New("import into a new service directory only")
		}
		if restore != "" {
			f = restore
		}
		var snapshot nameSnapshot
		if err = nameFile(f, &snapshot); err != nil {
			return nil, err
		}
		if snapshot.validate(nil) != nil {
			return nil, errTrust
		}
		if len(snapshot.Chain) >= len(d.trusted) {
			if snapshot.Chain.check(d.trusted) != nil {
				return nil, errTrust
			}
			d.trusted = snapshot.Chain
		} else if d.trusted.check(snapshot.Chain) != nil {
			return nil, errTrust
		}
		d.installSnapshot(snapshot, marshal(snapshot))
		if restore != "" {
			if err = writePrivateJSON(filepath.Join(path, "snapshot.json"), snapshot); err != nil {
				return nil, err
			}
		}
	}
	p := d.trusted.current()
	if p.Nodes[d.self] == "" {
		return nil, errors.New("this relay key is missing from the trusted network")
	}
	if d.writer() {
		if d.snapshot.Book.Sequence == 0 && p.Version != 1 {
			return nil, errors.New("restoring a writer requires its signed checkpoint")
		}
		// A writer cannot jump over a change of authority with an obsolete checkpoint.
		transfer := ""
		for _, step := range d.trusted[len(d.snapshot.Chain):] {
			if step.Policy.Handover != "" {
				transfer = step.Policy.Handover
			}
		}
		if transfer != "" && d.snapshot.digest() != transfer {
			return nil, errors.New("writer transfer requires the exact approved checkpoint")
		}
		if err = d.renew(); err != nil && p.Expires > d.now() {
			return nil, err
		}
	}
	if err = d.loadInbox(); err != nil {
		return nil, err
	}
	return d, nil
}

func (d *nameDirectory) limit(subject string, n int) bool {
	now := d.now() / 60
	if d.limits == nil || d.window != now {
		d.window = now
		d.limits = map[string]int{}
	}
	if d.limits[subject] >= n || len(d.limits) >= 50000 {
		return false
	}
	d.limits[subject]++
	return true
}
func (d *nameDirectory) register(c nameCard) int {
	// Caller holds the directory mutex and has authenticated the home relay.
	p := d.trusted.current()
	if !d.writer() || !d.live() {
		return 503
	}
	if !c.valid(p.Network) || p.Nodes[c.Home] == "" {
		return 400
	}
	old, exists := d.snapshot.Book.Cards[c.Name]
	if exists && old == c {
		return 200
	}
	if exists && !old.sameIdentity(c) || c.Revision != old.Revision+1 {
		return 409
	}
	if !exists && len(d.snapshot.Book.Cards) >= maxNameCards {
		return 429
	}
	cards := map[string]nameCard{}
	sameHome := 0
	for k, x := range d.snapshot.Book.Cards {
		if x.Home == c.Home {
			sameHome++
		}
		if k != c.Name && (x.Owner == c.Owner || x.Account == c.Account) {
			return 409
		}
		cards[k] = x
	}
	if !exists && c.Home != d.self && sameHome >= 2000 {
		d.peers.limited(c.Home, d.now())
		return 429
	}
	cards[c.Name] = c
	if err := d.publish(cards); err != nil {
		return 503
	}
	return 200
}

func (d *nameDirectory) acceptSnapshot(s nameSnapshot) error {
	d.mu.Lock()
	defer d.mu.Unlock()
	if !d.shared || s.validate(d.trusted) != nil || !s.follows(d.snapshot) || s.Book.Until <= d.now() || s.Book.Issued > d.now()+60 || s.Chain.current().Nodes[d.self] == "" {
		return errTrust
	}
	policy := s.Chain.current()
	if d.peers.blocked(policy.Primary, policy.Nodes[policy.Primary]) {
		return errTrust
	}
	if s.Book.Policy == d.snapshot.Book.Policy && s.Book.Sequence == d.snapshot.Book.Sequence {
		return nil
	}
	if s.Chain.current().Primary == d.self {
		return errTrust
	}
	return d.save(s)
}
func (d *nameDirectory) fetch(ctx context.Context, address string) (nameSnapshot, error) {
	var s nameSnapshot
	d.mu.Lock()
	key := ""
	for id, host := range d.trusted.current().Nodes {
		if host == address {
			key = id
			break
		}
	}
	d.mu.Unlock()
	if key == "" || key == d.self {
		return s, errTrust
	}
	permit, status := d.peers.begin(ctx, key, address, pullingSnapshot, 0, d.now())
	if status != 200 {
		return s, errTrust
	}
	defer permit.finish(0, false, false)
	req, err := http.NewRequestWithContext(permit.ctx, "GET", address+"/directory/v1/snapshot", nil)
	if err != nil {
		return s, err
	}
	d.mu.Lock()
	cached := d.snapshot
	if d.live() {
		req.Header.Set("If-None-Match", `"`+cached.Signature+`"`)
	}
	d.mu.Unlock()
	res, err := d.client.Do(req)
	if err != nil {
		return s, err
	}
	defer res.Body.Close()
	if res.StatusCode == 304 && req.Header.Get("If-None-Match") != "" {
		return nameSnapshot{Signature: cached.Signature}, nil
	}
	if res.StatusCode != 200 {
		return s, errTrust
	}
	data, err := io.ReadAll(io.LimitReader(res.Body, maxDirectory+1))
	if err != nil || len(data) > maxDirectory {
		return s, errTrust
	}
	err = decodeNames(data, &s)
	return s, err
}
func (d *nameDirectory) sync(ctx context.Context) error {
	d.mu.Lock()
	p := d.trusted.current()
	if d.writer() {
		err := d.renew()
		d.mu.Unlock()
		return err
	}
	// Rotate through independent witnesses. A still responding old writer
	// cannot suppress a later root signed by the custodians.
	mirrors := []string{}
	for k, host := range p.Nodes {
		if k != d.self && k != p.Primary {
			mirrors = append(mirrors, host)
		}
	}
	sort.Strings(mirrors)
	if len(mirrors) > 0 {
		d.witness = (d.witness + 1) % len(mirrors)
		mirrors = append(mirrors[d.witness:], mirrors[:d.witness]...)
	}
	d.mu.Unlock()
	good := false
	for i, host := range append([]string{p.Nodes[p.Primary]}, mirrors...) {
		if ctx.Err() != nil {
			break
		}
		if s, err := d.fetch(ctx, host); err == nil {
			d.mu.Lock()
			cached := s.Book.Cards == nil && s.Signature != "" && s.Signature == d.snapshot.Signature && d.live()
			d.mu.Unlock()
			if cached || d.acceptSnapshot(s) == nil {
				good = true
			}
		}
		if i >= 1 && good {
			break
		}
	}
	if good {
		return nil
	}
	return errTrust
}
func (d *nameDirectory) background() {
	for {
		ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
		_ = d.sync(ctx)
		d.mu.Lock()
		x := d.staged()
		if len(x.Notes) != len(d.inbox.Notes) || len(x.Seen) != len(d.inbox.Seen) || len(x.Replies) != len(d.inbox.Replies) {
			d.store(x)
		}
		d.mu.Unlock()
		cancel()
		time.Sleep(30 * time.Second)
	}
}

type nodeRequest struct {
	Network   string          `json:"network"`
	From      string          `json:"from"`
	To        string          `json:"to"`
	Until     int64           `json:"until"`
	Operation string          `json:"operation"`
	Account   string          `json:"account"`
	Data      json.RawMessage `json:"data"`
}
type nodeReceipt struct {
	Request string
	Status  int
}

func receipt(msg nodeRequest, code int) nodeReceipt {
	return nodeReceipt{hash(signingBytes("forward", msg)), code}
}

type nodeWire struct {
	Request nodeRequest `json:"request"`
	Proof   string      `json:"proof"`
}

func (d *nameDirectory) forward(ctx context.Context, to, op, account string, v any) int {
	d.mu.Lock()
	p := d.trusted.current()
	ok := d.live()
	d.mu.Unlock()
	if !d.shared || !ok || to == d.self || p.Nodes[to] == "" {
		return 503
	}
	permit, status := d.peers.begin(ctx, to, p.Nodes[to], outgoingDirectory, 0, d.now())
	if status != 200 {
		return status
	}
	defer permit.finish(0, false, false)
	msg := nodeRequest{p.id(), d.self, to, d.now() + 45, op, account, marshal(v)}
	req, err := http.NewRequestWithContext(permit.ctx, "POST", p.Nodes[to]+"/directory/v1/forward", strings.NewReader(string(marshal(nodeWire{msg, nameSign(d.key, "forward", msg)}))))
	if err != nil {
		return 503
	}
	req.Header.Set("Content-Type", "application/json")
	res, err := d.client.Do(req)
	if err != nil {
		return 503
	}
	defer res.Body.Close()
	if !nameVerify(to, "receipt", receipt(msg, res.StatusCode), res.Header.Get("Sprigs-Receipt")) {
		return 503
	}
	switch res.StatusCode {
	case 200, 400, 403, 409, 429:
		return res.StatusCode
	}
	return 503
}
func (d *nameDirectory) dispatch(msg nodeRequest) int {
	switch msg.Operation {
	case "claim":
		var c nameCard
		if decodeNames(msg.Data, &c) != nil || c.Home != msg.From || c.Account != msg.Account {
			return 400
		}
		return d.register(c)
	case "send":
		var note introduction
		if decodeNames(msg.Data, &note) != nil || note.From != msg.From || note.Account != msg.Account {
			return 400
		}
		return d.receive(note)
	}
	return 400
}

// Cap anonymous snapshot egress. Matching ETags cost no body allowance.
func (d *nameDirectory) reserveSnapshot(size int64) bool {
	d.mu.Lock()
	defer d.mu.Unlock()
	if minute := d.now() / 60; minute != d.snapshotMinute {
		d.snapshotMinute = minute
		d.snapshotBytes = 0
	}
	if size < 0 || size > (128<<20)-d.snapshotBytes {
		return false
	}
	d.snapshotBytes += size
	return true
}

func (d *nameDirectory) public(w http.ResponseWriter, r *http.Request) {
	if !d.shared || r.URL.RawQuery != "" {
		http.NotFound(w, r)
		return
	}
	if r.Method == "GET" && r.URL.Path == "/directory/v1/snapshot" {
		d.mu.Lock()
		data, tag, ok := d.encoded, `"`+d.snapshot.Signature+`"`, d.live()
		d.mu.Unlock()
		if !ok {
			w.WriteHeader(503)
			return
		}
		w.Header().Set("ETag", tag)
		if r.Header.Get("If-None-Match") == tag {
			w.WriteHeader(304)
			return
		}
		if !d.reserveSnapshot(int64(len(data))) || d.snapshotBudget.reserve(time.Unix(d.now(), 0), int64(len(data))) != 200 {
			w.WriteHeader(429)
			return
		}
		w.Header().Set("Content-Type", "application/json")
		w.Write(data)
		return
	}
	if r.URL.Path != "/directory/v1/forward" {
		http.NotFound(w, r)
		return
	}
	var input nodeWire
	if !nameJSON(w, r, &input) {
		return
	}
	msg := input.Request
	d.mu.Lock()
	defer d.mu.Unlock()
	p := d.trusted.current()
	if !d.live() || p.Nodes[msg.From] == "" || msg.From == d.self || d.peers.blocked(msg.From, p.Nodes[msg.From]) || msg.Network != p.id() || msg.To != d.self || msg.Until <= d.now() || msg.Until > d.now()+60 ||
		!canonical(msg.Account, 32) || !nameVerify(msg.From, "forward", msg, input.Proof) {
		w.WriteHeader(403)
		return
	}
	permit, status := d.peers.begin(r.Context(), msg.From, p.Nodes[msg.From], incomingDirectory, 0, d.now())
	if status != 200 {
		w.WriteHeader(status)
		return
	}
	defer permit.finish(0, false, false)
	code := 429
	if d.limit("forward/"+msg.From+"/"+msg.Account, 12) {
		code = d.dispatch(msg)
	}
	w.Header().Set("Sprigs-Receipt", nameSign(d.key, "receipt", receipt(msg, code)))
	w.WriteHeader(code)
}

func nameJSON(w http.ResponseWriter, r *http.Request, v any) bool {
	if r.Method != "POST" || r.URL.RawQuery != "" || strings.Split(r.Header.Get("Content-Type"), ";")[0] != "application/json" {
		w.WriteHeader(400)
		return false
	}
	b, err := io.ReadAll(http.MaxBytesReader(w, r.Body, 8192))
	if err != nil || decodeNames(b, v) != nil {
		w.WriteHeader(400)
		return false
	}
	return true
}
func (d *nameDirectory) status() string {
	d.mu.Lock()
	defer d.mu.Unlock()
	if !d.live() {
		return "stale"
	}
	if !d.shared {
		return "local"
	}
	if d.writer() {
		return "issuer"
	}
	return "mirror"
}
func (d *nameDirectory) expiry() int64 {
	d.mu.Lock()
	defer d.mu.Unlock()
	if !d.shared {
		return 0
	}
	return d.trusted.current().Expires
}
func (d *nameDirectory) summary() string {
	d.mu.Lock()
	defer d.mu.Unlock()
	return fmt.Sprintf("%d / %d", d.trusted.current().Version, d.snapshot.Book.Sequence)
}
