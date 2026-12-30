# Contact invitations

A contact invitation asks for a private chat. It never registers a device with a relay and never adds anyone to a group. Those stay separate steps with their own codes. Every contact needs approval from both people after they compare all eight groups of the safety code.

| Kind | Code | Lifetime | Uses |
| --- | --- | --- | --- |
| Quick invitation | 12 characters, `/v2/invite` and `/v2/join` | 15 minutes | 1 |
| Reusable invitation | 20 characters, `POST /v4/contacts` | 15 minutes to 30 days | 1 to 20 |

The length selects the flow. Existing codes, `sprigs://connect/<code>` links and older apps keep working. An older app rejects a 20-character code instead of misreading it. A relay that supports reusable invitations reports `"contacts": true` in `/v3/capabilities`.

## Requests

Send one JSON object with `X-Device` to `/v4/contacts`. Unknown fields fail with 400, so a client cannot send a label by accident.

| Action | Fields | Result |
| --- | --- | --- |
| `create` | `id` 32 hex digits, `digest`, `uses`, `seconds` | Report. An exact retry returns 200. A different request with this ID returns 409. |
| `list` | None | Only the caller's invitations with state, uses and pairing references |
| `collect` | `id`, `claim` | The creator's `spr1` setup string for one guest. Repeatable. |
| `settle` | `id`, `claim` | Marks a pairing as saved by the creator. Repeatable. |
| `revoke` | `id` | Stops new claims. Existing pairings and chats stay. Repeatable. |
| `claim` | `code` | The guest's `spr1` setup string |

The creator makes the code with a secure random generator and sends `SHA-256("Sprigs/contact-invite/v1/" || code)` as lowercase hex. The relay sees the code when a guest claims it. It never stores it.

`claim` returns 404 for an unknown code or the creator's own code, 410 when the invitation has expired, was revoked or has no uses left, and 429 when a limit applies. It does not say which reason caused a 410.

## Pairings

Each claim creates two new mailboxes. Their IDs and credentials depend on the invitation, the guest device and the relay's private key. Guests never share a mailbox or credential, and the creator makes a new P-256 key for each of them. From there the exchange follows [the pair protocol](PAIR.md).

The use count, claim and both mailboxes are written in one SQLite transaction under the relay's lock. A repeated claim from the same device returns its first pairing, even after the invitation fills, expires or is revoked.

The creator collects claims while its app syncs. A claim lapses after seven days without collection, along with its queued introduction. It lapses at once if the guest's device is revoked. A lapsed claim still counts as a use and never holds up later guests.

## Limits

- 8 open invitations per device
- 12 new invitations and 12 claims per device and minute, counting misses
- Up to 16 ended invitations per device, kept for at most seven days to answer retries. The oldest go first. They never count toward anyone's open invitations.
- An ended invitation with an unanswered claim stays listed until the creator collects it. Each such claim uses one of the creator's contacts, so `list` returns at most 8 + 16 + 512 records. Clients accept up to 600.
- The relay's normal contact limit applies to both people

A person who holds a reusable code can pass it on. With open registration, one person can also use up all places with several devices. Keep the number of uses low, share codes privately and revoke a code that spreads.

## Links and QR codes

`https://<relay>/ui/connect#<code>` carries either kind of code. The path is fixed and the code stays in the fragment, which browsers never send to a server. The page removes it from the address bar before loading anything else. A browser, sync service or messaging app may still keep the original link, so the expiry and use limit matter.

Opening a link only shows a review. The reader sees the relay's address, chooses a profile registered there and then asks to connect. A client must never switch relays, register or claim a code on its own.

To open links in signed apps, see [app links](../deploy/DEPLOY.md#open-invitations-in-the-app). Without that setup they open in the browser.

## Storage

The `contact_invites` table is additive. `PRAGMA user_version` stays at 1, so the previous release can open the same database after a rollback. It ignores reusable invitations. Existing pairings keep working.
