package main

import (
	"encoding/json"
	"io"
	"os"
	"path/filepath"
)

// Publish a complete, private file in the same directory. The rename is the
// commit point: callers must not advance their in-memory state before it.
func replacePrivateFile(path, pattern string, write func(io.Writer) error) error {
	file, err := os.CreateTemp(filepath.Dir(path), pattern)
	if err != nil {
		return err
	}
	defer os.Remove(file.Name())
	if err = write(file); err == nil {
		err = file.Sync()
	}
	if closeErr := file.Close(); err == nil {
		err = closeErr
	}
	if err != nil {
		return err
	}
	return os.Rename(file.Name(), path)
}

func replaceJSON(path string, value any) error {
	return replacePrivateFile(path, ".pending-*", func(w io.Writer) error {
		return json.NewEncoder(w).Encode(value)
	})
}

// Directory, policy and attribution files also require the directory entry
// to be synced. A directory sync error can occur after the rename has committed.
func writePrivateJSON(path string, value any) error {
	if err := replaceJSON(path, value); err != nil {
		return err
	}
	dir, err := os.Open(filepath.Dir(path))
	if err != nil {
		return err
	}
	defer dir.Close()
	return dir.Sync()
}
