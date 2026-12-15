# Sprigs without a permanent operator

**0.3.8 alpha · 15 December 2026**

A friend, company or community should be able to run Sprigs even after the original operator disappears. A fork must be able to start with a clean installation, no connection to a project website and no permission from an existing relay. Losing a domain is more dangerous than a temporary outage because a new owner may obtain a valid HTTPS certificate.

## What works today

The app can use an independently operated Go relay. There is no mandatory Sprigs domain, global username allocation service or project account. Android allows separate delivery services. Each endpoint uses one home service per connection. The two homes can differ. A chat that has lost its only route keeps its local history, but delivery waits. Changing the default affects future connections. Android can explicitly replace an eligible direct route after fresh approval on both devices. The connected web client is tied to its own origin.

The [optional directory](../protocol/DIRECTORY.md) already supports shared names, signed policies, independent mirrors and a custodian-approved writer change. With [federation](../protocol/FEDERATION.md) enabled, the two homes exchange encrypted envelopes directly. New connections require a current signed directory snapshot, valid for up to 72 hours from issue. Established routes can keep working without a fresh snapshot while the two homes agree on a valid signed policy. If the policy expires, forwarding pauses. The sender’s relay retries accepted mail until expiry, including after a restart. Both homes are still required for delivery. A recovered directory can find a surviving mailbox. It cannot restore a lost mailbox or move an existing private chat.

Android now retries unavailable services less often and polls working services first on subsequent syncs. A first timeout can still delay a pass. A rejected mailbox does not by itself mark the entire service unavailable. The [shutdown test](TESTING.md) covers a live second relay, an existing topic, a new installation, a group and an encrypted file.

### If a peer is no longer trusted

