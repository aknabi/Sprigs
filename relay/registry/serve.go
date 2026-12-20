package registry

import (
	"context"
	"crypto/x509"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"net/netip"
	"os"
	"os/signal"
	"path/filepath"
	"strings"
	"syscall"
	"time"
)

// Main runs the opt-in registry role: `relay registry -data DIR -zone Z ...`.
// Ordinary relays never call it. In this build the role is a local rehearsal:
// it listens on loopback only, serves only zones under the reserved .test
// domain, keeps DNS in a local zone file and dials endpoints only through
// explicit loopback routes.
func Main(args []string) error {
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	return run(ctx, args, nil, os.Stdout)
}

const signerLife = 365 * 24 * time.Hour

type roleFlags struct {
	data, zone, zonefile, listen, routes, ca, backup, audit string
	rotate                                                  bool
}

func parseRole(args []string) (roleFlags, error) {
	var f roleFlags
	fs := flag.NewFlagSet("registry", flag.ContinueOnError)
	fs.SetOutput(io.Discard)
	fs.StringVar(&f.data, "data", "", "exclusive registry data directory (database and signing keyring)")
	fs.StringVar(&f.zone, "zone", "", "managed zone; this build accepts only zones under .test")
	fs.StringVar(&f.zonefile, "zonefile", "", "local zone file standing in for the DNS provider (default DIR/zone/records.json)")
	fs.StringVar(&f.listen, "listen", "127.0.0.1:8795", "API address; loopback only in this build")
	fs.StringVar(&f.routes, "routes", "", "JSON map of public address:port to loopback address:port for endpoint probes")
	fs.StringVar(&f.ca, "ca", "", "PEM trust anchors for hostname probes (a disposable local CA)")
	fs.BoolVar(&f.rotate, "rotate", false, "rotate the signing key, keeping the old key published, then exit")
	fs.StringVar(&f.backup, "backup", "", "write a backup of the database and keyring to this new directory, then exit")
	fs.StringVar(&f.audit, "audit", "", "print the audit log for one label, then exit")
	if err := fs.Parse(args); err != nil {
		return f, err
	}
	if fs.NArg() != 0 || f.data == "" {
		return f, errors.New("registry: usage: relay registry -data DIR -zone NAME.test [-zonefile FILE] [-listen 127.0.0.1:PORT] [-routes FILE] [-ca FILE]")
	}
	if f.zonefile == "" {
		f.zonefile = filepath.Join(f.data, "zone", "records.json")
	}
	if !validZone(f.zone) || !strings.HasSuffix(f.zone, ".test") {
		return f, errors.New("registry: this build serves only local test zones under .test")
	}
	host, _, err := net.SplitHostPort(f.listen)
	if a, e := netip.ParseAddr(host); err != nil || e != nil || !a.IsLoopback() {
		return f, errors.New("registry: the registry role listens on a loopback address only in this build")
	}
	return f, nil
}

func lockDir(dir string) (*os.File, error) {
	if err := os.MkdirAll(dir, 0700); err != nil {
		return nil, err
	}
	f, err := os.OpenFile(filepath.Join(dir, ".registry.lock"), os.O_CREATE|os.O_RDWR, 0600)
	if err != nil {
		return nil, err
	}
	if err = syscall.Flock(int(f.Fd()), syscall.LOCK_EX|syscall.LOCK_NB); err != nil {
		f.Close()
		return nil, fmt.Errorf("registry: another process holds %s: %w", dir, err)
	}
	return f, nil
}

func loadRoutes(path string) (DialFunc, error) {
	if path == "" {
		return NoDial, nil
	}
	data, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	var routes map[string]string
	if err = strictJSON(data, &routes); err != nil {
		return nil, fmt.Errorf("registry: routes file: %w", err)
	}
	return RouteDialer(routes)
}

