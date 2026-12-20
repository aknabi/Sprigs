# Short-name registry core (internal)

This package is the local core of the proposed managed short-name registry, so that `hans@maker-relay` can resolve to `maker-relay.<zone>`. It is a library only. Nothing in the relay binary opens it yet. Production listeners, flags and defaults are unchanged, and public registration is **not available**. It uses its own SQLite database, separate from device admission (`access.go`) and the signed handle directory (`names*.go`). The database records the zone it was created for. Opening it with a different zone returns `ErrZone` before any lease or work changes, because every stored claim was signed for the original zone.

## What it does

- **Labels.** `Canonical` is the only grammar. It accepts ASCII only and folds upper case to lower case. A label has 3–32 characters, starts with a letter and ends with a letter or digit. It may contain letters, digits and single hyphens. Dots, a double hyphen (which also excludes `xn--`) and reserved infrastructure, mail and role names are refused. Availability, claims and lookups all use it.
- **Availability** is advisory. It reserves nothing and shares one decision function with claims, so the two cannot disagree.
- **Claims.** The registry issues a persisted, single-use challenge that expires after 5 minutes and is bound to one owner key and action. The relay signs `Sprigs/registry/v1/claim` with its Ed25519 key over the action, zone, owner, canonical label, canonical addresses and challenge. One transaction checks the challenge, inserts the pending claim and its work, marks the challenge used and writes an audit row. A partial unique index allows only one live claim per label.
- **Retries.** The same signed request, or the same owner with a fresh challenge, returns the stored claim. The revision and deadline stay the same. A used challenge cannot authorize any other request. Any other owner gets `ErrConflict`.
- **Pending work** has three steps. It probes the proposed addresses, writes DNS, then probes by hostname. The owner key must sign every probe answer before work moves on. `Step` leases one due item, calls the provider without holding a database lock and commits only while it still holds the lease. While a provider or probe call for a label is in flight, no other work for that label starts in this process, even after the call's database lease expires. Expiry, cleanup and a new owner's publication therefore all wait until the earlier call returns, so a late upsert or delete cannot overwrite a newer record or leave a stale one. Before and after each external call it checks the claim's 30-minute deadline. A late success never activates an expired claim. DNS is marked as possibly written before the provider call, so an abandoned claim always cleans up. Forward steps stop after `MaxAttempts` failures. The retry delay starts at 10 seconds, doubles and is capped. Cleanup keeps retrying at the capped delay.
- **Lifecycle.** `Close` does not wait. While any `Step` is running it returns the retryable `ErrInProgress` and the registry stays open and usable. Once no `Step` is running, it closes the database. After that, `Step` returns `ErrClosed` and a second `Close` returns nil. A successful `Close` therefore never leaves a provider or probe call behind for the next writer. The usual shutdown is to stop scheduling `Step`, retry `Close` until it succeeds, then open the next writer, which clears old leases and resumes the work.
- **States.** `pending` can become `active`, `abandoning` or `abandoned`. `abandoning` becomes `abandoned` after DNS cleanup. A pending claim that never reached DNS is released inline when it expires. Otherwise the label stays busy until cleanup finishes. Schema checks keep activated names out of the abandoned states. Active names are never released automatically.

## Assumptions to review

- The process that opens the database is the single writer. Opening clears leases left by a previous process. The in-flight guard is per process: a second handle is still safe for reservations, which the tests exercise, but its work is not fenced against the first, so it is not a supported deployment.
- A process that has exited sends no further provider calls. The 1B DNS adapter must bound each call with the context, wait until the provider reports the change as applied before returning, and reconcile the zone against the database after a restart. A provider call that timed out may still be applied later. Conditional or versioned provider writes would remove this assumption where the provider supports them.
- A call that hangs keeps its label busy until it returns. 1B must set provider and probe timeouts.
- The endpoint is one public IPv4 address, one public IPv6 address or one of each, on port 443. Only private, loopback, link-local, multicast and unspecified addresses are rejected. Documentation, benchmarking and CGNAT ranges are left to the 1B outbound safeguards, so tests can use RFC 5737 and RFC 3849 addresses.
- A pending claim cannot change its addresses. Changing addresses is a later signed update.
- The registry stores the label, owner key, addresses, the claim signature, a probe token, state, step, revision, timestamps, retry data and audit events. It stores no user handles, cards or messages.

## Not in this increment (1B and later)

The registry role, its flags and HTTP API, and the real HTTPS prober with outbound safeguards. The real DNS provider adapter limited to the zone. A dedicated signing key and the signed binding issued on activation. Reservation throttling and abuse limits. Signed, revision-checked updates and renewals, expiry of active names and quarantine. Lost-key recovery, disputes and operator audit access. Backup, restore and DNS reconciliation drills. Certificate issuance on the relay.

## Tests

From `relay`:

```sh
gofmt -l registry
go test ./...
go test -race ./registry
go test -race -count=50 -run 'Race|DuringWork|StaleLease|LateProvider|AnotherZone|Close' ./registry
```

The tests use a temporary database, a fake clock, two synthetic Ed25519 node keys, a fake idempotent DNS provider and a fake port-443 prober. All fakes are in `fakes_test.go`. Channels coordinate concurrency instead of sleeps. Nothing touches the network.
