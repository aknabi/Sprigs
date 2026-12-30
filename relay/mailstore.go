package main

import (
	"database/sql"
	"encoding/json"
	"errors"
	"net/url"
	"os"
	"path/filepath"

	_ "github.com/ncruces/go-sqlite3/driver"
)

// Every mailbox and its pending retries share one transaction. Sequence numbers
// are assigned on insert and survive ACKs, compaction and process restarts.
const schema = `
CREATE TABLE mailboxes (
  id TEXT PRIMARY KEY, metadata BLOB NOT NULL
) STRICT;
CREATE TABLE deliveries (
  sequence INTEGER PRIMARY KEY,
  mailbox TEXT NOT NULL REFERENCES mailboxes(id) ON DELETE CASCADE,
  id TEXT NOT NULL, payload BLOB, digest TEXT NOT NULL,
  media TEXT NOT NULL, expires INTEGER NOT NULL,
  UNIQUE(mailbox,id)
) STRICT;
CREATE INDEX delivery_order ON deliveries(mailbox,sequence);
CREATE INDEX retention ON deliveries(expires);
PRAGMA user_version=1;`

func openMailStore(path string, slots map[string]*slot) (*sql.DB, error) {
	if _, err := os.Lstat(filepath.Join(filepath.Dir(path), "spool.json")); !errors.Is(err, os.ErrNotExist) {
		return nil, errors.New("0.3 spool found: keep it offline and use a separate 0.4 data directory")
	}
	abs, err := filepath.Abs(path)
	if err != nil {
		return nil, err
	}
	f, err := os.OpenFile(abs, os.O_CREATE|os.O_RDWR, 0600)
	if err != nil {
		return nil, err
	}
	if err = f.Close(); err != nil {
		return nil, err
	}
	uri := url.URL{Scheme: "file", Path: abs, RawQuery: "_pragma=foreign_keys(1)&_pragma=busy_timeout(5000)&_pragma=synchronous(FULL)"}
	db, err := sql.Open("sqlite3", uri.String())
	if err != nil {
		return nil, err
	}
	db.SetMaxOpenConns(1)
	if err = loadMail(db, slots); err != nil {
		db.Close()
		return nil, err
	}
	return db, nil
}
func loadMail(db *sql.DB, slots map[string]*slot) error {
	var journal string
	if err := db.QueryRow("PRAGMA journal_mode=WAL").Scan(&journal); err != nil {
		return err
	}
	if journal != "wal" {
		return errors.New("mailbox storage requires WAL")
	}
	var version int
	if err := db.QueryRow("PRAGMA user_version").Scan(&version); err != nil {
		return err
	}
	switch version {
	case 0:
		tx, err := db.Begin()
		if err != nil {
			return err
		}
		defer tx.Rollback()
		if _, err = tx.Exec(schema); err != nil {
			return err
		}
		return tx.Commit()
	case 1:
	default:
		return errors.New("unsupported mailbox database version")
	}
	rows, err := db.Query("SELECT id,metadata FROM mailboxes")
	if err != nil {
		return err
	}
	defer rows.Close()
	for rows.Next() {
		var id string
		var data []byte
		if err := rows.Scan(&id, &data); err != nil {
			return err
		}
		var box slot
		if err := json.Unmarshal(data, &box); err != nil {
			return err
		}
		if box.Messages != nil {
			return errors.New("unexpected embedded deliveries")
		}
		slots[id] = &box
	}
	if err := rows.Err(); err != nil {
		return err
	}
	entries, err := db.Query("SELECT mailbox,id,payload,digest,media,expires FROM deliveries ORDER BY sequence")
	if err != nil {
		return err
	}
	defer entries.Close()
	for entries.Next() {
		var id string
		var e record
		if err := entries.Scan(&id, &e.ID, &e.Bytes, &e.Digest, &e.Media, &e.Until); err != nil {
			return err
		}
		box := slots[id]
		if box == nil || !validID.MatchString(e.ID) || (e.Bytes != nil && (len(e.Bytes) == 0 || len(e.Bytes) > maxBytes || hash(e.Bytes) != e.Digest)) {
			return errors.New("invalid mailbox record")
		}
		box.Messages = append(box.Messages, e)
	}
	return entries.Err()
}

func saveMail(tx *sql.Tx, id string, old, next *slot) error {
	if next == nil {
		_, err := tx.Exec("DELETE FROM mailboxes WHERE id=?", id)
		return err
	}
	header := *next
	header.Messages = nil
	data, err := json.Marshal(header)
	if err != nil {
		return err
	}
	if _, err = tx.Exec(`INSERT INTO mailboxes VALUES(?,?) ON CONFLICT(id) DO UPDATE SET metadata=excluded.metadata WHERE metadata!=excluded.metadata`, id, data); err != nil {
		return err
	}
	pending := make(map[string]record)
	if old != nil {
		for _, e := range old.Messages {
			pending[e.ID] = e
		}
	}
	for _, e := range next.Messages {
		previous, ok := pending[e.ID]
		delete(pending, e.ID)
		switch {
		case !ok:
			_, err = tx.Exec("INSERT INTO deliveries(mailbox,id,payload,digest,media,expires) VALUES (?,?,?,?,?,?)", id, e.ID, e.Bytes, e.Digest, e.Media, e.Until)
		case previous.Digest != e.Digest || previous.Until != e.Until || previous.Media != e.Media || (previous.Bytes == nil && e.Bytes != nil):
			return errors.New("immutable delivery changed")
		case previous.Bytes != nil && e.Bytes == nil:
			_, err = tx.Exec("UPDATE deliveries SET payload=NULL WHERE mailbox=? AND id=?", id, e.ID)
		}
		if err != nil {
			return err
		}
	}
	for key := range pending {
		if _, err = tx.Exec("DELETE FROM deliveries WHERE mailbox=? AND id=?", id, key); err != nil {
			return err
		}
	}
	return nil
}

// The process lock and spool mutex protect this index. Publish only after COMMIT.
func (s *spool) commitMany(changes map[string]*slot) error { return s.commitAll(changes, nil) }

func (s *spool) commitAll(changes map[string]*slot, invites map[string]*contactInvite) error {
	tx, err := s.db.Begin()
	if err != nil {
		return err
	}
	defer tx.Rollback()
	for id, next := range changes {
		if err = saveMail(tx, id, s.slots[id], next); err != nil {
			return err
		}
	}
	for id, next := range invites {
		if err = saveContact(tx, id, next); err != nil {
			return err
		}
	}
	if err = tx.Commit(); err != nil {
		return err
	}
	for id, next := range invites {
		if next == nil {
			delete(s.contacts, id)
		} else {
			s.contacts[id] = next
		}
	}
	for id, next := range changes {
		if next == nil {
			delete(s.slots, id)
		} else {
			s.slots[id] = next
		}
	}
	return nil
}
