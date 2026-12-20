# Implementation plan

## December 2026 · 0.4

The [optional Foundation builds](FOUNDATION.md) now exercise MLS, offline-owner delivery, device and route signing, revisioned Protobuf events and file chunks. The first rollout gate is Xcode and hardware validation of the SwiftUI integration and Apple storage. Next exercise key replacement and owner recovery, then signed inter-relay delivery of MLS changes and a companion flow restricted to explicitly selected content. Keep ordinary federation distinct. Require review of storage rollback, backups and hidden metadata before enabling the new path by default.

Track first-user features and the separate ESP32-P4 and LoRa milestones in the [MVP checklist](MVP.md).

The first product milestone is an encrypted two-person exchange across an iPhone and Android phone. The separate [relay test](../protocol/PAIR.md) has passed Android simulations and a Kotlin-to-Swift exchange on Linux. The Android launcher uses a [persistent connected inbox](../protocol/MOBILE.md). The Swift transport and connected browser exchange encrypted messages. Native Apple screens still need a Mac. See [current evidence](TESTING.md). Each stage below ends with an observable result. No calendar estimates are assumed.

| Order | Work and ownership | Completion gate |
| --- | --- | --- |
| 0 · Prototype | Shared Kotlin, browser, test identities, local Go spool and scripted scenarios. Implemented for simulation. | Reproduce the [test record](TESTING.md) on a clean checkout. |
| 1 · Platform feasibility | Mobile developers compile the SwiftUI and Compose shells, pin Gradle and SDK versions and integrate a reviewed MLS candidate on supported architectures. Security engineering verifies licenses, key storage, enrollment and crash-safe state transactions. | Two physical phones establish a verified two-member group, restart and continue without key reuse. A failed unlock never opens history. |
| 2 · Real delivery | Relay team replaces the snapshot spool with a transactional store. Add TLS, scoped provisioning, retention, throttling, idempotent retries, crash tests and safe telemetry. App team implements signed single-use invitations, separate profiles and independent provider selection. | Verify an offline round-trip across two providers. Remove a peer during retries. No work data reaches a public fallback, including attachments. |
| 3 · Topics and consent | Extend the native topic, draft, search and unread flows to connected devices. Persist event IDs, handle out-of-order events and add an owner-controlled membership log. Group members need no direct connection. | Owner invites Jo while Mina is offline. Jo joins, sees topic names and future messages only. Jo can chat privately with Hans only after separate consent. Remove Jo and rotate keys. |
| 4 · Browser security | Make the browser a supported endpoint. Decide device linking and revocation, per-origin keys, client updates and protection from compromised hosting. Share protocol fixtures and business rules. | A linked browser can be revoked, requires local authorization and cannot recover expired keys. Threat model and independent review accepted before real use. |
| 5 · Privacy and notifications | Implement biometric unlock, optional password, isolated hidden store and dual PINs. Verify identical decoy and empty screens. Require silence unless the user grants a temporary exception. | No hidden counts, watch details or media previews. Generic alerts require an active local timer. No hidden data after changing windows or switching accounts. Document metadata and coercion limitations. |
| 6 · Media and usability | Encrypted file store, camera, selected media and files, voice notes with review. Native foldable tests, keyboard navigation, Dynamic Type, TalkBack, VoiceOver and localization. | Interrupt transfers, cancel uploads and verify expiry, recall and scoped media access. Run in compact, wide and split windows. |
| 7 · Release candidate | Commission independent protocol, client, relay and dependency review. Close release blockers, validate operational restoration and incident response. | Sign-off on all critical and high findings and repeatable recovery tests. Begin a small opt-in pilot only then. |

## Independence and distribution

Before public release, complete the [permanent shutdown exercise](CONTINUITY.md) and [dependency review](DEPENDENCIES.md) on the actual distribution files. A relay outage must never redirect a private conversation to an unapproved provider. The Android pause control helps isolate a lost domain. Existing conversations still need independently authenticated secondary routes. Keep the [optional LoRa transport](papers/lora.html) separate from the core phone release.

## Platform rollout

