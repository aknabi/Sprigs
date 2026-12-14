package main

import (
	"net/http/httptest"
	"testing"
	"time"
)

func TestWakeIsScopedAndRevocable(t *testing.T) {
	s, err := openSpool(t.TempDir(), token())
	if err != nil {
		t.Fatal(err)
	}
	if err = s.manage("Family", "invite"); err != nil {
		t.Fatal(err)
	}
	get := func(key, revision string) *httptest.ResponseRecorder {
		req := httptest.NewRequest("GET", "/v3/wait", nil)
		req.Header.Set("X-Device", key)
		req.Header.Set("X-Revision", revision)
		reply := httptest.NewRecorder()
		s.ServeHTTP(reply, req)
		return reply
	}
	if get(token(), "").Code != 401 {
		t.Fatal("missing device session")
	}
	key := token()
	s.access.Devices["first"] = member{State: "active"}
	s.access.sessions[hash([]byte(key))] = lease{ID: "first", Until: time.Now().Unix() + 60}
	reply := get(key, "")
	cursor := reply.Header().Get("X-Revision")
	if reply.Code != 204 || len(cursor) != 43 || reply.Body.Len() != 0 {
		t.Fatal("invalid cursor")
	}
	wait := func() chan *httptest.ResponseRecorder {
		finished := make(chan *httptest.ResponseRecorder, 1)
		go func() { finished <- get(key, cursor) }()
		for i := 0; i < 1000; i++ {
			s.mu.Lock()
			ready := s.signals["first"].waiting == 1
			s.mu.Unlock()
			if ready {
				return finished
			}
			time.Sleep(time.Millisecond)
		}
		t.Fatal("no active wait")
		return nil
	}
	finished := wait()
	s.mu.Lock()
	s.signal("somebody-else")
	if s.signals["first"].version != cursor {
		t.Fatal("unrelated device woke")
	}
	s.signal("first")
	s.mu.Unlock()
	reply = <-finished
	if reply.Code != 204 || reply.Header().Get("X-Revision") == cursor || reply.Body.Len() != 0 {
		t.Fatal("no wake")
	}
	cursor = reply.Header().Get("X-Revision")
	finished = wait()
	s.mu.Lock()
	delete(s.access.sessions, hash([]byte(key)))
	s.signal("first")
	s.mu.Unlock()
	if (<-finished).Code != 401 {
		t.Fatal("revocation ignored")
	}
}
