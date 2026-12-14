# Sprigs security review · 0.3.6 alpha

**Release decision — sample data only.** No production use, confidential conversations, public relay deployment or claims of production security. The current work is an engineering prototype. The separate design describes intended protections.

## 0.3.6 review and release risks

A direct Android reconnection compares the original signed public key before allowing replacement. The new session still needs both approvals. An unrelated key failed the live recovery test. Never resume a service after a suspected takeover without verifying its operator independently. Messages still queued at the former service can be lost. Manual renewal does not fix the absence of a reviewed forward-secret protocol.

The managed wait endpoint authenticates the device, limits simultaneous waits, rechecks revocation and sends an opaque revision. It cannot provide message content or a read capability. Browser alerts are opt-in. A tab with alerts enabled may contact its service in the background. System alerts disclose the existence of messages. Browser permission and suspension behavior vary. Never use a linked view as a secure erasure mechanism.

A named operator has one of three server-enforced roles. Revoking a credential requires changing the file and restarting. A stolen bearer token has the same authority as its owner until then. Registry history is bounded and can be rolled back. An encrypted offline backup can restore stale permissions. Test offboarding again after every restore. Private backup keys must stay separate from the backup and service secret.

## Follow-up to the code review · 0.3.5

The [refactor notes](REFACTORING.md) document the six reviewed journeys. Group edits use the authenticated sender and current membership even after an owner deletes a local copy. The owner retains message and author IDs until the local group is removed. Leaving a group retains its ID, host ID and last membership counter. These records are metadata in the encrypted profile. The counter relies on the owner and offers no independent proof of group authorship.

The invitation status query identifies a code to the same relay that provisioned it. A saved reply can include a live invitation and mailbox setup. Keep the profile protected. A pending reply expires with its request. A refusal must never turn into an automatic resend under a new contact policy. A directory restart, refused send and failed dismissal are covered by synthetic tests.

This work preserves the existing acceptance ledger and its limit of 16,384 envelopes per connection. Never discard replay data to extend a session. A reviewed rollover protocol, independent security audit and Apple device checks are still required before a production release.

## Native handles and first contact · 14 December 2026

**Decision.** A closed exercise with fictitious profiles can proceed. Keep real users and confidential material off this build. The most consequential remaining risks are false identity on first contact, disclosure of public registrations, loss of a device key, and compromise of stored messages after a key leak.

This first-party review covers the connected Android and SwiftUI controls, Kotlin, Swift and Web Crypto implementations, the Go name registry, mirrored policy and introduction queue. The threat model includes a mistaken or misleading display name, another registered member, delayed requests, stale state, and an operator who controls routing or browser delivery. The review used source inspection, synthetic fixtures and disposable local services. It provides no independent cryptographic assurance.

### Findings addressed in this build

| Priority and finding | Change and verification |
| --- | --- |
| High · Incomplete continuity checks | Browser status trusted too little information about the user’s own binding. A policy update could also change the receiving key. All clients verify the signed binding against the local keys and route and reject older or conflicting pins. The Go writer and mirrors require both keys to stay fixed. Kotlin tests vary the saved network, home, account, revision and both keys. Go tests check attempted key replacement in a policy change. |
| Medium · A retry could reopen one reply | Receipt of a reply deleted its return route. An original send retry could recreate that route. The Go relay now binds the ID to the signed fields and retains the consumed decision until expiry in the same write as the queued reply. TestSingleReplySurvivesRetryAndRestart verifies identical retries, conflicting content, dismissal, restart, refusal of a second reply and eventual cleanup. |
| Medium · Reply attribution and private invitations | The browser matched a response to a sender key without all routing checks. The clients now verify the signature, destination, expected key, originating account, home and bounded lifetime. A reply is labelled from the locally remembered handle. Unverified envelopes have no invitation action. A Kotlin invitation delivered through the Swift request inbox required matching codes and two independent approvals. |
| Medium · Publication and identity confusion | Mobile reservation defaults to Nobody. All three interfaces recheck the selected audience and policy before posting. Android and Swift tests reject stale forms. Initial display names are marked unverified. Lookups accept ASCII before case folding. Android and browser tests cover closed, requests-only and public behavior. |
| Medium · Untrusted input and privacy surfaces | Status responses are bounded to 256 KiB and 40 entries. Replies and introductions use separate keys from chats. Android tests cover hidden and alternate PIN access, pause and foreground counts, including a stale count supplied directly to the UI. Background delivery does not poll this queue. Native request counts stay separate from chat alerts and badges. A hidden contact could still use a separate public identity to make an unrelated request. |

