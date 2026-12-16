package main

import (
	"bufio"
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"strings"
	"time"
)

// First-time pairing from an iPhone SSH terminal. Talk to the same private
// APIs inside the container. Never print the relay's long-lived credential.
func phoneSetup(input io.Reader, output io.Writer) error {
	const origin = "http://127.0.0.1" + containerAdmin
	key, err := os.ReadFile(containerOperator)
	if err != nil {
		return errors.New("start the HTTPS deployment first")
	}
	client := http.Client{Timeout: 5 * time.Second, Transport: &http.Transport{Proxy: nil}, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	post := func(path string, data, out any) error {
		body, err := json.Marshal(data)
		if err != nil {
			return err
		}
		r, err := http.NewRequest("POST", origin+path, bytes.NewReader(body))
		if err != nil {
			return err
		}
		r.Header.Set("Content-Type", "application/json")
		r.Header.Set("Origin", origin)
		r.Header.Set("Authorization", "Bearer "+strings.TrimSpace(string(key)))
		res, err := client.Do(r)
		if err != nil {
			return err
		}
		defer res.Body.Close()
		if res.StatusCode == 403 {
			return errors.New("passkeys already enabled or access denied. Use the dashboard sign-in or recovery code")
		}
		if res.StatusCode != 200 && res.StatusCode != 201 {
			return errors.New("check the names and deployment mode, then try again")
		}
		return json.NewDecoder(res.Body).Decode(out)
	}
	var status struct {
		Setup     *struct{ HTTPS bool }
		PublicURL string
	}
	if err = post("/v3/admin", map[string]string{"action": "status"}, &status); err != nil {
		return err
	}
	reader := bufio.NewScanner(input)
	ask := func(label string) string {
		fmt.Fprint(output, label, " ")
		if !reader.Scan() {
			return ""
		}
		return strings.TrimSpace(reader.Text())
	}
	fresh := status.Setup != nil
	if fresh && !status.Setup.HTTPS || !fresh && status.PublicURL == "" {
		return errors.New("phone setup requires an HTTPS deployment")
	}
	domain := strings.TrimPrefix(status.PublicURL, "https://")
	name := ""
	if fresh {
		fmt.Fprintln(output, "New relay with 10 devices, invitation only, 7 days, 512 MiB storage and 50 GiB monthly downloads. Push and federation off.")
		name = ask("Relay name?")
		domain = strings.ToLower(ask("Chat hostname?"))
		if !validLabel(name, 80) || !validDomain(domain) {
			return errors.New("check the relay name and chat hostname")
		}
	}
	host := strings.ToLower(ask("Separate dashboard hostname?"))
	admin := ask("Administrator name?")
	if !adminName.MatchString(admin) || !validDomain(host) || host == domain {
		return errors.New("choose a separate hostname and a simple administrator name")
	}
	fmt.Fprintf(output, "Chat at %s. Public dashboard sign-in at %s. Both DNS names must point here on TCP 443. Certificate names are public.\n", domain, host)
	fmt.Fprintln(output, "Review https://letsencrypt.org/repository/ before continuing.")
	if ask("Type ACCEPT to confirm domain control and accept the certificate terms.") != "ACCEPT" {
		return errors.New("cancelled")
	}
	if fresh {
		settings := setupChoices{Name: name, Domain: domain, Terms: true, Access: "invite", Devices: 10, Hours: 168, MediaMiB: 512, DownloadsMiB: 51200}
		var result struct{ OK bool }
		if err = post("/v3/admin", map[string]any{"action": "initialize", "settings": settings}, &result); err != nil {
			return err
		}
		for range 30 {
			res, e := client.Get(origin + "/ready")
			if e == nil {
				res.Body.Close()
				if res.StatusCode == 204 {
					break
				}
			}
			time.Sleep(500 * time.Millisecond)
		}
	}
	var reply struct{ Link string }
	if err = post("/v3/console", securityCommand{Action: "bootstrap", Name: admin, Domain: host, Terms: true}, &reply); err != nil {
		return err
	}
	if !strings.HasPrefix(reply.Link, "https://"+host+"/ui/admin.html#join=") {
		return errors.New("unexpected setup response")
	}
	fmt.Fprintln(output, "Open this private link in Safari within 10 minutes. Do not share or log it.")
	fmt.Fprintln(output, reply.Link)
	return nil
}
