package main

import (
	"os"
	"path/filepath"
	"testing"
)

func TestMailAtomicRollbackAndRestart(t *testing.T) {
	dir := t.TempDir()
	key := token()
	s, err := openSpool(dir, key)
	if err != nil {
		t.Fatal(err)
	}
	if _, err = s.db.Exec("CREATE TRIGGER fail BEFORE INSERT ON mailboxes WHEN new.id='b' BEGIN SELECT RAISE(ABORT,'disk failure'); END;"); err != nil {
		t.Fatal(err)
	}
	if err = s.commitMany(map[string]*slot{"a": {}, "b": {}}); err == nil || len(s.slots) != 0 {
		t.Fatal("published partial change")
	}
	var n int
	if err = s.db.QueryRow("SELECT count(*) FROM mailboxes").Scan(&n); err != nil || n != 0 {
		t.Fatal("partial commit", err)
	}
	if err = s.commit("a", &slot{Reader: "digest"}); err != nil {
		t.Fatal(err)
	}
	if status := s.enqueueLocked("a", id, []byte("synthetic"), "", 0, nil); status != 201 {
		t.Fatal(status)
	}
	if err = s.db.Close(); err != nil {
		t.Fatal(err)
	}
	again, err := openSpool(dir, key)
	if err != nil {
		t.Fatal(err)
	}
	defer again.db.Close()
	if len(again.slots["a"].Messages) != 1 {
		t.Fatal("lost message")
	}
	if err = again.commit("a", nil); err != nil {
		t.Fatal(err)
	}
	if err = again.db.QueryRow("SELECT count(*) FROM deliveries").Scan(&n); err != nil || n != 0 {
		t.Fatal("orphaned delivery", err)
	}
}
func TestRejectLegacyDirectory(t *testing.T) {
	dir := t.TempDir()
	if err := os.WriteFile(filepath.Join(dir, "spool.json"), []byte("{}"), 0600); err != nil {
		t.Fatal(err)
	}
	if _, err := openSpool(dir, token()); err == nil {
		t.Fatal("legacy store accepted")
	}
}
