# Sprigs security review · 0.4.0-alpha.1

## New boundaries in 0.4 · internal assessment

The [experimental MLS path](../protocol/FOUNDATION.md) is the default for new same-relay groups in the packaged clients. It uses OpenMLS for two-person and group key changes. Older builds and federation require an owner-forwarded group. An MLS delivery failure never authorizes switching an existing group to forwarding. Ordinary and federated chats retain the 0.3 pair risks below. The relay can observe membership, sizes, media fetches and timing. A dishonest operator can interrupt delivery, serve changed browser code, omit updates or return old data. Clients pin the first person key received on the approved channel. An existing pair compromise during bootstrap or a dishonest roster introducer still warrants independent identity verification.

Do not infer production forward secrecy from a library choice. Group ratchets, enrollment, retained private keys, deleted SQLite pages, browser persistence and recovery procedures form a single security boundary. Copying client state can duplicate sending secrets. Profile export is disabled after MLS enrollment. Loss of an owner, expiration of a required commit, a malformed queue head and restoration of an older vault can still interrupt a group. A signed device list requires fresh distribution and actual removal commits. Terminal recall suppresses a late post locally. Recipient copies and previous backups can survive.

The test harness uses invented data. Require an external review, device-backed key release checks, controlled failure injection and a verified recovery design before using confidential conversations. Tests cover a rejected membership change, replay, stale listings, revocation and transactional rollback. No independent audit was performed.

**Release decision — sample data only.** No production use, confidential conversations, public relay deployment or claims of production security. The current work is an engineering prototype. The separate design describes intended protections.

## Voice messages · 25 December 2026

Internal review of the `feature/voice` changes. It is no independent audit.

- **What is sent.** The recording, encrypted as before. Bars, length and written words are worked out on each device and never sent. The service sees the size of a file and when someone fetches it, which happens only when they play, keep, save or write out a message.
- **Writing out stays here.** Web and Apple ask the system for recognition on this device and give up if that isn’t offered. Neither has a network path to fall back to. Whether the system’s own recognizer keeps its promise can’t be checked from inside an app.
- **Never the microphone.** Android documents that a recognizer which doesn’t support a supplied recording opens the microphone. It offers no way to ask beforehand, so Sprigs writes nothing out on Android. Apple’s request takes only the audio it is given. A browser is asked in a page that no longer exists whether it refuses anything but an audio track. One that would ignore the track is not used.
- **Sent once or not at all.** Each client stores a message with its queue and group state in one step. If that is refused, all of it is taken back. After it, the same packet goes out until the service confirms it, and the service takes a packet once. On Apple, a connection also stores what a group’s queue handed it, because the two are separate files. An item offered again after a crash is recognized.
- **A refused save on Android** ends the open inbox until the app starts again. Nothing that was only in memory is sent. A recording under review is lost then.
- **Written words** are message content. They are in the encrypted profile, in the search and in profile transfers. A recall, a deleted message and cleanup remove them.
- **Kept messages** are stored as the service had them, still encrypted. The key is in the message inside the profile. Their number and size are visible to someone who can read the app’s files. On Android this includes hidden chats.
- **Cleanup** removes the key and the kept copy. The service deletes its own file on its own schedule, and others keep theirs. Cleanup waits if this device’s clock is a day or more from the service’s. On Android, messages in hidden chats are cleaned only while their inbox is open.
- **The microphone** stops when the reader leaves the chat, the app or the tab. Permission that arrives later starts nothing. A recording waits for review in memory, and a lock or another profile drops it. On Android and Apple it passes through a temporary file. One left by a crash is deleted at the next start.

## Quiet time, shared names and photos · 25 December 2026

Internal review of the `feature/quiet-privacy` changes. It is no independent audit.

