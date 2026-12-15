package main

// Offline policy and online publication use distinct keys. Only addresses in
// a verified policy may receive server-to-server traffic.
import (
	"bytes"
	"crypto/ed25519"
	"crypto/rand"
	"encoding/base64"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"time"
)

var errTrust = errors.New("invalid or untrusted directory data")
var name64 = base64.RawURLEncoding

func marshal(v any) []byte {
	data, err := json.Marshal(v)
	if err != nil {
		panic(err)
	}
	return data
}
func decodeNames(data []byte, v any) error {
	d := json.NewDecoder(bytes.NewReader(data))
	d.DisallowUnknownFields()
	if err := d.Decode(v); err != nil {
		return err
	}
	if d.Decode(new(any)) != io.EOF {
		return errTrust
	}
	return nil
}
func nameFile(f string, v any) error {
	data, err := os.ReadFile(f)
	if err != nil {
		return err
	}
	return decodeNames(data, v)
}
func writePrivateJSON(f string, v any) error {
	dir := filepath.Dir(f)
	tmp, err := os.CreateTemp(dir, ".names-")
	if err != nil {
		return err
	}
	defer os.Remove(tmp.Name())
	if err = json.NewEncoder(tmp).Encode(v); err == nil {
		err = tmp.Sync()
	}
	if e := tmp.Close(); err == nil {
		err = e
	}
	if err != nil {
		return err
	}
	if err = os.Rename(tmp.Name(), f); err != nil {
		return err
	}
	fd, err := os.Open(dir)
	if err != nil {
		return err
	}
	defer fd.Close()
	return fd.Sync()
}
func canonical(s string, length int) bool {
	b, e := name64.DecodeString(s)
	return e == nil && len(b) == length && name64.EncodeToString(b) == s
}
func publicName(key ed25519.PrivateKey) string {
	return name64.EncodeToString(key.Public().(ed25519.PublicKey))
}
func keyFile(file string, create bool) (ed25519.PrivateKey, error) {
	if create {
		_, secret, err := ed25519.GenerateKey(rand.Reader)
		if err != nil {
			return nil, err
		}
		f, err := os.OpenFile(file, os.O_CREATE|os.O_WRONLY|os.O_EXCL, 0600)
		if err != nil {
			return nil, err
		}
		if _, err = f.WriteString(name64.EncodeToString(secret.Seed()) + "\n"); err == nil {
			err = f.Sync()
		}
		if e := f.Close(); err == nil {
			err = e
		}
		if err != nil {
			return nil, err
		}
	}
	info, err := os.Stat(file)
	if err != nil {
		return nil, err
	}
	if !info.Mode().IsRegular() || info.Mode().Perm()&0077 != 0 {
		return nil, errors.New("directory signing key needs a private file (chmod 600)")
	}
	data, err := os.ReadFile(file)
	if err != nil {
		return nil, err
	}
	seed, err := name64.DecodeString(strings.TrimSpace(string(data)))
	if err != nil || len(seed) != 32 {
		return nil, errTrust
	}
	return ed25519.NewKeyFromSeed(seed), nil
}
func signingBytes(domain string, v any) []byte {
	return append([]byte("Sprigs/directory/v1/"+domain+"\n"), marshal(v)...)
}
func nameSign(k ed25519.PrivateKey, domain string, v any) string {
	return name64.EncodeToString(ed25519.Sign(k, signingBytes(domain, v)))
}
func nameVerify(pub, domain string, v any, proof string) bool {
	if !canonical(pub, 32) || !canonical(proof, 64) {
		return false
	}
	p, _ := name64.DecodeString(pub)
	sig, _ := name64.DecodeString(proof)
	return ed25519.Verify(p, signingBytes(domain, v), sig)
}

