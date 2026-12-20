// Package registry is the local core of the managed short-name registry.
//
// It is a library only. Nothing in the relay binary opens it yet, so production
// listeners and defaults are unchanged. It keeps its own database, separate from
// device admission (access.go) and the signed handle directory (names*.go).
// See README.md in this directory for the assumptions behind increment 1A.
package registry

import (
	"errors"
	"strings"
)

// Label rules, frozen for the pilot. A managed label is one DNS label under the
// registry zone, so `hans@maker-relay` expands to `maker-relay.<zone>`.
//
//   - ASCII only. Upper case folds to lower case, so `Maker-Relay` and
//     `maker-relay` are the same name. All other characters are rejected.
//   - 3 to 32 characters.
//   - Starts with a letter, ends with a letter or digit.
//   - Letters, digits and single hyphens. A double hyphen is refused so labels
//     can never collide with IDNA (`xn--`) or other tagged forms.
//   - Dots are refused: a dotted suffix always means a custom domain.
const (
	MinLabel = 3
	MaxLabel = 32
)

var (
	ErrLabelEmpty      = errors.New("registry: empty label")
	ErrLabelLength     = errors.New("registry: label must be 3 to 32 characters")
	ErrLabelCharacters = errors.New("registry: label may contain only ASCII letters, digits and hyphens")
	ErrLabelDot        = errors.New("registry: label must be a single DNS label without dots")
	ErrLabelStart      = errors.New("registry: label must start with a letter")
	ErrLabelHyphen     = errors.New("registry: label must not end with a hyphen or contain a double hyphen")
	ErrLabelReserved   = errors.New("registry: label is reserved")
)

// Reserved labels cover registry and zone infrastructure, mail and DNS
// conventions, roles that imply official status, and the names already reserved
// for handles in relay/names.go.
var reserved = map[string]bool{}

func init() {
	for _, name := range strings.Fields(`
		admin administrator root system sprigs support security moderator help official
		abuse postmaster hostmaster webmaster noc info contact billing legal privacy
		registry relay relays api www web app apps auth login account accounts
		mail email smtp imap pop pop3 mx dns ns ns0 ns1 ns2 ns3 ns4 dkim dmarc spf
		autoconfig autodiscover wpad isatap localhost local test example invalid
		status health metrics well-known acme cert certs ssl tls
		directory federation gateway proxy cdn static assets update updates download downloads
	`) {
		reserved[name] = true
	}
}

// Canonical returns the canonical form of a managed label or the first rule it
// breaks. Every caller (availability, claim, lookup) goes through it.
func Canonical(input string) (string, error) {
	if input == "" {
		return "", ErrLabelEmpty
	}
	b := []byte(input)
	for i, c := range b {
		switch {
		case c >= 'A' && c <= 'Z':
			b[i] = c + 'a' - 'A'
		case c >= 'a' && c <= 'z', c >= '0' && c <= '9', c == '-':
		case c == '.':
			return "", ErrLabelDot
		default:
			return "", ErrLabelCharacters
		}
	}
	label := string(b)
	if len(label) < MinLabel || len(label) > MaxLabel {
		return "", ErrLabelLength
	}
	if label[0] < 'a' || label[0] > 'z' {
		return "", ErrLabelStart
	}
	if label[len(label)-1] == '-' || strings.Contains(label, "--") {
		return "", ErrLabelHyphen
	}
	if reserved[label] {
		return "", ErrLabelReserved
	}
	return label, nil
}
