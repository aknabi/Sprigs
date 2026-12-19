// Run as the packaged relay user on an isolated Compose test network.
// A cached HTTPS certificate can mask broken DNS and trust store access.
package main

import (
	"crypto/x509"
	"fmt"
	"log"
	"net"
	"os"
)

func main() {
	if os.Geteuid() != 65532 {
		log.Fatal("expected the unprivileged relay user")
	}
	for _, path := range []string{"/etc/resolv.conf", "/etc/ssl/certs/ca-certificates.crt", "/usr/share/licenses/sprigs/credits.txt"} {
		if data, err := os.ReadFile(path); err != nil || len(data) == 0 {
			log.Fatalf("missing or unreadable %s (%v)", path, err)
		}
	}
	roots, err := x509.SystemCertPool()
	if err != nil || len(roots.Subjects()) == 0 {
		log.Fatal("no trusted certificates in image")
	}
	if _, err := net.LookupHost("relay"); err != nil {
		log.Fatal(err)
	}
	fmt.Println("PASS relay user can resolve Docker DNS and read CA roots and credits")
}
