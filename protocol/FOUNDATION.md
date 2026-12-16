# Sprigs 0.4 • development contract

0.3.8 is preserved at Git tag `sprigs-0.3.8-baseline`. Use disposable, separate data for development. Never treat a legacy pair as an MLS group or downgrade an established MLS conversation. The Foundation engine is experimental.

## Boundaries

* A person controls a portable Ed25519 verification key. Individual devices have independent signing keys. An identity signature authorizes a revision of the device set and delivery routes. Pin the first identity independently. A public name, operator or route cannot replace it.
* A conversation has a random opaque identifier, one MLS group and an owner device for membership commits. A direct conversation requires both parties' consent. Only the owner adds an explicitly accepting device. Group membership confers no direct mailbox or contact approval. Topics are application records. Keep hidden history, media keys, grants and timers local. Do not automatically add devices to conversations.
* OpenMLS handles MLS 1.0 key packages, welcomes, ratchets, commits and private application messages. Never expose a device checkpoint, signing key or decrypted event to a relay. Commit changes to the protocol state, application projection and exact outbound bytes together. Retry the stored bytes. Only acknowledge after durable acceptance. Reject replay and unknown protocol versions.
* A post has a stable message identifier. Each mutation has its own identifier. Bind the author to the authenticated MLS sender. A recall is terminal for the same author and message, including before arrival. Resolve moves by author revision and event identifier. Preserve local hidden visibility. No promise of erasure on another person's device.
* Relay storage and UI records are independent of the wire format. A relay retains opaque queued data until acknowledgment or expiry. Keep marker digests to reject conflicting retries. A relay receipt never proves reading. Directory, push, setup and administrative APIs remain JSON.
