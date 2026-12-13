# First-party security audit · 13 December 2026

**Release decision — sample data only.** No production use, confidential conversations, public relay deployment or claims of end-to-end encryption. The current work is an engineering prototype. The separate design describes intended protections.

## Review scope and evidence

Reviewed the Kotlin model, browser bridge and DOM rendering, local storage boundaries, native starter configuration, relay authorization and persistence, and packaging. Exercised local synthetic data with policy tests, four browser contexts, the Go race detector, Go vet and a Docker protocol probe. This is a first-party secure-code and design review. No external systems or live users were tested. No independent audit, native device evaluation, cryptographic protocol verification, penetration test or complete dependency advisory assessment has occurred.

## Release blockers

| Priority | Finding | Required closure and evidence |
| --- | --- | --- |
| Critical | Every demo identity is selectable. The browser contains the full simulated dataset and trusts the harness to identify an actor. Hiding a row or deleting locally changes a view. It is not secure erasure. | Remove demo selectors and test data from real builds. Derive actors from pinned authenticated device credentials. Store per-profile data separately and prove another identity cannot access it. |
| Critical | No production MLS session, authenticated message protocol, biometric key release or protected history. The runner wraps test commands with keys it controls. | Integrate a reviewed library, signed enrollment, secure storage, one-use invitation binding and replay-resistant transactions. Independently validate forward secrecy, crash recovery and membership changes. |
| High | In-memory join cutoffs depend on local order. Stale or delayed traffic and a changed roster need authenticated ordering. A group invitation currently lives only in memory. | Bind owner role, recipient, roster, profile, expiry, generation and unique invitation ID. Enforce separate group routes and direct capabilities on both send and receive. Exercise removal and rejoin after an offline interval. |
| High | Relay HTTP is local plaintext. Bearer credentials confer their scope. No production device provisioning, credential renewal, TLS, per-source throttling or distributed revocation exists. | Retain loopback-only tests. Deploy only behind reviewed authenticated TLS and management isolation with rotation, abuse limits and tested revocation. Never embed the admin token in a client. |
| High | Snapshot writes scale with total data and rely on a single process. Full crash consistency, clock rollback, retained temp files, secure deletion and service availability remain unresolved. | Replace with transactional storage, enforce data lifetimes, test power cuts and storage faults, verify no expired payloads return, document backup deletion and bound work per tenant. |
| High | Hidden PINs, silent notification filtering, secure media processing and key recovery are design items. No coercion protection is available. | Keep these features unavailable until independently reviewed. Test notification surfaces, browser history, OS caches, accessibility, backups and offline guessing. Never guarantee safety under pressure. |
| High | A compromised web origin can change delivered scripts. Current prototype has no browser enrollment or linked-device revocation. | Define trust in the hosting origin, control builds and updates, disallow third-party scripts, assess local key protection, support remote unlinking and document the residual risk. |
| Medium | Native shells have not been compiled or run. Debug identifiers and development signing settings remain. | Test release artifacts, permissions, backup exclusions, platform unlock, background behavior, supported foldables and complete dependency inventory on supported devices. |

## Changes verified during this pass

- The relay validates the write capability before consuming the upload and checks it again after I/O. It rejects ambiguous authorization fields and URL queries. Expiry now examines each record individually. The spool stores high-entropy capability hashes instead of plaintext tokens. Test logs omit credentials.
- Requests to a different mailbox with a valid token from another slot are denied. Parallel duplicate requests produce one stored record. An acknowledgment leaves a short-lived retry marker. Revocation invalidates later access.
- The demo now treats group ownership, membership and direct relationships independently. New members see no previous messages even after a move. Tests cover a non-owner invitation attempt, declined invitation, a frozen conversation and two group members without a direct connection.
- The web page uses escaped user strings, self-hosted scripts, a restrictive content security policy, blocked script network connections and no message persistence. Browser tests treat user markup as text. Avoid putting private content in the demo under any circumstances.

**Before a pilot** record responsible reviewers for each blocker, preserve evidence and rerun the suite on the exact candidate build. Commission outside review before allowing private inboxes.
