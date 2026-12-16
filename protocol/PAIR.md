# Two-device relay test

**Version boundary.** See the [0.4 contract](FOUNDATION.md) for shared MLS state, signed listings, application events, SQLite delivery and encrypted chunks. Pair enrollment, ordinary chats and cross-relay delivery use the protocol below. MLS application messages currently stay on one managed relay.

**Experimental, local and disposable. Use invented text only.** This test connects the Android and Apple messaging code through the [Go mailbox API](README.md). It exercises platform key agreement, encryption, consent and retries. The normal inbox and browser remain separate simulations. See [running the test](../docs/ENGINEERING.md#two-device-relay-test) and [the walkthrough](../docs/USER-GUIDE.md#relay-test).

## What the two people verify

Each participant receives a different secret setup string. Each client creates its own fresh P-256 key pair in process memory. The relay carries the public keys. Compare **all eight groups** of the resulting safety code directly with the other person. Stop if anything differs. Both participants must also press Approve. Each app must receive an authenticated confirmation from the peer before it can send or accept text.

A person who controls the relay could replace both public keys and impersonate each side if the users skip the independent comparison. The app cannot tell whether people actually compared the codes. A match identifies this pair of session keys and mailboxes. It gives no long-term identity guarantee. Use new mailboxes and compare again on every run.

## Provisioning

The local runner uses a random operator credential to create two mailboxes. It gives each device one string in this format.

```text
spr1.<own slot>.<own read token>.<other slot>.<other write token>
```

Slot and envelope IDs are 16 random bytes represented by 32 lowercase hex digits. Tokens are 32 random bytes represented by 43 unpadded base64url characters. The two slots must differ. Neither client receives the operator or revoke capabilities. Keep setup strings out of logs, chat, shell history and screenshots. Anyone with one can read or discard inbound envelopes and upload to the opposite mailbox until the relay is discarded.

Both apps use loopback port 8787, HTTP, no redirects and no URL supplied by the code. Command-line tests choose an ephemeral port. The test relies on a trusted host, loopback and local device forwarding. There is no authenticated transport. A service able to occupy the port can steal bearer credentials. Do not expose it to a LAN or the Internet.

## Encoding

Concatenate bytes in the order shown. Use ASCII for labels and identifiers, raw bytes for cryptographic outputs and strict UTF-8 for user text. Version and type values below are hexadecimal bytes. Use fresh independent random IDs for every envelope.

1. Send `01 || publicKey`. The P-256 point is the 65-byte uncompressed X9.63 encoding `04 || X || Y`, with 32-byte big-endian coordinates. Validate with the platform EC provider. Reject a reflected key or a second introduction with a different envelope ID.
2. Sort the two pairs of slot ID and public key by ascending ASCII slot ID. Calculate `salt = SHA256("Sprigs/pair/v1" || slotA || pubA || slotB || pubB)`. Display its first 16 bytes in lowercase hex grouped into fours. Do not automatically approve.
3. Derive the raw 32-byte P-256 ECDH shared secret using the local private key and the peer public key. For each envelope set `info = "Sprigs/envelope/v1/" || senderSlot || "/" || recipientSlot || "/" || envelopeID`. Derive 32 bytes with HKDF-SHA-256 from the shared secret, salt and info. Kotlin uses HMAC for extract and the single expand block. Swift uses the platform HKDF API.
4. Use AES-256-GCM with this key, fresh 12-byte random nonce and `info` as additional authenticated data. Send `02 || nonce || ciphertext || tag` with a 16-byte tag. A confirmation encrypts a single byte `01`. A message encrypts `02 || topicLength || topic || body`. Topic length is an unsigned byte counting 0–128 UTF-8 bytes. Zero means Main. The nonblank body occupies the remaining 1–16,384 bytes.
5. The local approval becomes effective after a successful upload. The peer approval becomes effective after authenticated decryption. Show the composer only when both approvals hold. Verify the same conditions on incoming messages.

### Delivery and failure

Send one pending upload at a time. On uncertainty keep the original ID, nonce and sealed bytes for retry. A successful PUT means the relay accepted it. Only then add the outgoing message to history. The foreground screen polls every 2.5 seconds while healthy. On error the user can retry with **Sync**.

The receiver checks an envelope before acknowledging. It remembers accepted IDs and SHA-256 digests in memory. An exact redelivery is acknowledged again without another message. Stop on invalid framing, authentication failure, conflicting reuse or an unexpected control event. Leave that envelope unacknowledged. A bad item can block the queue. End the test and start a fresh pair if necessary. The development spool retains up to 32 records per slot including acknowledgment markers, normally leaving 30 texts per direction after introduction and approval. The client also bounds its in-memory replay ledger to 256 received envelopes.

**Test-only exception to durable acceptance.** The receiver acknowledges after in-memory acceptance. A crash or process exit loses keys, history, replay state and pending uploads. Ending the test drops local references. It does not wipe the peer, clipboard, host terminal or relay. Stop the runner to discard its temporary spool. There is no guarantee of secure erasure.

## Scope of protection

The relay can see public keys, IDs, traffic timing, sizes, which slots are used and cleartext transport credentials. It can delay, reorder, drop or replay records. Tests check encrypted bodies and topic labels, integrity, local deduplication and consent. The two CLI processes generate the keys themselves. Their test driver supplies sample text and reads test results.

One session key agreement feeds every envelope. There is no ratchet, forward secrecy within the session, post-compromise recovery, secure storage, account binding, group key schedule, multi-device support or independent protocol audit. This format is disposable. The [production plan](../docs/PLAN.md) requires a reviewed protocol, identity enrollment, protected storage, authenticated transport and crash-safe state before any real use.