type delegation struct {
	Network    string            `json:"network"`
	Version    uint64            `json:"version"`
	Previous   string            `json:"previous"`
	Expires    int64             `json:"expires"`
	Roots      []string          `json:"roots"`
	Threshold  int               `json:"threshold"`
	Primary    string            `json:"primary"`
	Nodes      map[string]string `json:"nodes"`
	Federation bool              `json:"federation,omitempty"`
	// The approved content digest of the final checkpoint on a primary change.
	Handover string `json:"handover,omitempty"`
}
type mandate struct {
	Policy     delegation        `json:"policy"`
	Signatures map[string]string `json:"signatures"`
}
type trustChain []mandate

func (chain trustChain) current() delegation { return chain[len(chain)-1].Policy }
func (p delegation) id() string              { return hash(signingBytes("root", p)) }
func (p delegation) valid() bool {
	if !canonical(p.Network, 32) || len(p.Roots) > 15 || p.Threshold < 1 || p.Threshold > len(p.Roots) || len(p.Nodes) > 64 || p.Nodes[p.Primary] == "" || p.Expires <= 0 {
		return false
	}
	seen := map[string]bool{}
	for _, k := range p.Roots {
		if !canonical(k, 32) || seen[k] || p.Nodes[k] != "" {
			return false
		}
		seen[k] = true
	}
	for k, address := range p.Nodes {
		u, err := url.Parse(address)
		if !canonical(k, 32) || err != nil || u.Hostname() == "" || u.User != nil || address != u.Scheme+"://"+u.Host || seen[address] ||
			(u.Scheme != "https" && !(u.Scheme == "http" && u.Hostname() == "127.0.0.1" && u.Port() != "")) {
			return false
		}
		seen[address] = true
	}
	return true
}
func (m mandate) quorum(p delegation) bool {
	n := 0
	for _, k := range p.Roots {
		if nameVerify(k, "root", m.Policy, m.Signatures[k]) {
			n++
		}
	}
	return n >= p.Threshold
}
func (chain trustChain) check(trusted trustChain) error {
	if len(chain) == 0 || len(chain) > 256 || len(chain) < len(trusted) {
		return errTrust
	}
	for i, m := range chain {
		p := m.Policy
		if !p.valid() || p.Version != uint64(i+1) || !m.quorum(p) || len(m.Signatures) > 30 {
			return errTrust
		}
		if i < len(trusted) && trusted[i].Policy.id() != p.id() {
			return errTrust
		}
		if i == 0 {
			if p.Previous != "" || p.Handover != "" {
				return errTrust
			}
			continue
		}
		prev := chain[i-1].Policy
		if p.Previous != prev.id() || p.Network != prev.Network || !m.quorum(prev) {
			return errTrust
		}
		if p.Primary != prev.Primary {
			if len(p.Handover) != 64 {
				return errTrust
			}
		} else if p.Handover != "" {
			return errTrust
		}
	}
	return nil
}