Use the [local isolation procedure](../relay/OPERATIONS.md#emergency-peer-isolation). Pausing the writer disables new shared lookups locally. Other established routes can continue under a valid delegation. For lost keys, distribute a new signed policy. Check local pauses, provider grants, month-to-date meters and signed policy versions against a trusted record before enabling any restored service.

### If a service disappears

1. If there is a risk of domain takeover, first take the device offline. In Android, tap your initials → **Delivery services** → **Pause delivery** for that address. Repeat for each profile and device. Closing a screen does not pause delivery.
2. Keep the profile and local history. Pause forgets the local relay session and ends local browser sharing on that service. It cannot retract data already delivered, cancel a request already in flight or erase a remote copy. Pending messages stay on the device.
3. Choose an independent trusted service, complete its enrollment and make it the default for new invitations. Existing conversations already on that service can continue. On two Android devices, open the existing person’s details and choose **Reconnect securely**. Agree on the new service independently. One person generates a temporary invitation and the other enters it in that same dialog. Compare all eight safety-code groups and approve on both devices. A different profile key cannot take over the old conversation. Removing a contact deletes its local chat.
4. Only use **Resume delivery** after independently verifying the original operator. Resuming can release pending messages. A valid certificate or familiar logo alone cannot prove continuity. Never enter an old operator token, invitation or sign-in code on a replacement website.

**Limits of manual replacement.** Both people must still have their original signing identities. The old session stops polling during setup. Cancel the request to resume the old route if it is trustworthy. Finish pending sends and disconnect browser grants before starting. Active group routes that depend on this contact prevent replacement. If messages are stranded or waiting at the lost server, they cannot be recovered through a replacement. No files or history are forwarded. Earlier attachment downloads stay bound to the old origin and pause with it. An old mailbox can retain ciphertext until expiry. This also allows manual session renewal on the same service before the ledger fills. It does not provide an automatic ratchet or guarantee forward secrecy.

![Android delivery services with a paused address](screens/independent-services.png){width=2.1in}

**Browser users** should close tabs for a lost origin and avoid loading it again. Its new operator could serve JavaScript able to read that origin’s stored keys and history. Treat a profile opened there after takeover as compromised. Use a new trusted origin and reverify contacts. Clearing site data destroys the local profile. Android’s pause control does not protect separate browser or Apple installations.

## Protecting an Android distribution

A distributor controlling a long-lived HTTPS default can pin its public keys using Android Network Security Configuration. Select distinct operator-controlled keys for the live service and a securely held backup. Keep private keys out of the build system. Obtain both public certificates independently, then derive each SHA-256 digest of the DER SubjectPublicKeyInfo.

```sh
spki_digest() {
  openssl x509 -in "$1" -pubkey -noout |
    openssl pkey -pubin -outform DER |
    openssl dgst -sha256 -binary |
    openssl base64 -A
}
live=$(spki_digest current.crt)
backup=$(spki_digest backup.crt)
./gradlew -Pandroid :androidApp:assembleRelease \
  -PsprigsRelay=https://relay.example.org \
  -PsprigsRelayPins="$live,$backup"
```

The example requires your own hostname, keys, signing and deployment process. At least two distinct canonical base64 digests are required. The exact DNS host is covered on all ports. Other hosts, subdomains, an external sign-in browser and user-added services on other domains keep their normal TLS policies. Pinning still requires a valid certificate chain. A shared CA key is too broad. There is no expiry that silently drops the pins.

Ship updates containing the next key before rotation. Keep an overlapping working key until upgrades are confirmed. If both keys are lost, clients require a trusted update or an independently verified new service. The included development APK uses the loopback test address without pins. Build-time resource inspection passed. Device testing with valid, rotated and adversarial certificate chains remains required.

## Design for ongoing delivery after permanent loss

The following protocol work remains open. It is the release gate for a promise that an existing chat will survive loss of its primary service.

1. **Portable identity.** Generate identity and device keys locally. Bind authorized devices and revocations to signed, versioned records. Allow names to repeat. A contact card or QR code carries a verifiable key fingerprint and enough independent connection information to start without any directory. Verify the person through an independent channel. Group membership never authorizes private messages.
2. **Discovery by choice.** Permit optional, independently run directories and signed referrals. A scoped alias can help find someone. Do not rely on an alias to authorize a key change. DNS is useful when available. Operators can use their own domain or private network with authenticated endpoints. End users need no domains. Avoid a compulsory registry, single signing authority, tracking endpoint or redirect service.
3. **Authenticated routes.** Exchange signed relay identities, encrypted per-contact mailbox capabilities, endpoint records, sequence numbers and expirations. Cache verified identities and the highest accepted version. Reject rollback, expired records, replay and unexpected keys before transmitting credentials. Require prior authorization or independent recovery for key rotation. Do not send a capability for one service to another.
4. **Redundant delivery.** Before declaring a chat resilient, authorize at least two routes at both ends. Test separate failure domains for operators, DNS, access providers, storage, credentials, backups and gateways. A second hostname on the same backend is insufficient. Support client delivery to both services without a federation hub. The current two-home route still has a single mailbox per endpoint.
5. **Messages and media.** Use authenticated stable event IDs and replay protection across routes. Deduplicate deliveries, replies, moves, acknowledgments, recalls and deletion markers. Retain tombstones for the retry window. Replicate encrypted attachments with independent, expiring capabilities. Recover interrupted transfers after a crash. Data whose only copy was lost cannot be reconstructed.
6. **Consent and privacy.** Keep enterprise routes within approved policy. Stop if no permitted route remains. Explain the metadata exposure of extra relays before enrollment. Exclude hidden content from device linking and backups by default. Keep hidden activity out of previews and badges. Only an explicit local timer may permit a generic alert. Never transfer timers or push tokens. Authenticate owner-controlled group changes across routes and plan explicit owner succession.
7. **Independent maintenance.** Mirror source, build instructions, dependencies, licenses, test vectors and release keys with independent maintainers. Permit forks to set their own display name, relay and signing identity. Avoid any launch, login, update, contact or decryption dependency on a project domain. Store signatures, platform push services and browser origins have their own constraints. A differently signed fork cannot automatically read another app’s private data.

## Acceptance test for a public release

Cut off the default domain, all its services, directories and original update host. Simulate reassignment with a new valid TLS key. Verify both existing and newly installed clients, including Apple and browser clients, on independent infrastructure. Confirm zero credential leakage and delivery of a queued message and file exactly once across a failover and restart. Test group membership changes, revocation, expired records, hidden silence and a company profile with no allowed fallback. Repeat with the backup unavailable first. Require an independent security review before using real conversations.

© 2026 Sprigs contributors · [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Code examples use Apache-2.0.
