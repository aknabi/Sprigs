package push

import (
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/x509"
	"encoding/pem"
	"golang.org/x/oauth2"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
)

func TestHints(t *testing.T) {
	key, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	b, _ := x509.MarshalPKCS8PrivateKey(key)
	path := t.TempDir() + "/key"
	os.WriteFile(path, pem.EncodeToMemory(&pem.Block{Type: "PRIVATE KEY", Bytes: b}), 0600)
	g, err := New(Config{Secret: strings.Repeat("x", 32), APNS: &APNS{Team: "TEAM", KeyID: "kid", Topic: "example.test", KeyFile: path, Sandbox: true}, WebHosts: []string{"web.example"}, UnifiedHosts: []string{"up.example"}, VAPIDFile: path, Subject: "mailto:dev@example.org"})
	if err != nil {
		t.Fatal(err)
	}
	g.allowed["fcm"] = true
	g.project = "test"
	g.auth = oauth2.StaticTokenSource(&oauth2.Token{AccessToken: "access"})
	if len(g.PublicKey()) != 87 {
		t.Fatal("public key")
	}
	for _, bad := range []string{"http://web.example/a", "https://web.example:99/x", "https://web.example@evil.test/x", "https://127.0.0.1/x", "https://web.example.evil.test/x", "https://web.example/"} {
		if g.Valid(Target{"web", bad}) {
			t.Fatal(bad)
		}
	}
	for _, dest := range []Target{{"web", "https://web.example/id"}, {"unified", "https://up.example/id"}, {"apns", strings.Repeat("a", 64)}, {"fcm", strings.Repeat("a", 64)}} {
		if !g.Valid(dest) {
			t.Fatal(dest.Provider)
		}
		r, e := g.request(context.Background(), dest)
		if e != nil {
			t.Fatal(e)
		}
		switch dest.Provider {
		case "apns":
			body, _ := io.ReadAll(r.Body)
			if string(body) != "{\"aps\":{\"content-available\":1}}" || r.Header.Get("apns-priority") != "5" || r.Header.Get("apns-push-type") != "background" || r.Host != "api.sandbox.push.apple.com" {
				t.Fatal("Apple visible payload")
			}
		case "fcm":
			body, _ := io.ReadAll(r.Body)
			if strings.Contains(string(body), "notification") || !strings.Contains(string(body), "\"data\":{\"wake\":\"1\"}") || r.Header.Get("Authorization") != "Bearer access" {
				t.Fatal("FCM payload")
			}
		default:
			if r.Body != nil || r.Header.Get("TTL") != "60" || strings.HasPrefix(r.Header.Get("Authorization"), "vapid t=") != (dest.Provider == "web") {
				t.Fatal("endpoint payload")
			}
		}
	}
	h, e := g.Handler()
	if e != nil {
		t.Fatal(e)
	}
	reply := httptest.NewRecorder()
	h.ServeHTTP(reply, httptest.NewRequest("POST", "/wake", nil))
	if reply.Code != 403 {
		t.Fatal("unauthenticated forwarding")
	}
	g.client.Transport = transport(func(r *http.Request) (*http.Response, error) {
		if r.Host != "up.example" {
			t.Fatal("unapproved endpoint")
		}
		return &http.Response{StatusCode: 410, Body: http.NoBody}, nil
	})
	server := httptest.NewServer(h)
	defer server.Close()
	f, e := New(Config{Forward: server.URL + "/wake", Secret: g.cfg.Secret, Providers: []string{"unified"}})
	if e != nil || f.Send(context.Background(), Target{"unified", "https://up.example/id"}) != Gone {
		t.Fatal("permanent failure not forwarded", e)
	}
}

type transport func(*http.Request) (*http.Response, error)

func (f transport) RoundTrip(r *http.Request) (*http.Response, error) { return f(r) }

func TestDeliveryResult(t *testing.T) {
	for _, tt := range []struct {
		provider string
		status   int
		body     string
		want     Result
	}{
		{"apns", 200, "", Sent},
		{"web", 404, "", Gone},
		{"unified", 410, "", Gone},
		{"apns", 400, `{"reason":"BadDeviceToken"}`, Gone},
		{"apns", 400, `{"message":"BadDeviceToken"}`, Failed},
		{"fcm", 404, `{"error":{"details":[{"errorCode":"UNREGISTERED"}]}}`, Gone},
		{"fcm", 404, `{"error":{"message":"UNREGISTERED"}}`, Failed},
		{"fcm", 404, `{"error":{"details":[{"errorCode":"UNREGISTERED"}`, Failed},
		{"fcm", 503, "", Failed},
	} {
		if got := deliveryResult(tt.provider, tt.status, []byte(tt.body)); got != tt.want {
			t.Errorf("%s %d %q: got %d want %d", tt.provider, tt.status, tt.body, got, tt.want)
		}
	}
}
