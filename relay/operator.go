package main

import (
	"errors"
	"net/http"
	"net/url"
	"os"
	"path"
	"path/filepath"
	"strings"
)

func adminRoute(route string) bool {
	switch path.Clean(route) {
	case "/admin", "/ui/admin.html", "/ui/admin.js", "/ui/admin-setup.js", "/ui/admin-security.js", "/ui/admin.webmanifest", "/ui/admin-alerts.js", "/ui/admin-push-worker.js", "/ui/admin.css", "/v3/admin", "/v3/console", "/v3/console/callback":
		return true
	}
	return false
}

// A dedicated loopback listener may be reached over an SSH tunnel. Do not
// expose the inbox, pairing endpoints or device registration on that origin.
func (s *spool) managementOnly(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	switch r.URL.Path {
	case "/", "/admin":
		http.Redirect(w, r, "/ui/admin.html", 303)
	case "/v3/console":
		s.consoleAPI(w, r)
	case "/v3/console/callback":
		s.workCallback(w, r)
	case "/v3/admin":
		s.administer(w, r)
	case "/ui/notification-click.js", "/ui/icon-192.png", "/ui/icon-512.png", "/ui/apple-touch-icon.png", "/ui/legal/credits.txt", "/ui/admin.html", "/ui/admin.js", "/ui/admin-setup.js", "/ui/admin-security.js", "/ui/admin.webmanifest", "/ui/admin-alerts.js", "/ui/admin-push-worker.js", "/ui/admin.css", "/ui/mark.svg", "/ui/fonts/dm-sans-latin.woff2", "/ui/fonts/newsreader-latin.woff2":
		if !serveAssets(w, r) {
			http.NotFound(w, r)
		}
	default:
		http.NotFound(w, r)
	}
}

func operatorCredential(file, dir string) (string, error) {
	env := os.Getenv("RELAY_ADMIN")
	if file == "" {
		return env, nil
	}
	if env != "" {
		return "", errors.New("use either RELAY_ADMIN or -operator-file")
	}
	info, err := os.Lstat(file)
	if err == nil {
		if !info.Mode().IsRegular() || info.Mode().Perm()&0077 != 0 || info.Size() > 4096 {
			return "", errors.New("operator file must be private, regular and at most 4096 bytes")
		}
		b, err := os.ReadFile(file)
		if err != nil {
			return "", err
		}
		credential := strings.TrimSpace(string(b))
		if len(credential) < 32 || strings.ContainsAny(credential, "\r\n") {
			return "", errors.New("invalid operator file")
		}
		return credential, nil
	}
	if !os.IsNotExist(err) {
		return "", err
	}
	for _, name := range []string{"members.json", "spool.json", "mail.sqlite"} {
		if _, err := os.Lstat(filepath.Join(dir, name)); !os.IsNotExist(err) {
			return "", errors.New("existing relay found, restore its original operator file")
		}
	}
	if err := os.MkdirAll(filepath.Dir(file), 0700); err != nil {
		return "", err
	}
	f, err := os.OpenFile(file, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0600)
	if err != nil {
		return "", err
	}
	secret := token()
	if _, err = f.WriteString(secret + "\n"); err == nil {
		err = f.Sync()
	}
	if e := f.Close(); err == nil {
		err = e
	}
	if err != nil {
		return "", err
	}
	return secret, nil
}

// Never infer an address to share from the operator origin or proxy headers.
func validPublicURL(address string) bool {
	u, err := url.Parse(address)
	return err == nil && u.Scheme == "https" && u.Hostname() != "" && u.User == nil && address == "https://"+u.Host
}
