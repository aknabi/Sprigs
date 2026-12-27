# Sprigs 0.3.8 · Federation security and resilience

**Engineering review and release plan** · Baseline `f230e68` · Synthetic data only

## Decisions and acceptance criteria

1. **Contain one operator immediately.** A local owner can stop authenticated contact with a peer without a network vote or a restart. Preserve the decision and its audit entry together. Other operators can review the state. Exercise stale edits, restart, signed membership removal and restoration.
2. **Bound shared work.** Limit anonymous work before expensive processing. Account separately for local clients, other relays, directory transfers, media and administration. Give each authenticated relay a limited share of long-lived resources. Prove rejection does not replace existing mail.
3. **Keep other conversations moving.** Schedule outgoing work by home and by mailbox. Temporarily stop transfers to unresponsive peers. Use a single test delivery to recover. Verify ordered retry, recipient-only wakes and healthy delivery during another service’s outage.
4. **Make intervention understandable.** Show owners the relay address, key, queue and reason for a hold. Explain local suspension versus network revocation. Keep credentials, account-level traffic and message content out of the diagnostics.
5. **Verify and release.** Use bounded local tests, controlled clocks, simulated users, protected backup recovery, build and license checks. Document where edge infrastructure and independent review remain necessary.

## Scope

This is a defensive design and implementation assessment of the managed Go relay, peer relationships, client trust assumptions and supporting services. It covers the connected browser, mobile transports, shared directory, push boundary, operator console and deployment. The standalone sample UI, unreleased LoRa and ESP32 designs, provider infrastructure and physical handset internals are outside the executable evaluation. No public systems or production credentials are used.

## Release judgment

**Suitable for controlled rehearsals with invented data. Public service and confidential use remain on hold.** The most important change is the ability to isolate one peer locally while other homes continue. The design still depends on both home services, the integrity of client software and timely distribution of signed trust changes. A relay can refuse to deliver, expose metadata or attest to mail it later discards. Operators should never promise protection from all denial of service or a fixed cloud bill.

## Who can affect what?

| Principal | Authority | Boundary to preserve |
| --- | --- | --- |
| Internet visitor | Public assets, feature hints, permitted enrollment steps and public snapshots | No mailbox, administrator, operator or push authority |
| Admitted device | Its active sessions, authorized contacts, permitted group actions and registrations | No other device’s session. A group never grants private messaging rights |
| Signed directory participant | Its own users’ introductions, eligible signed transfers and claims | No permission to act for a different home or allocate an unsolicited chat |
| Directory writer | Publish a signed sequence of handle bindings | No personal enrollment at a remote home, private decryption key or sole authority to change membership |
| Offline custodians | Approve a network policy or succession by quorum | Keep signing keys separate from online relay processes |
| Local owner | Admit, suspend, pause a peer, review service health and manage local administrators | Cannot change a different relay’s administrators. Host access is more powerful than an application role |
| Notification forwarder | A generic wake using an approved provider and endpoint | No mailbox or message authority. A provider can observe delivery timing and availability |
| Browser origin, device OS and software publisher | Code and storage on an endpoint | A compromised endpoint can see plaintext. Encrypted transport cannot compensate for untrusted client software |

### Data flow and failure boundaries

```text
   offline custodians ── signed policy ──► writer and mirrors
                                                │ public bindings
                                                ▼
   Alex's device ──► Makers relay ══ sealed mail ══► Petra's relay ──► Petra's device
                        │      ◄── signed receipt ──────┘      │
                 private owner console                  optional wake
                                                               ▼
                                                   gateway and provider
```

A carrier receipt authenticates a response to one attempt. A separate local device acknowledgment releases stored bytes. Neither event demonstrates that a human read a message. The two operators can associate accounts, slot identifiers, direction, sizes, media digests, timing and retries. The directory can expose handle bindings even for a closed inbox. The notification service can associate a subscription with timing. A failed wake never consumes mail.

## Findings and residual risk

Priority reflects consequence and reach in a private pilot. **P0** is a release gate before public or sensitive use. **P1** requires operating controls and verification on the intended hosts. **P2** is maintenance or additional assurance. These are engineering judgments about the design. None is a claim of observed compromise or a measured attack probability.

