package main

import (
	"crypto/ecdsa"
	"crypto/ed25519"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/x509"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func offlineKey(t *testing.T) ed25519.PrivateKey {
	t.Helper()
	_, k, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	return k
}
func signedRoot(p delegation, keys ...ed25519.PrivateKey) mandate {
	m := mandate{p, map[string]string{}}
	for _, k := range keys {
		m.Signatures[publicName(k)] = nameSign(k, "root", p)
	}
	return m
}
func TestDirectoryQuorumAndRollback(t *testing.T) {
	a, b, c, newRoot, node := offlineKey(t), offlineKey(t), offlineKey(t), offlineKey(t), offlineKey(t)
	pub := publicName(node)
	policy := delegation{Network: token(), Version: 1, Expires: time.Now().Unix() + 10000, Roots: []string{publicName(a), publicName(b), publicName(c)}, Threshold: 2, Primary: pub, Nodes: map[string]string{pub: "https://first.example"}}
	first := trustChain{signedRoot(policy, a, b)}
	if first.check(nil) != nil {
		t.Fatal("valid initial quorum")
	}
	next := policy
	next.Previous = policy.id()
	next.Version = 2
	next.Nodes = map[string]string{pub: "https://other.example"}
	next.Roots = []string{publicName(newRoot)}
	next.Threshold = 1
	good := trustChain{first[0], signedRoot(next, a, c, newRoot)}
	if good.check(first) != nil {
		t.Fatal("authorized custodian and address change rejected")
	}
	if first.check(good) == nil {
		t.Fatal("root rollback")
	}
	for _, keys := range [][]ed25519.PrivateKey{{a, b}, {a, newRoot}, {newRoot}, {a, a, newRoot}} {
		candidate := trustChain{first[0], signedRoot(next, keys...)}
		if candidate.check(first) == nil {
			t.Fatal("accepted missing old or new quorum")
		}
	}
	bad := next
	bad.Network = token()
	if (trustChain{first[0], signedRoot(bad, a, b, newRoot)}).check(first) == nil {
		t.Fatal("namespace changed")
	}
	next.Version = 3
	if (trustChain{first[0], signedRoot(next, a, b, newRoot)}).check(first) == nil {
		t.Fatal("version gap")
	}
	for _, origin := range []string{"http://public.example", "https://user@domain.test", "https://first.example/path", "https://first.example?q=1", "https://first.example#link"} {
		p := policy
		p.Nodes = map[string]string{pub: origin}
		if p.valid() {
			t.Fatal("unsafe endpoint", origin)
		}
	}
}
func makeNameCard(t *testing.T, d *nameDirectory, device, name string) (nameCard, *ecdsa.PrivateKey) {
	t.Helper()
	k, e := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if e != nil {
		t.Fatal(e)
	}
	pub, e := x509.MarshalPKIXPublicKey(&k.PublicKey)
	if e != nil {
		t.Fatal(e)
	}
	box, e := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if e != nil {
		t.Fatal(e)
	}
	b, e := box.ECDH()
	if e != nil {
		t.Fatal(e)
	}
	card := nameCard{Network: d.trusted.current().Network, Name: name, Home: d.self, Account: d.account(device), Owner: name64.EncodeToString(pub), Box: name64.EncodeToString(b.PublicKey().Bytes()), Mode: "public", Revision: 1}
	card.Proof = signName(t, k, card.message())
	return card, k
}
func signName(t *testing.T, k *ecdsa.PrivateKey, text string) string {
	t.Helper()
	digest := sha256.Sum256([]byte(text))
	sig, e := ecdsa.SignASN1(rand.Reader, k, digest[:])
	if e != nil {
		t.Fatal(e)
	}
	return name64.EncodeToString(sig)
}
func TestDirectoryOwnershipAndSnapshot(t *testing.T) {
	path := t.TempDir()
	d, e := openNames(path, "", "", "")
	if e != nil {
		t.Fatal(e)
	}
	first, key := makeNameCard(t, d, "one", "petra")
	for _, invalid := range []string{"Petra", "petrа", "petra.org", "a@b", "admin", "hello/", "__ok", "éric", "h1", "1234", strings.Repeat("x", 25)} {
		if validName(invalid) {
			t.Fatal(invalid)
		}
	}
	tampered := first
	tampered.Mode = "closed"
	if d.register(tampered) != 400 {
		t.Fatal("signature ignored")
	}
	if d.register(first) != 200 || d.register(first) != 200 {
		t.Fatal("idempotent claim")
	}
	prev := d.snapshot
	other, _ := makeNameCard(t, d, "two", "petra")
	if d.register(other) != 409 {
		t.Fatal("claim collision")
	}
	duplicate, _ := makeNameCard(t, d, "one", "second")
	if d.register(duplicate) != 409 {
		t.Fatal("account registered twice")
	}
	rekey := first
	rekey.Box = other.Box
	rekey.Revision++
	rekey.Proof = signName(t, key, rekey.message())
	if d.register(rekey) != 409 {
		t.Fatal("receiving key changed through a policy update")
	}
	changed := prev
	changed.Book.Sequence++
	changed.Book.Cards = map[string]nameCard{rekey.Name: rekey}
	if changed.follows(prev) {
		t.Fatal("mirror accepted a new receiving key")
	}
	change := first
	change.Mode = "closed"
	change.Revision++
	change.Proof = signName(t, key, change.message())
	if d.register(change) != 200 || d.register(first) != 409 {
		t.Fatal("unsafe update")
	}
	latest := d.snapshot
	if !latest.follows(prev) || prev.follows(latest) {
		t.Fatal("sequence check failed")
	}
	d.shared = true
	if d.acceptSnapshot(prev) == nil {
		t.Fatal("old checkpoint accepted")
	}
	tamper := latest
	tamper.Book.Sequence++
	if tamper.validate(d.trusted) == nil {
		t.Fatal("forged sequence")
	}
	tamper.Book.Cards = map[string]nameCard{"petra": other}
	tamper.Signature = nameSign(d.key, "book", tamper.Book)
	if tamper.follows(latest) {
		t.Fatal("higher revision replaced a pinned owner")
	}
	saved, err := openNames(path, "", "", "")
	if err != nil || saved.snapshot.digest() != latest.digest() {
		t.Fatal("persistence", err)
	}
	now := latest.Book.Until
	saved.now = func() int64 { return now }
	if saved.live() {
		t.Fatal("expired snapshot")
	}
	if code, _ := saved.action(nil, nameRequest{Action: "lookup", Name: first.Name}, "other"); code != 503 {
		t.Fatal("stale lookup")
	}
	if err = saved.renew(); err != nil || !saved.live() {
		t.Fatal("writer failed to refresh")
	}
	if code, _ := saved.action(nil, nameRequest{Action: "lookup", Name: first.Name}, "other"); code != 404 {
		t.Fatal("closed inbox appeared")
	}
	if err = os.WriteFile(filepath.Join(path, "names", "snapshot.json"), []byte("{}"), 0600); err != nil {
		t.Fatal(err)
	}
	if _, err = openNames(path, "", "", ""); err == nil {
		t.Fatal("corrupt state was reset")
	}
}
func TestSingleReplySurvivesRetryAndRestart(t *testing.T) {
	path := t.TempDir()
	d, err := openNames(path, "", "", "")
	if err != nil {
		t.Fatal(err)
	}
	recipient, dest := makeNameCard(t, d, "one", "petra")
	sender, src := makeNameCard(t, d, "two", "alex")
	if d.register(recipient) != 200 {
		t.Fatal("register")
	}
	first := introduction{Network: recipient.Network, ID: id, Kind: "request", From: d.self, Account: sender.Account, To: d.self, Recipient: recipient.Account, Target: recipient.Name, Revision: 1, Sender: sender.Owner, Key: sender.Box, ReturnKey: sender.Box, Until: d.now() + 100, Content: token()}
	first.Proof = signName(t, src, first.message())
	if d.prepare(first, first.Account) != 200 || d.prepare(first, first.Account) != 200 || d.receive(first) != 200 {
		t.Fatal("request retry")
	}
	other := first
	other.Content = token()
	other.Proof = signName(t, src, other.message())
	if d.prepare(other, other.Account) != 409 {
		t.Fatal("ID reused for different content")
	}
	reply := introduction{Network: first.Network, ID: "1123456789abcdef0123456789abcdef", Kind: "reply", From: d.self, Account: first.Recipient, To: d.self, Recipient: first.Account, Target: id, Sender: recipient.Owner, Key: recipient.Box, ReturnKey: recipient.Box, Until: d.now() + 200, Content: token()}
	reply.Proof = signName(t, dest, reply.message())
	if d.prepare(reply, reply.Account) != 200 || d.receive(reply) != 200 || d.receive(reply) != 200 {
		t.Fatal("reply retry")
	}
	if code, _ := d.action(nil, nameRequest{Action: "dismiss", ID: reply.ID}, sender.Account); code != 200 {
		t.Fatal("dismiss")
	}
	d, err = openNames(path, "", "", "")
	if err != nil {
		t.Fatal(err)
	}
	if d.prepare(first, first.Account) != 409 {
		t.Fatal("reopened spent reply")
	}
	if code, _ := d.action(nil, nameRequest{Action: "send", Note: first}, first.Account); code != 409 {
		t.Fatal("local retry accepted after the route was consumed")
	}
	if d.receive(reply) != 200 || len(d.inbox.Notes) != 1 {
		t.Fatal("dismissed reply returned")
	}
	reply.ID = "2123456789abcdef0123456789abcdef"
	reply.Proof = signName(t, dest, reply.message())
	if d.receive(reply) != 403 {
		t.Fatal("second reply accepted")
	}
	d.now = func() int64 { return first.Until }
	if len(d.staged().Replies) != 0 {
		t.Fatal("expired receipt retained")
	}
}

