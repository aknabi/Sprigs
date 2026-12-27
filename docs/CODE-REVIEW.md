# Sprigs · Code review and cleanup

**0.3.8 alpha · 16 December 2026 · Compared with `b378626`**

## When should a message alert you?

Suppose Petra moves an unread message from a muted topic to Main. The badge may increase, but the phone should stay quiet. A minute later she recalls that message and sends a new one. The total is unchanged. The new message still deserves an alert.

Both cases exposed the weakness of comparing counts. The connected clients now check message identity within each person or group across a delivery batch. Topics can change. IDs from another chat cannot suppress a new arrival. The visible badge uses the resulting eligible count. Hidden and muted conversations retain their own delivery rules.

### Client findings

| Area | Finding and change |
|---|---|
| Android and connected Kotlin | Foreground alerts used per-topic counts. The background worker had a separate identity check. Both now use `Arrivals`. An older moved post could take priority over a newer unread one. The list preview and navigation now use the same latest post selection. |
| Connected browser | The open page and closed-tab worker inferred arrivals from counts. Both now call `deliveryAlerts`. The page supplies temporary grants only while open. A failed relay acknowledgement no longer conceals a locally accepted batch from the UI. |
| Swift on iPhone, iPad and Mac | Unread filtering lived in several paths. `ChatSettings` now owns the predicate. `AlertWindows` checks wall time and elapsed time independently. Storage, media capture, conversation view and inbox setup have separate source files. |
| Shared Kotlin and offline demo | Message visibility was repeated in read, edit and list operations. They now use one rule. Kotlin sample and connected clients share the topic title check, including Main and Allgemein. Demo rendering separates message bubbles, composer and action menus. |

### How to check it

Move an older unread message into a topic with a newer post. Tap the unread count. It should open the newer post. Leave a draft elsewhere and tap the name. The draft still wins. Repeat with a muted destination. The ordinary badge should exclude the muted copy. Reopening the inbox should never turn old history into a new alert.

## Relay and operations

**Access changes.** Owners could restore a suspended device without the passkey prompt used to suspend it. One authorization table now ties each operation to its role and confirmation requirement. A new action defaults to denied. Account, key and work-identity edits are applied to a private copy. Revocations follow a successful registry write. An injected write failure verifies that the administrator, session and activity record remain unchanged.

**Team invitations.** A pending key could consume the last invitation slot for a new administrator. Repeated links could also promise more keys than an account could store. The relay now reserves team and key capacity separately. The existing limits remain 128 administrators and 12 keys per account.

**Persistence.** The registry, mailbox, transfer counters, directory and media uploads had independent implementations of staging, syncing and replacing files. They share one file replacement routine. The stronger parent-directory sync used for directory records and other existing callers remains. The [engineering guide](ENGINEERING.md#code-ownership) describes the commit boundary and power-loss limits.

**Directory and federation.** Writer registration and mirror continuity now use one check for immutable handle ownership. The owner key, encryption key, home and account stay bound across updates. Writer increments, mirror catch-up and signed policy checks retain their separate responsibilities.

**Push.** A phrase in a provider error message could retire a working endpoint. The gateway now checks the provider’s structured error fields. [Delivery rules](PUSH.md#message-identity-and-retry-behavior) cover permanent and transient outcomes.

**Deployment and recovery.** Compose supplies the image tag to the installer, package builder and CI. The backup tool validates the administrator directory once before using its owner digests. A malformed passkey registry stops backup or restore. The restore check remains an application safeguard. Anyone holding the decryption key can extract an archive independently.

**Firmware and test tools.** The portable C mailbox rejects impossible restoration times and retains valid acknowledgement markers. Browser test processes now wait for the relay’s final write before deleting the test directory. This fixed a reproducible shutdown race after otherwise successful scenarios.

## Evidence and remaining work

The [test record](TESTING.md#cross-codebase-review) lists commands and coverage. Tests use synthetic people, local relays and temporary credentials. Existing chat and passkey data formats remain unchanged. Back up before upgrading and keep the original passkey hostname.

This was a targeted engineering review across the maintained codebases. Physical iPhones, Apple platform builds, live providers, ESP32-P4 storage and LoRa radio behavior still require separate testing. The relay still writes full snapshots. Measure sustained workloads and crash recovery before scaling. The encryption protocol still needs independent review before use with sensitive data.
