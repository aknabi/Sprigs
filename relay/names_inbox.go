package main

// First contact is a bounded, separate ciphertext queue. It never writes
// a pair mailbox or creates an approved relationship.
import (
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
)

type introduction struct {
	Network   string `json:"network"`
	ID        string `json:"id"`
	Kind      string `json:"kind"`
	From      string `json:"from"`
	Account   string `json:"account"`
	To        string `json:"to"`
	Recipient string `json:"recipient"`
	Target    string `json:"target"`
	Revision  uint64 `json:"revision"`
	Sender    string `json:"sender"`
	Key       string `json:"key"`
	ReturnKey string `json:"returnKey"`
	Until     int64  `json:"until"`
	Content   string `json:"content"`
	Proof     string `json:"proof"`
}

func (n introduction) message() string {
	return strings.Join([]string{"Sprigs/introduction/v1", n.Network, n.ID, n.Kind, n.From, n.Account, n.To, n.Recipient, n.Target, strconv.FormatUint(n.Revision, 10), n.Sender, n.Key, n.ReturnKey, strconv.FormatInt(n.Until, 10), n.Content}, "/")
}
func (n introduction) valid(p delegation, now int64) bool {
	if n.Network != p.Network || !validID.MatchString(n.ID) || n.Until <= now || n.Until > now+86460 || p.Nodes[n.To] == "" || p.Nodes[n.From] == "" ||
		!canonical(n.Account, 32) || !canonical(n.Recipient, 32) || n.Account == n.Recipient || !validPoint(n.Key) || !validPoint(n.ReturnKey) || !canonical(n.Sender, 91) {
		return false
	}
	if n.Kind == "reply" {
		if !validID.MatchString(n.Target) || n.Revision != 0 {
			return false
		}
	} else if (n.Kind != "request" && n.Kind != "message") || !validName(n.Target) || n.Revision == 0 {
		return false
	}
	plain, err := name64.DecodeString(n.Content)
	return err == nil && len(plain) >= 29 && len(plain) <= 1536 && name64.EncodeToString(plain) == n.Content && verifiedKey(n.Sender, n.message(), n.Proof) != ""
}

type returnRoute struct {
	To, Recipient, Owner, Account string
	Until                         int64
	Digest                        string
	Consumed                      bool
}
type introStore struct {
	Notes   map[string]introduction
	Replies map[string]returnRoute
	Seen    map[string]int64
	Deny    map[string]map[string]bool
}

// Derived indexes become visible together with the durable snapshot.
func (d *nameDirectory) installInbox(x introStore) {
	d.inbox = x
	d.byRecipient = make(map[string][]string)
	for id, n := range x.Notes {
		d.byRecipient[n.Recipient] = append(d.byRecipient[n.Recipient], id)
	}
}
func (d *nameDirectory) loadInbox() error {
	path := filepath.Join(d.path, "requests.json")
	err := nameFile(path, &d.inbox)
	if os.IsNotExist(err) {
		d.inbox = introStore{map[string]introduction{}, map[string]returnRoute{}, map[string]int64{}, map[string]map[string]bool{}}
		return nil
	}
	if err != nil {
		return err
	}
	x := d.inbox
	if x.Notes == nil || x.Replies == nil || x.Seen == nil || x.Deny == nil {
		return errTrust
	}
	d.installInbox(x)
	return nil
}
func (d *nameDirectory) staged() introStore {
	x := introStore{map[string]introduction{}, map[string]returnRoute{}, map[string]int64{}, map[string]map[string]bool{}}
	now := d.now()
	for k, n := range d.inbox.Notes {
		if n.Until > now {
			x.Notes[k] = n
		}
	}
	for k, r := range d.inbox.Replies {
		if r.Until > now {
			x.Replies[k] = r
		}
	}
	for k, t := range d.inbox.Seen {
		if t > now {
			x.Seen[k] = t
		}
	}
	for k, list := range d.inbox.Deny {
		x.Deny[k] = map[string]bool{}
		for pub := range list {
			x.Deny[k][pub] = true
		}
	}
	return x
}
func (d *nameDirectory) store(x introStore) int {
	if err := writePrivateJSON(filepath.Join(d.path, "requests.json"), x); err != nil {
		return 503
	}
	d.installInbox(x)
	return 200
}
func (d *nameDirectory) allowed(n introduction) bool {
	if n.Kind == "reply" {
		return true
	}
	card := d.snapshot.Book.Cards[n.Target]
	return card.Revision == n.Revision && card.Account == n.Recipient && card.Home == n.To && card.Owner != n.Sender && (card.Mode == "public" || card.Mode == "requests" && n.Kind == "request")
}
func (d *nameDirectory) receive(n introduction) int {
	if !d.live() || n.To != d.self || !n.valid(d.trusted.current(), d.now()) || !d.allowed(n) {
		return 403
	}
	return d.deliver(n, false)
}