**Upgrade note.** Use the updated relay and clients together for a fresh test. The browser refuses older pending replies that lack the expected route in local storage. Previously consumed authorizations cannot be reconstructed if their old records were deleted. A fresh test service avoids carrying such state forward. Do not clear an existing installation merely to update the app.

### Risks that remain open

1. **High · Identity and confidentiality.** A first-time lookup trusts the selected service for the initial mapping. Signatures prove possession of a key. Verify the person independently, especially a public figure. Browser hosting remains trusted. Long-lived recipient keys can expose recorded introductions after compromise. Use a reviewed protocol with forward secrecy and independent review before real use.
2. **High · Disclosure and loss.** Public mirrors retain names, public keys, account references, delivery routes and policy even when closed. Relays observe request timing and relationships. There is no handle recovery, transfer or appeal process. A complete Android recovery archive and recovery secret can duplicate the keys. Protect them separately and plan for revocation and key rotation.
3. **High · Operator trust.** An operator can omit or delay requests, split the view of a directory or restore an old snapshot. Replay and quota checks depend on durable state and correct clocks. Offline quorum approval protects policy transitions. Witnessed consistency, rollback-resistant storage, recovery drills and external load testing remain open.
4. **Medium · Abuse and usability.** Request blocks apply to that queue and sender profile. A fresh identity can bypass a block. Invitation codes may expire while the outer message is still visible. A send or invitation may succeed before a later cleanup or refresh fails. Recheck pending invitations and requests before retrying. Avoid reliance on successful delivery to infer identity.
5. **High · Device assurance.** Linux exercised the real Swift transport using Swift Crypto and parsed the SwiftUI source. Xcode, CryptoKit, Keychain behavior, app switching, screenshots, keyboards, accessibility and system notifications on Apple and Android devices need test evidence before distribution. The Android hidden PIN protects saved history, with limitations described below. It offers no forensic or coercion guarantee.

Read the [directory protocol](../protocol/DIRECTORY.md) and [verification record](TESTING.md) for reproduction steps. The remaining sections retain the earlier reviews of private chat, device access and operator controls.

## Loss of relay control · 14 December 2026

A valid certificate can belong to a new domain owner. Android can locally pause a service and optionally pin keys for a distributor's default hostname. Pause is local to one profile and device. It cannot revoke remote sessions or undo previous deliveries. The unpinned test APK, a web client reloaded from a lost origin and other unpinned clients remain exposed to takeover. The single route for an existing chat is still a point of failure. See the [recovery steps, test limitations and release gate](CONTINUITY.md). Dependency provenance checks complement the security review. They do not test for vulnerabilities.

## Review scope and evidence

Reviewed the Kotlin model, browser bridge and DOM rendering, local storage boundaries, native starter configuration, relay authorization and persistence, and packaging. Exercised local synthetic data with policy tests, four browser contexts, the Go race detector, Go vet and a Docker protocol probe. This is a first-party secure-code and design review. No external systems or live users were tested. No independent audit, native device evaluation, cryptographic protocol verification, penetration test or complete dependency advisory assessment has occurred.

## Managed release 0.3

The current review covers the Go admission registry, external provider flow, v2 pairing and v3 media, the JVM client, Swift transport, connected browser and Android delivery worker. The separate offline demo and original two-party lab are labeled below. Test inputs were synthetic.

| Boundary | Evidence | Remaining risk |
| --- | --- | --- |
| Identity and membership | P-256 proof over one-use challenges. A forwarded sponsored ticket failed with a different profile. Revocation denied a previously active session. | A display name, mailbox address or provider account may belong to a different human. Authorized devices can re-enroll under new keys if admission stays open. External offboarding is manual. |
| Browser sign-in | The first design let a browser finish another device’s flow by following a link. The corrected flow also requires an eight-digit device-bound completion code. The local issuer test exercised signed ID tokens, nonce, PKCE, cookies, subject checks and replay. | The provider, redirect origin, mail route and operator configuration require separate live validation. Social engineering of codes remains possible. |
| Browser storage | Sealed IndexedDB snapshot, non-exportable wrapping key, single-writer lock, restrictive CSP, same-origin API and text-only rendering. | A compromised origin can use the key, read rendered content or change future code. Clearing storage loses the identity unless you previously saved an encrypted export and its code. Browser exports use a random 256-bit AES-GCM key and authenticate the exact origin and format. Restore validates both private keys against their public keys and requires a live device session. No rollback or clone protection. Ordinary browser profiles offer no hidden inbox. |
| Linked topic | The Android engine denied a wrong scope and duplicate send. A Chromium peer received future direct text, replied through the phone and lost access on hide. An unsent linked event was removed. | This is delegated send authority. A dishonest browser may retain anything received. The five-minute code requires physical comparison. The phone must sync to enforce delivery, uses its local clock for expiry and cannot retract accepted transmissions. |
| Storage and recovery | Android authenticates a complete encrypted snapshot with a random recovery key. Tamper and wrong-key tests failed closed. Swift persisted a conversation before ACK and recovered it across restarts. | The person holding the file and recovery key can obtain the profile and try PIN guesses offline. Older archives may contain unprotected hidden history. Copying an archive duplicates signing keys, active permissions and delivery capabilities. There is no remote wipe or rollback protection. |
| Files and alerts | An encrypted file round trip was byte-identical on the JVM and in Chromium. Hidden and muted projections excluded tested alerts. | Arbitrary files can be harmful. A malicious file or media decoder, microphone lifecycle, temp file handling, notification history and launcher badge behavior need device testing. File ciphertext is addressable by hash to other active members until expiry. |
| Operator and service | Managed non-loopback listeners require TLS. The container passed a loopback TLS probe. Revocation is rechecked on mailbox writes. | One administrative bearer grants full authority. Registration limits are local. JSON snapshots can exhaust disk or memory. Revocation reclaims paired mailboxes. Active devices can leave unused connections behind after local disconnection. Protect the console separately. Do not expose this service publicly. |

