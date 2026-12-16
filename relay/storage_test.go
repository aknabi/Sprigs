package main

import (
	"errors"
	"io"
	"os"
	"path/filepath"
	"testing"
)

func TestPrivateReplacement(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "snapshot.json")
	if err := replaceJSON(path, "first"); err != nil {
		t.Fatal(err)
	}
	interrupted := errors.New("interrupted")
	err := replacePrivateFile(path, ".failed-", func(w io.Writer) error {
		if _, err := io.WriteString(w, "partial"); err != nil {
			t.Fatal(err)
		}
		return interrupted
	})
	if !errors.Is(err, interrupted) {
		t.Fatalf("unexpected failure %v", err)
	}
	if err := replaceJSON(path, make(chan string)); err == nil {
		t.Fatal("bad JSON accepted")
	}
	var value string
	if err := nameFile(path, &value); err != nil || value != "first" {
		t.Fatal("lost original", err)
	}
	if err := writePrivateJSON(path, "second"); err != nil {
		t.Fatal(err)
	}
	if err := nameFile(path, &value); err != nil || value != "second" {
		t.Fatal("lost replacement", err)
	}
	entries, err := os.ReadDir(dir)
	if err != nil || len(entries) != 1 {
		t.Fatal("unexpected staging file", entries, err)
	}
	info, err := entries[0].Info()
	if err != nil || info.Mode().Perm()&0077 != 0 {
		t.Fatal("non-private file", err)
	}
}