func loadRoots(path string) (*x509.CertPool, error) {
	pool := x509.NewCertPool()
	if path == "" {
		return pool, nil // no system roots: this build trusts only a local CA
	}
	data, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	if !pool.AppendCertsFromPEM(data) {
		return nil, errors.New("registry: no certificates in the CA file")
	}
	return pool, nil
}

// openRole opens everything in DIR without enabling writes.
func openRole(f roleFlags) (*Registry, *os.File, error) {
	lock, err := lockDir(f.data)
	if err != nil {
		return nil, nil, err
	}
	fail := func(err error) (*Registry, *os.File, error) { lock.Close(); return nil, nil, err }
	now := time.Now()
	keyPath := filepath.Join(f.data, KeyringFile)
	keys, err := LoadKeyring(keyPath)
	if errors.Is(err, os.ErrNotExist) {
		keys, err = CreateKeyring(keyPath, now, signerLife)
	}
	if err != nil {
		return fail(err)
	}
	zone, err := OpenZoneFile(f.zonefile, f.zone)
	if err != nil {
		return fail(err)
	}
	dial, err := loadRoutes(f.routes)
	if err != nil {
		return fail(err)
	}
	roots, err := loadRoots(f.ca)
	if err != nil {
		return fail(err)
	}
	reg, err := Open(filepath.Join(f.data, DatabaseFile), Config{Zone: f.zone, Now: time.Now, DNS: zone, Resolver: zone,
		Prober: &HTTPSProber{Dial: dial, Roots: roots}, Signer: keys, ReconcileBeforeWrites: true})
	if err != nil {
		return fail(err)
	}
	return reg, lock, nil
}

// run serves until ctx ends. ready, if set, receives the bound address.
func run(ctx context.Context, args []string, ready func(string), out io.Writer) error {
	f, err := parseRole(args)
	if err != nil {
		return err
	}
	reg, lock, err := openRole(f)
	if err != nil {
		return err
	}
	defer lock.Close()
	// Every path below closes only after the worker has returned, so Close
	// cannot meet a running Step.
	closeReg := reg.Close
	switch {
	case f.rotate:
		err = reg.RotateSigner(signerLife)
		if err == nil {
			err = json.NewEncoder(out).Encode(reg.SignerKeys())
		}
		return errors.Join(err, closeReg())
	case f.backup != "":
		return errors.Join(reg.Backup(f.backup), closeReg())
	case f.audit != "":
		entries, err := reg.Audit(f.audit)
		if err == nil {
			err = json.NewEncoder(out).Encode(entries)
		}
		return errors.Join(err, closeReg())
	}
	if err = reg.Reconcile(ctx); err != nil {
		return errors.Join(fmt.Errorf("registry: reconciliation failed, writes stay disabled: %w", err), closeReg())
	}
	ln, err := net.Listen("tcp", f.listen)
	if err != nil {
		return errors.Join(err, closeReg())
	}
	server := &http.Server{Handler: Handler(reg, ServerOptions{}), ReadHeaderTimeout: 5 * time.Second,
		ReadTimeout: 10 * time.Second, WriteTimeout: 20 * time.Second, IdleTimeout: 30 * time.Second, MaxHeaderBytes: 8192}
	work, stopWork := context.WithCancel(ctx)
	worked := make(chan struct{})
	go func() {
		defer close(worked)
		for work.Err() == nil {
			ok, err := reg.Step(work)
			if err != nil {
				log.Printf("registry work: %v", err)
			}
			if !ok || err != nil {
				select {
				case <-work.Done():
				case <-time.After(time.Second):
				}
			}
		}
	}()
	served := make(chan error, 1)
	go func() { served <- server.Serve(ln) }()
	log.Printf("registry rehearsal for %s on http://%s (loopback only, local zone file)", f.zone, ln.Addr())
	if ready != nil {
		ready(ln.Addr().String())
	}
	select {
	case <-ctx.Done():
		err = nil
	case err = <-served:
	}
	shutdown, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	stopWork()
	err = errors.Join(err, server.Shutdown(shutdown))
	<-worked
	return errors.Join(err, closeReg())
}
