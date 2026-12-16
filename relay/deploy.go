package main

import (
	"crypto/tls"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"example.org/messenger/relay/push"
	"golang.org/x/crypto/acme/autocert"
)

// Only the dedicated Compose entry point uses these ports. Docker publishes
// management on host loopback. The public TLS server never serves this handler.
const containerAdmin = ":8791"
const containerOperator = "/data/operator"
const deployNetwork = "/integrations/network.json"
const deployKey = "/integrations/node.key"
const deployPush = "/integrations/push.json"

type installation struct {
	Domain       string `json:"domain"`
	OwnerDigest  string `json:"ownerDigest"`
	MediaMiB     int64  `json:"mediaMiB"`
	DownloadsMiB int64  `json:"downloadsMiB"`
	SnapshotsMiB int64  `json:"snapshotsMiB"`
	Network      bool   `json:"network"`
	Push         bool   `json:"push"`
}

type setupChoices struct {
	Name, Domain, Access                 string
	Terms, Network, Push                 bool
	Devices, Hours, TransferGiB          int
	MediaMiB, DownloadsMiB, SnapshotsMiB int64
}

var dnsLabel = regexp.MustCompile("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$")
var dnsSuffix = regexp.MustCompile("^[a-z]{2,63}$")

func validDomain(name string) bool {
	parts := strings.Split(name, ".")
	if len(name) > 253 || len(parts) < 2 || !dnsSuffix.MatchString(parts[len(parts)-1]) || net.ParseIP(name) != nil {
		return false
	}
	for _, part := range parts {
		if !dnsLabel.MatchString(part) {
			return false
		}
	}
	switch parts[len(parts)-1] {
	case "local", "localhost", "internal", "invalid", "onion", "arpa":
		return false
	}
	return true
}

func (c installation) valid(public bool) bool {
	return ((public && validDomain(c.Domain)) || (!public && c.Domain == "" && !c.Network)) &&
		c.MediaMiB >= 128 && c.MediaMiB <= 65536 && c.DownloadsMiB >= 0 && c.DownloadsMiB <= 1<<30 &&
		c.SnapshotsMiB >= 0 && c.SnapshotsMiB <= 1<<30 && (c.Network || c.SnapshotsMiB == 0)
}

func (c installation) checkFiles(initial bool) error {
	if c.Push {
		if _, err := push.Open(deployPush); err != nil {
			return errors.New("pushConfig")
		}
	}
	if c.Network {
		var chain trustChain
		key, err := keyFile(deployKey, false)
		if err != nil || nameFile(deployNetwork, &chain) != nil || chain.check(nil) != nil ||
			chain.current().Nodes[publicName(key)] != "https://"+c.Domain || !chain.current().Federation ||
			(initial && chain.current().Expires <= time.Now().Unix()) {
			return errors.New("networkConfig")
		}
	}
	return nil
}

func (v setupChoices) initial(public bool, digest string) (registry, error) {
	c := &installation{Domain: strings.ToLower(strings.TrimSpace(v.Domain)), OwnerDigest: digest, MediaMiB: v.MediaMiB, DownloadsMiB: v.DownloadsMiB,
		SnapshotsMiB: v.SnapshotsMiB, Network: v.Network, Push: v.Push}
	p := policy{Name: strings.TrimSpace(v.Name), Members: v.Devices, Hours: v.Hours, Pairs: 32, Methods: []string{v.Access}, TransferGiB: &v.TransferGiB}
	if !c.valid(public) || v.Terms != public || v.Hours%24 != 0 || (v.Access != "manual" && v.Access != "invite") || !(&admission{}).validPolicy(p) {
		return registry{}, errors.New("invalidPolicy")
	}
	if err := c.checkFiles(true); err != nil {
		return registry{}, err
	}
	d := registry{Installation: c, Policy: p, Devices: map[string]member{}, Invites: map[string]invitation{}}
	d.recordBy("operator", time.Now().Unix(), "policy", "", v.Access)
	return d, nil
}

type setupGate struct {
	mu         sync.Mutex
	spool      *spool
	members    string
	public     bool
	installed  bool
	configured chan *installation
	ready      atomic.Bool
}

func localControl(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		host := r.Host
		if h, _, err := net.SplitHostPort(host); err == nil {
			host = h
		}
		origin := r.Header.Get("Origin")
		if (host != "127.0.0.1" && host != "localhost" && host != "::1") || (origin != "" && origin != "http://"+r.Host) {
			w.WriteHeader(http.StatusForbidden)
			return
		}
		next.ServeHTTP(w, r)
	})
}

