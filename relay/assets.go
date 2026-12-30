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
	if strings.HasSuffix(r.URL.Path, ".webmanifest") {
		w.Header().Set("Content-Type", "application/manifest+json")
	}
	if _, err := assets.Open("ui/engine/sprigs_engine.js"); err == nil {
		if r.URL.Path == "/ui/" || r.URL.Path == "/ui/index.html" || r.URL.Path == invitePath || r.URL.Path == "/ui/wake-worker.js" {
			w.Header().Set("Content-Security-Policy", w.Header().Get("Content-Security-Policy")+"; script-src 'self' 'wasm-unsafe-eval'")
		}
	} else if r.URL.Path == "/ui/engine/sprigs_engine.js" {
		w.Header().Set("Content-Type", "text/javascript")
		w.Write([]byte("export const transition=null; export default async function init(){}"))
		return true
	}
	// The invitation itself stays in the fragment, which browsers never send.
	// Serve the inbox directly because a redirect would keep it in history.
	if r.URL.Path == invitePath {
		page, err := assets.ReadFile("ui/index.html")
		if err != nil {
			w.WriteHeader(500)
			return true
		}
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		_, _ = w.Write(page)
		return true
	}
	http.FileServer(http.FS(assets)).ServeHTTP(w, r)
	return true
}
