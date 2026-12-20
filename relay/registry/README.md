# Short-name registry (local rehearsal)

This package is the proposed managed short-name registry, so that `hans@maker-relay` can resolve to `maker-relay.<zone>`. **Public short-name registration is not available.** In this build the registry is an explicitly opt-in role, `relay registry`, for local rehearsal only. It listens on loopback, serves only zones under the reserved `.test` domain, keeps DNS in a local zone file and reaches relay endpoints only through explicit loopback routes. It has no live DNS provider, no external probes, no public CA and no production credentials. Ordinary `relay` invocations never open it, and their flags, listeners and defaults are unchanged. They receive no registry or provider credentials.

The registry uses its own SQLite database and its own Ed25519 signing keyring, separate from device admission (`access.go`) and the signed handle directory (`names*.go`). The database records the zone it was created for. Opening it with a different zone returns `ErrZone` before any lease or work changes. Schema version 3 is required. Older internal databases are refused.

## What it does

- **Labels.** `Canonical` is the only grammar. It accepts ASCII only and folds upper case to lower case. A label has 3–32 characters, starts with a letter and ends with a letter or digit. It may contain letters, digits and single hyphens. Dots, a double hyphen (which also excludes `xn--`) and reserved infrastructure, mail and role names are refused.
- **Availability** is advisory. It reserves nothing and shares one decision function with claims. It reports `available`, `taken`, `busy`, `quarantined` or `invalid`.
- **Challenges.** Every write starts with a persisted, single-use challenge for one owner key and one action (`claim`, `update` or `renew`). It expires after 5 minutes. Each owner may hold 4 open challenges, and the registry holds at most 256 in total. Expired unused challenges are deleted when new ones are issued.
- **Claims.** The relay signs `Sprigs/registry/v1/claim` with its Ed25519 key over the action, zone, owner, canonical label, canonical addresses and challenge. One transaction checks the challenge, inserts the pending claim, marks the challenge used and writes an audit row. A partial unique index allows only one live claim per label. A retry of the same request, or the same owner with a fresh challenge, returns the stored claim. Any other owner gets `ErrConflict`. Each owner may hold 2 pending claims and the registry 64 in total.
- **Enrollment work** has three steps. First, each proposed address is probed separately. It must return the owner key's signature over a fresh token, the full address set and that address. Then DNS is written. Last, the controlled resolver must return exactly the published addresses. Each address is then probed again by hostname over HTTPS with certificate verification. Only then is the name activated and a binding issued. A pending claim has 30 minutes.
- **Work safety.** `Step` leases one due item, makes the external call without holding a database lock and commits only while it still holds the lease. While a provider or probe call for a label is in flight, no other work for that label starts in this process. Each operation is bounded by a 30-second context and each probe by 10 seconds. Deadlines and binding expiry are checked again at commit time, so a late success never activates, moves or extends a name. DNS is marked as possibly written before the call, so abandonment and expiry always clean up. Forward steps stop after `MaxAttempts` failures. Retries start at 10 seconds, double and are capped at 10 minutes. Cleanup and restore retry at the cap until they succeed.
- **Signed bindings.** Activation issues a `Sprigs/registry/v1/binding` statement signed by the registry keyring. It names the zone, label, host, owner key, addresses, revision, issue time, expiry and signer key ID. `VerifyBinding` checks the format, the validity window, the signer key's window and the signature against the published keys. Bindings are valid for 30 days.
- **Updates.** The owner signs `Sprigs/registry/v1/change` over the action, zone, owner, label, new addresses, the current binding revision and a challenge. A wrong owner gets `ErrOwner`. An earlier revision gets `ErrStale`. A name that is not active and idle gets `ErrNotActive`. The new addresses go through the same three steps. The old binding stays current until the new endpoint has proved possession, DNS has moved and the hostname check has passed. Only then is a new binding issued with a higher revision and the same expiry. An update that fails or runs out of time is abandoned. If DNS may have moved, the old addresses are restored.
- **Renewals** are signed the same way, without addresses. They issue a binding with a higher revision and an expiry of 30 days from now, never shorter than the current one.
- **Expiry and quarantine.** When a binding expires the name stops being served, DNS is removed and the label is quarantined. A quarantined label is never released or reassigned automatically. `Claim` returns `ErrQuarantined`. Schema checks keep activated names out of the abandoned states and require a binding for every active name.
- **Signer rotation.** `RotateSigner` adds a new key and stops signing with the old one. The old key stays published, and its bindings keep verifying, until the longest binding it signed has expired. Keys past their end are removed. A binding is never signed beyond its key's end. Keys last 365 days, so rotate at least 30 days before the current key ends. Otherwise signing fails closed.
- **Reconciliation.** In the role, writes are disabled (`ErrNotReconciled`, HTTP 503) until `Reconcile` has compared the zone with the database. An idle active name gets exactly its addresses. A name with work in progress, including an expired name awaiting cleanup, is left to that work. A record that the database does not hold is first quarantined in the database, with an audit row, and then removed from DNS. It can therefore never be handed to someone else.
- **Backup and restore.** `Backup` writes a consistent `VACUUM INTO` copy of the database and a copy of the keyring into a new private directory, and marks the copy as restored. When a restored copy is reconciled, every live revision is raised by 2^20 and current bindings are re-signed at the new revision. Bindings issued after the backup therefore cannot collide with new ones. DNS is repaired before writes resume.
- **Lifecycle.** `Close` returns the retryable `ErrInProgress` while any `Step`, `Reconcile` or `Backup` is running. After a successful `Close`, `Step` returns `ErrClosed`.

## The rehearsal role