- **A finding in released Android versions.** They sign a changed name and send it to every contact, hidden ones included. Every client also applied such a name without asking. A connection now signs one name. A later one from an older app waits for its reader.
- **A second one in all clients.** Each message, group message and roster carries its sender’s name. A new name would have reached people it wasn’t sent to. Each chat now keeps the name it knows. MLS cards follow the same rule.
- **Consent on both sides.** Sending names the exact people and the exact name and photo on the screen. If anything changed before it is carried out, nothing is sent. An answer names the exact offer. A newer one stays and needs a new answer.
- **What arrives.** A card is refused unless it has a name of up to 40 characters without control or invisible marks, and no photo or a complete JPEG of up to 8,000 bytes and 512 pixels a side. The header is checked before any decoder sees the picture. The system’s decoder is still exposed to a contact’s data.
- **What it can’t prevent.** Names with similar letters, a misleading photo, or a contact who changes both to look like someone else. Nothing here touches keys, the safety code or the approval.
- **Hidden chats on Android.** An accepted photo, the history and a waiting offer are sealed. An offer that arrives while locked is sealed at once. The ordinary inbox shows neither the offer nor the chat’s size.
- **Deleting messages.** The text is removed from the profile’s current file. Older copies can remain in backups, browser storage and flash memory.
- **Quiet time** is local and changes no delivery. The service still sees when the device collects messages.

## Pending and contact details · 24 December 2026

Internal review of the `feature/pending-details` changes. It is no independent audit.

- **Local words.** Nicknames, notes, invitation labels, and how and when someone was added stay in the encrypted profile. Events, name cards, groups and requests never read them. They are part of a browser export or Android transfer.
- **Hidden chats on Android.** A nickname is sealed together with the note. In the hidden inbox, a visible chat with one hidden topic shows the nickname, so that two people of the same name can’t be confused. Its note, origin and dates stay in the ordinary inbox. Pending work never shows in a hidden inbox, whichever PIN opened it.
- **Codes that end.** The device’s clock only stops sharing. Android and Apple drop an expired one-time code when the relay answers that nobody used it. The browser asks the same question before a manual removal. A one-time code counts as used from the first key that arrives, before a name is known. The system’s share sheet and the clipboard can keep a link that was valid when it was shared.
- **Who came through an invitation.** Only the invitation’s own ID connects a contact to it. The same label proves nothing. Contacts from earlier releases have no ID and are found by searching for the label.
- **What “accepted” means.** The date says when this reader accepted the code. It doesn’t prove who the other person is.

## Profile looks and single codes · 24 December 2026

Internal review of the `feature/identity-ux` changes. It is no independent audit.

- **Looks stay local.** The label, colour, symbol and photo sit in the device’s encrypted profile list, outside the profile. Messages, name cards, exports and requests have no access to them. A chosen photo is drawn again at 192 pixels, which drops its place and camera data. The stored photo still shows whatever is in the picture.
- **A closed profile’s facts.** The list keeps the alert mode and the end times of open invitations. Someone who can open one profile on this device can see these for all of them, as they could already see the names.
- **Replaced profiles.** A place in the list can be used again after an erasure. Every change, switch and saved wish names the profile’s own key as well as its place, checks both together, and does nothing if they differ.
- **Unknown lock.** If Android can’t read a profile, it doesn’t know whether that profile has a device lock. Its card then says only that it can’t be opened. Cards read while a locked profile was open are dropped at the moment of a switch or lock.
- **Presenting.** Only the code, shared name and limits are on screen or offered to a screen reader. Someone who scans the code learns the service address and the name. System alerts, the browser’s own bars and screen recording are outside the app’s control.

## Profiles and contact invitations · 24 December 2026

Internal review of the `feature/profiles-contact-invites` changes. It is no independent audit.

- **Codes.** Reusable codes have 100 random bits. The relay stores a digest and never a label. It sees the code when a guest claims it, so a dishonest relay can use an open invitation. The safety comparison is the only protection against a substituted key. An invitation proves nothing about who sent it.
- **Limits.** A claim, its use count and both mailboxes commit together. With open registration, one person can register several devices and take every place. Codes can be passed on. Fewer uses, a shorter lifetime and revocation reduce the damage.
- **Fragments.** Browsers don’t send the code to the relay when a link opens, and the page removes it from the address bar and tab history first. The original link can remain in browser history, sync, the clipboard, messaging apps and link scanners. An installed app receives the whole link from the system.
- **Profile separation.** Profiles share no keys, storage, session or contacts. They share an IP address, a device and often the same hours of use. Browser and UnifiedPush profiles have separate push addresses. APNs and Firebase give an app one address, which links the profiles registered at the same relay. Any code running in the browser origin can read every profile there.
- **Notes.** Notes sit in the encrypted profile and are part of a profile transfer. Android seals the note of a hidden contact with the hidden history. An Android or Apple app from before this change drops notes when it saves the profile.
- **Profile in use.** On Apple, a removal or a moved invitation is tied to the profile, its open model and the selection at the time of the tap. Any switch before or during its network requests stops it. On Android, only an alias that other apps can’t start may name a profile. A locked profile gives way without unlocking only to one with its own lock. Links from other apps wait for the lock too. Links and scans also wait while a profile is being switched or erased. The storage of an erased profile accepts no further writes.
- **Removal.** Erasing a profile waits until the relay confirms that its codes are revoked, unless the reader decides otherwise. It doesn’t delete copies held by contacts or reach backups. Overwritten storage may remain recoverable. If the relay can’t be reached to withdraw the push address of an erased Apple or Android profile, it can keep sending empty wakes until that registration expires.

