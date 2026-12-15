// Command relay is a single-instance opaque-envelope spool for development.
// Run one process per private directory. Use only synthetic data during this milestone.
package main

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"example.org/messenger/relay/push"
	"flag"
	"fmt"
	"io"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"sync"
	"syscall"
	"time"
)

const maxBytes = 65536
const lifetime = 7 * 24 * time.Hour

var validID = regexp.MustCompile("^[0-9a-f]{32}$")

type record struct {
	ID     string
	Bytes  []byte
	Digest string
	Until  int64
}
type slot struct {
	ReadID, WriteID       string
	Pair                  *pairInfo `json:",omitempty"`
	Reader, Writer, Owner string    // token hashes only
	Messages              []record
}
type spool struct {
	push                                     *notifications
	signals                                  map[string]*wakeSignal
	operators                                []operator
	names                                    *nameDirectory
	budget                                   *mediaBudget
	separateAdmin, tlsEnabled, cleanupFailed bool
	access                                   *admission
	invites                                  bool
	mu                                       sync.Mutex
	slots                                    map[string]*slot
	file, admin, publicURL                   string
	now                                      func() time.Time
}

func token() string {
	var b [32]byte
	if _, err := rand.Read(b[:]); err != nil {
		panic(err)
	}
	return base64.RawURLEncoding.EncodeToString(b[:])
}
func hash(data []byte) string { d := sha256.Sum256(data); return hex.EncodeToString(d[:]) }
func openSpool(dir, admin string) (*spool, error) {
	if len(admin) < 32 {
		return nil, errors.New("set RELAY_ADMIN to a private random token of at least 32 characters")
	}
	if err := os.MkdirAll(dir, 0700); err != nil {
		return nil, err
	}
	s := &spool{slots: make(map[string]*slot), file: filepath.Join(dir, "spool.json"), admin: hash([]byte(admin)), now: time.Now}
	data, err := os.ReadFile(s.file)
	if errors.Is(err, os.ErrNotExist) {
		return s, nil
	}
	if err != nil {
		return nil, err
	}
	if err = json.Unmarshal(data, &s.slots); err != nil || s.slots == nil {
		return nil, errors.New("invalid data file")
	}
	return s, nil
}

// Atomic full snapshots bound the complexity of this tiny development store.
// Stage mutations in a copy so a failed write cannot expose uncommitted changes.
func (s *spool) commit(id string, change *slot) error {
	return s.commitMany(map[string]*slot{id: change})
}
func (s *spool) commitMany(changes map[string]*slot) error {
	next := make(map[string]*slot, len(s.slots)+1)
	for key, value := range s.slots {
		next[key] = value
	}
	for id, change := range changes {
		if change == nil {
			delete(next, id)
		} else {
			next[id] = change
		}
	}
	f, err := os.CreateTemp(filepath.Dir(s.file), ".pending-*")
	if err != nil {
		return err
	}
	defer os.Remove(f.Name())
	err = json.NewEncoder(f).Encode(next)
	if err == nil {
		err = f.Sync()
	}
	if e := f.Close(); err == nil {
		err = e
	}
	if err == nil {
		err = os.Rename(f.Name(), s.file)
	}
	if err == nil {
		s.slots = next
	}
	return err
}
func (s *spool) purgeLocked() error {
	now := s.now().Unix()
	changes := map[string]*slot{}
	for id, box := range s.slots {
		if _, removed := changes[id]; removed {
			continue
		}
		if box.Pair != nil && box.Pair.Claim == "" && box.Pair.Expiry <= now {
			changes[id] = nil
			changes[box.Pair.Other] = nil
			continue
		}
		// Both halves of a managed pair contain the two device IDs. Only
		// permanent revocation removes queues. A suspension is reversible.
		if s.access != nil && (s.access.Devices[box.ReadID].State == "revoked" || s.access.Devices[box.WriteID].State == "revoked") {
			changes[id] = nil
			continue
		}
		for i, e := range box.Messages {
			if e.Until > now {
				continue
			}
			clone := *box
			clone.Messages = append([]record(nil), box.Messages[:i]...)
			for _, live := range box.Messages[i+1:] {
				if live.Until > now {
					clone.Messages = append(clone.Messages, live)
				}
			}
			changes[id] = &clone
			break
		}
	}
	if len(changes) > 0 {
		return s.commitMany(changes)
	}
	return nil
}

