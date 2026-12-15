package push

import (
	"crypto/sha256"
	"crypto/subtle"
	"encoding/hex"
	"net/http"
	"strings"
	"sync"
	"time"
)

// A gateway credential conveys only permission to request a generic wake
// using the listed providers. Federation membership never grants this role.
type Client struct {
	Name      string   `json:"name"`
	Digest    string   `json:"sha256"`
	Providers []string `json:"providers"`
}

type grant struct {
	digest       []byte
	providers    map[string]bool
	mu           sync.Mutex
	minute       int64
	used, active int
}

func (g *Gateway) grants() ([]*grant, error) {
	if g.cfg.Forward != "" || g.cfg.Simulated || len(g.cfg.Clients) > 64 {
		return nil, invalid
	}
	if len(g.cfg.Clients) == 0 {
		if len(g.cfg.Secret) < 32 {
			return nil, invalid
		}
		digest := sha256.Sum256([]byte(g.cfg.Secret))
		return []*grant{{digest: digest[:], providers: g.allowed}}, nil
	}
	if g.cfg.Secret != "" {
		return nil, invalid
	}
	var grants []*grant
	names, keys := map[string]bool{}, map[string]bool{}
	for _, c := range g.cfg.Clients {
		key, err := hex.DecodeString(c.Digest)
		if !ident.MatchString(c.Name) || names[c.Name] || err != nil || len(key) != sha256.Size || keys[string(key)] || len(c.Providers) == 0 {
			return nil, invalid
		}
		names[c.Name] = true
		keys[string(key)] = true
		entry := &grant{digest: key, providers: map[string]bool{}}
		for _, p := range c.Providers {
			if !g.Supports(p) || entry.providers[p] {
				return nil, invalid
			}
			entry.providers[p] = true
		}
		grants = append(grants, entry)
	}
	return grants, nil
}

func authorize(r *http.Request, grants []*grant) *grant {
	token, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
	if !ok || len(token) < 32 || len(r.Header.Values("Authorization")) != 1 {
		return nil
	}
	sum := sha256.Sum256([]byte(token))
	var found *grant
	for _, item := range grants {
		if subtle.ConstantTimeCompare(item.digest, sum[:]) == 1 {
			found = item
		}
	}
	return found
}

func (c *grant) enter(now time.Time) bool {
	c.mu.Lock()
	defer c.mu.Unlock()
	if minute := now.Unix() / 60; minute != c.minute {
		c.minute = minute
		c.used = 0
	}
	if c.active >= 4 || c.used >= 240 {
		return false
	}
	c.active++
	c.used++
	return true
}
func (c *grant) leave() { c.mu.Lock(); c.active--; c.mu.Unlock() }
