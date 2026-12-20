package registry

import (
	"bytes"
	"context"
	"crypto/ed25519"
	"crypto/tls"
	"crypto/x509"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/netip"
	"slices"
	"strconv"
	"sync"
	"time"
)

// ProbePath is where a registering relay answers endpoint probes.
const ProbePath = "/.well-known/sprigs-registry/probe"

// DialFunc opens the TCP connection for one probe.
type DialFunc func(ctx context.Context, network, address string) (net.Conn, error)

// NoDial refuses every destination. It is the registry role's default: this
// build makes no external probes.
func NoDial(context.Context, string, string) (net.Conn, error) {
	return nil, errors.New("registry: external probes are disabled; configure a loopback route")
}

// RouteDialer dials only the listed destinations. Each key is a public
// address and port as a probe would dial it ("192.0.2.43:443"), each value a
// loopback listener that stands in for it. Everything else is refused. This is
// the only way the registry role reaches an endpoint in this build.
func RouteDialer(routes map[string]string) (DialFunc, error) {
	table := map[string]string{}
	for from, to := range routes {
		src, err := netip.ParseAddrPort(from)
		if err != nil {
			return nil, fmt.Errorf("registry: bad route source %q", from)
		}
		if canon, err := CanonicalAddresses([]string{src.Addr().String()}); err != nil || canon[0] != src.Addr().String() || src.String() != from {
			return nil, fmt.Errorf("registry: route source %q is not a canonical public address", from)
		}
		dst, err := netip.ParseAddrPort(to)
		if err != nil || !dst.Addr().IsLoopback() || dst.Port() == 0 {
			return nil, fmt.Errorf("registry: route target %q must be a loopback address and port", to)
		}
		table[from] = dst.String()
	}
	return func(ctx context.Context, network, address string) (net.Conn, error) {
		to, ok := table[address]
		if !ok || network != "tcp" {
			return nil, fmt.Errorf("registry: no loopback route for %s; external probes are disabled", address)
		}
		var d net.Dialer
		return d.DialContext(ctx, "tcp", to)
	}, nil
}

// HTTPSProber asks a relay, at one exact address, to sign a probe statement.
// It never resolves names, follows redirects or uses a proxy, and it bounds
// time and response size. Before publication (no Host) there is no name to
// verify a certificate against, so the owner's signature over the fresh token
// and the address is the proof. After publication the certificate must chain
// to Roots and match Host.
type HTTPSProber struct {
	Port    int            // default 443
	Roots   *x509.CertPool // trust anchors for hostname probes; nil trusts nothing
	Dial    DialFunc       // required, e.g. RouteDialer
	Timeout time.Duration  // per address, default 10 seconds
}

const maxProbeAnswer = 1024

func (p *HTTPSProber) Probe(ctx context.Context, st ProbeStatement) (string, error) {
	if p.Dial == nil {
		return "", errors.New("registry: prober has no dialer")
	}
	addr, err := netip.ParseAddr(st.Address)
	if err != nil {
		return "", err
	}
	port := p.Port
	if port == 0 {
		port = 443
	}
	target := net.JoinHostPort(addr.String(), strconv.Itoa(port))
	conf := &tls.Config{MinVersion: tls.VersionTLS12}
	host := target
	if st.Host != "" {
		roots := p.Roots
		if roots == nil {
			roots = x509.NewCertPool()
		}
		conf.ServerName, conf.RootCAs = st.Host, roots
		host = net.JoinHostPort(st.Host, strconv.Itoa(port))
	} else {
		conf.InsecureSkipVerify = true // no name yet; the signature is the proof
	}
	timeout := p.Timeout
	if timeout == 0 {
		timeout = 10 * time.Second
	}
	transport := &http.Transport{
		DialContext:            func(ctx context.Context, _, _ string) (net.Conn, error) { return p.Dial(ctx, "tcp", target) },
		TLSClientConfig:        conf,
		DisableKeepAlives:      true,
		MaxResponseHeaderBytes: 4096,
		TLSHandshakeTimeout:    timeout,
		ResponseHeaderTimeout:  timeout,
	}
	defer transport.CloseIdleConnections()
	client := &http.Client{Transport: transport, Timeout: timeout,
		CheckRedirect: func(*http.Request, []*http.Request) error { return errors.New("registry: probe redirected") }}
	body, _ := json.Marshal(st)
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, "https://"+host+ProbePath, bytes.NewReader(body))
	if err != nil {
		return "", err
	}
	req.Header.Set("Content-Type", "application/json")
	resp, err := client.Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return "", fmt.Errorf("registry: probe answered %d", resp.StatusCode)
	}
	data, err := io.ReadAll(io.LimitReader(resp.Body, maxProbeAnswer+1))
	if err != nil {
		return "", err
	}
	if len(data) > maxProbeAnswer {
		return "", errors.New("registry: probe answer too large")
	}
	var answer struct {
		Signature string `json:"signature"`
	}
	if err = strictJSON(data, &answer); err != nil {
		return "", err
	}
	return answer.Signature, nil
}

// Responder is the relay side of endpoint probes. It signs only statements
// for its own key, its registry zone and a registration it expects, at one of
// that registration's addresses.
type Responder struct {
	key  ed25519.PrivateKey
	zone string

	mu     sync.Mutex
	expect map[string][][]string // label -> acceptable address sets
}

func NewResponder(key ed25519.PrivateKey, zone string) *Responder {
	return &Responder{key: key, zone: zone, expect: map[string][][]string{}}
}

// Expect allows probes for label at exactly these addresses, for a claim or
// an update the relay has requested.
func (s *Responder) Expect(label string, addrs []string) error {
	canon, err := CanonicalAddresses(addrs)
	if err != nil {
		return err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	s.expect[label] = append(s.expect[label], canon)
	return nil
}

func (s *Responder) expected(st ProbeStatement) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	for _, set := range s.expect[st.Label] {
		if slices.Equal(set, st.Addresses) && slices.Contains(set, st.Address) {
			return true
		}
	}
	return false
}

func (s *Responder) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	if r.URL.Path != ProbePath || r.Method != http.MethodPost {
		http.NotFound(w, r)
		return
	}
	data, err := io.ReadAll(http.MaxBytesReader(w, r.Body, 4096))
	var st ProbeStatement
	if err != nil || strictJSON(data, &st) != nil {
		http.Error(w, "bad request", http.StatusBadRequest)
		return
	}
	if st.Action != "probe" || st.Zone != s.zone || st.Owner != PublicKey(s.key) || st.Token == "" ||
		(st.Host != "" && st.Host != st.Label+"."+s.zone) || !s.expected(st) {
		http.Error(w, "unexpected probe", http.StatusForbidden)
		return
	}
	w.Header().Set("Content-Type", "application/json")
	json.NewEncoder(w).Encode(map[string]string{"signature": Sign(s.key, st.Bytes())})
}