func TestDirectoryMessageGuards(t *testing.T) {
	d, e := openNames(t.TempDir(), "", "", "")
	if e != nil {
		t.Fatal(e)
	}
	recipient, _ := makeNameCard(t, d, "one", "petra")
	sender, key := makeNameCard(t, d, "two", "alex")
	if d.register(recipient) != 200 {
		t.Fatal("register")
	}
	n := introduction{Network: recipient.Network, ID: id, Kind: "message", From: d.self, Account: sender.Account, To: d.self, Recipient: recipient.Account, Target: recipient.Name, Revision: recipient.Revision, Sender: sender.Owner, Key: sender.Box, ReturnKey: sender.Box, Until: d.now() + 100, Content: token()}
	n.Proof = signName(t, key, n.message())
	bad := n
	bad.Content = token()
	if d.receive(bad) != 403 || d.prepare(n, "other") != 403 {
		t.Fatal("invalid note admitted")
	}
	if d.prepare(n, n.Account) != 200 || d.receive(n) != 200 || d.receive(n) != 200 || len(d.inbox.Notes) != 1 {
		t.Fatal("retry")
	}
	if code, _ := d.action(nil, nameRequest{Action: "dismiss", ID: n.ID}, "wrong"); code != 404 {
		t.Fatal("dismissed a different user's note")
	}
	if code, _ := d.action(nil, nameRequest{Action: "dismiss", ID: n.ID}, n.Recipient); code != 200 {
		t.Fatal("dismiss")
	}
	if d.receive(n) != 200 || len(d.inbox.Notes) != 0 {
		t.Fatal("dismissed message replayed")
	}
	bad = n
	bad.Kind = "reply"
	bad.Target = id
	bad.Revision = 0
	bad.Proof = signName(t, key, bad.message())
	bad.ID = "1123456789abcdef0123456789abcdef"
	bad.Proof = signName(t, key, bad.message())
	if d.receive(bad) != 403 {
		t.Fatal("unsolicited reply")
	}
	d.now = func() int64 { return n.Until }
	if d.receive(n) != 403 {
		t.Fatal("expired note reappeared")
	}
	d.shared = true
	req := httptest.NewRequest("GET", "/directory/v1/snapshot", nil)
	req.Header.Set("If-None-Match", `"`+d.snapshot.Signature+`"`)
	rr := httptest.NewRecorder()
	d.public(rr, req)
	if rr.Code != 304 || rr.Body.Len() != 0 {
		t.Fatal("unchanged snapshot transferred twice")
	}
}
func TestDirectoryConcurrentClaims(t *testing.T) {
	d, e := openNames(t.TempDir(), "", "", "")
	if e != nil {
		t.Fatal(e)
	}
	start := make(chan struct{})
	result := make(chan int, 8)
	for i := 0; i < 8; i++ {
		card, _ := makeNameCard(t, d, token(), "petra")
		go func() {
			<-start
			code, _ := d.action(nil, nameRequest{Action: "claim", Card: card}, card.Account)
			result <- code
		}()
	}
	close(start)
	wins := 0
	for i := 0; i < 8; i++ {
		switch code := <-result; code {
		case 200:
			wins++
		case 409:
		default:
			t.Fatal(code)
		}
	}
	if wins != 1 {
		t.Fatal(wins, "successful claims")
	}
}

