# Sprigs private chat across relays

**Version boundary.** See the [0.4 contract](FOUNDATION.md) for shared MLS state, signed listings, application events, SQLite delivery and encrypted chunks. Pair enrollment, ordinary chats and cross-relay delivery use the protocol below. MLS application messages currently stay on one managed relay.

**0.3.8 alpha · Operator and protocol guide**

Alex registers at Makers. Petra registers at her own relay. To start, Petra allows requests at @petra. Alex finds her in the shared directory and sends a request. Petra uses the single encrypted reply to invite Alex to chat. After they compare the eight safety-code groups and approve, the two services exchange sealed messages directly.

The two home relays can have different admission rules, operators and push providers. The approved directory binds their public keys to origins. No user has to enroll with the other operator. A private installation can choose to stay isolated. Unrelated directories cannot address one another by guessing a handle. See [the illustrated steps](../docs/CONNECTED.md#chat-with-petra-on-another-relay).

## Local rehearsal

With the prebuilt relay package and curl, run `bash start-relay.sh --federation-demo`. From a checkout run `bash scripts/relay-build.sh` first and then `bash scripts/start-relay.sh --federation-demo`. This creates two loopback services on ports 8792 and 8794, with consoles on 8793 and 8795. Use the printed addresses on the same computer. Stop with Ctrl+C. The two data stores, operator credentials, node keys and single test custodian live under `~/.sprigs/federation-demo`. The two browser profiles persist separately at their own origins. Local registration is open. Never expose these ports, credentials or test keys to a network.

## Operator setup

1. Upgrade all participating relays, embedded browser clients and mobile clients. Back up each data directory with its own mailbox secret and node key. Check clocks. The shared policy is a network-wide decision. Obtain consent from all participating operators before enabling it.
2. Follow [directory setup](DIRECTORY.md#operating-the-service) for a new network. Add `-federation` to `directory create` before signing. Keep the network private to your operators if desired. Neither a public Sprigs address nor a public registration policy is required.
3. For an existing shared network, start with the latest verified chain. Prepare a new version while retaining the current primary. This example renews the policy for 365 days.

```sh
./relay directory inspect -file network.json
./relay directory update -file network.json -out next.json -days 365 -federation
```

Check the proposed JSON offline, especially the new flag, origins, keys, previous digest, threshold and expiry. Have the required custodians successively sign the same file with their own keys. Only after reaching quorum, verify the result.

```sh
./relay directory sign -file next.json -key custodian.key
# Pass the partially signed chain to the other custodians as required.
./relay directory inspect -file next.json
```

4. Look for `Federated private chats true`. Distribute the verified public chain. Start the writer with `-directory next.json` and its own existing key and data. Update the mirrors and verify their accepted versions. Keep the correct policy file for future restarts. Forwarding requires the same policy digest on both sides. During an update, attempts can wait for convergence.
5. Serve the signed node origins over HTTPS. Permit the existing directory paths, authenticated client routes and `POST /federation/v1/forward`. Preserve the binary body, response code and Sprigs headers. Allow a body of at least 8 MiB + 65,564 bytes for a full envelope and sealed file. Disable intermediary caching, header logging and redirects. Keep management private. Apply connection and request limits at the edge. Loopback HTTP with an explicit port is for disposable tests only.
6. Confirm `directory` is `shared`, `chat` is `federated` and the other origin is present in `peers` on each [capability report](MANAGED.md#relay-capabilities). Check **System → Private chats** and the **Waiting for other relays** count. Send a test message and a file both ways. Test push on each service separately.

The default is off. Updates preserve the previous setting if the flag is omitted. To disable, repeat the signed update with `-federation=false`. A disabled policy, missing node or expired delegation stops further forwarding once enforced. Update both homes promptly. Old copies keep their authority until replaced or expired. Already accepted inbox mail remains subject to local retention. Unexpired outbox mail can retry after restoration. Disabling federation does not erase previously delivered copies.

## Local containment and recovery

A node now enforces [resource and trust controls](../docs/RESILIENCE.md#implemented-safeguards) on top of signed network membership. A locally paused home is excluded from new discovery hints and authenticated directed traffic. A paused writer suspends new shared lookups and introductions. Separate verified routes remain usable while their common policy is valid. The shared public snapshot is unchanged. For policy-wide membership removal see [emergency peer isolation](../relay/OPERATIONS.md#emergency-peer-isolation).

## How a connection is established

1. Each app uses only its selected home for directory and mailbox operations. The [introduction protocol](DIRECTORY.md) supplies a verified request and encrypted reply route. New pairings require a live signed snapshot and the federation flag on the trusted delegation. The authenticated status response includes `federation`. Absence means no new federated invitation.
2. The invitee in the introduction, Petra, issues `POST /v2/federated-invite` to her own home. She supplies her active `X-Device` session, the incoming request ID in `X-Introduction` and a fresh 60-bit `X-Invitation` code. Her home checks the addressed, live request and block state. It creates a private inbox and outbox atomically. Her initial key packet waits for a claim. Petra’s app sends the code inside the sealed reply. Pasted codes and standalone links continue to use local provisioning.
3. Alex verifies the reply against his saved request and taps the invitation. His app calls `POST /v2/federated-join` locally with his session, the **reply ID** and the decrypted code. Each relay uses its own stored introduction to determine both participants. Neither endpoint accepts a destination URL. The two homes derive matching slot names from the original request ID, network, inviter and guest accounts, code and direction. Only a signed claim by the bound home and account can activate the waiting pair, within 15 minutes.
4. Alex’s relay requires a signed success receipt before installing its own slots. It rechecks the local session, introduction and capacity after the remote operation. A repeated claim for the same pair is safe. Remote claims are limited to 12 attempts per local account per minute. Unclaimed invitations expire or can be cancelled by their creator.
5. The local response is `sprf.<inbox>.<read secret>.<outbox>.<write secret>`. The implementation in [federated_pair.go](../relay/federated_pair.go) derives directional HMAC capabilities independently under each operator’s secret. Neither home learns the other’s local credentials. The app runs the usual [pair handshake](MOBILE.md#first-use-and-private-requests). A claimed mailbox allows that handshake. The clients require two approvals before accepting chat content.

## Delivery and retry

```text
Alex’s app       Makers relay       Petra’s relay      Petra’s app
    | PUT sealed      |                  |                 |
    |---------------->| save outbox      |                 |
    |<-- accepted ----|                  |                 |
    |                 | signed transfer  |                 |
    |                 |----------------->| save inbox      |
    |                 |<-- receipt ------| optional wake   |
    |                 | retire bytes     |<-- fetch -------|
    |                 |                  |--- sealed ----->|
    |                 |                  |<-- local ACK ---|
```

- The sender uploads encrypted media to their own home first. For a federated sender slot only, `X-Media` on the envelope PUT identifies the SHA-256 digest of that sealed blob. The receiving home verifies both digests, installs the file before publishing the envelope and serves it to the recipient through ordinary local media access. The secret file key stays inside the encrypted event. A retry of a known ID must match both digests.
- The [relay protocol](../relay/federation.go) uses an octet-stream POST with a base64url JSON `Sprigs-Transit` header and Ed25519 `Sprigs-Proof`. The signed structure binds policy digest, From, To, Account, Slot, Other, Nonce, Until, ID, Digest, Media, Length and Expires in Go declaration order. The signing prefix is `Sprigs/directory/v1/transit` followed by a newline. A claim has no message ID, payload or message expiry. A transfer has a 32-hex ID, a bounded envelope followed by optional sealed media and a signed expiry. Each attempt uses a new nonce and a 45-second transport lifetime. Receivers accept at most 60 seconds ahead.
- Both before reading the body and before storage, check the exact authorized node, account, direction, policy, active local recipient and claim. A signed request alone cannot create a new destination. `Sprigs-Receipt` signs the request hash and HTTP status under the separate `transit-receipt` domain. A verified 200 acknowledges storage or an identical retry. The sender retains a retry marker. Client acknowledgments are separate. No stage confirms a human read.
- The [dispatcher](../relay/federation_queue.go) rescans durable outboxes on startup. It runs up to four transfers, one at a time per outgoing slot in order. A rotating schedule limits a home to two workers and admits one recovery attempt after three consecutive transport failures and a 30-second hold. A failed transfer backs off from one second to a minute and can hold later packets on that slot until success or expiry. Either home can cap retention. Forwarded files count against the sending home’s optional media allowance per attempt. Local downloads consume the recipient home’s allowance. A slow connection, unavailable file or exhausted budget may prevent delivery before expiry.
- Only a new incoming envelope triggers the normal local wake path. [Push registrations](../docs/PUSH.md#notifications-for-federated-chats) and visibility preferences stay local. Owner-mediated groups use independent accepted connections. Joining a group grants no direct connection to fellow members.

## Trust and outage limits

Metadata includes node and pseudonymous account identifiers, paired mailbox IDs, timing, sizes, media digests and retry patterns. Both operators can correlate traffic and can delay, drop or replay it. A compromised web origin can supply malicious client code. Verify safety codes independently. The alpha lacks forward secrecy and independent assessment. Use synthetic data.

A directory writer is needed for handle changes. New introductions can use current mirrors until the signed snapshot expires, at most 72 hours after issue. Established routes depend on a matching valid delegation and both homes. They can operate without a fresh lookup snapshot. Losing a home requires restoration or a separately approved connection. See [continuity](../docs/CONTINUITY.md), [security](../docs/SECURITY.md) and [repeatable tests](../docs/TESTING.md#federated-private-messaging).
