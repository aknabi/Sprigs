package main

import (
	"io"
	"maps"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"time"
)

const mediaLimit = 8*1024*1024 + 28

var mediaName = regexp.MustCompile("^[a-f0-9]{64}$")

const mediaCapacity = 512 << 20
const maxMediaFiles = 8192

func (s *spool) mediaCapacity() int64 {
	if s.access != nil && s.access.Installation != nil {
		return s.access.Installation.MediaMiB << 20
	}
	return mediaCapacity
}

type storageShare struct {
	bytes int64
	files int
}

func (s storageShare) add(n int64) storageShare { return storageShare{s.bytes + n, s.files + 1} }

type mediaInventory struct {
	mediaTotals
	sources map[string]string
	remote  storageShare
	peers   map[string]storageShare
}
type mediaTotals struct {
	Count   int   `json:"count"`
	Bytes   int64 `json:"bytes"`
	Expired int   `json:"expired"`
}

func (s *spool) saveMediaSources(sources map[string]string) error {
	if err := writePrivateJSON(filepath.Join(filepath.Dir(s.file), "media-sources.json"), sources); err != nil {
		return err
	}
	s.mediaSources = maps.Clone(sources)
	return nil
}

// A status request must not delete attachments. Removal is reserved for
// scheduled cleanup, uploads and explicit maintenance.
func (s *spool) mediaUsage(prune bool) (mediaInventory, error) {
	totals := mediaInventory{sources: map[string]string{}, peers: map[string]storageShare{}}
	root := filepath.Join(filepath.Dir(s.file), "attachments")
	files, err := os.ReadDir(root)
	if os.IsNotExist(err) {
		return totals, nil
	}
	if err != nil {
		return totals, err
	}
	now := s.now()
	for _, f := range files {
		if !mediaName.MatchString(f.Name()) {
			continue
		}
		info, err := f.Info()
		if err != nil {
			return totals, err
		}
		if !info.Mode().IsRegular() {
			continue
		}
		if !info.ModTime().Add(time.Duration(s.access.Policy.Hours) * time.Hour).After(now) {
			if prune {
				if err := os.Remove(filepath.Join(root, f.Name())); err != nil {
					return totals, err
				}
				continue
			}
			totals.Expired++
		}
		if peer := s.mediaSources[f.Name()]; peer != "" {
			totals.sources[f.Name()] = peer
			totals.peers[peer] = totals.peers[peer].add(info.Size())
			totals.remote = totals.remote.add(info.Size())
		}
		totals.Count++
		totals.Bytes += info.Size()
	}
	if prune && len(totals.sources) != len(s.mediaSources) {
		if err := s.saveMediaSources(totals.sources); err != nil {
			return totals, err
		}
	}
	return totals, nil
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
		if status := s.budget.reserve(s.now(), st.Size()); status != http.StatusOK {
			w.WriteHeader(status)
			return
		}
		w.Header().Set("Content-Type", "application/octet-stream")
		io.CopyN(w, f, st.Size())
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
	w.WriteHeader(s.saveMediaLocked(name, payload, ""))
}

// Both local and federated uploads are checked for length and digest by the caller.
func (s *spool) saveMediaLocked(name string, payload []byte, peer string) int {
	root := filepath.Join(filepath.Dir(s.file), "attachments")
	path := filepath.Join(root, name)
	totals, err := s.mediaUsage(true)
	if err != nil {
		return 503
	}
	if os.MkdirAll(root, 0700) != nil {
		return 503
	}
	if _, err := os.Stat(path); err == nil {
		return 204
	}
	capacity := s.mediaCapacity()
	if totals.Count >= maxMediaFiles || totals.Bytes+int64(len(payload)) > capacity {
		return 429
	}
	if peer != "" {
		n := int64(len(payload))
		share := totals.peers[peer].add(n)
		all := totals.remote.add(n)
		if share.bytes > capacity/8 || share.files > maxMediaFiles/8 || all.bytes > capacity/2 || all.files > maxMediaFiles/2 {
			s.names.peers.limited(peer, s.now().Unix())
			return 429
		}
		totals.sources[name] = peer
	}
	// Publish attribution first. A failed file write can leave one inert index
	// entry. Only actual, retained files count and the next write reconciles it.
	if peer != "" || len(totals.sources) != len(s.mediaSources) {
		if err := s.saveMediaSources(totals.sources); err != nil {
			return 503
		}
	}
	f, err := os.CreateTemp(root, ".upload-")
	if err != nil {
		return 503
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
		return 503
	}
	return 201
}