## Resilience review · 0.4.0-alpha.1

The [threat assessment, plan and implementation record](RESILIENCE.md) covers the trust boundaries, failure modes, prioritized findings, code changes, resource ceilings and outstanding gates. Local owners can pause a home, custodians can prepare a signed key removal, and the delivery service now separates capacity between peers. A separate push gateway can revoke a relay’s grant independently. See the [operator procedure](../relay/OPERATIONS.md#emergency-peer-isolation) and [verification record](TESTING.md#resilience-and-isolation).

These measures do not make a hostile web origin safe, guarantee that a remote home retains mail, prevent link saturation or cap the entire hosting bill. Continue to restrict access and use invented messages.

## Federation review

The [protocol](../protocol/FEDERATION.md) adds a second operator to delivery. Each node signs the current policy hash, sender account, destination node, direction, pair, short expiry and payload digests. The receiving relay must find an existing matching inbox and an active local recipient. It checks twice around body transfer. Only a verified receipt for that attempt lets the sender release the queued bytes. A repeated claim, envelope or attachment is handled idempotently within the retry window. Test coverage is recorded in [federation checks](TESTING.md#federated-private-messaging).

- **Consent and credentials.** Enrollment stays local. A shared directory alone grants no permission to forward private mail. Neither a public handle nor a group grants permission to start a direct chat. Each device verifies the reply and the normal peer handshake. Users must compare safety codes over a trusted channel. A dishonest operator can fabricate delivery claims or try to substitute a peer before that check.
- **Metadata.** Both homes learn pseudonymous identifiers, routing links, sizes, media digests and timing. A signed receipt proves the other key answered. It cannot prove durable storage by a dishonest operator or that the person opened the message. Push subscriptions stay at home. Hidden chats generate no user-visible alert by default. Traffic analysis remains possible.
- **Availability and operations.** A signed policy selects the only allowed origins. Restrict signing authority, DNS changes and outbound access. Disable redirects and header logging. Keep keys offline where possible. One service can still delay a route, exhaust storage or spend the media budget through retries. Monitor queue counts and renew the signed policy well before expiry. Removing an operator from a policy takes effect as nodes adopt the update. A disconnected pair of nodes can use an older delegation until it expires.
- **Remaining work.** Exercise revocation during long transfers, compromised operators, retention under storage pressure, backup rollback, independent HTTPS sites and real devices. End-to-end encryption still lacks forward secrecy. This first-party review does not certify the protocol.

## Relay discovery

Checking the selected relay discloses an ordinary network connection to that operator. The anonymous report includes provider types and current public directory peers. No member count, device registration, token, private gateway address, handle search or provider secret belongs in it. The authenticated lease check only reports the caller’s provider. Treat peer addresses and lookup display hints as untrusted text. A dishonest operator can misstate connectivity. Automatic probing could disclose membership or send credentials to other operators, so clients never visit these addresses as a result of discovery. Continue to verify identities and compare safety codes.

## Notification review · 0.3.7

- **Timing and correlation.** A managed relay stores a device endpoint and can observe delivery timing. A shared endpoint can link otherwise separate services. Use periodic-only Android delivery to avoid this dependency. The gateway gets an endpoint without mailbox authority. Providers are trusted to send the requested silent hints. Protect provider credentials and limit destination hosts. Anyone with provider authority could attempt unsolicited pushes.
- **Temporary exceptions.** Android requires the authenticated hidden view to grant a hidden exception. It inspects message identifiers and local metadata while the protected bodies remain sealed. Device-only timer records live in a separate Keystore-encrypted file. They are excluded from profile export. Both clocks, the boot counter and a cancellation generation constrain permission. The lock-screen control and launcher action deliberately allow cancellation without authentication. Another person may silence these alerts. Normal alerts are left alone.
- **Disclosure.** A temporary alert intentionally reveals activity. It omits contact, message, topic, count and deep link. A generic message, timing, icon, system log, accessibility tool or watch can still disclose activity. Android asks for device-local delivery and suppresses channel badges. Verify actual OEM and wearable behavior. Cancellation cannot erase prior observations or recall an in-flight wake.
- **Provider limits.** A browser may show its own activity notice even when the worker suppresses an alert. There is no browser or Apple hidden inbox. iOS avoids opening inaccessible storage and skips cold background access with app lock. Signed entitlements, live provider behavior and hardware remain unverified. Read [configuration, trust and recovery](PUSH.md) before testing.

## 0.3.6 review and release risks

A direct Android reconnection compares the original signed public key before allowing replacement. The new session still needs both approvals. An unrelated key failed the live recovery test. Never resume a service after a suspected takeover without verifying its operator independently. Messages still queued at the former service can be lost. Manual renewal does not fix the absence of a reviewed forward-secret protocol.

The managed wait endpoint authenticates the device, limits simultaneous waits, rechecks revocation and sends an opaque revision. It cannot provide message content or a read capability. Browser alerts are opt-in. A tab with alerts enabled may contact its service in the background. System alerts disclose the existence of messages. Browser permission and suspension behavior vary. Never use a linked view as a secure erasure mechanism.

A legacy named operator has one of three server-enforced roles. Revoking a legacy credential requires changing the file and restarting. A stolen bearer token has the same authority as its owner until then. Registry history is bounded and can be rolled back. An encrypted offline backup can restore stale permissions. Test offboarding again after every restore. Private backup keys must stay separate from the backup and service secret.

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

## Operator boundary · passkey update

The [dashboard guide](ADMINISTRATION.md) describes the supported passkey mode. Preserve the private bootstrap route. On opt-in, a dedicated HTTPS hostname serves the login page, assets and management endpoints. This adds an internet-facing sign-in surface. Protect DNS, monitor TLS renewal, rate-limit at the edge where appropriate and keep the original loopback port private. The application rejects mismatched TLS names and HTTP authorities. The chat origin has no management routes in the Docker deployment.

WebAuthn requires user verification, exact origins and possession of a working key before activation. A synced credential may be shared across trusted devices. Sprigs does not require hardware attestation. One-use QR links grant enrollment rights and expire in ten minutes. Recovery secrets are 32 random bytes, hashed at rest and shown once. A captured recovery code grants the account. Replacement revokes the old code for live login. The offline restore tool separately checks the archived owner proof. Anyone holding the backup decryption key can extract the archive independently. Never assume a restored administrator directory is current.

Personal sessions are memory-only and expire after ten idle minutes or eight hours. Browser lock requests revocation. A browser or network failure can interrupt that request. Explicitly end other sessions from a working device. A copied session retains its ordinary rights until revoked or expired. All owner-only relay operations, including restoring a suspended device, and management of administrators and credentials require fresh, single-use passkey verification bound to the exact request. Registration actions remain role-gated. An active compromised page or malicious operator controlling the server remains a risk. Corporate sign-in uses explicit subject bindings and leaves passkey access independent. Enforce upstream MFA and handle offboarding locally.

## Legacy operator boundary · 14 December 2026

The [private launcher](../scripts/start-relay.sh) uses an independent loopback management port. With `-admin-listen`, the device listener rejects management requests and the management listener exposes only the console, its assets and the authenticated operator route. Without this flag the console shares the delivery origin. Keep the console private even when TLS is enabled. Never proxy management routes through a general chat preview.

The token file is private and the browser clears its in-memory copy on lock, navigation and idle timeout. A copied bearer remains valid. Shared-token mode has no individual attribution. Separate legacy operator files provide roles. Automatic directory offboarding remains outstanding. Each operator can read identity metadata, including provider subject, verified address if available and any operator labels. The last 150 registry events are visible in the console and exportable. They omit raw credentials and message bodies but still correlate IDs. They are mutable host records, unsuitable as independent audit evidence.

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