## Operator boundary · 14 December 2026

The [private launcher](../scripts/start-relay.sh) uses an independent loopback management port. With `-admin-listen`, the device listener rejects management requests and the management listener exposes only the console, its assets and the authenticated operator route. Without this flag the console shares the delivery origin. Keep the console private even when TLS is enabled. Never proxy management routes through a general chat preview.

The token file is private and the browser clears its in-memory copy on lock, navigation and idle timeout. A copied bearer remains valid. There are no separate administrator roles, hardware-backed administrator authentication or automatic directory offboarding. Each operator can read identity metadata, including provider subject, verified address if available and any operator labels. The last 150 registry events are visible in the console and exportable. They omit raw credentials and message bodies but still correlate IDs. They are mutable host records, unsuitable as independent audit evidence.

Suspending or revoking a device invalidates outstanding grants. A restored device must authenticate again. Revoke removes unused sponsorships and allows mailbox cleanup. Devices admitted earlier keep their own access. A user who can still satisfy admission can create a new key. Closing registration leaves pending requests and existing devices unchanged. A restored old snapshot can reintroduce a previously revoked key or consumed ticket.

## Connected Android review

The [Android contract](../protocol/MOBILE.md) documents the separate persistent client. Its encrypted file is excluded from backup. The foreground worker commits incoming application changes before acknowledgment. Tests include failed storage, restart, duplicate claims, cancellation, peer consent, group permissions and withdrawal. Reviewed edge cases include suppressing hidden topics from drafts and alerts, refusing remote moves that expose hidden text, and discarding unsent traffic when a connection ends.

**Outstanding high risks** include manual key comparison, no forward secrecy, profile keys that users can replace, no independent group authentication and a trusted forwarding owner. Blocked people may still participate in groups owned by someone else. The server sees linkable installation credentials and traffic metadata. Loopback HTTP and the custom link scheme are unsuitable for public distribution. A copied invitation can be claimed before its intended recipient.

New Android profiles store hidden history under a separate PIN-protected key. Older profiles migrate on first successful primary PIN entry. Names, routing metadata, the presence of protected rows and pending outbound events can remain visible inside the outer vault. A compromised vault allows offline PIN guessing. The unlocked process holds decrypted content, and app lock does not bind key release to a biometric operation. Alternate PINs do not establish forensic deniability. Backups, clipboard sharing, keyboards, accessibility services, simulator operators and compromised devices require separate review. No physical biometric, coercion or independent security evaluation has been completed.

## Earlier debug relay test

The [test protocol](../protocol/PAIR.md) exchanges encrypted sample messages between two independently keyed clients. The Kotlin and Swift peers generate their own P-256 private keys and derive a distinct AES-GCM key for each direction and message ID. The separate browser harness continues to hold its synthetic keys. Neither the browser nor the sample inbox connects to the phone session.

- Verified that replacing a public key changes the safety code, that both approvals are necessary and that corrupted tags and substituted IDs fail before display or acknowledgment. The relay spool contained the public introductions and sealed application data. This evidence covers the tested inputs only.
- **Critical for production.** An intermediary can impersonate both peers if the users skip comparing every group of the safety code over an independent channel. The button records a human decision. It cannot verify that comparison. A compromised session secret exposes recorded traffic in both directions. No identity continuity, ratchet or compromise recovery exists.
- **High.** A first malformed item can block further delivery. An in-memory acknowledgment can lose messages on a crash. There is no protected history, secure erasure or recovery. A malicious relay can still withhold and reorder envelopes. The current short test has no binding to persistent topics, profiles, groups or accounts.
- **High.** HTTP exposes bearer tokens to the local endpoint. The runner prints setup secrets on the operator terminal for manual tests. Trust only a private test host, its local device forwarding and the intended devices. Do not retain terminal output or paste setup codes into issues. Clear the clipboard after setup. The debug clients disable redirects and restrict destinations to loopback. Both Android variants now request network permission for the connected launcher.

