package registry

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestRoleRefusesNonLocalSettings(t *testing.T) {
	dir := t.TempDir()
	for _, args := range [][]string{
		{},
		{"-zone", "names.test"},
		{"-data", dir},
		{"-data", dir, "-zone", "names.example"},
		{"-data", dir, "-zone", "test"},
		{"-data", dir, "-zone", "names.test", "-listen", "0.0.0.0:8795"},
		{"-data", dir, "-zone", "names.test", "-listen", "192.0.2.1:8795"},
		{"-data", dir, "-zone", "names.test", "-listen", "localhost:8795"},
		{"-data", dir, "-zone", "names.test", "-listen", ":8795"},
		{"-data", dir, "-zone", "names.test", "extra"},
		{"-data", dir, "-zone", "names.test", "-unknown"},
	} {
		if _, err := parseRole(args); err == nil {
			t.Errorf("accepted %q", args)
		}
	}
	f, err := parseRole([]string{"-data", dir, "-zone", "names.test", "-listen", "[::1]:0"})
	if err != nil || f.zonefile != filepath.Join(dir, "zone", "records.json") {
		t.Fatalf("%+v %v", f, err)
	}

	routes := filepath.Join(dir, "routes.json")
	os.WriteFile(routes, []byte(`{"192.0.2.1:443":"192.0.2.2:443"}`), 0600)
	ca := filepath.Join(dir, "ca.pem")
	os.WriteFile(ca, []byte("not a certificate"), 0600)
	for _, extra := range [][]string{{"-routes", routes}, {"-ca", ca}} {
		args := append([]string{"-data", filepath.Join(dir, "d"), "-zone", "names.test"}, extra...)
		if err := run(context.Background(), args, nil, nil); err == nil {
			t.Errorf("started with %q", extra)
		}
	}
}

func TestRoleServesOnLoopbackAndLocksItsData(t *testing.T) {
	dir := filepath.Join(t.TempDir(), "registry")
	args := []string{"-data", dir, "-zone", "names.test", "-listen", "127.0.0.1:0"}
	ctx, cancel := context.WithCancel(context.Background())
	addr := make(chan string, 1)
	done := make(chan error, 1)
	go func() { done <- run(ctx, args, func(a string) { addr <- a }, nil) }()
	var base string
	select {
	case a := <-addr:
		base = "http://" + a
	case err := <-done:
		t.Fatal(err)
	case <-time.After(10 * time.Second):
		t.Fatal("not ready")
	}
	resp, err := http.Get(base + "/v1/keys")
	if err != nil {
		t.Fatal(err)
	}
	var keys struct {
		Zone string
		Keys []SignerKey
	}
	json.NewDecoder(resp.Body).Decode(&keys)
	resp.Body.Close()
	if keys.Zone != "names.test" || len(keys.Keys) != 1 {
		t.Fatalf("%+v", keys)
	}
	n := newNode(t)
	resp, err = http.Post(base+"/v1/challenge", "application/json", strings.NewReader(`{"owner":"`+n.owner+`","action":"claim"}`))
	if err != nil || resp.StatusCode != 200 {
		t.Fatalf("writes not enabled after reconciliation: %v %v", resp, err)
	}
	resp.Body.Close()

	if err = run(context.Background(), args, nil, nil); err == nil || !strings.Contains(err.Error(), "another process") {
		t.Fatalf("second process on the same data: %v", err)
	}
	cancel()
	select {
	case err = <-done:
		if err != nil {
			t.Fatal(err)
		}
	case <-time.After(10 * time.Second):
		t.Fatal("did not stop")
	}
	for _, p := range []string{DatabaseFile, KeyringFile} {
		if info, err := os.Stat(filepath.Join(dir, p)); err != nil || info.Mode().Perm() != 0600 {
			t.Errorf("%s: %v", p, err)
		}
	}

	// Operator modes run against the stopped role's data and exit.
	var out bytes.Buffer
	if err = run(context.Background(), append(args, "-rotate"), nil, &out); err != nil {
		t.Fatal(err)
	}
	var rotated []SignerKey
	if json.Unmarshal(out.Bytes(), &rotated) != nil || len(rotated) != 2 {
		t.Fatalf("rotate: %s", out.String())
	}
	out.Reset()
	if err = run(context.Background(), append(args, "-audit", "maker-relay"), nil, &out); err != nil {
		t.Fatal(err)
	}
	backup := filepath.Join(t.TempDir(), "backup")
	if err = run(context.Background(), append(args, "-backup", backup), nil, nil); err != nil {
		t.Fatal(err)
	}
	if err = run(context.Background(), append(args, "-backup", backup), nil, nil); err == nil {
		t.Fatal("overwrote a backup")
	}
	if keys, err := LoadKeyring(filepath.Join(backup, KeyringFile)); err != nil || len(keys.Public(time.Now())) != 2 {
		t.Fatalf("backup keyring: %v", err)
	}
	// The backup opens as a registry for the same zone.
	if err = run(context.Background(), []string{"-data", backup, "-zone", "names.test", "-audit", "maker-relay"}, nil, &out); err != nil {
		t.Fatal(err)
	}
	if err = run(context.Background(), []string{"-data", backup, "-zone", "other.test", "-audit", "maker-relay"}, nil, &out); err == nil {
		t.Fatal("backup opened for another zone")
	}
}