// Operator commands run offline. Distribute only the signed JSON to nodes.
func directoryCLI(args []string) error {
	if len(args) == 0 {
		return errors.New("use directory key, create, update, sign or inspect")
	}
	fs := flag.NewFlagSet("directory", flag.ContinueOnError)
	file := fs.String("file", "network.json", "public policy file")
	secret := fs.String("key", "", "private key path")
	federation := fs.Bool("federation", false, "authorize private chat delivery between participating nodes")
	remove := fs.String("remove-node", "", "exclude a relay public key on a signed policy update")
	nodes := fs.String("nodes", "", "comma-separated relayPublicKey=https://host entries")
	roots := fs.String("roots", "", "comma-separated offline public keys")
	quorum := fs.Int("threshold", 0, "offline signatures required")
	primary := fs.String("primary", "", "public key of the sole writer")
	checkpoint := fs.String("checkpoint", "", "signed public snapshot for a writer transfer")
	days := fs.Int("days", 365, "policy lifetime in days")
	out := fs.String("out", "", "new policy file")
	if err := fs.Parse(args[1:]); err != nil {
		return err
	}
	if *remove != "" && (args[0] != "update" || *nodes != "") {
		return errTrust
	}
	if fs.NArg() != 0 || *days < 1 || *days > 3650 {
		return errTrust
	}
	if args[0] == "key" {
		key, err := keyFile(*secret, true)
		if err != nil {
			return err
		}
		fmt.Println(publicName(key))
		return nil
	}
	var chain trustChain
	if args[0] != "create" {
		if err := nameFile(*file, &chain); err != nil {
			return err
		}
		if len(chain) == 0 {
			return errTrust
		}
	}
	switch args[0] {
	case "create", "update":
		p := delegation{Version: 1, Network: token(), Threshold: 1}
		if len(chain) > 0 {
			if err := chain.check(nil); err != nil {
				return err
			}
			p = chain.current()
			p.Previous = p.id()
			p.Version++
			p.Handover = ""
			if *out == "" || *out == *file {
				return errors.New("use -out to keep the previous policy")
			}
			*file = *out
		}
		if _, err := os.Stat(*file); !os.IsNotExist(err) {
			return errors.New("choose a new output file")
		}
		fs.Visit(func(f *flag.Flag) {
			if f.Name == "federation" {
				p.Federation = *federation
			}
		})
		if *nodes != "" {
			p.Nodes = map[string]string{}
			for _, node := range strings.Split(*nodes, ",") {
				k, v, ok := strings.Cut(node, "=")
				if !ok || p.Nodes[k] != "" {
					return errTrust
				}
				p.Nodes[k] = v
			}
		}
		if *remove != "" {
			if p.Nodes[*remove] == "" {
				return errTrust
			}
			updated := map[string]string{}
			for id, host := range p.Nodes {
				if id != *remove {
					updated[id] = host
				}
			}
			p.Nodes = updated
		}
		if *roots != "" {
			p.Roots = strings.Split(*roots, ",")
		}
		if *quorum != 0 {
			p.Threshold = *quorum
		}
		if *primary != "" {
			p.Primary = *primary
		}
		p.Expires = time.Now().Add(time.Duration(*days) * 24 * time.Hour).Unix()
		if !p.valid() {
			return errors.New("check -nodes, -roots, -threshold and -primary")
		}
		if len(chain) > 0 && p.Primary != chain.current().Primary {
			var snap nameSnapshot
			if err := nameFile(*checkpoint, &snap); err != nil {
				return err
			}
			if snap.validate(chain) != nil || len(snap.Chain) != len(chain) {
				return errTrust
			}
			p.Handover = snap.digest()
		}
		chain = append(chain, mandate{p, map[string]string{}})
		return writePrivateJSON(*file, chain)
	case "sign":
		key, err := keyFile(*secret, false)
		if err != nil {
			return err
		}
		i := len(chain) - 1
		p := chain.current()
		if !p.valid() || chain[:i].check(nil) != nil && i > 0 || p.Version != uint64(i+1) {
			return errTrust
		}
		eligible := append([]string{}, p.Roots...)
		if i > 0 {
			prev := chain[i-1].Policy
			if p.Previous != prev.id() || p.Network != prev.Network {
				return errTrust
			}
			eligible = append(eligible, prev.Roots...)
		}
		for _, pub := range eligible {
			if pub == publicName(key) {
				if chain[i].Signatures == nil {
					chain[i].Signatures = map[string]string{}
				}
				chain[i].Signatures[pub] = nameSign(key, "root", p)
				return writePrivateJSON(*file, chain)
			}
		}
		return errors.New("key is not a custodian")
	case "inspect":
		if err := chain.check(nil); err != nil {
			return err
		}
		p := chain.current()
		fmt.Printf("Network %s\nRoot %s\nVersion %d, quorum %d/%d, nodes %d, expires %s\n", p.Network, chain[0].Policy.id(), p.Version, p.Threshold, len(p.Roots), len(p.Nodes), time.Unix(p.Expires, 0).UTC())
		fmt.Printf("Federated private chats %t\n", p.Federation)
		return nil
	}
	return errTrust
}