func (s *spool) maintenance() error {
	s.mu.Lock()
	defer s.mu.Unlock()
	err := s.purgeLocked()
	if s.access != nil {
		s.access.cleanup(s.now().Unix())
		if failure := s.expirePush(s.now().Unix()); failure != nil {
			err = failure
		}
		if _, failure := s.mediaUsage(true); failure != nil {
			err = failure
		}
	}
	s.cleanupFailed = err != nil
	return err
}
func (s *spool) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	if r.Method == "GET" && r.URL.Path == "/healthz" {
		w.WriteHeader(204)
		return
	}
	if s.access != nil {
		if s.names != nil {
			if strings.HasPrefix(r.URL.Path, "/directory/v1/") {
				s.names.public(w, r)
				return
			}
			if r.URL.Path == "/v3/names" {
				s.namesAPI(w, r)
				return
			}
		}
		if s.separateAdmin && adminRoute(r.URL.Path) {
			http.NotFound(w, r)
			return
		}
		if (r.Method == "HEAD" || r.Method == "GET") && (r.URL.Path == "/admin" || r.URL.Path == "/" || r.URL.Path == "/ui") {
			dest := "/ui/"
			if r.URL.Path == "/admin" {
				dest += "admin.html"
			}
			http.Redirect(w, r, dest, 303)
			return
		}
		if r.URL.Path == "/v3/capabilities" {
			s.describe(w, r)
			return
		}
		if r.URL.Path == "/v3/push" {
			s.pushAPI(w, r)
			return
		}
		if r.URL.Path == "/v3/wait" {
			s.waitForChange(w, r)
			return
		}
		if strings.HasPrefix(r.URL.Path, "/v3/media/") {
			s.media(w, r)
			return
		}
		if serveAssets(w, r) {
			return
		}
		if r.URL.Path == "/v3/admin" {
			s.administer(w, r)
			return
		}
		if strings.HasPrefix(r.URL.Path, "/v3/") {
			s.control(w, r)
			return
		}
	}
	raw, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
	if !ok || raw == "" || len(r.Header.Values("Authorization")) != 1 || len(r.Header.Values("X-Slot")) > 1 || r.URL.RawQuery != "" {
		w.WriteHeader(401)
		return
	}
	digest := hash([]byte(raw))
	matches := func(key string) bool { return subtle.ConstantTimeCompare([]byte(key), []byte(digest)) == 1 }
	s.mu.Lock()
	defer s.mu.Unlock()
	fail := func() { http.Error(w, "storage unavailable", 503) }
	device := ""
	if s.access != nil {
		device = s.access.session(r, s.now().Unix())
		if device == "" {
			w.WriteHeader(401)
			return
		}
	}
	if s.invites && r.Method == "POST" && (r.URL.Path == "/v2/invite" || r.URL.Path == "/v2/join" || r.URL.Path == "/v2/cancel" || r.URL.Path == "/v2/invitation-status") {
		if device != "" {
			digest = device
		}
		s.pair(w, r, raw, digest)
		return
	}
	if r.Method == "POST" && r.URL.Path == "/v1/slots" {
		if s.access != nil || !matches(s.admin) {
			w.WriteHeader(403)
			return
		}
		if len(s.slots) >= s.capacity() {
			w.WriteHeader(429)
			return
		}
		read, write, revoke := token(), token(), token()
		slotID := hash([]byte(token()))[:32]
		box := &slot{Reader: hash([]byte(read)), Writer: hash([]byte(write)), Owner: hash([]byte(revoke))}
		if s.commit(slotID, box) != nil {
			fail()
			return
		}
		w.Header().Set("Content-Type", "application/json")
		w.WriteHeader(201)
		json.NewEncoder(w).Encode(map[string]string{"slot": slotID, "read": read, "write": write, "revoke": revoke})
		return
	}
	slotID := r.Header.Get("X-Slot")
	box := s.slots[slotID]
	if box == nil {
		w.WriteHeader(403)
		return
	}
	var auth string
	id := strings.TrimPrefix(r.URL.Path, "/v1/envelopes/")
	switch {
	case r.Method == "POST" && r.URL.Path == "/v1/revoke":
		auth = box.Owner
	case r.Method == "GET" && r.URL.Path == "/v1/envelopes":
		auth = box.Reader
	case r.Method == "POST" && r.URL.Path == "/v1/ack":
		auth = box.Reader
	case r.Method == "PUT" && strings.HasPrefix(r.URL.Path, "/v1/envelopes/") && validID.MatchString(id):
		auth = box.Writer
	default:
		w.WriteHeader(404)
		return
	}
	if device != "" {
		required := box.ReadID
		if r.Method == "PUT" {
			required = box.WriteID
		}
		if required != device {
			w.WriteHeader(403)
			return
		}
	}
	if !matches(auth) {
		w.WriteHeader(403)
		return
	}
	// An authenticated idle poll does not need to scan every mailbox.
	// The minute timer still collects expired invitations and revoked pairs.
	if r.Method == "GET" && len(box.Messages) == 0 && box.ReadID != "" && box.WriteID != "" &&
		s.access != nil && s.access.Devices[box.WriteID].State != "revoked" {
		w.WriteHeader(204)
		return
	}
	// Validate the writer before accepting bytes. Release the lock while reading,
	// then recheck the slot to handle concurrent revocation.
	var body []byte
	if r.Method == "PUT" {
		s.mu.Unlock()
		var err error
		body, err = io.ReadAll(http.MaxBytesReader(w, r.Body, maxBytes))
		s.mu.Lock()
		if device != "" && s.access.session(r, s.now().Unix()) != device {
			w.WriteHeader(401)
			return
		}
		if s.slots[slotID] == nil || !matches(s.slots[slotID].Writer) {
			w.WriteHeader(403)
			return
		}
		if err != nil {
			w.WriteHeader(413)
			return
		}
		if len(body) == 0 {
			w.WriteHeader(400)
			return
		}
	}
	if s.purgeLocked() != nil {
		fail()
		return
	}
	if s.slots[slotID] == nil {
		w.WriteHeader(410)
		return
	}
	clone := *s.slots[slotID]
	messages := clone.Messages
	switch {
	case r.URL.Path == "/v1/revoke":
		if s.commit(slotID, nil) != nil {
			fail()
			return
		}
		w.WriteHeader(204)
	case r.Method == "PUT":
		h := hash(body)
		for _, e := range messages {
			if e.ID == id {
				if e.Digest != h {
					w.WriteHeader(409)
				} else {
					w.WriteHeader(204)
				}
				return
			}
		}
		// Retain the newest retry markers separately from the live queue.
		if s.invites && len(messages) >= 256 {
			kept := make([]record, 0, len(messages))
			for i, e := range messages {
				if len(e.Bytes) > 0 || i >= len(messages)-128 {
					kept = append(kept, e)
				}
			}
			messages = kept
		}
		if (!s.invites && len(messages) >= 32) || len(messages) >= 256 {
			w.WriteHeader(429)
			return
		}
		ttl := lifetime
		if s.access != nil {
			ttl = time.Duration(s.access.Policy.Hours) * time.Hour
		}
		clone.Messages = append(messages, record{ID: id, Bytes: body, Digest: h, Until: s.now().Add(ttl).Unix()})
		if s.commit(slotID, &clone) != nil {
			fail()
			return
		}
		s.signal(clone.ReadID)
		s.queueHint(clone.ReadID)
		w.WriteHeader(201)
	case r.Method == "GET":
		for _, e := range messages {
			if len(e.Bytes) > 0 {
				w.Header().Set("X-Envelope-ID", e.ID)
				w.Header().Set("Content-Type", "application/octet-stream")
				w.Write(e.Bytes)
				return
			}
		}
		w.WriteHeader(204)
	default:
		ack := r.Header.Get("X-Envelope-ID")
		if !validID.MatchString(ack) || len(r.Header.Values("X-Envelope-ID")) != 1 {
			w.WriteHeader(400)
			return
		}
		for i, e := range messages {
			if e.ID == ack && len(e.Bytes) > 0 {
				clone.Messages = append([]record(nil), messages...)
				clone.Messages[i].Bytes = nil // Retain a bounded retry marker through expiry.
				if s.commit(slotID, &clone) != nil {
					fail()
					return
				}
				break
			}
		}
		w.WriteHeader(204)
	}
}

