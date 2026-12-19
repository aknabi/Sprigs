package push

import (
	"context"
	"crypto/tls"
	"encoding/json"
	"errors"
	"net"
	"time"
)

// Apple limits JWT refreshes to once per hour. Cache by validated origin
// within one immutable gateway so different keys and subjects never mix.
type webToken struct {
	value string
	renew time.Time
}

func (g *Gateway) webAuth(host string, now time.Time) (string, error) {
	g.mu.Lock()
	defer g.mu.Unlock()
	if token, ok := g.webTokens[host]; ok && now.Before(token.renew) {
		return token.value, nil
	}
	value, err := signed(g.vapid, map[string]any{"alg": "ES256", "typ": "JWT"}, map[string]any{
		"aud": "https://" + host, "sub": g.cfg.Subject, "exp": now.Add(2 * time.Hour).Unix(),
	})
	if err != nil {
		return "", err
	}
	g.webTokens[host] = webToken{value, now.Add(time.Hour)}
	return value, nil
}

// TestFailure is the only diagnostic returned to the owner. URL paths,
// credentials, response bodies and raw network errors may contain secrets.
type TestFailure struct {
	Kind   string `json:"kind"`
	Status int    `json:"status,omitempty"`
	Reason string `json:"reason,omitempty"`
}

func connectionFailure(err error) TestFailure {
	var dns *net.DNSError
	var cert *tls.CertificateVerificationError
	var netErr net.Error
	switch {
	case errors.As(err, &dns):
		return TestFailure{Kind: "dns"}
	case errors.As(err, &cert):
		return TestFailure{Kind: "certificate"}
	case errors.Is(err, context.DeadlineExceeded) || errors.As(err, &netErr) && netErr.Timeout():
		return TestFailure{Kind: "timeout"}
	default:
		return TestFailure{Kind: "connection"}
	}
}

func providerFailure(host string, status int, body []byte, forward bool) TestFailure {
	if forward {
		return TestFailure{Kind: "gateway", Status: status}
	}
	result := TestFailure{Kind: "provider", Status: status}
	if host != "web.push.apple.com" {
		return result
	}
	result.Kind = "apple"
	var reply struct {
		Reason string `json:"reason"`
	}
	if json.Unmarshal(body, &reply) != nil {
		return result
	}
	switch reply.Reason {
	case "BadTtl", "BadUrgency", "BadWebPushRequest", "BadWebPushTopic",
		"VapidPkHashMismatch", "IdleTimeout", "BadAuthorizationHeader", "BadJwtToken",
		"BadVapidPublicKey", "BadPath", "MethodNotAllowed", "PayloadTooLarge",
		"TooManyRequests", "InternalServerError", "ServiceUnavailable", "Shutdown":
		result.Reason = reply.Reason
	}
	return result
}
