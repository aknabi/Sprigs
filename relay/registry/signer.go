package registry

import (
	"crypto/ed25519"
	"crypto/rand"
	"crypto/sha256"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"slices"
	"sync"
	"time"
)

// Registry signing material is dedicated to bindings and lives in its own
// private file, apart from the database and from every relay or directory key.

var ErrBinding = errors.New("registry: binding is not valid")

// SignerKey is the public view of a registry signing key. Bindings signed by
// it are valid only if issued at or after NotBefore and expiring no later than
// NotAfter (Unix milliseconds). Relying parties trust the published set.
type SignerKey struct {
	ID        string `json:"id"`
	Public    string `json:"public"`
	NotBefore int64  `json:"not_before"`
	NotAfter  int64  `json:"not_after"`
}

type keyEntry struct {
	SignerKey
	Seed string `json:"seed"`
	// SignUntil is zero for the current signer, or the moment it stopped
	// signing. A retired key stays published until NotAfter.
	SignUntil int64 `json:"sign_until"`
}

type keyFile struct {
	Version int        `json:"version"`
	Keys    []keyEntry `json:"keys"`
}

// Keyring holds the registry signing keys. One key signs at a time. After a
// rotation the previous key stays published until every binding it signed has
// expired, so old and new keys overlap.
type Keyring struct {
	mu   sync.Mutex
	path string
	keys []keyEntry
}

func newEntry(now time.Time, life time.Duration) (keyEntry, error) {
	pub, priv, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		return keyEntry{}, err
	}
	sum := sha256.Sum256(pub)
	return keyEntry{
		SignerKey: SignerKey{ID: b64.EncodeToString(sum[:9]), Public: b64.EncodeToString(pub),
			NotBefore: now.UnixMilli(), NotAfter: now.Add(life).UnixMilli()},
		Seed: b64.EncodeToString(priv.Seed()),
	}, nil
}

// CreateKeyring writes a new keyring with one signing key valid for life. It
// refuses to replace an existing file.
func CreateKeyring(path string, now time.Time, life time.Duration) (*Keyring, error) {
	if life <= 0 {
		return nil, ErrConfig
	}
	if _, err := os.Lstat(path); !errors.Is(err, os.ErrNotExist) {
		return nil, fmt.Errorf("registry: keyring %s already exists", path)
	}
	e, err := newEntry(now, life)
	if err != nil {
		return nil, err
	}
	k := &Keyring{path: path, keys: []keyEntry{e}}
	return k, k.save()
}

// LoadKeyring reads a keyring. The file must be private (mode 0600 or
// stricter) and every entry must be self-consistent.
func LoadKeyring(path string) (*Keyring, error) {
	info, err := os.Lstat(path)
	if err != nil {
		return nil, err
	}
	if !info.Mode().IsRegular() || info.Mode().Perm()&0077 != 0 {
		return nil, errors.New("registry: keyring must be a private regular file (chmod 600)")
	}
	data, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	var f keyFile
	if err = strictJSON(data, &f); err != nil || f.Version != 1 || len(f.Keys) == 0 {
		return nil, errors.New("registry: unreadable keyring")
	}
	current := 0
	for _, e := range f.Keys {
		seed, ok := canonicalB64(e.Seed, ed25519.SeedSize)
		if !ok {
			return nil, errors.New("registry: unreadable keyring")
		}
		pub := ed25519.NewKeyFromSeed(seed).Public().(ed25519.PublicKey)
		sum := sha256.Sum256(pub)
		if e.Public != b64.EncodeToString(pub) || e.ID != b64.EncodeToString(sum[:9]) || e.NotBefore >= e.NotAfter {
			return nil, errors.New("registry: inconsistent keyring entry")
		}
		if e.SignUntil == 0 {
			current++
		}
	}
	if current != 1 {
		return nil, errors.New("registry: keyring needs exactly one current signer")
	}
	return &Keyring{path: path, keys: f.Keys}, nil
}

func (k *Keyring) save() error {
	return writePrivate(k.path, func(f *os.File) error {
		return json.NewEncoder(f).Encode(keyFile{Version: 1, Keys: k.keys})
	})
}

// writePrivate replaces path with a private file: write, sync, rename, then
// sync the directory.
func writePrivate(path string, write func(*os.File) error) error {
	dir := filepath.Dir(path)
	if err := os.MkdirAll(dir, 0700); err != nil {
		return err
	}
	f, err := os.CreateTemp(dir, ".pending-*")
	if err != nil {
		return err
	}
	defer os.Remove(f.Name())
	if err = f.Chmod(0600); err == nil {
		if err = write(f); err == nil {
			err = f.Sync()
		}
	}
	if e := f.Close(); err == nil {
		err = e
	}
	if err != nil {
		return err
	}
	if err = os.Rename(f.Name(), path); err != nil {
		return err
	}
	d, err := os.Open(dir)
	if err != nil {
		return err
	}
	defer d.Close()
	return d.Sync()
}