// A local sender and receiver share one staged copy and one durable write.
// For a remote delivery the sender must commit the route before forwarding.
func (d *nameDirectory) deliver(n introduction, local bool) int {
	key := n.Sender + "/" + n.ID
	if d.inbox.Seen[key] > d.now() {
		if local && n.Kind != "reply" {
			prior := d.inbox.Replies[n.ID]
			if prior.Consumed || prior.Digest != hash([]byte(n.message())) {
				return 409
			}
		}
		return 200
	}
	if d.inbox.Deny[n.Recipient][n.Sender] || d.inbox.Deny[n.Recipient][n.Account] {
		return 200
	}
	x := d.staged()
	if n.Kind == "reply" {
		r, ok := x.Replies[n.Target]
		if !ok || r.Consumed || r.Owner != n.Sender || r.Account != n.Recipient || r.To != n.From || r.Recipient != n.Account {
			return 403
		}
		// Retain the single-use decision until the signed request expires.
		// A sender retry (including after restart) cannot reopen the route.
		r.Consumed = true
		x.Replies[n.Target] = r
	}
	count, homeTotal, homeRecipient := 0, 0, 0
	for _, old := range x.Notes {
		if old.From == n.From {
			homeTotal++
			if old.Recipient == n.Recipient && old.Kind != "reply" {
				homeRecipient++
			}
		}
		if old.Recipient == n.Recipient {
			count++
			if n.Kind != "reply" && old.Kind != "reply" && (old.Sender == n.Sender || old.Account == n.Account) {
				return 409
			}
		}
	}
	if !local && (homeTotal >= 1000 || n.Kind != "reply" && homeRecipient >= 10) {
		d.peers.limited(n.From, d.now())
		return 429
	}
	if count >= 40 || len(x.Notes) >= 10000 || len(x.Seen) >= 50000 || !d.limit("received/"+n.Recipient, 30) {
		return 429
	}
	if _, exists := x.Notes[n.ID]; exists {
		return 409
	}
	if local && n.Kind != "reply" {
		if code := d.stageRoute(x, n); code != 200 {
			return code
		}
	}
	x.Notes[n.ID] = n
	x.Seen[key] = n.Until
	return d.store(x)
}
func (d *nameDirectory) authorizeSend(n introduction, account string) int {
	if d.peers.blocked(n.To, d.trusted.current().Nodes[n.To]) || n.From != d.self || n.Account != account || !n.valid(d.trusted.current(), d.now()) || !d.allowed(n) {
		return 403
	}
	if !d.limit("sent/"+account, 8) {
		return 429
	}
	if n.Kind == "reply" {
		prior, ok := d.inbox.Notes[n.Target]
		if !ok || prior.Kind == "reply" || prior.Until <= d.now() || prior.Recipient != account || prior.From != n.To || prior.Account != n.Recipient || d.snapshot.Book.Cards[prior.Target].Owner != n.Sender {
			return 403
		}
	}
	return 200
}

func (d *nameDirectory) prepare(n introduction, account string) int {
	if code := d.authorizeSend(n, account); code != 200 || n.Kind == "reply" {
		return code
	}
	x := d.staged()
	if code := d.stageRoute(x, n); code != 200 {
		return code
	}
	return d.store(x)
}

func (d *nameDirectory) stageRoute(x introStore, n introduction) int {
	if len(x.Replies) >= 20000 {
		return 429
	}
	route := returnRoute{
		To: n.To, Recipient: n.Recipient, Owner: d.snapshot.Book.Cards[n.Target].Owner,
		Account: n.Account, Until: n.Until, Digest: hash([]byte(n.message())),
	}
	if old, ok := x.Replies[n.ID]; ok && old != route {
		return 409
	}
	x.Replies[n.ID] = route
	return 200
}

type nameRequest struct {
	Action string       `json:"action"`
	Name   string       `json:"name"`
	Card   nameCard     `json:"card"`
	Note   introduction `json:"note"`
	ID     string       `json:"id"`
}

