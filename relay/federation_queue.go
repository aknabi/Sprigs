package main

import (
	"context"
	"time"
)

// Queue entries live in spool.json. Only scheduling and retry delays are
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
	for {
		select {
		case <-ctx.Done():
			return
		case <-tick.C:
		case <-s.federation.wake:
		case res := <-done:
			running--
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
		for id, box := range s.slots {
			if box.Remote == nil || box.WriteID == "" || state[id].busy || time.Now().Before(state[id].after) ||
				s.access.Devices[box.WriteID].State != "active" {
				continue
			}
			local := s.slots[box.Remote.Other]
			if local == nil || local.Pair != nil && local.Pair.Claim == "" {
				continue
			}
			e, ok := firstLive(box, s.now().Unix())
			if !ok {
				delete(state, id)
				continue
			}
			running++
			state[id] = retryState{busy: true, delay: state[id].delay}
			go func(job attempt) {
				status := s.postRemote(ctx, job.device, job.slot, job.route, job.entry)
				done <- result{job, status == 200}
			}(attempt{id, box.WriteID, *box.Remote, e})
			if running >= cap(done) {
				break
			}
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
