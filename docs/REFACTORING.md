# Sprigs 0.3.5 · Decisions behind the refactor

14 December 2026 · Connected alpha · Compared with Git `1f20240`

Suppose Alex posts a picnic location, Pat owns the group, and Petra is the third participant. Pat deletes the local copy. When Alex recalls it, Petra should still receive the recall. Sending that recall through Pat's device used to depend on whether Pat could still see the post. That coupling caused the failure.

## What changed

| Journey | Behavior protected by tests |
| --- | --- |
| A new topic | Swift, Kotlin and the browser trim and validate the label before sending. A rejected title leaves the draft available. Main and Allgemein remain reserved. |
| Delete for me | A group owner retains the message ID and author ID after deleting a copy. A matching author may still move or recall it. Another member cannot. |
| Late return | Android hides an expired invitation code. A claim made in time can finish after the creator reconnects. A paused relay receives no automatic status request. |
| Rejoin | The owner can invite a removed person again. Old history stays local. A new acceptance is required and the owner sends no intervening history. |
| Interrupted reply | A request is checked before reserving an invitation. The client saves the signed, encrypted answer before transmission. An uncertain retry uses the same answer. Confirmed delivery leaves only local setup and dismissal to finish. |
| Stale handle | A policy refusal clears the selected result. Another lookup and an explicit send are required. A requests-only action carries no previously drafted message. |

## Responsibilities and collaborators

| Component | Responsibility | Collaborators |
| --- | --- | --- |
| Kotlin `Messenger` | Serialize device operations, enforce access, expose the visible inbox and commit a checkpoint. | `Vault`, `RelayPeer`, `GroupDelivery`, `MessageRules`, `HandleClient` |
| `MessageRules` | Decide whether an author can make a change. Apply the authorized change to a local copy when one is visible. | `Chat`, `Topic`, `Post`, injected clock |
| `GroupDelivery` | Bind each event to its approved channel and current membership. Select active recipients and queue separate copies. | `Account`, contact queues, `MessageRules` |
| `HandleClient` and Swift `HandleDirectory` | Verify requests, pin identities and advance a saved reply through delivery and cleanup. | Device credentials, local encrypted state, directory and invitation endpoints |
| Swift `DirectHistory` | Build an ID index and display lines during replay. Update them on append. Persist the original event array only. | `PeerView`, `ChatEvent` |
| Browser conversation and request modules | Apply the same rules in the connected browser. The screen selects an action. The transport saves and retries the reply. | `conversations.js`, `names.js`, `wire.js`, browser vault |
| Go `nameDirectory` | Commit a local note with its reply route. Serve status from account and recipient indexes. | Durable directory snapshots, device authentication, federation transport |

The Kotlin receive checkpoint still saves the accepted digest, local changes and pending deliveries before acknowledging the envelope. A mailbox acknowledgement confirms processing. It cannot prove the other person read a message. Rejected application events can be consumed without preventing the next valid event from arriving.

## What we share

The connected clients have different crypto libraries, storage and UI lifecycles. [Topic examples](../protocol/fixtures/titles.json) define the text boundary for all three. [Group edit examples](../protocol/fixtures/deleted-group-post.json) specify authorization after a local deletion for Kotlin and the browser. The tests run against each implementation. No additional runtime library or client framework is needed.

[JourneyTest](../shared/src/jvmTest/kotlin/messaging/client/JourneyTest.kt) runs independent keyed clients against a temporary Go process. It covers late claims, group membership, stale requests, process interruption, a definite refusal after provisioning and a relay restart during cleanup. [The browser test](../scripts/directory.cjs) drops a successful response and interrupts dismissal. It compares both signed envelopes, counts cleanup attempts and finishes with two separate approvals.

## Upgrade and limits

1. Upgrade the Go relay first. Its new invitation-status operation lets Android retire unused invitations after a deadline. An older relay can leave expired requests pending.
2. Upgrade the group owner and any returning member before reinviting. Legacy frames without a generation work for the initial membership. A legacy peer cannot complete a later membership. Keep the existing profile and do not roll it back to an old backup.
3. Exercise the [verification steps](TESTING.md) with invented identities and data. A group owner cannot recover authorship for posts deleted before this update. Previously dropped messages cannot be reconstructed.

A saved reply is retryable while its original request remains valid. An offline client cannot promise delivery after expiry. Recall remains best effort. The group owner is trusted and must come online. The Go store still rewrites its bounded queue for each accepted change. The per-connection replay ledger still stops at 16,384 envelopes. A secure session rollover needs its own protocol review.

See the [mobile protocol](../protocol/MOBILE.md), [directory behavior](../protocol/DIRECTORY.md) and [security review](SECURITY.md) for the trust boundaries.