[Platform choices and release order](PLATFORMS.md) records how a single KMP repository can cover all six platforms. Develop iOS and Android together, keep the Kotlin/JS demo running and validate the Mac target against the same SwiftUI source. Add linked-device support after the two-phone milestone. Windows and Linux use the web app initially.

## Separate workstreams

- Develop optional consent-based direct delivery after the store-and-forward path is reliable. Never bypass a company’s provider policy.
- Prototype an ESP-IDF relay after the mailbox contract stabilizes. Use the actual board’s Wi-Fi companion or Ethernet interface. Keep resource and wear limits explicit.
- Retain the native shells for iOS and Android and a browser client. Keep branding, language and stable identifiers separate. No live calling is planned.
- For hosting on GCP or DigitalOcean, start with a private VM, persistent storage, TLS and monitored backups once the development spool is replaced. Do not put an Internet-facing listener in front of this prototype.

## Feature priorities after the connected Android alpha

These are release criteria. Alpha features already available are listed in the [user guide](CONNECTED.md).

Keep first use to one display name. In the inbox, show people and groups. Offer invitations and group creation behind **+**, contact and topic controls behind the chat header, and settings under the user's initials. Explain permissions at the moment of use. Keep the relay picker in advanced settings.

| Area | Next usable outcome | Test that must pass |
| --- | --- | --- |
| Connect | Verified HTTPS invitation links with a QR version, expiring requests, key-change warnings and abuse limits. Continue without a global directory. | A forwarded or cancelled link cannot bypass consent. A changed identity needs review. |
| Privacy | Independently protected hidden storage, device-bound key release and lock recovery design. Add contact safety reporting by explicit consent. | A locked app, decoy view, search, shared group, recent-app card, notification and export reveal no private topic. |
| Groups | Reviewed group encryption, membership epochs, independent delivery and safe removal. | Members can exchange messages offline from the owner. Departing users receive no future messages. No implicit private rights. |
| Media | A single attachment control for the system picker, camera, audio and files. Hold to record voice, preview and cancel before sending. Encrypt each upload independently. | A cancelled recording leaves no public copy. Downloads verify size, type and authenticity. No plaintext thumbnails or hidden previews leak. |
| Alerts | Optional background delivery with opaque wake-ups and private local badge counts. | Hidden chats stay silent unless a local temporary permission is active. The emergency action ends all timers. Muting preserves the unread marker. |
| Everyday use | Per-topic rename and archive, pin, reactions, optional receipts, explicit transfer and recovery. | The user can restore a device without unexpected topic disclosure, history loss or silent trust changes. |

## Public names

The Go service, Android, SwiftUI and connected browser implement [optional private or mirrored handle lookup](../protocol/DIRECTORY.md). The [federation extension](../protocol/FEDERATION.md) adds signed delivery between approved homes. Before public launch, complete Apple platform validation and add user key recovery, independently witnessed consistency checks, documented reservation and appeal rules, scale testing and external review. A shared directory can change its writer without transferring private chat storage. A proposed managed short-name registry (`hans@maker-relay`) has a locally tested core and an opt-in `relay registry` role in `relay/registry` for loopback rehearsal with a `.test` zone. Ordinary relays do not use it, and public short-name registration is not available.

## Federation security and resilience · 0.3.8

The [review and release plan](RESILIENCE.md) records the first-party assessment and the scope of local containment. The [test record](TESTING.md#resilience-and-isolation) covers the operator rehearsal, isolated resource limits and the 100-device check. Remaining gates include independent security review, real endpoints and providers, off-host audit, internet-facing capacity controls and independent recovery exercises.

## Next engineering tasks

1. Run the native CI workflow on a Mac and Linux runner. Verify the iPhone simulator and Mac targets, then test on real iOS and Android hardware.
2. Select an MLS library against cross-platform compatibility, maintained releases, storage transactions, review history and licensing. Reject candidates that cannot survive a forced restart without rolling back state.
3. Replace the simulated actor selector with per-device credentials. Define authenticated event and invitation schemas, persistent replay protection and a test transport that can reorder messages.
4. Repeat the two-client test with the iOS Simulator and an Android device on the same Mac. Replace the disposable pairing format with the reviewed protocol before integrating a real inbox. Verify retries after terminating each app, then test on both phones.