func TestRelaySingleWriter(t *testing.T) {
	dir := t.TempDir()
	lock, err := lockRelay(dir)
	if err != nil {
		t.Fatal(err)
	}
	if second, err := lockRelay(dir); err == nil {
		second.Close()
		t.Fatal("second writer")
	}
	if err = lock.Close(); err != nil {
		t.Fatal(err)
	}
	next, err := lockRelay(dir)
	if err != nil {
		t.Fatal(err)
	}
	next.Close()
}

func TestLocalSendCommitsOnlyOnDelivery(t *testing.T) {
	path := t.TempDir()
	d, err := openNames(path, "", "", "")
	if err != nil {
		t.Fatal(err)
	}
	target, _ := makeNameCard(t, d, "one", "pat")
	from, key := makeNameCard(t, d, "two", "petra")
	if d.register(target) != 200 {
		t.Fatal("registration")
	}
	n := introduction{Network: target.Network, ID: id, Kind: "request", From: d.self, Account: from.Account, To: d.self, Recipient: target.Account, Target: target.Name, Revision: 1, Sender: from.Owner, Key: from.Box, ReturnKey: from.Box, Until: d.now() + 100, Content: token()}
	send := func(note introduction, want int) {
		t.Helper()
		code, _ := d.action(nil, nameRequest{Action: "send", Note: note}, from.Account)
		if code != want {
			t.Fatalf("send returned %d, want %d", code, want)
		}
	}
	n.Proof = signName(t, key, n.message())
	send(n, 200)
	send(n, 200)
	second := n
	second.ID = "1123456789abcdef0123456789abcdef"
	second.Proof = signName(t, key, second.message())
	send(second, 409)
	d, err = openNames(path, "", "", "")
	if err != nil {
		t.Fatal(err)
	}
	if len(d.inbox.Replies) != 1 || len(d.inbox.Notes) != 1 || d.inbox.Notes[n.ID] != n {
		t.Fatal("failed send left an orphaned route or lost the first note")
	}
	checkStatus := func(account string, want int) {
		t.Helper()
		code, value := d.action(nil, nameRequest{Action: "status"}, account)
		status := value.(map[string]any)
		if code != 200 || len(status["notes"].([]introduction)) != want {
			t.Fatal("incorrect recipient index")
		}
		if account == target.Account && *status["mine"].(*nameCard) != target {
			t.Fatal("missing card")
		}
	}
	checkStatus(target.Account, 1)
	checkStatus(from.Account, 0)
	d.path = filepath.Join(path, "missing")
	if code, _ := d.action(nil, nameRequest{Action: "dismiss", ID: n.ID}, target.Account); code != 503 {
		t.Fatal("expected storage failure")
	}
	checkStatus(target.Account, 1)
	d.path = path
	if code, _ := d.action(nil, nameRequest{Action: "dismiss", ID: n.ID}, target.Account); code != 200 {
		t.Fatal("dismiss")
	}
	checkStatus(target.Account, 0)
}
