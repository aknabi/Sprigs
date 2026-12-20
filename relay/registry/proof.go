package registry

import (
	"bytes"
	"crypto/ed25519"
	"encoding/base64"
	"encoding/json"
	"errors"
	"io"
	"net/netip"
	"slices"
)

// Relay keys and signatures use the same encoding as the signed handle
// directory: unpadded base64url of a raw Ed25519 public key or signature.
var b64 = base64.RawURLEncoding

// Actions a challenge can be issued for.
const (
	ActionClaim  = "claim"
	ActionUpdate = "update" // move an active name to new addresses
	ActionRenew  = "renew"  // extend the validity of an active binding
)

var (
	ErrKey       = errors.New("registry: owner must be a canonical Ed25519 public key")
	ErrSignature = errors.New("registry: signature does not match the request")
	ErrAddresses = errors.New("registry: need one public IPv4 and/or one public IPv6 address")
)

// ClaimStatement is the exact data a relay signs to claim a label. It binds the
// action, the registry zone (audience), the owner key, the canonical label, the
// proposed endpoint addresses and the single-use challenge.
type ClaimStatement struct {
	Action    string   `json:"action"`
	Zone      string   `json:"zone"`
	Owner     string   `json:"owner"`
	Label     string   `json:"label"`
	Addresses []string `json:"addresses"`
	Challenge string   `json:"challenge"`
}

// ProbeStatement is what the registering relay signs when the registry checks
// its endpoint. Every proposed address is probed separately and names itself
// in Address. The first round runs before DNS is published (Host empty), the
// second over verified HTTPS by hostname afterwards. Token is fresh for each
// claim and each update, so an old answer cannot be replayed.
type ProbeStatement struct {
	Action    string   `json:"action"`
	Zone      string   `json:"zone"`
	Owner     string   `json:"owner"`
	Label     string   `json:"label"`
	Addresses []string `json:"addresses"`
	Address   string   `json:"address"`
	Host      string   `json:"host"`
	Token     string   `json:"token"`
}

// ChangeStatement is what the owner signs to update or renew an active name.
// Revision is the revision of the binding the owner currently holds, so a
// stale or reordered request is refused. Addresses is empty for a renewal.
type ChangeStatement struct {
	Action    string   `json:"action"`
	Zone      string   `json:"zone"`
	Owner     string   `json:"owner"`
	Label     string   `json:"label"`
	Addresses []string `json:"addresses"`
	Revision  int64    `json:"revision"`
	Challenge string   `json:"challenge"`
}

// Bytes returns the signed message: a domain separator and canonical JSON.
func (s ClaimStatement) Bytes() []byte { return signed("claim", s) }

// Bytes returns the signed message for an endpoint probe.
func (s ProbeStatement) Bytes() []byte { return signed("probe", s) }

// Bytes returns the signed message for an update or renewal.
func (s ChangeStatement) Bytes() []byte { return signed("change", s) }

func signed(kind string, v any) []byte {
	data, err := json.Marshal(v)
	if err != nil {
		panic(err)
	}
	return append([]byte("Sprigs/registry/v1/"+kind+"\n"), data...)
}

func canonicalB64(s string, n int) ([]byte, bool) {
	b, err := b64.DecodeString(s)
	return b, err == nil && len(b) == n && b64.EncodeToString(b) == s
}

func validKey(owner string) bool {
	_, ok := canonicalB64(owner, ed25519.PublicKeySize)
	return ok
}

func verify(owner string, message []byte, signature string) bool {
	pub, ok := canonicalB64(owner, ed25519.PublicKeySize)
	if !ok {
		return false
	}
	sig, ok := canonicalB64(signature, ed25519.SignatureSize)
	return ok && ed25519.Verify(pub, message, sig)
}

// Sign is a helper for relays and tests.
func Sign(key ed25519.PrivateKey, message []byte) string {
	return b64.EncodeToString(ed25519.Sign(key, message))
}

// PublicKey encodes a relay public key in the registry format.
func PublicKey(key ed25519.PrivateKey) string {
	return b64.EncodeToString(key.Public().(ed25519.PublicKey))
}

// CanonicalAddresses validates and orders proposed endpoint addresses: at most
// one IPv4 and one IPv6 address, globally routable unicast and not private.
// IPv4 sorts first. Special-purpose ranges beyond these checks (documentation,
// benchmarking, shared CGNAT space) are left to the 1B outbound safeguards.
func CanonicalAddresses(in []string) ([]string, error) {
	if len(in) == 0 || len(in) > 2 {
		return nil, ErrAddresses
	}
	var addrs []netip.Addr
	for _, s := range in {
		a, err := netip.ParseAddr(s)
		if err != nil || a.Zone() != "" || a.Is4In6() || a.String() != s ||
			!a.IsGlobalUnicast() || a.IsPrivate() {
			return nil, ErrAddresses
		}
		addrs = append(addrs, a)
	}
	if len(addrs) == 2 && addrs[0].Is4() == addrs[1].Is4() {
		return nil, ErrAddresses
	}
	slices.SortFunc(addrs, func(a, b netip.Addr) int { return a.Compare(b) })
	out := make([]string, len(addrs))
	for i, a := range addrs {
		out[i] = a.String()
	}
	return out, nil
}

// strictJSON decodes exactly one JSON value with no unknown fields.
func strictJSON(data []byte, v any) error {
	d := json.NewDecoder(bytes.NewReader(data))
	d.DisallowUnknownFields()
	if err := d.Decode(v); err != nil {
		return err
	}
	if d.Decode(new(any)) != io.EOF {
		return errors.New("registry: trailing data")
	}
	return nil
}
