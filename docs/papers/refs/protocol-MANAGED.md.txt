# Managed delivery and device identity

**Version boundary.** See the [0.4 contract](FOUNDATION.md) for shared MLS state, signed listings, application events, SQLite delivery and encrypted chunks. Pair enrollment, ordinary chats and cross-relay delivery use the protocol below. MLS application messages currently stay on one managed relay.

The managed Go service layers admission on the existing [pair framing](PAIR.md) and [mobile event protocol](MOBILE.md). Encrypted payloads and private keys never belong in the admission database. The relay can correlate sessions and observe sizes and timing. A signed card proves possession of a key. A first encounter still requires a trusted comparison.

## Relay capabilities

Managed relays answer `GET /v3/capabilities` before enrollment with JSON and `Cache-Control: no-store`. There is no authentication header, query string, enrollment nonce, device identifier, search term or provider credential. A shared directory might report the following.

```json
{"push":["unified","web"],"directory":"shared","peers":["https://community.example"],"chat":"same-relay"}
```

- `push` lists the configured providers, possibly empty. Only `apns`, `fcm`, `unified` and `web` offer device delivery. `simulated` is test-only. Capabilities are independent of device permission, registration, distributor selection, gateway health and app credentials. Inspect the authenticated [push lease](../docs/PUSH.md#wire-contract-and-failure-handling) separately.
- `directory` can be `off`, `local`, `shared` or `stale`. Only a current shared directory returns other public origins in `peers`, sorted, excluding the current node. The server reads its signed policy locally. A membership entry records eligibility to exchange introductions. It confers no proof of liveness, recipient policy or individual identity.
- `chat` is `same-relay` by default. A live shared directory with the signed opt-in reports `federated` for [private messaging between homes](FEDERATION.md). A stale report describes the lack of new pairings. Existing routes may continue under a valid delegation. Clients display peer addresses as text and never follow a discovered origin, forward a session or search another namespace. Discovery is a report from the selected relay. Contact authorization still requires the ordinary protocol.
- A failed check is unknown. Previous managed builds may return 400 or 404 for this path. Preserve existing message delivery and explicit legacy push settings. A paused relay must receive no checks. Upgrade the relay first.

## Docker bootstrap

The dedicated Docker entry point starts a private control listener on container port 8791. Publish it only on host loopback. A same-origin browser can connect over an SSH tunnel. The public delivery process opens its socket only after an operator has saved the initial policy. A 32-byte random owner token resides in the persistent volume. Protect access to Docker as equivalent to access to the owner key.

Before activation, `POST /v3/admin` requires one bearer header, a JSON body up to 8 KiB and no query. The `status` action returns a `setup` object with boolean `https`, `network` and `push` options. The latter two indicate that files exist. The server validates selected files before saving. An example first request for a local test follows.

```json
{"action":"initialize","settings":{"name":"Friends","domain":"","terms":false,"access":"invite","devices":10,"hours":168,"mediaMiB":512,"downloadsMiB":51200,"transferGiB":0,"network":false,"snapshotsMiB":0,"push":false}}
```

The only initial admission choices are `invite` and `manual`. Retention is 1–30 whole days. HTTPS mode requires a DNS name and explicit certificate consent. The policy, immutable installation choices and owner digest are committed in one registry write. Success returns 201. Competing initializations during startup receive 409. Ordinary admin actions replace bootstrap after activation. Status omits the private installation record. Missing or mismatched credentials, installation mode or selected service files stop startup. The loopback probe `GET /ready` returns 200 during setup and 204 once listening. It does not check public DNS, issuance or external availability.

HTTPS uses Go autocert with TLS-ALPN-01, TLS 1.2 or newer and persistent certificate state. No plaintext port is required. The chat address excludes all operator routes. An optional second DNS name on the same TCP port 443 serves only the dashboard and its dependencies. SNI and the HTTP authority must agree. Neither the chat client nor its service worker is served on the passkey origin. See [deployment and restore](../deploy/DEPLOY.md).

## Dashboard authentication

Use the [administrator guide](../docs/ADMINISTRATION.md) to choose one origin. After initial relay setup, `POST /v3/console` accepts JSON up to 64 KiB without query parameters. The dedicated listener exposes this API when file-based operators are absent. The `options` action reports available authentication modes. Only the private listener advertises the configured origin. All ceremonies check the browser origin and request authority.

1. An owner calls `bootstrap` on the private listener using the original token. Select localhost with the tunnel port or an approved separate HTTPS name. A new bootstrap link cancels the previous one. Setup links use `#join=`, which the page strips immediately. Only their hashes are kept in a bounded in-memory table for ten minutes. Never log the links, QR images or recovery codes.
2. `beginJoin` or `beginRecover` issues WebAuthn registration options for a discoverable credential with user verification required. Submit the credential to `finish`. Respond to the fresh assertion challenge with another `finish` before the relay commits enrollment. Each challenge expires in 120 seconds and can be used once. At most 256 challenges and 128 enrollment links can be pending. Recovery replaces all credentials, clears work identity, revokes sessions and outstanding grants and rotates the recovery code. A new account or recovery receives a one-time display of a 32-byte random code.
3. After the first owner commits, the original token can no longer authorize management. `beginLogin` and `finish` issue an individual bearer session. The browser keeps it in memory. Server sessions use a hash for lookup, expire after 600 seconds of idle time or eight hours total and are capped at 16 per user. Automatic refreshes marked `X-Sprigs-Poll: 1` do not extend idle time. `logout` ends the current session. A relay restart clears all sessions, challenges, links and pending work sign-ins.
4. Send `beginStep` with `intent` equal to the exact serialized JSON for the intended mutation, then submit the assertion to `finish`. The next matching request consumes a single-use proof bound to the session and body hash, valid for 60 seconds. Missing proof yields HTTP 428. This applies to administrator, passkey, session, work binding and recovery changes and to `policy`, `cleanup`, `revoke`, `suspend`, `resume`, `pausePeer`, `resumePeer`, `enableWebPush`, `disableWebPush` and `testWebPush` on `/v3/admin`. Ordinary registration actions still use role checks without the extra prompt.
5. The optional HTTPS work login uses `workStart`, a browser-bound state cookie, authorization code with PKCE, `GET /v3/console/callback` and a single-use `workFinish` exchange. The signed ID token must pass issuer, audience, authorized party, expiry and nonce checks. Match the exact subject under the configured issuer and client against a pre-enrolled administrator. Work sessions use the same passkey verification for sensitive actions.

Up to 128 administrators with 12 credentials each live under `console` in `members.json`. It includes public credentials, role, recovery digest and optional work binding. The status projection omits the private directory and exposes only authorized management metadata. Protect backup copies as sensitive. The [operator guide](../relay/OPERATIONS.md#corporate-dashboard-sign-in) covers provider setup and offboarding.

## Operator usage statistics

Authenticated `POST /v3/admin` with `action=status` includes the following optional fields. They are absent from public capabilities. No separate monitoring port or token is needed.

- `resources` is the latest five-second sample. `at` is a Unix timestamp in seconds. `cpuPercent` is absent before a valid interval or after a counter reset. `cpuScope` is `host`, `cgroup` or `process` when available. `cores` is present for CPU quotas or process normalization. `sustainedCPU` indicates at least a minute of consecutive samples at 85% or more. Missing samples break the streak after 15 seconds.
- `resources.memory` and `resources.disk` report `scope`, `used` and optional `total` in bytes. Memory scopes are `host`, `cgroup` or `runtime`. Disk uses `volume`. Omit missing readings and avoid percentages when the denominator is unknown.
- `traffic` contains `since` in Unix seconds, `responses` and `forwarded` in bytes and `saveFailed`. Sum the byte fields for the UTC month estimate. Keep this estimate separate from the media and snapshot reservation counters. See [coverage and limitations](../relay/OPERATIONS.md#server-usage).
- The owner may include integer `transferGiB` in a versioned policy update. The allowed range is 0 through 4,194,304 GiB. Omitting it retains the existing target. Setting it to zero disables the warning. At 90% the console displays a notice. No service is throttled by this value.

## Peer administration

Authenticated `status` includes `peers`, `peerRevision`, `declined`, `snapshotUsed` and `snapshotLimit`. The latter two are measured in bytes when metering is enabled. Public discovery omits paused remote origins. The separate public listing never includes the local pause reason. Console rows contain the public node key, origin, writer flag, local state, outgoing queue count, recent capacity refusals since startup and an optional recovery time. Allowed means eligible by local controls. It does not assert liveness.

Only an owner may submit `pausePeer` or `resumePeer` to the normal administrator action endpoint. Supply `id` with the exact peer key and the last `peerRevision`. A stale revision or unavailable target returns 409. Refresh before deciding again. A successful write atomically commits the local key and origin decision, incremented revision and operator event to the registry. A write failure returns 503. Active outbound work is cancelled on pause where possible. Any accepted or already transmitted bytes can persist. The private operator listener uses a separate request allowance.

## Credentials and ordering

1. A profile holds a P-256 signing key. Each configured relay gets a separate P-256 device key. Each approved pair uses a distinct ECDH key. Keys and capabilities are stored on the endpoint. Public keys for signatures are DER SPKI, signatures are ASN.1 DER and text binary fields use unpadded base64url.
2. POST JSON `{}` to `/v3/nonce` to discover the label, available methods, `ticketMethods` and a single-use 90-second challenge. A method listed in `ticketMethods` requires a ticket on first admission. Sign the UTF-8 bytes of `Sprigs/access/v1/{nonce}` using ECDSA with SHA-256. POST `key, nonce, signature, name, mode` and any required `ticket, email, code, identity, proof` to `/v3/session`. Only HTTPS or private local testing is appropriate. The app binds the target to a user-selected origin and refuses redirects.
3. HTTP 202 can signal awaiting review, email verification or browser sign-in. Repeat with a fresh challenge. HTTP 200 returns an active session and the device ID, which is the lowercase SHA-256 hex of the public DER. Session grants expire in 900 seconds. Existing devices can use mode `resume`. Every mailbox operation includes `X-Device` with the session grant. The relay checks the current registry and the device assigned to that mailbox direction on each operation.
4. An active sponsor calls `/v3/sponsor` with the approved contact’s public signing key as `identity`. The ticket is sent in an encrypted direct message. Redemption mode `trusted` requires the target profile to sign `Sprigs/sponsor/v1/{ticket}/{newDevicePublicKey}`. The origin comes from the invitation and must be checked before approval. A revoked sponsor cannot admit a new device.
5. The pair exchanges public ECDH introductions. The protected type 03 payload is UTF-8 `sp2.{profilePublicKey}.{proof}.{encodedName}`. The signature covers `Sprigs/profile/v2/{fingerprint}/{senderSlot}/{encodedName}`, including the spaces in the 8-group fingerprint. The verified key is pinned for the connection. Compare all groups before issuing type 01 approval. A shared group or service does not count as approval.
6. Only mutually approved peers accept application frames. Store the pending ciphertext before PUT. On receipt, authenticate the envelope ID, both slot IDs, nonce and ciphertext. Save applied changes and the accepted digest before ACK. Same-ID retries must be identical. A digest collision with different bytes is rejected. The host can still withhold, reorder or replay data.

## Relay management

Use `POST /v3/admin` with a single operator bearer header and a JSON object with an `action`. Never send the bearer in a query or store it in the inbox. With `-admin-listen`, the endpoint exists only on the private management origin. The [operator guide](../relay/OPERATIONS.md) covers setup.

| Action | Contract |
| --- | --- |
| `status` | Returns the registry, available methods and provider restrictions, a policy version digest, session and queue counts, capacity, attachment totals and service flags. It omits raw invitations, access tokens, mailbox credentials and message bodies. |
| `policy` | Send a complete `policy` with `name`, `methods`, `review`, `requireTicket`, `members`, `pairs`, `hours` and optional `transferGiB`. Include the last status `version` to detect competing changes. Empty methods close registration. The strict switch permits email and OIDC methods only. Individual OIDC provider restrictions still apply. |
| `invite`, `cancel` | An optional `label`, verified `email` restriction, `version` and `hours` from 1 to 168 can be supplied when issuing. HTTP 201 returns `ticket` once, its digest `id` and Unix expiry `until`. Cancel using that digest. The label follows the admitted device. |
| `approve`, `deny`, `suspend`, `resume`, `revoke`, `label` | Supply device `id` and, for labeling, `label`. Only pending requests accept approve or deny. Suspension is reversible. Denial and revocation are permanent for that key. Device sessions are removed on loss of access. |
| `cleanup` | Run expiry and revoked mailbox collection immediately. Successful administrative mutations append to the bounded registry history. |

A stale supplied policy digest returns HTTP 409 with `policyChanged`. Refetch and compare before retrying. Older clients may omit the digest. The digest covers policy fields only. Invalid transitions return 409, invalid operator credentials return 403 and a storage failure returns 503. Recheck status after any interrupted request before repeating an action.

## Media

Generate a random 256-bit file key and 12-byte nonce per upload. Bind the UTF-8 MIME type as AES-GCM additional authenticated data. PUT nonce, ciphertext and 16-byte tag to `/v3/media/{hexSHA256ofBlob}`. Pass hash, key, type and byte length only inside an encrypted text event’s file field. The text body carries the filename. Validate digest, original length and GCM tag before using downloaded bytes. Active members who know the hash can retrieve ciphertext. A recall drops the application reference and cannot purge all copies.

## Optional browser permission

An approved browser can offer a five-minute confirmation code via `linkOffer`. Android requires local selection, a matching code and a visible approved direct topic on the same relay. A `linkStart` event creates a random opaque scope for 24 hours. Its optional `linkUntil` is the Android grant expiry in Unix milliseconds. The browser caps the grant at 24 hours from receipt for older senders. An already expired grant is rejected. An authorized browser never chooses a target by contact ID. The phone resolves that scope to exactly one topic. New text becomes `linkPost`. A `linkSend` is checked against the originating connection, scope, time, local membership and visibility before enqueueing ordinary direct text. The sender waits for an echo from the phone. Echo means the phone queued the post. It does not imply the recipient read it.

The phone suppresses files, sponsorship links, groups, old history and hidden content. Recall is best effort. A hide, block or explicit disconnect stops forwarding and removes staged linked traffic. Delivery already accepted by the relay may still arrive. On `linkEnd`, or when expiry is processed at load or during a visible poll, the browser clears the projection, drafts, plaintext queue entries and staged ciphertext tagged with that scope. A legacy saved projection without expiry is dropped. Browser and phone enforce expiry separately using local clocks. An offline or suspended browser may retain earlier content until it processes the change. Earlier untagged transmissions, external copies and a modified client cannot be reliably erased. Browser membership revocation and phone-side unlink are distinct controls.

## Local stores

Android uses a Keystore-protected AES-GCM snapshot per profile. Transfer archives use format prefix `SPRIGS1`, a fresh random recovery key and nonce, and an authenticated snapshot. A transfer copies the complete private state. Never run two writers from the same archive. SwiftUI uses an application-support directory with per-file AES-GCM and a device-only Keychain key. Apple storage remains unverified on hardware. Browser state uses IndexedDB with an AES-GCM wrapping key stored as a non-exportable CryptoKey. Web Locks limit writers to one tab per origin. Any script executing on that origin could use the key.

The current protocol lacks forward secrecy, post-compromise recovery and independently verifiable membership epochs. A trusted online owner currently handles group fan-out. These limitations preclude production use.

## Device wake-up hints

The connected browser sends `GET /v3/wait` with its ordinary `X-Device` session. A 204 response supplies an opaque random `X-Revision`. Sending that value back waits up to ten seconds or until storage accepts a new envelope addressed to the device. Two waits per device are allowed. The relay rechecks the session after waking. Revoking or suspending a device terminates its waits. Restart discards cursors. Hints contain no mailbox capability, message, sender or count. The client must still fetch, authenticate, save and acknowledge normally. It calculates notifications locally. This works only while the browser can run the open page.

## Browser notification administration

An activated relay exposes `push.control` as `dashboard`, `external`, `local` or `repair` in authenticated status. The immutable installation flag selects a file-managed gateway. Dashboard configuration is separate and absent on older installations. Owners can see the configured contact in `alertEmail` and the public application key in `alertKey` when available. Status omits the private key, subscriptions and internal Web Push settings. `push.webRegistrations` counts valid active leases. Optional `push.web` contains per-process counters, Unix-second timestamps and separate test counts.

The following owner actions on `POST /v3/admin` require the current integer `push.revision` as `webRevision` and, for passkey sessions, a single-use proof. Unauthorized roles receive 403. Refresh after a 409 conflict.

- `enableWebPush` takes `email` and enables delivery or updates the service contact. Invalid email returns 400. The dashboard requires a public HTTPS service and no file-managed gateway. The private key is generated once. A missing or inconsistent original key returns 503.
- `disableWebPush` stops new hints, keeping the key and existing leases until expiry. Both settings changes increment the revision, record the acting operator and immediately update capabilities.
- `testWebPush` takes a supported HTTPS `endpoint` for one empty wake. The dashboard uses a temporary subscription with a separate worker scope. The server validates the host and syntax but cannot establish endpoint ownership. A test stores no subscription. The process permits one attempt per 30 seconds. A 200 response with `accepted: true` means provider acceptance. A rejected target returns 409, cooldown 429 and provider failure 502. Only a separate local worker event confirms a browser requested display.

In r8 the dashboard withdraws the test subscription while retaining its isolated worker for notification clicks. A click has no administrative authority and performs no server mutation. Inbox click destinations are local to the browser. Neither the empty push nor a public URL includes a chat, topic, message ID or navigation reference.

From r7 a 502 owner response with `error: "alertFailed"` can contain a `diagnostic` object. Its `kind` is one of `dns`, `certificate`, `timeout`, `connection`, `prepare`, `address`, `gateway`, `provider` or `apple`. The optional integer `status` is the HTTP response from the outbound service. Only direct Apple delivery can supply `reason`, restricted to recognized codes. Raw responses, delivery addresses and transport error text are excluded. There is no public diagnostic API.

## Device push registration

`/v3/push` is separate from the open-tab wait. The [wire contract](../docs/PUSH.md#wire-contract-and-failure-handling) defines authenticated GET, POST and DELETE, token renewal, revocation and expiry. One provider target is bound to the calling device. The relay accepts no requested alert body or chat settings. A committed new envelope alone can queue a hint. A hint has no read or acknowledgment authority. The optional gateway can fail without changing mailbox semantics.
