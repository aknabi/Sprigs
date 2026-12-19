package push

import (
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"encoding/json"
	"errors"
	"net"
	"net/url"
	"strings"
	"testing"
	"time"
)

func TestWebAuthRefreshAndOrigin(t *testing.T) {
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	g := &Gateway{cfg: Config{Subject: "mailto:admin@example.org"}, vapid: key, webTokens: make(map[string]webToken)}
	now := time.Now()
	token := func(host string, offset time.Duration) string {
		t.Helper()
		value, err := g.webAuth(host, now.Add(offset))
		if err != nil {
			t.Fatal(err)
		}
		body, err := raw.DecodeString(strings.Split(value, ".")[1])
		var claims struct {
			Aud, Sub string
			Exp      int64
		}
		if err != nil || json.Unmarshal(body, &claims) != nil || claims.Aud != "https://"+host || claims.Sub != g.cfg.Subject || claims.Exp <= now.Add(offset).Unix() || claims.Exp > now.Add(offset+24*time.Hour).Unix() {
			t.Fatal("incorrect VAPID claims")
		}
		return value
	}
	const apple = "web.push.apple.com"
	first := token(apple, 0)
	if first == token("fcm.googleapis.com", time.Minute) || first != token(apple, time.Hour-time.Second) || first == token(apple, time.Hour) {
		t.Fatal("wrong origin or refresh interval")
	}
}

func TestWebDiagnosticRedaction(t *testing.T) {
	const apple = "web.push.apple.com"
	for _, tc := range []struct{ host, body, want string }{
		{apple, `{"reason":"BadJwtToken","extra":"private"}`, "BadJwtToken"},
		{apple, `{"reason":"VapidPkHashMismatch"}`, "VapidPkHashMismatch"},
		{apple, `{"reason":"private"}`, ""},
		{apple, `{"reason":"BadJwtToken"`, ""},
		{"example.org", `{"reason":"BadJwtToken"}`, ""},
	} {
		got := providerFailure(tc.host, 403, []byte(tc.body), false)
		if got.Reason != tc.want || got.Status != 403 {
			t.Fatalf("unexpected provider classification %+v", got)
		}
	}
	if got := providerFailure(apple, 502, []byte(`{"reason":"Shutdown"}`), true); got != (TestFailure{Kind: "gateway", Status: 502}) {
		t.Fatal(got)
	}
	for _, tc := range []struct {
		err  error
		kind string
	}{
		{&net.DNSError{Name: "private"}, "dns"},
		{&tls.CertificateVerificationError{Err: errors.New("private")}, "certificate"},
		{context.DeadlineExceeded, "timeout"},
		{errors.New("private"), "connection"},
	} {
		got := connectionFailure(&url.Error{Op: "POST", URL: "https://private.example.com", Err: tc.err})
		if got != (TestFailure{Kind: tc.kind}) {
			t.Fatal(got)
		}
	}
}
