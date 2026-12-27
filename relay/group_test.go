package main

import (
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestGroupMailboxAdmissionAndAtomicFanout(t *testing.T) {
	dir := t.TempDir()
	key, group := token(), token()
	now := time.Now()
	s, err := openSpool(dir, key)
	if err != nil {
		t.Fatal(err)
	}
	defer s.db.Close()
	s.now = func() time.Time { return now }
	if err = s.manage("Trial", "open"); err != nil {
		t.Fatal(err)
	}
	actors := []string{"owner", "petra", "sam"}
	for _, actor := range actors {
		s.access.Devices[actor] = member{State: "active"}
	}
	call := func(who, action, target string, want int) {
		t.Helper()
		status, _ := s.groupChange(who, groupRequest{Action: action, Group: group, Target: target})
		if status != want {
			t.Fatalf("%s %s got %d", who, action, status)
		}
	}
	owner, petra, sam := token(), token(), token()
	call("owner", "create", owner, 204)
	call("petra", "offer", petra, 403)
	for _, actor := range actors[1:] {
		if err := s.commit(actor, &slot{ReadID: actor, WriteID: "owner"}); err != nil {
			t.Fatal(err)
		}
	}
	call("petra", "offer", petra, 204)
	now = now.Add(16 * time.Minute)
	if err = s.purgeLocked(); err != nil {
		t.Fatal(err)
	}
	call("petra", "read", "", 403)
	call("petra", "offer", petra, 204)
	call("sam", "offer", sam, 204)
	for i, target := range []string{petra, sam} {
		q := groupRequest{Action: "add", Group: group, Target: target, ID: hash([]byte(target))[:32], Epoch: uint64(i + 1), Wire: token(), Welcome: token()}
		if status, _ := s.groupChange("sam", q); status != 403 {
			t.Fatal("non-owner add")
		}
		if status, _ := s.groupChange("owner", q); status != 201 {
			t.Fatal(status)
		}
		if status, _ := s.groupChange("owner", q); status != 204 {
			t.Fatal("lost response")
		}
	}
	// Simulate a database failure on the shared transaction, including delivery markers.
	if _, err = s.db.Exec("CREATE TRIGGER fault BEFORE INSERT ON deliveries BEGIN SELECT RAISE(ABORT,'disk full'); END;"); err != nil {
		t.Fatal(err)
	}
	q := groupRequest{Action: "send", Group: group, Epoch: 2, ID: id, Wire: token()}
	if status, _ := s.groupChange("petra", q); status != 503 {
		t.Fatal(status)
	}
	call("owner", "read", "", 204)
	if _, err = s.db.Exec("DROP TRIGGER fault"); err != nil {
		t.Fatal(err)
	}
	if status, _ := s.groupChange("petra", q); status != 201 {
		t.Fatal(status)
	}
	if status, _ := s.groupChange("petra", q); status != 204 {
		t.Fatal(status)
	}
	q.Wire = token()
	if status, _ := s.groupChange("petra", q); status != 409 {
		t.Fatal(status)
	}
	call("owner", "read", "", 200)
	again, err := openSpool(dir, key)
	if err != nil {
		t.Fatal(err)
	}
	defer again.db.Close()
	if e, ok := firstLive(again.slots[hash([]byte("group/v4/" + group + "/" + owner))[:32]], now.Unix()); !ok || e.ID != id {
		t.Fatal("restart lost pending message")
	}
	request := httptest.NewRequest("POST", "/v4/group", strings.NewReader("{}"))
	request.Header.Set("Content-Type", "application/json")
	response := httptest.NewRecorder()
	s.ServeHTTP(response, request)
	if response.Code != 401 {
		t.Fatal("missing device session")
	}
	s.access.Devices["sam"] = member{State: "revoked"}
	if err = s.purgeLocked(); err != nil {
		t.Fatal(err)
	}
	if status, _ := s.groupChange("owner", q); status != 409 {
		t.Fatal("must remove revoked guest before sending")
	}
	remove := groupRequest{Action: "remove", Group: group, Epoch: 3, Target: sam, ID: id, Wire: token()}
	if status, _ := s.groupChange("owner", remove); status != 201 {
		t.Fatalf("remove revoked guest: %d", status)
	}
	call("owner", "close", "", 204)
	call("petra", "read", "", 403)
}