```sh
relay registry -data DIR -zone names.test [-listen 127.0.0.1:8795] [-zonefile FILE] [-routes FILE] [-ca FILE]
```

- `-data` is an exclusive directory. A lock file stops a second process. It holds `registry.sqlite`, `signing/keyring.json` (mode 0600, created on first start) and, by default, `zone/records.json`.
- `-zone` must end in `.test`. `-listen` must be a loopback address. Anything else is refused.
- `-zonefile` is the local zone file that stands in for the DNS provider. It holds only direct children of the zone. Every write is read back before it is reported as done. Run only one role against a zone file.
- `-routes` is a JSON map from a public `address:port`, as a probe would dial it, to a loopback `address:port` serving the relay's probe endpoint. Unlisted destinations are refused. Without it, every probe fails.
- `-ca` is a PEM file with a disposable local CA. Hostname probes trust only this file, never the system roots. Without it they fail.
- `-rotate`, `-backup NEWDIR` and `-audit LABEL` are operator actions. They run against a stopped role's directory and exit.

The API listens on loopback and needs no accounts. Every write carries the owner's signature over a registry challenge.

| Method and path | Purpose |
|---|---|
| `GET /v1/availability?label=` | advisory availability |
| `GET /v1/claim?label=` | state of the claim holding a label |
| `GET /v1/binding?label=` | current signed binding of an active name |
| `GET /v1/keys` | zone and published signing keys |
| `POST /v1/challenge` | `{owner, action}` |
| `POST /v1/claim` | `{owner, label, addresses, challenge, signature}` |
| `POST /v1/update`, `POST /v1/renew` | `{owner, label, addresses, revision, challenge, signature}` |

Request bodies are limited to 4 KiB and must be exactly one JSON object with no unknown fields. Each client address may make 60 reads a minute (burst 30) and 6 writes a minute (burst 6). Up to 4,096 client addresses are tracked. Errors are stable codes such as `taken`, `quarantined`, `stale_revision`, `not_owner`, `throttled` (with `Retry-After`) and `not_ready`. Internal errors are not described. Rotation, backup and audit are not exposed over HTTP.

The relay side of a probe is `Responder`. It answers `POST /.well-known/sprigs-registry/probe` only for its own key and registry zone, and only for a label and address set it has asked for. The prober dials the exact address on port 443 and never resolves names. It does not use a proxy, follow redirects or keep connections open. Answers are limited to 4 KiB of headers and 1 KiB of body.

## Assumptions to review

- The process that holds the data directory is the single writer. The in-flight guard is per process.
- A provider call that timed out may still be applied later. The zone file confirms every write before returning, so this cannot happen in the rehearsal. A real adapter must bound calls, confirm changes and reconcile after restart. Conditional provider writes would remove the remaining risk.
- Before publication there is no hostname to verify a certificate against. The address probe therefore skips certificate verification. The proof is the owner signature over a fresh token, the address set and the dialed address. After publication the certificate must chain to the configured CA and match the hostname.
- The resolver is the zone file itself, so it agrees with the provider at once. A real resolver may lag. Confirmation then retries within the attempt and deadline limits.
- Expiry uses the registry clock. Relying parties must check `Expires` and the signer window against their own clock and fetch the published keys from the registry.
- Challenge issue is unauthenticated. The per-owner and total caps and the HTTP limits therefore bound storage and work. A real deployment also needs limits by network, and either proof of work or account rate limits.
- Endpoints are one public IPv4 address, one public IPv6 address or one of each, on port 443. Documentation ranges are accepted so tests can use RFC 5737 and RFC 3849 addresses. A real prober needs outbound safeguards against internal and special-use ranges.
- The registry stores labels, owner keys, addresses, claim signatures, probe tokens, states, revisions, signed bindings, timestamps, retry errors and audit events. It stores no user handles, cards or messages. The keyring stores private signing seeds and must stay private.

## Lost keys, suspension, disputes and audit

- **Lost relay key.** There is no recovery in this build. Without the owner key the name can be neither updated nor renewed. It expires at the end of its binding and is then quarantined, never reassigned automatically. Any recovery path needs a separately designed, out-of-band procedure with review.
- **Suspension** is not implemented. A future operator action should remove DNS and withhold bindings while the label stays held. It should be audited, and the owner should be told.
- **Disputes** are not handled automatically. The registry never reassigns quarantined or active names. Release or transfer needs a documented manual process, review and an audit trail. That process is not part of this build.
- **Audit access** is local to the operator. `relay registry -data DIR -zone Z -audit LABEL` prints the label's events as JSON. These cover claims, completed steps, retries with their error, abandonment, expiry, updates, renewals and quarantine at reconciliation. The API does not expose them.

## Not in this increment

A real DNS provider adapter and credentials, a real resolver, public listeners, outbound probe safeguards, certificate issuance on relays, discovery, app UI, suspension and release tooling, and any public deployment.

## Tests

From `relay`:

```sh
gofmt -l .
go vet ./...
go test ./...
go test -race ./...
go test -race -count=30 -run 'Race|DuringWork|StaleLease|LateProvider|AnotherZone|Close|Late|EndToEnd|Throttl|Role|Rotation|Restore|Reconcile|Expiry|Update' ./registry
```

The unit tests use a fake clock, synthetic Ed25519 keys, a fake idempotent DNS provider and a fake port-443 prober (`fakes_test.go`). `e2e_test.go` runs the enrollment over the real API, zone file, HTTPS prober, route dialer and responders on loopback TLS listeners. It uses a disposable test CA that issues only once the name resolves to the requesting relay. `serve_test.go` starts the role on `127.0.0.1:0` with temporary data. Nothing leaves the machine.