| Area and failure mode | Baseline and change | Residual risk and owner |
| --- | --- | --- |
| P0 · Internet saturation and network cost | HTTP deadlines, small headers and request bodies already existed. Admission now separates expensive classes, caps concurrent work and bounds per-source accounting. | A saturated network, connection setup or upstream bill precedes handler checks. Hosting operator must configure edge filtering, origin restrictions, capacity and billing alerts. |
| P0 · A compromised federation member | Signed membership alone gave no immediate local withdrawal. Owners can persist a key and origin pause, cancel peer operations and exclude the peer from discovery. Custodians can sign the removal of its key. | A node controls its own enrollment and can mislead its own clients. Other installations must adopt the new policy. A pause cannot recover disclosed data. |
| P0 · Trust root or writer failure | The chain binds keys, origins and succession. A paused writer suspends discovery and new requests. A valid policy still supports previously approved peer routes. | A malicious majority or inconsistent signed directory views require independent witnesses, offline checkpoint comparison and recovery governance. Custodians must rehearse rotation and domain loss. |
| P0 · Endpoint and cryptographic compromise | Device keys, authenticated encryption, saved identity checks, independent comparison and mutual approval remain mandatory. No change to the message cryptography. | The prototype lacks forward secrecy and independent cryptographic review. Safety comparison can be skipped by users. Security engineering must assess modern session renewal, identity recovery and key protection before real use. |
| P0 · Browser software and supply chain | Same-origin client, local assets, content policy, separate console listener and checked dependency notices. Builds embed the browser. | A malicious server can replace the web client. Review changes and dependencies, isolate the operator origin, authenticate releases and use trusted devices. No independent release attestation was performed. |
| P1 · Anonymous discovery and name privacy | Local-only is the default. Only shared networks publish snapshots. Conditional requests and new minute and monthly allowances bound snapshot downloads. | Names and public keys in a shared snapshot are public. Origin requests and rollbacks can reveal timing or suppress discovery. Operators must monitor the snapshot age. |
| P1 · Excessive enrollment, requests or name reservations | Existing device challenges, admission rules, request expiry, blocks and account limits remain. New per-home directory and mailbox limits distribute capacity. | A home can vouch for many identities. Distinct signed homes can act together. Operators need controlled admission, abuse reporting, disputes and reserve monitoring. |
| P1 · Unauthorized, stale or duplicate messages | Node signatures bind route, account, expiry, policy and digests. Both homes check an agreed pair. Storage deduplicates matching retries and rejects conflicting content. | The receiver cannot prove remote honesty. Acknowledgment retention, client acceptance ledgers and backup age bound replay handling. Test old-state recovery with peers before production. |
| P1 · Long outage or slow participant | Per-slot retry alone could consume shared workers. The dispatcher now rotates between homes and slots, caps each peer and stops repeated outbound attempts temporarily. | Ordered delivery means a stalled file can hold later text in the same mailbox. Retention can expire. Each user still depends on a working home. |
| P1 · Queue and disk pressure | Per-mailbox capacity now has a service-wide payload ceiling and stricter limits on remote mail. Persistent media attribution limits both file count and bytes. | The Go store rewrites a whole snapshot and scans media. Metadata, retry markers, temporary copies and backup space are extra. Use a volume quota and monitor free bytes and inodes. Transactional storage is still a scale gate. |
| P1 · Attachment confidentiality and parser safety | The app encrypts file bytes and contents separately. The receiving home checks digests and keeps the file key inside the encrypted event. | An admitted user with a known digest can request sealed bytes at the same home. Recipients can keep copies. A malicious file is still untrusted after decryption. Client maintainers must test type validation, previews and OS file handling. |
| P1 · Metered egress and third-party charges | Optional monthly metering now protects a share for local downloads and separately caps public snapshot bodies. Refused transfers do not remove mail. | Limits are for specific data classes. They exclude network overhead, general traffic, unsolicited ingress, email, provider charges and earlier unmetered periods. Operators need provider-side monitoring and caps where available. |
| P1 · Push provider or gateway abuse | The local relay alone holds notification subscriptions. Shared gateways can use independently revocable credentials, allowed providers and separate quotas. Forwarding to an arbitrary host is excluded by provider configuration. | A trusted forwarder can observe tokens, delay wakes or report a stale subscription. A relay with a grant must be trusted for its endpoints. No proof of device ownership is added at the provider boundary. Revoke separately and test actual providers. |
| P1 · Hidden and linked conversations | Visibility and temporary permissions remain device-local. A remote peer never receives the hidden list. Existing mute and emergency-stop checks ran again. | Timing and system-level traces can remain. A lost, coerced or compromised endpoint, linked browser, notification history or watch can reveal activity. Test real OS behavior and key release. |
| P1 · Group authorization and availability | The owner mediates membership and forwarding over separately approved links. Tests preserved the absence of an implicit direct chat. | The owner can read and withhold group traffic. Independent membership authentication and owner-independent delivery remain open. |
| P1 · Administrative takeover and identity providers | [Passkeys, revocable sessions and optional work sign-in](ADMINISTRATION.md) complement the private control listener and bounded activity history. A dedicated HTTPS sign-in origin is opt-in. Peer changes require the owner and a current revision. Email and identity integrations still use separate operator settings. | A stolen bootstrap token before activation, exposed recovery code, compromised identity provider, SMTP misuse or host control can authorize or interrupt access. Use separate operator identities, MFA at the access layer, limited mail spend and protected off-host audit records. |
| P1 · DNS, address reassignment and outbound trust | Origins come from signed policy. No automatic redirect or forwarding of device sessions. Pauses cover a key and the stored origin. | DNS, TLS authorities, approved private networks and host operators remain trusted. Restrict outbound access, compare public keys offline and retire domains deliberately. A new hostname is a separate origin. |
| P1 · Backup rollback and clock drift | Atomic publication, exclusive service directories, encrypted offline backups and persistent pause decisions reduce recovery errors. UTC meters survive restart. | A stale restore can reintroduce old membership, leases, budgets or missing pauses. Clock drift affects validity and rate windows. Reconcile state offline before reconnecting. |
| P2 · Logging and human error | The console shows aggregate pressure, per-home state, a public key and local operator actions. It excludes payloads and push secrets. | Counters are process-local. Audit records are bounded to 150 and visible to authorized staff. Keep external logs free of credentials, headers, request bodies and private identifiers. |

