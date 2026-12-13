# First-party security audit · 13 December 2026

**Release decision — sample data only.** No production use, confidential conversations, public relay deployment or claims of production security. The current work is an engineering prototype. The separate design describes intended protections.

## Review scope and evidence

Reviewed the Kotlin model, browser bridge and DOM rendering, local storage boundaries, native starter configuration, relay authorization and persistence, and packaging. Exercised local synthetic data with policy tests, four browser contexts, the Go race detector, Go vet and a Docker protocol probe. This is a first-party secure-code and design review. No external systems or live users were tested. No independent audit, native device evaluation, cryptographic protocol verification, penetration test or complete dependency advisory assessment has occurred.

## Connected Android review

The [Android contract](../protocol/MOBILE.md) documents the separate persistent client. Its encrypted file is excluded from backup. The foreground worker commits incoming application changes before acknowledgment. Tests include failed storage, restart, duplicate claims, cancellation, peer consent, group permissions and withdrawal. Reviewed edge cases include suppressing hidden topics from drafts and alerts, refusing remote moves that expose hidden text, and discarding unsent traffic when a connection ends.

**Outstanding high risks** include manual key comparison, no forward secrecy, installation identifiers that can be reset, no independent group authentication and a trusted forwarding owner. Blocked people may still participate in groups owned by someone else. The server sees linkable installation credentials and traffic metadata. The local HTTP pairing service and custom link scheme are unsuitable for public distribution. A copied invitation can be claimed before its intended recipient.

The PIN view is a display filter. The running process holds decrypted content, and app lock does not bind key release to a biometric operation. Alternate PINs do not establish forensic deniability. Backups, clipboard sharing, keyboards, accessibility services, simulator operators and compromised devices require separate review. No physical biometric, coercion or independent security evaluation has been completed.

## Earlier debug relay test

The [test protocol](../protocol/PAIR.md) exchanges encrypted sample messages between two independently keyed clients. The Kotlin and Swift peers generate their own P-256 private keys and derive a distinct AES-GCM key for each direction and message ID. The separate browser harness continues to hold its synthetic keys. Neither the browser nor the sample inbox connects to the phone session.

- Verified that replacing a public key changes the safety code, that both approvals are necessary and that corrupted tags and substituted IDs fail before display or acknowledgment. The relay spool contained the public introductions and sealed application data. This evidence covers the tested inputs only.
- **Critical for production.** An intermediary can impersonate both peers if the users skip comparing every group of the safety code over an independent channel. The button records a human decision. It cannot verify that comparison. A compromised session secret exposes recorded traffic in both directions. No identity continuity, ratchet or compromise recovery exists.
- **High.** A first malformed item can block further delivery. An in-memory acknowledgment can lose messages on a crash. There is no protected history, secure erasure or recovery. A malicious relay can still withhold and reorder envelopes. The current short test has no binding to persistent topics, profiles, groups or accounts.
- **High.** HTTP exposes bearer tokens to the local endpoint. The runner prints setup secrets on the operator terminal for manual tests. Trust only a private test host, its local device forwarding and the intended devices. Do not retain terminal output or paste setup codes into issues. Clear the clipboard after setup. The debug clients disable redirects and restrict destinations to loopback. Both Android variants now request network permission for the connected launcher.

## Release blockers

| Priority | Finding | Required closure and evidence |
| --- | --- | --- |
| Critical | Every demo identity is selectable. The browser contains the full simulated dataset and trusts the harness to identify an actor. Hiding a row or deleting locally changes a view. It is not secure erasure. | Remove demo selectors and test data from real builds. Derive actors from pinned authenticated device credentials. Store per-profile data separately and prove another identity cannot access it. |
| Critical | No production MLS session, independent protocol review or biometric key release. The browser runner controls its own keys. The native relay test has only session keys. | Integrate a reviewed library, signed enrollment, secure storage, one-use invitation binding and replay-resistant transactions. Independently validate forward secrecy, crash recovery and membership changes. |
| High | In-memory join cutoffs depend on local order. Stale or delayed traffic and a changed roster need authenticated ordering. The sample model keeps invitations in memory. Android persists them with no signed membership epochs. | Bind owner role, recipient, roster, profile, expiry, generation and unique invitation ID. Enforce separate group routes and direct capabilities on both send and receive. Exercise removal and rejoin after an offline interval. |
| High | Relay HTTP is local plaintext. Bearer credentials confer their scope. No production device provisioning, credential renewal, TLS, per-source throttling or distributed revocation exists. | Retain loopback-only tests. Deploy only behind reviewed authenticated TLS and management isolation with rotation, abuse limits and tested revocation. Never embed the admin token in a client. |
| High | Snapshot writes scale with total data and rely on a single process. Full crash consistency, clock rollback, retained temp files, secure deletion and service availability remain unresolved. | Replace with transactional storage, enforce data lifetimes, test power cuts and storage faults, verify no expired payloads return, document backup deletion and bound work per tenant. |
| High | Hidden PINs, silent notification filtering, secure media processing and key recovery are design items. No coercion protection is available. | Keep these features unavailable until independently reviewed. Test notification surfaces, browser history, OS caches, accessibility, backups and offline guessing. Never guarantee safety under pressure. |
| High | A compromised web origin can change delivered scripts. Current prototype has no browser enrollment or linked-device revocation. | Define trust in the hosting origin, control builds and updates, disallow third-party scripts, assess local key protection, support remote unlinking and document the residual risk. |
| Medium | Android passed host tests and a two-emulator APK exchange. Apple builds and physical hardware tests are pending. Debug identifiers and development signing settings remain. | Test release artifacts, permissions, backup exclusions, platform unlock, background behavior, supported foldables and complete dependency inventory on supported devices. |

## Changes verified during this pass

- The relay validates the write capability before consuming the upload and checks it again after I/O. It rejects ambiguous authorization fields and URL queries. Expiry now examines each record individually. The spool stores high-entropy capability hashes instead of plaintext tokens. Test logs omit credentials.
- Requests to a different mailbox with a valid token from another slot are denied. Parallel duplicate requests produce one stored record. An acknowledgment leaves a short-lived retry marker. Revocation invalidates later access.
- The demo now treats group ownership, membership and direct relationships independently. New members see no previous messages even after a move. Tests cover a non-owner invitation attempt, declined invitation, a frozen conversation and two group members without a direct connection.
- The web page uses escaped user strings, self-hosted scripts, a restrictive content security policy, blocked script network connections and no message persistence. Browser tests treat user markup as text. Avoid putting private content in the demo under any circumstances.

**Before a pilot** record responsible reviewers for each blocker, preserve evidence and rerun the suite on the exact candidate build. Commission outside review before allowing private inboxes.
