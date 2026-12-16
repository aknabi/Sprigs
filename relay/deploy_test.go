package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func pilotSetup() setupChoices {
	return setupChoices{Name: "Friends", Access: "invite", Devices: 10, Hours: 168, MediaMiB: 1024, DownloadsMiB: 51200, TransferGiB: 50}
}
func TestSetupValidation(t *testing.T) {
	v := pilotSetup()
	if _, err := v.initial(false, "owner"); err != nil {
		t.Fatal(err)
	}
	v.Domain = " Chat.EXAMPLE.org "
	if _, err := v.initial(true, "owner"); err == nil {
		t.Fatal("missing certificate consent")
	}
	v.Terms = true
	d, err := v.initial(true, "owner")
	if err != nil || d.Installation.Domain != "chat.example.org" {
		t.Fatal("hostname normalization", err)
	}
	for _, host := range []string{"", "localhost", "local.test:443", "a.b.", "*.example.org", "https://example.org", "127.0.0.1", "example.org/path", "admin.local", "-a.example", "bad name.example", "a..org"} {
		if validDomain(host) {
			t.Error("allowed hostname", host)
		}
	}
	for _, change := range []func(*setupChoices){
		func(c *setupChoices) { c.Access = "open" }, func(c *setupChoices) { c.Hours = 1 },
		func(c *setupChoices) { c.Name = " " }, func(c *setupChoices) { c.Devices = 10001 },
		func(c *setupChoices) { c.MediaMiB = 127 }, func(c *setupChoices) { c.MediaMiB = 65537 },
		func(c *setupChoices) { c.DownloadsMiB = -1 }, func(c *setupChoices) { c.SnapshotsMiB = 10 },
		func(c *setupChoices) { c.Network = true }, func(c *setupChoices) { c.TransferGiB = -1 },
		func(c *setupChoices) { c.Domain = "example.com" }, func(c *setupChoices) { c.Terms = true },
	} {
		c := pilotSetup()
		change(&c)
		if _, err := c.initial(false, "owner"); err == nil {
			t.Errorf("accepted invalid policy %+v", c)
		}
	}
}

func TestSetupOnlyOnce(t *testing.T) {
	dir := t.TempDir()
	key := token()
	s, err := openSpool(dir, key)
	if err != nil {
		t.Fatal(err)
	}
	g := &setupGate{spool: s, members: filepath.Join(dir, "members.json"), configured: make(chan *installation, 2)}
	handler := localControl(g)
	call := func(secret, body, host, origin string) int {
		r := httptest.NewRequest(http.MethodPost, "/v3/admin", strings.NewReader(body))
		r.Host = host
		r.Header.Set("Origin", origin)
		r.Header.Set("Content-Type", "application/json")
		r.Header.Set("Authorization", "Bearer "+secret)
		w := httptest.NewRecorder()
		handler.ServeHTTP(w, r)
		return w.Code
	}
	const host = "127.0.0.1:8791"
	const origin = "http://" + host
	data, _ := json.Marshal(map[string]any{"action": "initialize", "settings": pilotSetup()})
	body := string(data)
	if call(token(), body, host, origin) != 403 || call(key, body, "not-local.example", "") != 403 || call(key, body, host, "https://other.example") != 403 {
		t.Fatal("invalid credentials or origin allowed")
	}
	if call(key, body+"{}", host, origin) != 400 || call(key, `{"action":"initialize","settings":{"access":"open"}}`, host, origin) != 400 || call(key, `{"action":"status"}`, host, origin) != 200 {
		t.Fatal("request validation")
	}
	if _, err := os.Stat(g.members); !os.IsNotExist(err) {
		t.Fatal("wrote an invalid configuration")
	}
	results := make(chan int, 2)
	for range 2 {
		go func() { results <- call(key, body, host, origin) }()
	}
	a, b := <-results, <-results
	if (a != 201 || b != 409) && (a != 409 || b != 201) {
		t.Fatal("duplicate setup", a, b)
	}
	config := <-g.configured
	if config.OwnerDigest != s.admin || config.valid(true) {
		t.Fatal("wrong owner or mode")
	}
	if err := s.manage("ignored", "open"); err != nil {
		t.Fatal(err)
	}
	if s.mediaCapacity() != 1<<30 || !s.access.allows("invite") || s.access.allows("open") || s.access.copy().Installation == nil {
		t.Fatal("policy lost on load")
	}
	if _, _, err := s.containerSetup(dir, true); err == nil {
		t.Fatal("deployment mode changed")
	}
	s.admin = hash([]byte(token()))
	if _, _, err := s.containerSetup(dir, false); err == nil {
		t.Fatal("wrong operator")
	}
	if _, err := operatorCredential(filepath.Join(dir, "operator"), dir); err == nil {
		t.Fatal("replaced lost owner key")
	}
}

func TestWizardSeesPristineVolumeBeforeMailOpens(t *testing.T) {
	dir := t.TempDir()
	s, err := prepareSpool(dir, token())
	if err != nil {
		t.Fatal(err)
	}
	if entries, err := os.ReadDir(dir); err != nil || len(entries) != 0 {
		t.Fatal("mail created before setup", entries, err)
	}
	if err := s.openMail(); err != nil {
		t.Fatal(err)
	}
	defer s.db.Close()
	if _, err := os.Stat(filepath.Join(dir, "mail.sqlite")); err != nil {
		t.Fatal(err)
	}
}