## Implemented safeguards

### Admission and resource limits

The values below are conservative starting settings for this development store. They describe application limits. They are not a capacity forecast. The implementation uses fixed minute windows for request counts and peer transfer bytes. Restarts clear short-term counters. A shared reverse proxy or NAT can combine multiple clients under one socket address. Sprigs ignores client-supplied forwarding headers for admission decisions.

| Work | Admission and behavior |
| --- | --- |
| Public HTTP | Independent pools for enrollment, ordinary clients, long waits, media, signed transfers, directory calls, snapshots, assets and administration. Each class tracks up to 4,096 source addresses per minute. A private operator listener has its own gate. See [ingress.go](../relay/ingress.go) for exact values. |
| Peer mail | Each direction allows two concurrent operations, 240 attempts and 32 MiB of signed transfer bodies per peer per minute. Unknown body lengths reserve the maximum for that transfer. Claims share the mail allowance. |
| Directory | Per peer, 60 forwarded requests per minute in each direction and 16 outbound snapshot fetches per minute. The writer limits new reservations from one remote home to 2,000. One remote home can hold 1,000 pending notes and ten pending first contacts for one recipient. Existing records stay until ordinary removal or expiry. |
| Mailbox store | Up to 64 MiB of live envelope payloads across the managed store. Remote queues together can use 32 MiB, and one home can use 8 MiB across both directions. Existing 256-record mailbox bounds remain. |
| Attachment store | 512 MiB by default or 8,192 files. [Docker setup](../deploy/DEPLOY.md) can vary the byte limit. Remote-origin files together can use half. Each sending home can use one eighth (64 MiB by default) or 1,024 files. Existing local copies count once. Counts include pre-upgrade files in global totals. Their original home cannot be recovered retrospectively. |
| Transfers | With the optional media meter enabled, one peer can consume up to half, all outbound forwarding up to three quarters and local downloads can use the remaining service allowance. Public directory snapshots have a separate 128 MiB minute budget and optional persisted UTC-month meter. A cache hit needs no body budget. |
| Push gateway | Per credential, four concurrent requests and 240 attempts per minute. Sixteen requests globally. Up to 64 named credentials with explicit provider grants. A standalone single secret remains supported. |

### Outage handling

