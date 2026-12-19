package main

import (
	"crypto/subtle"
	"encoding/json"
	"errors"
	"os"
	"regexp"
)

type operator struct {
	Name   string `json:"name"`
	Role   string `json:"role"`
	Digest string `json:"sha256,omitempty"`
}

func validRole(role string) bool { return role == "owner" || role == "viewer" || role == "registrar" }

type adminPermission int

const (
	adminForbidden adminPermission = iota
	adminUnknownAction
	adminAllowed
	adminConfirm
)

// Every owner-only action needs confirmation, including restoring access
// to a suspended device. Distinguish invalid commands from missing privileges.
func (op operator) authorize(action string) adminPermission {
	switch action {
	case "status":
		if validRole(op.Role) {
			return adminAllowed
		}
	case "invite", "cancel", "approve", "deny", "label":
		if op.Role == "registrar" || op.Role == "owner" {
			return adminAllowed
		}
	case "enableWebPush", "disableWebPush", "testWebPush", "policy", "cleanup", "revoke", "suspend", "resume", "pausePeer", "resumePeer":
		if op.Role == "owner" {
			return adminConfirm
		}
	default:
		if op.Role == "owner" {
			return adminUnknownAction
		}
	}
	return adminForbidden
}

// The original service secret still derives pair capabilities. It cannot log in
// when named operators are configured. Changes take effect on restart.
func loadOperators(path, serviceDigest string) ([]operator, error) {
	if path == "" {
		return nil, nil
	}
	invalid := errors.New("invalid private operators file: expected unique names and key hashes, at least one owner")
	info, err := os.Lstat(path)
	if err != nil {
		return nil, err
	}
	if !info.Mode().IsRegular() || info.Mode().Perm()&0077 != 0 || info.Size() > 65536 {
		return nil, invalid
	}
	data, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	var list []operator
	if json.Unmarshal(data, &list) != nil || len(list) > 128 {
		return nil, invalid
	}
	names := map[string]bool{}
	hashes := map[string]bool{serviceDigest: true}
	validName := regexp.MustCompile("^[a-z][a-z0-9._-]{0,47}$")
	validDigest := regexp.MustCompile("^[0-9a-f]{64}$")
	owner := false
	for _, op := range list {
		if !validName.MatchString(op.Name) || !validDigest.MatchString(op.Digest) || names[op.Name] || hashes[op.Digest] {
			return nil, invalid
		}
		names[op.Name] = true
		hashes[op.Digest] = true
		if !validRole(op.Role) {
			return nil, invalid
		}
		owner = owner || op.Role == "owner"
	}
	if !owner {
		return nil, invalid
	}
	return list, nil
}

func (s *spool) authenticateOperator(raw string) (operator, bool) {
	var match operator
	digest := hash([]byte(raw))
	if len(raw) < 32 {
		return match, false
	}
	list := s.operators
	if list == nil {
		list = []operator{{Name: "operator", Role: "owner", Digest: s.admin}}
	}
	for _, op := range list {
		if subtle.ConstantTimeCompare([]byte(op.Digest), []byte(digest)) == 1 {
			match = op
		}
	}
	match.Digest = ""
	return match, match.Name != ""
}
