// Command relay is a single-instance opaque-envelope spool for development.
// Run one process per private directory. Use only synthetic data during this milestone.
package main

import (
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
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
	Pair                  *pairInfo `json:",omitempty"`
	Reader, Writer, Owner string    // token hashes only
	Messages              []record
}
type spool struct {
	invites     bool
	mu          sync.Mutex
	slots       map[string]*slot
	file, admin string
	now         func() time.Time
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
	for key, v := range s.slots {
		if s.slots[key] == nil { // An expired pair may have removed this slot already.
			continue
		}
		if v.Pair != nil && v.Pair.Claim == "" && v.Pair.Expiry <= now {
			if err := s.commitMany(map[string]*slot{key: nil, v.Pair.Other: nil}); err != nil {
				return err
			}
			continue
		}
		live := make([]record, 0, len(v.Messages))
		for _, e := range v.Messages {
			if e.Until > now {
				live = append(live, e)
			}
		}
		if len(live) != len(v.Messages) {
			clone := *v
			clone.Messages = live
			if err := s.commit(key, &clone); err != nil {
				return err
			}
		}
	}
	return nil
}
func (s *spool) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	if r.Method == "GET" && r.URL.Path == "/healthz" {
		w.WriteHeader(204)
		return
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
	if s.invites && r.Method == "POST" && (r.URL.Path == "/v2/invite" || r.URL.Path == "/v2/join" || r.URL.Path == "/v2/cancel") {
		s.pair(w, r, raw, digest)
		return
	}
	if r.Method == "POST" && r.URL.Path == "/v1/slots" {
		if !matches(s.admin) {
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
	if !matches(auth) {
		w.WriteHeader(403)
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
		clone.Messages = append(messages, record{ID: id, Bytes: body, Digest: h, Until: s.now().Add(lifetime).Unix()})
		if s.commit(slotID, &clone) != nil {
			fail()
			return
		}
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
func main() {
	addr := flag.String("listen", "127.0.0.1:8787", "HTTP address, local development only")
	dir := flag.String("data", "data", "exclusive spool directory")
	invites := flag.Bool("invites", false, "enable local mobile invitation service")
	flag.Parse()
	if *invites && !strings.HasPrefix(*addr, "127.0.0.1:") {
		log.Fatal("mobile invitations require loopback")
	}
	s, err := openSpool(*dir, os.Getenv("RELAY_ADMIN"))
	if err != nil {
		log.Fatal(err)
	}
	s.invites = *invites
	go func() {
		for range time.Tick(time.Minute) {
			s.mu.Lock()
			err := s.purgeLocked()
			s.mu.Unlock()
			if err != nil {
				log.Print("cannot purge expired records")
			}
		}
	}()
	server := http.Server{Addr: *addr, Handler: s, ReadTimeout: 10 * time.Second, WriteTimeout: 20 * time.Second, IdleTimeout: 30 * time.Second, MaxHeaderBytes: 8192}
	server.ReadHeaderTimeout = 5 * time.Second
	fmt.Println("local development relay", *addr)
	log.Fatal(server.ListenAndServe())
}