The dispatcher offers turns to different homes, then rotates among each home’s waiting mailboxes. Four outgoing workers share the work. A home can occupy at most two of those workers. The first unexpired entry keeps its position until storage is acknowledged or it expires. Three consecutive unsuccessful transport attempts without a valid receipt open a 30-second hold. A single subsequent operation tests recovery. A verified receipt shows reachability even if the operation was refused. Invalid receipts never retire the payload. Storage and budget errors use ordinary mailbox retry. Restart clears automatic holds and reloads the durable queue.

A local pause takes precedence over recovery. It stops new directed exchanges, attempts cancellation of outstanding work and rechecks authorization before saving inbound data. Bytes already sent cannot be recalled. A public snapshot download is an anonymous request and cannot be blocked by identifying a peer key. The public listing can still contain that peer’s signed card. A local pause does not change the shared registry.

## Operations and rollout

Start with two controlled services and invented names. Apply a backup, upgrade and recovery rehearsal first. Update the Go binary and embedded console together. The network wire format is unchanged. Every operator needs the new binary to obtain local protection. Before downgrading, isolate the service. An old binary cannot enforce the new controls and can discard newer registry fields on a write.

| Deployment | Starting posture |
| --- | --- |
| Family | Invitation-only, local directory and private management. Enable push only after confirming subscription privacy. Keep admission small. |
| Community | Invite or verify each device. Use independent custodians, a named owner per service, transfer limits, a private operator port and a rehearsed contact path outside Sprigs. |
| Public | Keep closed until upstream DDoS controls, restricted origins, durable storage, external assessment, billing alerts, incident coverage, independent monitoring and real-device validation are in place. No upstream dependency is required for a private network. |

### Incident checklist

1. **Contain.** In **System → Other relays**, compare the full public key and address via an independent channel. Choose **Pause relay** as owner. Record the time and operator. Check the effect on discovery if the peer is the directory writer. For a network outage, also use upstream controls. A local key pause cannot stop unsolicited traffic from reaching your host.
2. **Verify isolation.** Reopen the console and check **Paused here** and **Activity**. Confirm that another trusted relay and same-home conversations still work. Watch pending deliveries, media budgets, disk, sessions, provider errors and signed policy expiry. Take an encrypted offline backup if necessary.
3. **Address the correct credential.** Revoke affected devices, named operators and push grants independently. For a compromised node, notify custodians through their agreed channel. Prepare a signed removal as described in [the operator guide](../relay/OPERATIONS.md#emergency-peer-isolation). For a writer, use the checkpoint succession procedure.
4. **Recover deliberately.** Verify the latest policy and the intended node key before removing a pause. A resumed peer may immediately receive previously queued mail. Keep the pause if that transfer is unsafe. Validate ordinary messages, a sample file and the queue count. Recheck all separate services after a restore.
5. **Review.** Compare first and last observed effects, delivery gaps and expiry against retention. Keep evidence private. Record the cause, owner, changes and next rehearsal. A receipt provides no basis for claiming the other operator destroyed a copy.

![Two independent homes in the operator console. Petra’s route is paused while the other mirror remains allowed.](screens/relay-isolation.png){width=6in}

## Evidence and remaining gates

In the three-home rehearsal, Alex’s owner paused Petra’s relay and restarted the service. Bea’s message still arrived. Petra’s queued message arrived once after the owner resumed delivery. The same scenario passed with Go’s race detector. A separate local exercise with 100 simulated devices delivered and acknowledged 100 envelopes, leaving the queue empty. All 35 JVM and 14 Android unit tests passed. These checks do not measure resistance to network saturation.

The [test record](TESTING.md#resilience-and-isolation) distinguishes tested local behavior from outstanding deployment gates. The implementation is in [peer controls](../relay/peers.go), [owner changes](../relay/peer_admin.go), [scheduler](../relay/federation_queue.go), [mail](../relay/federation.go), [media](../relay/media.go), [transfer ledger](../relay/transfer.go), [directory](../relay/names.go) and [gateway grants](../relay/push/clients.go). No public load testing, device forensics, external penetration assessment or provider account configuration was performed.

Before sharing sensitive data, obtain an independent cryptographic assessment and review endpoint storage, browser updates, backups and recovery. Before raising capacity, repeat on separate HTTPS hosts with your proxy, CPU, filesystem and connection mix. Confirm the notification, rotation and billing behavior with the real providers. Restore an older backup offline and reconcile the latest deny decisions before reconnecting. Verify actual alerts and ownership of the incident procedure.