func (g *setupGate) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	if r.URL.Path == "/ready" && r.Method == "GET" {
		if !g.ready.Load() {
			w.WriteHeader(200)
		} else {
			w.WriteHeader(204)
		}
		return
	}
	if !g.ready.Load() && r.Method == "GET" && (r.URL.Path == "/admin" || r.URL.Path == "/") {
		http.Redirect(w, r, "/ui/admin.html?setup", 303)
		return
	}
	if !g.ready.Load() && strings.HasPrefix(r.URL.Path, "/v3/console") {
		http.NotFound(w, r)
		return
	}
	if g.ready.Load() || r.URL.Path != "/v3/admin" {
		g.spool.managementOnly(w, r)
		return
	}
	raw, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
	_, authorized := g.spool.authenticateOperator(raw)
	if !ok || len(r.Header.Values("Authorization")) != 1 || r.URL.RawQuery != "" || !authorized {
		w.WriteHeader(403)
		return
	}
	var cmd struct {
		Action   string
		Settings setupChoices
	}
	if r.Method != http.MethodPost || strings.Split(r.Header.Get("Content-Type"), ";")[0] != "application/json" {
		w.WriteHeader(400)
		return
	}
	body, err := io.ReadAll(http.MaxBytesReader(w, r.Body, 8192))
	if err != nil || decodeNames(body, &cmd) != nil {
		w.WriteHeader(400)
		return
	}
	g.mu.Lock()
	defer g.mu.Unlock()
	if g.installed {
		respond(w, 409, map[string]string{"error": "starting"})
		return
	}
	if cmd.Action == "status" {
		respond(w, 200, map[string]any{"setup": map[string]bool{"https": g.public, "network": present(deployNetwork) && present(deployKey), "push": present(deployPush)}})
		return
	}
	if cmd.Action != "initialize" {
		w.WriteHeader(400)
		return
	}
	d, err := cmd.Settings.initial(g.public, g.spool.admin)
	if err != nil {
		respond(w, 400, map[string]string{"error": err.Error()})
		return
	}
	// Admission, limits, and the marker that closes setup share one atomic
	// publication. Future policy changes retain the immutable installation.
	if writePrivateJSON(g.members, d) != nil {
		respond(w, 503, map[string]string{"error": "storage"})
		return
	}
	g.installed = true
	respond(w, 201, map[string]bool{"ok": true})
	g.configured <- d.Installation
}

func containerCommand(command string) {
	switch command {
	case "operator-token":
		var registry registry
		if err := nameFile("/data/members.json", &registry); err == nil && registry.Console != nil {
			fmt.Println("Passkey sign-in is active. Open", registry.Console.Origin+"/admin")
			return
		} else if err != nil && !os.IsNotExist(err) {
			log.Fatal("cannot read relay registry")
		}
		info, err := os.Lstat(containerOperator)
		if err != nil || !info.Mode().IsRegular() || info.Mode().Perm()&0077 != 0 {
			log.Fatal("operator file unavailable")
		}
		raw, err := os.ReadFile(containerOperator)
		if err != nil || !canonical(strings.TrimSpace(string(raw)), 32) {
			log.Fatal("invalid operator file")
		}
		fmt.Print(string(raw))
	case "probe":
		client := http.Client{Timeout: 2 * time.Second, Transport: &http.Transport{Proxy: nil}}
		res, err := client.Get("http://127.0.0.1" + containerAdmin + "/ready")
		if err != nil {
			os.Exit(1)
		}
		res.Body.Close()
		switch res.StatusCode {
		case 200:
			fmt.Println("setup")
		case 204:
			fmt.Println("running")
		default:
			os.Exit(1)
		}
	}
}

func present(path string) bool {
	info, err := os.Stat(path)
	return err == nil && info.Mode().IsRegular()
}

func (s *spool) containerSetup(dir string, public bool) (*installation, *setupGate, error) {
	g := &setupGate{spool: s, members: filepath.Join(dir, "members.json"), public: public, configured: make(chan *installation, 1)}
	var saved registry
	err := nameFile(g.members, &saved)
	if os.IsNotExist(err) {
		entries, e := os.ReadDir(dir)
		if e != nil {
			return nil, nil, e
		}
		for _, entry := range entries {
			if entry.Name() != "operator" && entry.Name() != ".relay.lock" {
				return nil, nil, errors.New("incomplete relay state, restore the original volume before startup")
			}
		}
	} else {
		c := saved.Installation
		if err != nil || c == nil || !c.valid(public) || c.OwnerDigest != s.admin {
			return nil, nil, errors.New("check deployment mode, owner credential and original data volume")
		}
		if err := c.checkFiles(false); err != nil {
			return nil, nil, err
		}
		g.installed = true
	}
	listener, err := net.Listen("tcp", containerAdmin)
	if err != nil {
		return nil, nil, err
	}
	server := http.Server{Handler: s.privateIngress.wrap(localControl(g), true), ReadHeaderTimeout: 5 * time.Second, ReadTimeout: 10 * time.Second, WriteTimeout: 20 * time.Second, IdleTimeout: 30 * time.Second, MaxHeaderBytes: 8192}
	go func() { log.Fatal(server.Serve(listener)) }()
	if saved.Installation != nil {
		return saved.Installation, g, nil
	}
	fmt.Println("Waiting for private setup. Use the operator console over loopback.")
	return <-g.configured, g, nil
}

// TLS-ALPN-01 only. A single explicit hostname is eligible for issuance.
func deploymentTLS(dir, host string) *tls.Config {
	m := &autocert.Manager{Prompt: autocert.AcceptTOS, HostPolicy: autocert.HostWhitelist(host), Cache: autocert.DirCache(filepath.Join(dir, "certificates"))}
	config := m.TLSConfig()
	config.MinVersion = tls.VersionTLS12
	config.GetCertificate = func(h *tls.ClientHelloInfo) (*tls.Certificate, error) {
		if !strings.EqualFold(h.ServerName, host) {
			return nil, errors.New("unexpected TLS hostname")
		}
		return m.GetCertificate(h)
	}
	return config
}

func deploymentOrigin(domain string, next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if !strings.EqualFold(r.Host, domain) && !strings.EqualFold(r.Host, domain+":443") {
			w.WriteHeader(421)
			return
		}
		next.ServeHTTP(w, r)
	})
}
