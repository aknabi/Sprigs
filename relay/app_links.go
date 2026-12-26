package main

import (
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"os"
	"regexp"
	"strings"
)

// Optional association between this HTTPS origin and signed native apps.
// Without it every invitation link opens in the browser. Apple and Android
// each fetch their own file. Both list the single invitation path only.
const invitePath = "/ui/connect"
const deployAppLinks = "/integrations/app-links.json"

type androidApp struct {
	Package      string
	Fingerprints []string
}
type appLinkConfig struct {
	Apple   []string
	Android []androidApp
}
type appLinks struct{ apple, android []byte }

var appleAppID = regexp.MustCompile(`^[A-Z0-9]{10}\.[A-Za-z0-9.-]{1,155}$`)
var androidPackage = regexp.MustCompile(`^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$`)
var certificateDigest = regexp.MustCompile(`^([0-9A-F]{2}:){31}[0-9A-F]{2}$`)

func openAppLinks(path string) (*appLinks, error) {
	info, err := os.Lstat(path)
	if err != nil {
		return nil, err
	}
	invalid := errors.New("invalid app link configuration")
	if !info.Mode().IsRegular() || info.Size() > 16384 {
		return nil, invalid
	}
	data, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	var c appLinkConfig
	decoder := json.NewDecoder(strings.NewReader(string(data)))
	decoder.DisallowUnknownFields()
	if decoder.Decode(&c) != nil || decoder.Decode(&struct{}{}) != io.EOF || len(c.Apple)+len(c.Android) == 0 || len(c.Apple) > 8 || len(c.Android) > 8 {
		return nil, invalid
	}
	for _, id := range c.Apple {
		if !appleAppID.MatchString(id) {
			return nil, invalid
		}
	}
	for _, app := range c.Android {
		if !androidPackage.MatchString(app.Package) || len(app.Fingerprints) == 0 || len(app.Fingerprints) > 8 {
			return nil, invalid
		}
		for _, digest := range app.Fingerprints {
			if !certificateDigest.MatchString(digest) {
				return nil, invalid
			}
		}
	}
	links := &appLinks{}
	if len(c.Apple) > 0 {
		links.apple, err = json.Marshal(map[string]any{"applinks": map[string]any{"details": []any{map[string]any{
			"appIDs": c.Apple, "components": []any{map[string]string{"/": invitePath}},
		}}}})
		if err != nil {
			return nil, err
		}
	}
	if len(c.Android) > 0 {
		targets := []any{}
		for _, app := range c.Android {
			targets = append(targets, map[string]any{"relation": []string{"delegate_permission/common.handle_all_urls"},
				"target": map[string]any{"namespace": "android_app", "package_name": app.Package, "sha256_cert_fingerprints": app.Fingerprints}})
		}
		links.android, err = json.Marshal(targets)
	}
	return links, err
}

func (l *appLinks) serve(w http.ResponseWriter, r *http.Request) {
	var body []byte
	if l != nil && r.Method == http.MethodGet {
		switch r.URL.Path {
		case "/.well-known/apple-app-site-association":
			body = l.apple
		case "/.well-known/assetlinks.json":
			body = l.android
		}
	}
	if body == nil {
		http.NotFound(w, r)
		return
	}
	w.Header().Set("Content-Type", "application/json")
	_, _ = w.Write(body)
}
