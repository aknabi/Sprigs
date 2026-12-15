package main

import (
	"encoding/json"
	"errors"
	"maps"
	"net/http"
	"os"
	"path/filepath"
	"sync"
	"time"
)

// Reserve the full ciphertext size before a download. This limits one source of
// metered traffic, independently of storage and envelope delivery. Failed or
// interrupted transfers still consume the reservation. One writer per directory.
type mediaBudget struct {
	mu    sync.Mutex
	path  string
	limit int64
	used  usage
}
type usage struct {
	Peers map[string]int64 `json:"peers,omitempty"`
	Month string           `json:"month"`
	Bytes int64            `json:"bytes"`
}

func openBudget(dir string, mib int64) (*mediaBudget, error) {
	return openTransferBudget(dir, "media-transfer.json", mib)
}
func openTransferBudget(dir, filename string, mib int64) (*mediaBudget, error) {
	if mib == 0 {
		return nil, nil
	}
	if mib < 0 || mib > 1<<40 {
		return nil, errors.New("invalid monthly transfer budget")
	}
	b := &mediaBudget{path: filepath.Join(dir, filename), limit: mib << 20}
	data, err := os.ReadFile(b.path)
	if os.IsNotExist(err) {
		return b, nil
	}
	if err != nil {
		return nil, err
	}
	if err = json.Unmarshal(data, &b.used); err != nil || b.used.Bytes < 0 {
		return nil, errors.New("invalid transfer budget file")
	}
	var remote int64
	for key, n := range b.used.Peers {
		if !canonical(key, 32) || n < 0 || n > b.used.Bytes-remote {
			return nil, errors.New("invalid peer transfer budget")
		}
		remote += n
	}
	if _, err = time.Parse("2006-01", b.used.Month); err != nil {
		return nil, err
	}
	return b, nil
}

func (b *mediaBudget) current(now time.Time) usage {
	month := now.UTC().Format("2006-01")
	if b.used.Month < month {
		return usage{Month: month}
	}
	return b.used
}

func (b *mediaBudget) totals(now time.Time) (int64, int64) {
	if b == nil {
		return 0, 0
	}
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.current(now).Bytes, b.limit
}

func (b *mediaBudget) reserve(now time.Time, n int64) int {
	return b.reserveFor(now, n, "")
}

// With a monthly cap, no single remote home receives over half and all
// forwarding combined leaves at least one quarter for local downloads.
func (b *mediaBudget) reserveFor(now time.Time, n int64, peer string) int {
	if b == nil {
		return http.StatusOK
	}
	b.mu.Lock()
	defer b.mu.Unlock()
	next := b.current(now)
	if n < 0 || n > b.limit-next.Bytes {
		return http.StatusTooManyRequests
	}
	if peer != "" {
		remote := int64(0)
		for _, used := range next.Peers {
			remote += used
		}
		if n > b.limit/2-next.Peers[peer] || n > 3*b.limit/4-remote {
			return http.StatusTooManyRequests
		}
		next.Peers = maps.Clone(next.Peers)
		if next.Peers == nil {
			next.Peers = map[string]int64{}
		}
		next.Peers[peer] += n
	}
	next.Bytes += n
	f, err := os.CreateTemp(filepath.Dir(b.path), ".transfer-")
	if err != nil {
		return http.StatusServiceUnavailable
	}
	defer os.Remove(f.Name())
	err = json.NewEncoder(f).Encode(next)
	if err == nil {
		err = f.Sync()
	}
	if e := f.Close(); err == nil {
		err = e
	}
	if err != nil || os.Rename(f.Name(), b.path) != nil {
		return http.StatusServiceUnavailable
	}
	b.used = next
	return http.StatusOK
}
