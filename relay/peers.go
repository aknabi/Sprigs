package main

import (
	"context"
	"sync"
)

// All keys in this table come from verified policies. The directory and spool
// may acquire this lock, never the reverse. Network I/O holds no lock.
type peerControls struct {
	mu     sync.Mutex
	paused map[string]string // immutable registry snapshot, node key -> origin
	states map[string]*peerState
}

type lane int

const (
	incomingMail lane = iota
	outgoingMail
	incomingDirectory
	outgoingDirectory
	pullingSnapshot
	laneCount
)
const (
	maxPeerWorkers  = 2
	maxPeerBytes    = 32 << 20
	tripFailures    = 3
	cooldownSeconds = 30
)

var laneLimits = [laneCount]int{240, 240, 60, 60, 16}

type peerState struct {
	active       [laneCount]int
	requests     [laneCount]int
	bytes        [laneCount]int64
	minute       int64
	transfers    map[*peerLease]context.CancelFunc
	failures     int
	retryAt      int64
	probe        bool
	denied       int64
	limitedUntil int64
}

func (c *peerControls) blockedLocked(key, origin string) bool {
	if _, ok := c.paused[key]; ok {
		return true
	}
	for _, addr := range c.paused {
		if origin == addr {
			return true
		}
	}
	return false
}

func (c *peerControls) blocked(key, origin string) bool {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.blockedLocked(key, origin)
}

// Pause both the key and its current address. A later policy change must
// never silently send pending traffic to a quarantined service.
func (c *peerControls) install(paused map[string]string) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.paused = paused
	for key, state := range c.states {
		for lease, cancel := range state.transfers {
			if c.blockedLocked(key, lease.origin) {
				cancel()
			}
		}
	}
}

type peerLease struct {
	controls *peerControls
	state    *peerState
	lane     lane
	origin   string
	ctx      context.Context
	probe    bool
}

// Call only after authenticating the peer or selecting it locally from the
// signed directory. Invalid identities never allocate rate-limit state.
func (c *peerControls) begin(parent context.Context, key, origin string, kind lane, size, now int64) (*peerLease, int) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if origin == "" || c.blockedLocked(key, origin) {
		return nil, 403
	}
	if c.states == nil {
		c.states = make(map[string]*peerState)
	}
	st := c.states[key]
	if st == nil {
		st = &peerState{transfers: map[*peerLease]context.CancelFunc{}}
		c.states[key] = st
	}
	if st.minute != now/60 {
		st.minute = now / 60
		st.requests = [laneCount]int{}
		st.bytes = [laneCount]int64{}
	}
	probe := kind == outgoingMail && st.retryAt != 0
	if probe && (now < st.retryAt || st.probe) {
		return nil, 503
	}
	if st.active[kind] >= maxPeerWorkers || st.requests[kind] >= laneLimits[kind] || size < 0 || size > maxPeerBytes-st.bytes[kind] {
		st.denied++
		st.limitedUntil = (st.minute + 1) * 60
		return nil, 429
	}
	if probe {
		st.probe = true
	}
	st.active[kind]++
	st.requests[kind]++
	st.bytes[kind] += size
	ctx, cancel := context.WithCancel(parent)
	lease := &peerLease{c, st, kind, origin, ctx, probe}
	st.transfers[lease] = cancel
	return lease, 200
}

// Count transport failures, never local policy or storage errors. A valid
// signed refusal still proves reachability. Ignore late results from before
// a trip, so only the recovery probe can reopen this lane.
func (l *peerLease) finish(now int64, attempted, authenticated bool) {
	c, s := l.controls, l.state
	c.mu.Lock()
	defer c.mu.Unlock()
	cancelled := l.ctx.Err() != nil
	s.transfers[l]()
	delete(s.transfers, l)
	s.active[l.lane]--
	if l.probe {
		s.probe = false
	}
	if l.lane != outgoingMail || !attempted || cancelled || (s.retryAt != 0 && !l.probe) {
		return
	}
	if authenticated {
		s.failures = 0
		s.retryAt = 0
		return
	}
	s.failures++
	if s.failures >= tripFailures {
		s.retryAt = now + cooldownSeconds
	}
}

func (c *peerControls) canSchedule(key, origin string, now int64) bool {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.blockedLocked(key, origin) {
		return false
	}
	st := c.states[key]
	return st == nil || st.active[outgoingMail] < maxPeerWorkers && !st.probe && st.retryAt <= now
}

func (c *peerControls) limited(key string, now int64) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if st := c.states[key]; st != nil {
		st.denied++
		st.limitedUntil = now + 60
	}
}