// These local files have a single writer. An advisory lock is released on
// process exit, including after a crash. Never share them across hosts.
func lockRelay(path string) (*os.File, error) {
	if err := os.MkdirAll(path, 0700); err != nil {
		return nil, err
	}
	f, err := os.OpenFile(filepath.Join(path, ".relay.lock"), os.O_CREATE|os.O_RDWR, 0600)
	if err != nil {
		return nil, err
	}
	if err = syscall.Flock(int(f.Fd()), syscall.LOCK_EX|syscall.LOCK_NB); err != nil {
		f.Close()
		return nil, fmt.Errorf("cannot acquire exclusive relay data lock: %w", err)
	}
	return f, nil
}

func main() {
	if len(os.Args) > 1 && os.Args[1] == "push" {
		flags := flag.NewFlagSet("push", flag.ExitOnError)
		config := flags.String("config", "", "private gateway configuration")
		bind := flags.String("listen", "127.0.0.1:8792", "private gateway address")
		flags.Parse(os.Args[2:])
		if err := push.Serve(*config, *bind); err != nil {
			log.Fatal(err)
		}
		return
	}
	if len(os.Args) > 1 && os.Args[1] == "directory" {
		if err := directoryCLI(os.Args[2:]); err != nil {
			log.Fatal(err)
		}
		return
	}
	namePolicy := flag.String("directory", "", "signed public directory policy (default local to this service)")
	nameSecret := flag.String("directory-key", "", "private directory node key")
	nameRestore := flag.String("directory-import", "", "restore a signed directory snapshot into a new installation")
	addr := flag.String("listen", "127.0.0.1:8787", "HTTP address, local development only")
	dir := flag.String("data", "data", "exclusive spool directory")
	invites := flag.Bool("invites", false, "enable local mobile invitation service")
	managed := flag.Bool("managed", false, "enable authenticated devices and enrollment")
	name := flag.String("name", "Sprigs", "initial relay label")
	methods := flag.String("registration", "invite", "initial comma separated enrollment methods")
	cert := flag.String("cert", "", "TLS certificate chain")
	key := flag.String("key", "", "TLS private key")
	operatorList := flag.String("operators", "", "private JSON file of named console operators, requires -admin-listen")
	operatorFile := flag.String("operator-file", "", "private operator token file, generated for a fresh managed relay")
	monthlyMedia := flag.Int64("monthly-media-mib", 0, "cap attachment downloads per UTC month in MiB, 0 disables")
	publicURL := flag.String("public-url", "", "optional client-facing HTTPS origin for sharing invitations")
	adminAddr := flag.String("admin-listen", "", "move management to a separate 127.0.0.1:port listener")
	pushConfig := flag.String("push-config", "", "optional private wake provider configuration")
	flag.Parse()
	if !*managed && *pushConfig != "" {
		log.Fatal("-push-config requires -managed")
	}
	if !*managed && (*namePolicy != "" || *nameSecret != "" || *nameRestore != "") {
		log.Fatal("directory requires managed mode")
	}
	if *adminAddr != "" && (!*managed || !strings.HasPrefix(*adminAddr, "127.0.0.1:")) {
		log.Fatal("use -managed and a 127.0.0.1:port for the management listener")
	}
	if *publicURL != "" && (!*managed || !validPublicURL(*publicURL)) {
		log.Fatal("use -managed and an HTTPS origin such as https://relay.example.org for -public-url")
	}
	if *operatorList != "" && *adminAddr == "" {
		log.Fatal("-operators requires -admin-listen")
	}
	if *operatorFile != "" && !*managed {
		log.Fatal("-operator-file requires -managed")
	}
	if (*managed || *invites) && !strings.HasPrefix(*addr, "127.0.0.1:") && (!*managed || *cert == "" || *key == "") {
		log.Fatal("remote enrollment requires managed mode and TLS")
	}
	storageLock, err := lockRelay(*dir)
	if err != nil {
		log.Fatal(err)
	}
	defer storageLock.Close()
	credential, err := operatorCredential(*operatorFile, *dir)
	if err != nil {
		log.Fatal(err)
	}
	s, err := openSpool(*dir, credential)
	if err != nil {
		log.Fatal(err)
	}
	s.operators, err = loadOperators(*operatorList, s.admin)
	if err != nil {
		log.Fatal(err)
	}
	s.invites = *invites
	if *monthlyMedia != 0 && !*managed {
		log.Fatal("-monthly-media-mib requires -managed")
	}
	s.budget, err = openBudget(*dir, *monthlyMedia)
	if err != nil {
		log.Fatal(err)
	}
	s.publicURL = *publicURL
	s.separateAdmin = *adminAddr != ""
	s.tlsEnabled = *cert != "" && *key != ""
	if *managed {
		s.names, err = openNames(*dir, *namePolicy, *nameSecret, *nameRestore)
		if err != nil {
			log.Fatal(err)
		}
		go s.names.background()
		if err := s.manage(*name, *methods); err != nil {
			log.Fatal(err)
		}
	}
	if *pushConfig != "" {
		g, err := push.Open(*pushConfig)
		if err != nil {
			log.Fatal(err)
		}
		s.enablePush(g, context.Background())
	}
	if s.separateAdmin {
		go func() {
			server := http.Server{Addr: *adminAddr, Handler: http.HandlerFunc(s.managementOnly), ReadHeaderTimeout: 5 * time.Second, ReadTimeout: 10 * time.Second, WriteTimeout: 20 * time.Second, IdleTimeout: 30 * time.Second, MaxHeaderBytes: 8192}
			log.Fatal(server.ListenAndServe())
		}()
	}
	go func() {
		for range time.Tick(time.Minute) {
			if err := s.maintenance(); err != nil {
				log.Print("cannot purge expired records")
			}
		}
	}()
	server := http.Server{Addr: *addr, Handler: s, ReadTimeout: 10 * time.Second, WriteTimeout: 20 * time.Second, IdleTimeout: 30 * time.Second, MaxHeaderBytes: 8192}
	server.ReadHeaderTimeout = 5 * time.Second
	fmt.Println("development relay", *addr)
	if *managed {
		prefix := "http://"
		if s.tlsEnabled {
			prefix = "https://"
		}
		if s.separateAdmin {
			fmt.Println("Operator console", "http://"+*adminAddr+"/admin")
		} else {
			fmt.Println("Operator console", prefix+*addr+"/admin")
		}
	}
	if *cert != "" || *key != "" {
		log.Fatal(server.ListenAndServeTLS(*cert, *key))
	}
	log.Fatal(server.ListenAndServe())
}
