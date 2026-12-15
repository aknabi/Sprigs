package main

import (
	"net/http"
	"net/netip"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

// Bound in-process work by class. A busy file reader must not consume
// the long poll pool or the private operator listener's allowance.
type requestClass int

const (
	clientAPI requestClass = iota
	registration
	mediaIO
	polling
	directoryIO
	snapshots
	transitIO
	webAssets
	administration
	classCount
)

type requestPolicy struct{ concurrency, perMinute int }

var classPolicy = [classCount]requestPolicy{
	clientAPI:      {128, 12000},
	registration:   {16, 240},
	mediaIO:        {4, 120},
	polling:        {256, 1200},
	directoryIO:    {8, 600},
	snapshots:      {4, 120},
	transitIO:      {8, 900},
	webAssets:      {24, 600},
	administration: {8, 240},
}

func routeClass(path string) requestClass {
	switch {
	case path == "/directory/v1/snapshot":
		return snapshots
	case strings.HasPrefix(path, "/directory/"):
		return directoryIO
	case strings.HasPrefix(path, "/federation/"):
		return transitIO
	case strings.HasPrefix(path, "/v3/media/"):
		return mediaIO
	case path == "/v3/wait":
		return polling
	case path == "/v3/nonce" || path == "/v3/session" || path == "/v3/signin" || path == "/v3/callback" || path == "/v3/email":
		return registration
	case path == "/v3/admin":
		return administration
	case strings.HasPrefix(path, "/ui/") || path == "/":
		return webAssets
	}
	return clientAPI
}

type requestGate struct {
	mu      sync.Mutex
	minute  int64
	sources map[netip.Addr]int
	active  int
}
type ingress struct {
	gates    [classCount]requestGate
	declined atomic.Uint64
}

func (g *requestGate) enter(remote string, now int64, policy requestPolicy) bool {
	// Forwarding headers are never identity. A proxy needs its own client
	// limits, because this instance will see its socket address.
	peer, _ := netip.ParseAddrPort(remote)
	ip := peer.Addr().Unmap()
	g.mu.Lock()
	defer g.mu.Unlock()
	if g.active >= policy.concurrency {
		return false
	}
	if g.sources == nil || g.minute != now/60 {
		g.minute = now / 60
		g.sources = make(map[netip.Addr]int)
	}
	count, seen := g.sources[ip]
	if !seen && len(g.sources) >= 4096 || count >= policy.perMinute {
		return false
	}
	g.sources[ip] = count + 1
	g.active++
	return true
}
func (g *requestGate) leave() { g.mu.Lock(); g.active--; g.mu.Unlock() }

func (i *ingress) wrap(next http.Handler, private bool) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		class := routeClass(r.URL.Path)
		if private {
			class = administration
		}
		gate := &i.gates[class]
		if !gate.enter(r.RemoteAddr, time.Now().Unix(), classPolicy[class]) {
			i.declined.Add(1)
			w.Header().Set("Cache-Control", "no-store")
			w.Header().Set("Retry-After", "5")
			w.WriteHeader(http.StatusTooManyRequests)
			return
		}
		defer gate.leave()
		next.ServeHTTP(w, r)
	})
}
