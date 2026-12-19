# Sprigs 0.4 • development contract

0.3.8 is preserved at Git tag `sprigs-0.3.8-baseline`. Use disposable, separate data for development. Never treat a legacy pair as an MLS group or downgrade an established MLS conversation. The Foundation engine is experimental.

## Selecting delivery

MLS-capable clients start a new same-relay group in MLS mode. A single invitee does not imply a permanent two-person limit. Set the direct flag explicitly for a fixed pair. The owner chooses compatibility mode for older contacts or federation before creating a group. A client without the engine can create only owner-forwarded groups. Retain the delivery mode on an existing conversation, including after a rejected invitation, a network failure or a restart. No history or membership is automatically migrated.

## Boundaries

* A person controls a portable Ed25519 verification key. Individual devices have independent signing keys. An identity signature authorizes a revision of the device set and delivery routes. Pin the first identity independently. A public name, operator or route cannot replace it.
* A conversation has a random opaque identifier, one MLS group and an owner device for membership commits. A direct conversation requires both parties' consent. Only the owner adds an explicitly accepting device. Group membership confers no direct mailbox or contact approval. Topics are application records. Keep hidden history, media keys, grants and timers local. Do not automatically add devices to conversations.
* OpenMLS handles MLS 1.0 key packages, welcomes, ratchets, commits and private application messages. Never expose a device checkpoint, signing key or decrypted event to a relay. Commit changes to the protocol state, application projection and exact outbound bytes together. Retry the stored bytes. Only acknowledge after durable acceptance. Reject replay and unknown protocol versions.
* A post has a stable message identifier. Each mutation has its own identifier. Bind the author to the authenticated MLS sender. A recall is terminal for the same author and message, including before arrival. Resolve moves by author revision and event identifier. Preserve local hidden visibility. No promise of erasure on another person's device.
* Relay storage and UI records are independent of the wire format. A relay retains opaque queued data until acknowledgment or expiry. Keep marker digests to reject conflicting retries. A relay receipt never proves reading. Directory, push, setup and administrative APIs remain JSON.

## Implemented transition boundary

The Rust crate in `engine/` uses OpenMLS 0.8.3 with MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519. The browser calls WebAssembly, Android uses JNI and the Swift client and host harness use a C ABI. JSON at this boundary is private local input and output. A checkpoint includes the OpenMLS storage provider's secrets. Never send the whole result to the network. A provider upgrade requires a storage review.

| Operation | Inputs and invariant | Output to persist |
| --- | --- | --- |
| key, authorize | Generate separate person and device signing keys. Sign sorted unique device and relay key sets. | Secret keys and signed listing |
| revise, verify | Check signature, previous revision and pinned person. Grant or revoke a device, add a route or retire a route. | Highest accepted revision and signature |
| create, offer | Random 32-byte group ID, direct flag, approved listings and owner key | First group state or single-use KeyPackage state |
| add, join | Explicitly accepted device matches KeyPackage. Welcome must match expected group and owner. | New state, commit and Welcome for only the new member |
| send, receive | MLS sender's credential and device must match a verified listing. Validate the [Protobuf event](events.proto). | Updated ratchet, change metadata, local projection and exact outbound bytes |
| remove, rotate | Only owner membership commits are accepted. | New epoch and pending commit |

A listing signs the byte string `Sprigs/identity/4` followed by one zero byte, a big-endian unsigned 64-bit revision, 32 person-key bytes, a one-byte device count and the device keys, then the route count and relay keys. Keys are sorted by canonical unpadded base64url text and signed as bytes. Limits are 12 devices and eight routes. The application currently enrolls one device per person and starts with no signed routes. The engine can revise listings. It does not publish them, choose a trusted origin, revoke live MLS leaves automatically or prove global freshness. Pin the first key through a verified contact. A relay login and a public handle are separate identities.

## Delivery and failure

Managed clients POST JSON to `/v4/group` with an X-Device session. Group and target are distinct random 32-byte tokens. A 32-character hex delivery ID is separate from application IDs. Create establishes the owner mailbox. Offer requires an existing owner channel and expires after 15 minutes while pending. Add distributes a Welcome to the admitted device and the commit to existing members. Send delivers one ciphertext to every other enrolled member. Remove discards the departed mailbox and delivers a commit to the rest. Read and ack operate only on the caller's mailbox. Only the owner can close the route. No arbitrary destination list is accepted.

The relay checks session, epoch, quotas and retry digests. It cannot authenticate the inner sender. One SQLite transaction applies the complete fan-out before any wake hint. A repeated matching operation can succeed after a lost response. An old send rejected with 409 becomes delivery-unconfirmed. Continue reading membership updates. Never replay plaintext into a new epoch automatically. A revoked guest's content is purged and a marker remains until membership removal. Revoking the owner closes the route. There is no automatic owner succession.

A recipient commits its new checkpoint, visible history and pending ACK before issuing that ACK. A crash before local commit leaves the original ciphertext available for another attempt. Undelivered commits may expire. A blocked or inconsistent group requires fresh enrollment. The service can withhold traffic or fork availability. A test passing does not prove recovery from every disk, power or network failure.

## Message events and media

The authenticated sender and message ID identify a post. The engine processes a window of out-of-order MLS generations. Event IDs break ties at a given revision. Moves and edits are independently ordered. A recall clears both and is terminal. A bounded set of 256 unresolved mutations can precede their posts. Once delivered, body and attachment key live in the host history, outside the engine's revision index. The engine understands edits. The apps expose moves and recalls. Main uses the literal `main`. Other topic and event IDs use 16 bytes encoded as unpadded base64url.

An attachment is an encrypted event field containing JSON with type, size, key and ordered chunks. The optional empty hash is ignored for chunked files. Each 512 KiB plaintext segment uses a random 12-byte nonce, the same fresh 32-byte key for this file, AES-256-GCM and a 16-byte tag. AAD is UTF-8 `Sprigs/media/4/<total bytes>/<zero-based index>/<media type>`. Upload nonce, ciphertext and tag under the lower-case SHA-256 digest of those bytes. The local resume record holds the source digest, media type, start time, key and completed ciphertext hashes. The Android hidden vault deliberately skips durable upload receipts to avoid keeping the file key outside the hidden PIN protection. Only the protected event carries the descriptor between clients. Check count, size, hash and tag before returning a file. There are at most 16 chunks. Ordinary and federated chats retain their single-object media transport.

## Storage cut

The relay checks the mail schema version, requires SQLite WAL and refuses a legacy spool. Membership, directory policy, admin, push, traffic and file ledgers remain separate stores. The browser commits a new encrypted index, changed encrypted peer and group rows and deletions in one IndexedDB transaction. Android uses encrypted SQLite pages and a length and digest manifest. The app still serializes its account model in memory. Apple uses keyed row identifiers and AES-GCM in SQLite with a Keychain secret. Apple writes are atomic per record. Multi-record app transactions on Apple remain a release gate. Never infer physical erasure from a delete or a recall.

Read the [build and rehearsal guide](../docs/FOUNDATION.md) before running tests.