## Release blockers

The table includes risks from earlier sample and diagnostic clients. The managed review above takes precedence for 0.3.

| Priority | Finding | Required closure and evidence |
| --- | --- | --- |
| Critical | Every demo identity is selectable. The browser contains the full simulated dataset and trusts the harness to identify an actor. Hiding a row or deleting locally changes a view. It is not secure erasure. | Remove demo selectors and test data from real builds. Derive actors from pinned authenticated device credentials. Store per-profile data separately and prove another identity cannot access it. |
| Critical | No production MLS session, independent protocol review or biometric key release. The browser runner controls its own keys. The native relay test has only session keys. | Integrate a reviewed library, signed enrollment, secure storage, one-use invitation binding and replay-resistant transactions. Independently validate forward secrecy, crash recovery and membership changes. |
| High | In-memory join cutoffs depend on local order. Stale or delayed traffic and a changed roster need authenticated ordering. The sample model keeps invitations in memory. Android persists them with no signed membership epochs. | Bind owner role, recipient, roster, profile, expiry, generation and unique invitation ID. Enforce separate group routes and direct capabilities on both send and receive. Exercise removal and rejoin after an offline interval. |
| High | Relay HTTP is local plaintext. Bearer credentials confer their scope. Managed TLS, local throttling and device enrollment are present. Distributed revocation, automated offboarding and operator rotation are missing. | Retain loopback-only tests. Deploy only behind reviewed authenticated TLS and management isolation with rotation, abuse limits and tested revocation. Never embed the admin token in a client. |
| High | Snapshot writes scale with total data and rely on a single process. Full crash consistency, clock rollback, retained temp files, secure deletion and service availability remain unresolved. | Replace with transactional storage, enforce data lifetimes, test power cuts and storage faults, verify no expired payloads return, document backup deletion and bound work per tenant. |
| High | The Android alpha implements PIN filtering, notification suppression, encrypted media and recovery. Their production behavior remains unverified. No coercion protection is available. | Keep use limited to synthetic tests until independently reviewed. Test notification surfaces, browser history, OS caches, accessibility, backups and offline guessing. Never guarantee safety under pressure. |
| High | A compromised web origin can change delivered scripts. The connected browser has device enrollment and scoped revocation. A malicious web host could bypass client-side policy. | Define trust in the hosting origin, control builds and updates, disallow third-party scripts, assess local key protection, support remote unlinking and document the residual risk. |
| Medium | Android passed host tests and a two-emulator APK exchange. Apple builds and physical hardware tests are pending. Debug identifiers and development signing settings remain. | Test release artifacts, permissions, backup exclusions, platform unlock, background behavior, supported foldables and complete dependency inventory on supported devices. |

## Earlier relay and demo checks

- The relay validates the write capability before consuming the upload and checks it again after I/O. It rejects ambiguous authorization fields and URL queries. Expiry now examines each record individually. The spool stores high-entropy capability hashes instead of plaintext tokens. Test logs omit credentials.
- Requests to a different mailbox with a valid token from another slot are denied. Parallel duplicate requests produce one stored record. An acknowledgment leaves a short-lived retry marker. Revocation invalidates later access.
- The demo now treats group ownership, membership and direct relationships independently. New members see no previous messages even after a move. Tests cover a non-owner invitation attempt, declined invitation, a frozen conversation and two group members without a direct connection.
- The offline demo uses escaped user strings, self-hosted scripts, a restrictive content security policy, blocked script network connections and no message persistence. Browser tests treat user markup as text. Avoid putting private content in the demo under any circumstances.

**Before a pilot** record responsible reviewers for each blocker, preserve evidence and rerun the suite on the exact candidate build. Commission outside review before allowing private inboxes.

## Apple application changes in 0.3.6

The optional app lock uses LocalAuthentication device-owner policy, including the system credential fallback. On cold start with app lock enabled, the UI asks for authentication before creating the model. Backgrounding closes the UI session. The preference is in UserDefaults, the running model can retain keys in memory and the Keychain file key remains accessible while the device is unlocked. This is a UI gate, without per-operation biometric key release. Apple local deletion hides an item from the projection. Earlier encrypted event-log entries can retain bodies and file keys. A group owner authenticates and forwards member events using existing approved connections. Members trust that owner to relay names, roster and text faithfully. Apple group events never create direct contacts.
