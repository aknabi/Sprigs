package main

import (
	"crypto"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"net/url"
	"regexp"
	"testing"
	"time"

	"github.com/coreos/go-oidc/v3/oidc"
	"golang.org/x/oauth2"
)

// A local token endpoint and a disposable issuer key exercise the real JWT
// verifier and PKCE exchange. No external provider account or network is used.
func TestSignInReceipt(t *testing.T) {
	s, err := openSpool(t.TempDir(), token())
	if err != nil {
		t.Fatal(err)
	}
	if err = s.manage("Company", "manual"); err != nil {
		t.Fatal(err)
	}
	private, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatal(err)
	}
	const issuer = "https://accounts.example.test"
	const mode = "oidc-company"
	const id = "deviceA"
	enc := base64.RawURLEncoding.EncodeToString
	now := time.Now().Unix()
	flow := login{id, mode, token(), oauth2.GenerateVerifier(), now + 600}
	s.access.flows["begin"] = flow
	endpoint := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.FormValue("code_verifier") != flow.Verifier || r.FormValue("code") != "grant" {
			w.WriteHeader(403)
			return
		}
		claims, _ := json.Marshal(map[string]any{"iss": issuer, "aud": "client", "sub": "employee", "nonce": flow.Nonce, "exp": now + 300, "iat": now, "email": "petra@example.test", "email_verified": true})
		unsigned := enc([]byte(`{"alg":"RS256","typ":"JWT"}`)) + "." + enc(claims)
		digest := sha256.Sum256([]byte(unsigned))
		sig, err := rsa.SignPKCS1v15(rand.Reader, private, crypto.SHA256, digest[:])
		if err != nil {
			t.Error(err)
			return
		}
		w.Header().Set("Content-Type", "application/json")
		fmt.Fprintf(w, `{"access_token":"sample","token_type":"Bearer","id_token":"%s.%s"}`, unsigned, enc(sig))
	}))
	defer endpoint.Close()
	p := &provider{Issuer: issuer, Origin: "https://delivery.example.test", Subjects: []string{"employee"}}
	p.verifier = oidc.NewVerifier(issuer, &oidc.StaticKeySet{PublicKeys: []crypto.PublicKey{&private.PublicKey}}, &oidc.Config{ClientID: "client"})
	p.config = oauth2.Config{ClientID: "client", Endpoint: oauth2.Endpoint{AuthURL: issuer + "/authorize", TokenURL: endpoint.URL}}
	s.access.providers[mode] = p
	start := httptest.NewRecorder()
	s.ServeHTTP(start, httptest.NewRequest("GET", "/v3/signin?start=begin", nil))
	u, err := url.Parse(start.Header().Get("Location"))
	if err != nil || start.Code != 303 || u.Query().Get("nonce") != flow.Nonce || u.Query().Get("code_challenge") != oauth2.S256ChallengeFromVerifier(flow.Verifier) {
		t.Fatal("invalid redirect")
	}
	callback := httptest.NewRequest("GET", "/v3/callback?code=grant&state="+u.Query().Get("state"), nil)
	callback.AddCookie(start.Result().Cookies()[0])
	done := httptest.NewRecorder()
	s.ServeHTTP(done, callback)
	receipt := regexp.MustCompile("[0-9]{8}").FindString(done.Body.String())
	if done.Code != 200 || receipt == "" {
		t.Fatalf("missing receipt: %d", done.Code)
	}
	replay := httptest.NewRecorder()
	s.ServeHTTP(replay, callback)
	if replay.Code != 403 {
		t.Fatal("callback replay")
	}
	verify := func(key, code string) bool {
		w := httptest.NewRecorder()
		who, ok := s.verifyExternal(w, key, enroll{Mode: mode, Code: code}, now)
		return ok && who.Verified && who.Subject == issuer+"#employee"
	}
	if verify("deviceB", receipt) || verify(id, "") || verify(id, "wrong") || !verify(id, receipt) || verify(id, receipt) {
		t.Fatal("unexpected proof result")
	}
}
