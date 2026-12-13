# Managed delivery and device identity

The managed Go service layers admission on the existing [pair framing](PAIR.md) and [mobile event protocol](MOBILE.md). Encrypted payloads and private keys never belong in the admission database. The relay can correlate sessions and observe sizes and timing. A signed card proves possession of a key. A first encounter still requires a trusted comparison.

## Credentials and ordering

1. A profile holds a P-256 signing key. Each configured relay gets a separate P-256 device key. Each approved pair uses a distinct ECDH key. Keys and capabilities are stored on the endpoint. Public keys for signatures are DER SPKI, signatures are ASN.1 DER and text binary fields use unpadded base64url.
2. POST JSON `{}` to `/v3/nonce` to discover the label, available methods and a single-use 90-second challenge. Sign the UTF-8 bytes of `Sprigs/access/v1/{nonce}` using ECDSA with SHA-256. POST `key, nonce, signature, name, mode` and any required `ticket, email, code, identity, proof` to `/v3/session`. Only HTTPS or private local testing is appropriate. The app binds the target to a user-selected origin and refuses redirects.
3. HTTP 202 can signal awaiting review, email verification or browser sign-in. Repeat with a fresh challenge. HTTP 200 returns an active session and the device ID, which is the lowercase SHA-256 hex of the public DER. Session grants expire in 900 seconds. Existing devices can use mode `resume`. Every mailbox operation includes `X-Device` with the session grant. The relay checks the current registry and the device assigned to that mailbox direction on each operation.
4. An active sponsor calls `/v3/sponsor` with the approved contact’s public signing key as `identity`. The ticket is sent in an encrypted direct message. Redemption mode `trusted` requires the target profile to sign `Sprigs/sponsor/v1/{ticket}/{newDevicePublicKey}`. The origin comes from the invitation and must be checked before approval. A revoked sponsor cannot admit a new device.
5. The pair exchanges public ECDH introductions. The protected type 03 payload is UTF-8 `sp2.{profilePublicKey}.{proof}.{encodedName}`. The signature covers `Sprigs/profile/v2/{fingerprint}/{senderSlot}/{encodedName}`, including the spaces in the 8-group fingerprint. The verified key is pinned for the connection. Compare all groups before issuing type 01 approval. A shared group or service does not count as approval.
6. Only mutually approved peers accept application frames. Store the pending ciphertext before PUT. On receipt, authenticate the envelope ID, both slot IDs, nonce and ciphertext. Save applied changes and the accepted digest before ACK. Same-ID retries must be identical. A digest collision with different bytes is rejected. The host can still withhold, reorder or replay data.

## Media

Generate a random 256-bit file key and 12-byte nonce per upload. Bind the UTF-8 MIME type as AES-GCM additional authenticated data. PUT nonce, ciphertext and 16-byte tag to `/v3/media/{hexSHA256ofBlob}`. Pass hash, key, type and byte length only inside an encrypted text event’s file field. The text body carries the filename. Validate digest, original length and GCM tag before using downloaded bytes. Active members who know the hash can retrieve ciphertext. A recall drops the application reference and cannot purge all copies.

## Optional browser permission

An approved browser can offer a five-minute confirmation code via `linkOffer`. Android requires local selection, a matching code and a visible approved direct topic on the same relay. A `linkStart` event creates a random opaque scope for 24 hours. An authorized browser never chooses a target by contact ID. The phone resolves that scope to exactly one topic. New text becomes `linkPost`. A `linkSend` is checked against the originating connection, scope, time, local membership and visibility before enqueueing ordinary direct text. The sender waits for an echo from the phone. Echo means the phone queued the post. It does not imply the recipient read it.

The phone suppresses files, sponsorship links, groups, old history and hidden content. Recall is best effort. A hide, block or explicit disconnect stops forwarding and removes staged linked traffic. Delivery already accepted by the relay may still arrive. `linkEnd` disables the browser copy once received. Previously delivered data remains on that browser. Expiry is enforced by the phone clock. When a phone is offline the browser can still display old text. Browser membership revocation and phone-side unlink are distinct controls.

## Local stores

Android uses a Keystore-protected AES-GCM snapshot per profile. Transfer archives use format prefix `SPRIGS1`, a fresh random recovery key and nonce, and an authenticated snapshot. A transfer copies the complete private state. Never run two writers from the same archive. SwiftUI uses an application-support directory with per-file AES-GCM and a device-only Keychain key. Apple storage remains unverified on hardware. Browser state uses IndexedDB with an AES-GCM wrapping key stored as a non-exportable CryptoKey. Web Locks limit writers to one tab per origin. Any script executing on that origin could use the key.

The current protocol lacks forward secrecy, post-compromise recovery and independently verifiable membership epochs. A trusted online owner currently handles group fan-out. These limitations preclude production use.
