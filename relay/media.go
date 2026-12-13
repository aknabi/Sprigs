package main

import (
	"io"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"time"
)

const mediaLimit = 8*1024*1024 + 28

var mediaName = regexp.MustCompile("^[a-f0-9]{64}$")

func (s *spool) pruneMedia() int64 {
	var total int64
	root := filepath.Join(filepath.Dir(s.file), "attachments")
	files, _ := os.ReadDir(root)
	for _, f := range files {
		info, err := f.Info()
		if err != nil || !info.Mode().IsRegular() {
			continue
		}
		if info.ModTime().Add(time.Duration(s.access.Policy.Hours) * time.Hour).Before(s.now()) {
			if os.Remove(filepath.Join(root, f.Name())) == nil {
				continue
			}
		}
		total += info.Size()
	}
	return total
}
func (s *spool) media(w http.ResponseWriter, r *http.Request) {
	name := strings.TrimPrefix(r.URL.Path, "/v3/media/")
	s.mu.Lock()
	if !mediaName.MatchString(name) || s.access.session(r, s.now().Unix()) == "" {
		s.mu.Unlock()
		w.WriteHeader(403)
		return
	}
	root := filepath.Join(filepath.Dir(s.file), "attachments")
	path := filepath.Join(root, name)
	if r.Method == "GET" {
		f, err := os.Open(path)
		hours := s.access.Policy.Hours
		s.mu.Unlock()
		if err != nil {
			w.WriteHeader(404)
			return
		}
		defer f.Close()
		st, err := f.Stat()
		if err != nil || !st.ModTime().Add(time.Duration(hours)*time.Hour).After(s.now()) {
			w.WriteHeader(410)
			return
		}
		w.Header().Set("Content-Type", "application/octet-stream")
		io.Copy(w, f)
		return
	}
	s.mu.Unlock()
	if r.Method != "PUT" {
		w.WriteHeader(405)
		return
	}
	payload, err := io.ReadAll(http.MaxBytesReader(w, r.Body, mediaLimit))
	if err != nil || len(payload) < 29 || hash(payload) != name {
		w.WriteHeader(400)
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.access.session(r, s.now().Unix()) == "" {
		w.WriteHeader(403)
		return
	}
	if s.pruneMedia()+int64(len(payload)) > 512<<20 {
		w.WriteHeader(429)
		return
	}
	if os.MkdirAll(root, 0700) != nil {
		w.WriteHeader(503)
		return
	}
	if _, err := os.Stat(path); err == nil {
		w.WriteHeader(204)
		return
	}
	f, err := os.CreateTemp(root, ".upload-")
	if err != nil {
		w.WriteHeader(503)
		return
	}
	defer os.Remove(f.Name())
	_, err = f.Write(payload)
	if err == nil {
		err = f.Sync()
	}
	if e := f.Close(); err == nil {
		err = e
	}
	if err != nil || os.Rename(f.Name(), path) != nil {
		w.WriteHeader(503)
		return
	}
	w.WriteHeader(201)
}