// Public lists the keys relying parties should trust at now.
func (k *Keyring) Public(now time.Time) []SignerKey {
	k.mu.Lock()
	defer k.mu.Unlock()
	var out []SignerKey
	for _, e := range k.keys {
		if e.NotAfter > now.UnixMilli() {
			out = append(out, e.SignerKey)
		}
	}
	return out
}

// sign fills in b.Signer and signs b with the current key. A binding may not
// outlive the key that signs it: rotate before that happens.
func (k *Keyring) sign(now time.Time, b *Binding) (string, error) {
	k.mu.Lock()
	defer k.mu.Unlock()
	for _, e := range k.keys {
		if e.SignUntil != 0 {
			continue
		}
		if now.UnixMilli() < e.NotBefore || b.Expires > e.NotAfter {
			return "", errors.New("registry: current signing key does not cover this binding; rotate the signer")
		}
		seed, _ := canonicalB64(e.Seed, ed25519.SeedSize)
		b.Signer = e.ID
		return Sign(ed25519.NewKeyFromSeed(seed), b.Bytes()), nil
	}
	return "", errors.New("registry: no current signing key")
}

// rotate makes a new key current. The old key stops signing now and stays
// published for keep, which must cover the longest binding it can have signed.
// Keys whose validity has ended are dropped.
func (k *Keyring) rotate(now time.Time, keep, life time.Duration) error {
	k.mu.Lock()
	defer k.mu.Unlock()
	e, err := newEntry(now, life)
	if err != nil {
		return err
	}
	keys := slices.Clone(k.keys)
	for i := range keys {
		if keys[i].SignUntil == 0 {
			keys[i].SignUntil = now.UnixMilli()
			keys[i].NotAfter = min(keys[i].NotAfter, now.Add(keep).UnixMilli())
		}
	}
	keys = slices.DeleteFunc(keys, func(e keyEntry) bool { return e.NotAfter <= now.UnixMilli() })
	old := k.keys
	k.keys = append(keys, e)
	if err = k.save(); err != nil {
		k.keys = old
		return err
	}
	return nil
}

// copyTo writes a private snapshot of the keyring, for backups.
func (k *Keyring) copyTo(path string) error {
	k.mu.Lock()
	defer k.mu.Unlock()
	return writePrivate(path, func(f *os.File) error {
		return json.NewEncoder(f).Encode(keyFile{Version: 1, Keys: k.keys})
	})
}

// Binding is the registry's signed statement that a managed name belongs to
// an owner key at the given addresses. Revision only grows for a label.
// Issued and Expires are Unix milliseconds.
type Binding struct {
	Version   int      `json:"version"`
	Zone      string   `json:"zone"`
	Label     string   `json:"label"`
	Host      string   `json:"host"`
	Owner     string   `json:"owner"`
	Addresses []string `json:"addresses"`
	Revision  int64    `json:"revision"`
	Issued    int64    `json:"issued"`
	Expires   int64    `json:"expires"`
	Signer    string   `json:"signer"`
}

type SignedBinding struct {
	Binding   Binding `json:"binding"`
	Signature string  `json:"signature"`
}

func (b Binding) Bytes() []byte { return signed("binding", b) }

// VerifyBinding checks a binding against a set of trusted registry keys at
// now. It checks the format, the signer's validity window, the binding's own
// validity and the signature. Comparing revisions with a pinned binding is
// left to the relying party.
func VerifyBinding(sb SignedBinding, keys []SignerKey, now time.Time) error {
	b := sb.Binding
	addrs, err := CanonicalAddresses(b.Addresses)
	if b.Version != 1 || !validZone(b.Zone) || err != nil || !slices.Equal(addrs, b.Addresses) ||
		!validKey(b.Owner) || b.Revision <= 0 || b.Issued >= b.Expires || b.Host != b.Label+"."+b.Zone {
		return fmt.Errorf("%w: malformed", ErrBinding)
	}
	if l, err := Canonical(b.Label); err != nil || l != b.Label {
		return fmt.Errorf("%w: malformed label", ErrBinding)
	}
	at := now.UnixMilli()
	if at < b.Issued || at >= b.Expires {
		return fmt.Errorf("%w: outside its validity", ErrBinding)
	}
	for _, key := range keys {
		if key.ID != b.Signer {
			continue
		}
		if b.Issued < key.NotBefore || b.Expires > key.NotAfter {
			return fmt.Errorf("%w: outside the signer's validity", ErrBinding)
		}
		if !verify(key.Public, b.Bytes(), sb.Signature) {
			return fmt.Errorf("%w: bad signature", ErrBinding)
		}
		return nil
	}
	return fmt.Errorf("%w: unknown signer", ErrBinding)
}
