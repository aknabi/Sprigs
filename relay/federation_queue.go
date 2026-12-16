package main

import (
	"context"
	"sort"
	"time"
)

// Queue entries live in mail.sqlite. Only scheduling and retry delays are
// transient. Each outgoing slot has at most one transfer in flight.
type federation struct {
	incoming chan struct{}
	wake     chan struct{}
}
type attempt struct {
	slot, device string
	route        remoteRoute
	entry        record
}
type retryState struct {
	after time.Time
	delay time.Duration
	busy  bool
}

func (f *federation) notify() {
	select {
	case f.wake <- struct{}{}:
	default:
	}
}
func (s *spool) startFederation(ctx context.Context) {
	s.federation = &federation{incoming: make(chan struct{}, 4), wake: make(chan struct{}, 1)}
	go s.dispatchOutboxes(ctx)
	s.federation.notify()
}

func firstLive(box *slot, now int64) (record, bool) {
	for _, e := range box.Messages {
		if len(e.Bytes) > 0 && e.Until > now {
			return e, true
		}
	}
	return record{}, false
}

// Choose one waiting mailbox per home before giving any home a second
// turn. The cursors advance even when one slot always has more data.
type dispatchOrder struct {
	lastHome string
	lastSlot map[string]string
	running  map[string]int
}

func (order *dispatchOrder) take(waiting map[string][]attempt, capacity int) []attempt {
	if order.lastSlot == nil {
		order.lastSlot = map[string]string{}
	}
	if order.running == nil {
		order.running = map[string]int{}
	}
	homes := make([]string, 0, len(waiting))
	for home, jobs := range waiting {
		if len(jobs) == 0 {
			continue
		}
		homes = append(homes, home)
		sort.Slice(jobs, func(i, j int) bool { return jobs[i].slot < jobs[j].slot })
	}
	sort.Strings(homes)
	start := sort.Search(len(homes), func(i int) bool { return homes[i] > order.lastHome })
	var selected []attempt
	for pass := 0; pass < maxPeerWorkers; pass++ {
		for i := range homes {
			if len(selected) == capacity {
				return selected
			}
			home := homes[(start+i)%len(homes)]
			jobs := waiting[home]
			if len(jobs) == 0 || order.running[home] >= maxPeerWorkers {
				continue
			}
			n := sort.Search(len(jobs), func(i int) bool { return jobs[i].slot > order.lastSlot[home] }) % len(jobs)
			selected = append(selected, jobs[n])
			order.lastSlot[home] = jobs[n].slot
			order.lastHome = home
			order.running[home]++
			waiting[home] = append(jobs[:n], jobs[n+1:]...)
		}
	}
	return selected
}

// One scheduler owns the retry map. Healthy pairs keep moving while another
// home is offline. Startup scans durable outboxes even without a client poll.
func (s *spool) dispatchOutboxes(ctx context.Context) {
	type result struct {
		job attempt
		ok  bool
	}
	done := make(chan result, 4)
	tick := time.NewTicker(time.Second)
	defer tick.Stop()
	state := map[string]retryState{}
	running := 0
	var order dispatchOrder
	for {
		select {
		case <-ctx.Done():
			return
		case <-tick.C:
		case <-s.federation.wake:
		case res := <-done:
			running--
			order.running[res.job.route.Node]--
			id := res.job.slot
			if res.ok && s.retireOutbound(res.job) {
				delete(state, id)
			} else {
				delay := min(time.Minute, max(time.Second, 2*state[id].delay))
				state[id] = retryState{after: time.Now().Add(delay), delay: delay}
			}
		}
		if running >= cap(done) {
			continue
		}
		s.mu.Lock()
		for id, retry := range state {
			if !retry.busy && s.slots[id] == nil {
				delete(state, id)
			}
		}
		waiting := map[string][]attempt{}
		now := s.now().Unix()
		for id, box := range s.slots {
			if box.Remote == nil || box.WriteID == "" || state[id].busy || time.Now().Before(state[id].after) ||
				s.access.Devices[box.WriteID].State != "active" {
				continue
			}
			local := s.slots[box.Remote.Other]
			if local == nil || local.Pair != nil && local.Pair.Claim == "" {
				continue
			}
			e, ok := firstLive(box, now)
			if !ok {
				delete(state, id)
				continue
			}
			home := box.Remote.Node
			waiting[home] = append(waiting[home], attempt{id, box.WriteID, *box.Remote, e})
		}
		for home, jobs := range waiting {
			policy, ok := s.names.chatPolicy(jobs[0].route)
			if !ok || !s.names.peers.canSchedule(home, policy.Nodes[home], now) {
				delete(waiting, home)
			}
		}
		for _, job := range order.take(waiting, cap(done)-running) {
			running++
			state[job.slot] = retryState{busy: true, delay: state[job.slot].delay}
			go func(job attempt) {
				status := s.postRemote(ctx, job.device, job.slot, job.route, job.entry)
				done <- result{job, status == 200}
			}(job)
		}
		s.mu.Unlock()
	}
}

func (s *spool) retireOutbound(job attempt) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	box := s.slots[job.slot]
	if box == nil || box.Remote == nil || *box.Remote != job.route || box.WriteID != job.device {
		return true
	}
	for i, e := range box.Messages {
		if e.ID == job.entry.ID && e.Digest == job.entry.Digest && e.Until == job.entry.Until {
			clone := *box
			clone.Messages = append([]record(nil), box.Messages...)
			clone.Messages[i].Bytes = nil
			return s.commit(job.slot, &clone) == nil
		}
	}
	return true
}
