package registry

import (
	"errors"
	"strings"
	"testing"
)

func TestCanonicalLabels(t *testing.T) {
	cases := []struct {
		in, want string
		err      error
	}{
		{"maker-relay", "maker-relay", nil},
		{"Maker-Relay", "maker-relay", nil},
		{"MAKER-RELAY", "maker-relay", nil},
		{"abc", "abc", nil},
		{"a1-b2", "a1-b2", nil},
		{strings.Repeat("a", 32), strings.Repeat("a", 32), nil},
		{"", "", ErrLabelEmpty},
		{"ab", "", ErrLabelLength},
		{strings.Repeat("a", 33), "", ErrLabelLength},
		{"maker.relay", "", ErrLabelDot},
		{"maker-relay.", "", ErrLabelDot},
		{".maker", "", ErrLabelDot},
		{"maker_relay", "", ErrLabelCharacters},
		{"maker relay", "", ErrLabelCharacters},
		{"maker@relay", "", ErrLabelCharacters},
		{"maker/relay", "", ErrLabelCharacters},
		{"mäker", "", ErrLabelCharacters},
		{"maker-relaý", "", ErrLabelCharacters},
		{"mаker", "", ErrLabelCharacters}, // Cyrillic a
		{"-maker", "", ErrLabelStart},
		{"1maker", "", ErrLabelStart},
		{"maker-", "", ErrLabelHyphen},
		{"xn--maker", "", ErrLabelHyphen},
		{"maker--relay", "", ErrLabelHyphen},
		{"admin", "", ErrLabelReserved},
		{"Support", "", ErrLabelReserved},
		{"WWW", "", ErrLabelReserved},
		{"registry", "", ErrLabelReserved},
		{"well-known", "", ErrLabelReserved},
		{"postmaster", "", ErrLabelReserved},
	}
	for _, c := range cases {
		got, err := Canonical(c.in)
		if got != c.want || !errors.Is(err, c.err) {
			t.Errorf("Canonical(%q) = %q, %v; want %q, %v", c.in, got, err, c.want, c.err)
		}
	}
}

func TestCanonicalAddresses(t *testing.T) {
	got, err := CanonicalAddresses([]string{"2001:db8::43", "192.0.2.43"})
	if err != nil || strings.Join(got, ",") != "192.0.2.43,2001:db8::43" {
		t.Fatalf("got %v, %v", got, err)
	}
	for _, bad := range [][]string{
		nil,
		{"192.0.2.1", "192.0.2.2"},
		{"2001:db8::1", "2001:db8::2"},
		{"192.0.2.1", "2001:db8::1", "198.51.100.1"},
		{"10.0.0.1"}, {"192.168.1.1"}, {"127.0.0.1"}, {"::1"}, {"169.254.1.1"},
		{"fe80::1"}, {"fd00::1"}, {"0.0.0.0"}, {"224.0.0.1"}, {"255.255.255.255"},
		{"::ffff:192.0.2.1"}, {"2001:DB8::1"}, {"192.0.2.1:443"}, {"relay.example"},
	} {
		if _, err := CanonicalAddresses(bad); !errors.Is(err, ErrAddresses) {
			t.Errorf("CanonicalAddresses(%q) accepted", bad)
		}
	}
}
