package main

import (
	"embed"
	"net/http"
	"strings"
)

//go:embed ui/*
var assets embed.FS

func serveAssets(w http.ResponseWriter, r *http.Request) bool {
	if r.Method != "GET" || !strings.HasPrefix(r.URL.Path, "/ui/") {
		return false
	}
	w.Header().Set("Content-Security-Policy", "default-src 'self'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'; object-src 'none'; img-src 'self' blob: data:; media-src 'self' blob:")
	w.Header().Set("Referrer-Policy", "no-referrer")
	http.FileServer(http.FS(assets)).ServeHTTP(w, r)
	return true
}
