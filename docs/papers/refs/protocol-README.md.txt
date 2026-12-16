# Development mailbox contract v1

**Version boundary.** See the [0.4 contract](FOUNDATION.md) for shared MLS state, signed listings, application events, SQLite delivery and encrypted chunks. Pair enrollment, ordinary chats and cross-relay delivery use the protocol below. MLS application messages currently stay on one managed relay.

The transport carries opaque byte strings. The server cannot tell whether a client encrypted them properly. This subset has no contact invitations, group roster, push or media endpoints. All traffic must be protected by TLS outside isolated local testing. The legacy local diagnostic uses HTTP. See [managed delivery](MANAGED.md) for the authenticated service and [TLS setup](../relay/OPERATIONS.md).

Use Authorization with a Bearer credential. Provisioning alone uses a private operator token. All other operations need X-Slot with the returned slot ID and the correct per-slot token. Do not put credentials in URLs. Clients must never ship with the operator token.

| Request | Scope | Result |
| --- | --- | --- |
| GET /healthz | none | 204 for a running process |
| POST /v1/slots | operator | 201 with JSON fields slot, read, write and revoke. Store returned credentials privately. |
| PUT /v1/envelopes/{id} | write | Body of 1–65,536 bytes. ID is 32 lowercase hexadecimal characters. 201 stored, 204 same ID and body, 409 different body for an existing ID. |
| GET /v1/envelopes | read | 200 with the oldest unacknowledged bytes and X-Envelope-ID, or 204 empty. The same item repeats until acknowledged. |
| POST /v1/ack | read | X-Envelope-ID selects the record. 204 idempotently clears the payload. A digest marker prevents repeat uploads during retention. |
| POST /v1/revoke | revoke | 204 deletes slot and queue. Later use fails. |

Missing credentials return 401, a wrong capability returns 403, oversize upload returns 413 and exhausted capacity returns 429. Storage failure returns 503. Persist received ciphertext before acknowledging. Back off retries and use the same ID and bytes for a single destination. A relay acknowledgment never means a human saw the message.

Run the portable probe with a disposable relay. Set RELAY_ADMIN and optionally RELAY_URL. The default is http://127.0.0.1:8787. The probe tests bounded test bytes, duplicate PUT, replay, acknowledgment, scope and revocation. Never use real message data.

The [two-device test](PAIR.md) specifies how the debug clients encrypt and approve one another above this transport. It uses disposable mailboxes and acknowledges in memory. Production clients must persist authenticated state before acknowledging.