func (s *spool) namesAPI(w http.ResponseWriter, r *http.Request) {
	var in nameRequest
	if !nameJSON(w, r, &in) {
		return
	}
	s.mu.Lock()
	device := s.access.session(r, s.now().Unix())
	s.mu.Unlock()
	if device == "" {
		w.WriteHeader(401)
		return
	}
	d := s.names
	account := d.account(device)
	code, data := d.action(r, in, account)
	respond(w, code, data)
}
func (d *nameDirectory) action(r *http.Request, in nameRequest, account string) (int, any) {
	d.mu.Lock()
	p := d.trusted.current()
	if !d.limit("api/"+account, 120) {
		d.mu.Unlock()
		return 429, nil
	}
	switch in.Action {
	case "status":
		var mine *nameCard
		if name, ok := d.byAccount[account]; ok {
			c := d.snapshot.Book.Cards[name]
			mine = &c
		}
		notes := []introduction{}
		now := d.now()
		for _, id := range d.byRecipient[account] {
			if n := d.inbox.Notes[id]; n.Until > now {
				notes = append(notes, n)
			}
		}
		// Stable ordering avoids moving a different request under a user's tap.
		sort.Slice(notes, func(i, j int) bool {
			if notes[i].Until == notes[j].Until {
				return notes[i].ID < notes[j].ID
			}
			return notes[i].Until > notes[j].Until
		})
		data := map[string]any{"network": p.Network, "home": d.self, "account": account, "shared": d.shared, "federation": d.shared && p.Federation && d.live(), "live": d.live(), "mine": mine, "notes": notes}
		d.mu.Unlock()
		return 200, data
	case "dismiss", "block":
		defer d.mu.Unlock()
		x := d.staged()
		note, ok := x.Notes[in.ID]
		if !ok || note.Recipient != account {
			return 404, nil
		}
		if in.Action == "block" {
			if len(x.Deny[account]) >= 512 {
				return 429, nil
			}
			if x.Deny[account] == nil {
				x.Deny[account] = map[string]bool{}
			}
			x.Deny[account][note.Sender] = true
			x.Deny[account][note.Account] = true
			for k, n := range x.Notes {
				if n.Recipient == account && (n.Sender == note.Sender || n.Account == note.Account) {
					delete(x.Notes, k)
				}
			}
		}
		delete(x.Notes, in.ID)
		return d.store(x), nil
	}
	if !d.live() {
		d.mu.Unlock()
		return 503, nil
	}
	switch in.Action {
	case "lookup":
		c, ok := d.snapshot.Book.Cards[in.Name]
		if !d.limit("lookup/"+account, 30) {
			d.mu.Unlock()
			return 429, nil
		}
		origin := p.Nodes[c.Home]
		d.mu.Unlock()
		if !ok || c.Mode == "closed" || origin == "" || d.peers.blocked(c.Home, origin) {
			return 404, nil
		}
		if c.Home == d.self {
			return 200, c
		}
		// This display hint is separate from the signed card. Routing uses the
		// pinned node ID and the current policy, never a URL from a client.
		return 200, struct {
			nameCard
			HomeOrigin string `json:"homeOrigin"`
		}{c, origin}
	case "claim":
		c := in.Card
		if c.Home != d.self || c.Account != account || !c.valid(p.Network) {
			d.mu.Unlock()
			return 400, nil
		}
		if !d.limit("change/"+account, 6) {
			d.mu.Unlock()
			return 429, nil
		}
		if d.writer() {
			code := d.register(c)
			d.mu.Unlock()
			return code, nil
		}
		d.mu.Unlock()
		code := d.forward(r.Context(), p.Primary, "claim", account, c)
		if code == 200 {
			if err := d.sync(r.Context()); err != nil {
				return 503, nil
			}
			d.mu.Lock()
			actual := d.snapshot.Book.Cards[c.Name]
			d.mu.Unlock()
			if actual != c {
				return 503, nil
			}
		}
		return code, nil
	case "send":
		n := in.Note
		if n.To == d.self {
			defer d.mu.Unlock()
			if code := d.authorizeSend(n, account); code != 200 {
				return code, nil
			}
			return d.deliver(n, true), nil
		}
		code := d.prepare(n, account)
		d.mu.Unlock()
		if code != 200 {
			return code, nil
		}
		return d.forward(r.Context(), n.To, "send", account, n), nil
	}
	d.mu.Unlock()
	return 400, nil
}
