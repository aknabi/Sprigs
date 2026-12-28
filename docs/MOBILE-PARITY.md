# Mobile parity candidate · 28 December 2026

Compare the connected apps against the integrated base `113f0667`. This branch includes earlier QA work. The iPhone receipt reported before testing was `ae6ac158`. Do not infer the running version from a branch, a screenshot or a previous receipt. Record the new commit and install receipt, device, OS, profile, online state and result for each trial. Keep the existing installations and original draft. Use disposable profiles or a separate test topic for sends and clears. No physical pass is recorded here.

## P0 · First tap, send and receive

1. On the Duo, verify the existing draft before sending anything. Start an optional **Navigation report** in the profile menu. On an untouched Inbox open and close Control Center, then tap Pixel QA once. Check the right conversation and an editable composer. Go Back and repeat on the same row. Also test Home for 5 seconds and 5 minutes, an open chat under Control Center, an open sheet, app lock, profile changes and a generic notification. Verify the correct profile after unlock. Repeat 20 mixed transitions online and 20 offline. Record failures individually. Lock and profile changes clear the report. Review the event sequence before any voluntary share.
2. On each phone, send A, B, B, C offline in a spare topic. Each accepted send must leave the field, appear in order and show its waiting state. Leave D as a draft. Restart offline. Verify four waiting messages and D. Reconnect without tapping send. Confirm four distinct messages exactly once in order on the other phone and no D. Repeat in a group. Exercise refusal of a local write in the host journey. It must leave the text editable.
3. In both directions receive an image in a foreground, unlocked app. Expect an inline preview without a tap and no automatic gallery entry. Enlarge it, rotate, return, disconnect and revisit while cached. Test failure and retry after eviction, expiry, an oversized file, Wi-Fi only on cellular, explicit download in Manual and an Android hidden chat. The service can observe timing, size and requests. Changing the setting need not cancel a transfer in flight.

An ignored tap, wrong destination, lost draft, lost or duplicate send, unintended disclosure or premature read blocks the affected milestone. Simulator gestures that skip Control Center need a manual check, especially on iPad. Run `bash scripts/apple-ui-test.sh iPhone` and the iPad variant on a Mac. See [the verification record](TESTING.md) for prerequisites.

## P1 · Everyday use

- Leave a draft in Main and send unread text into Travel. Filter and search. Tap the name to continue the draft, tap the number for Travel, expand to pick a topic. Back should keep the filter. Inspect a long name, muted topic, group author and local times. No invented dates on old messages.
- Scroll up before two messages and an image arrive. Check the anchor, new count and unread state. Open search, inspect context and return. Jump to Latest. Only that topic should clear when active, visible and at the end. Repeat behind a sheet, after a keyboard change and with a second arrival during the read.
- Reply, move, recall and clear a single topic with explicit confirmation. Check siblings and pending sends. Clearing removes the local view and draft. Encrypted event history may retain earlier content. Exercise voice interruptions, permission denial, Bluetooth, seeking, speed, Keep and cleanup.
- Test English and German, light and dark, large type, VoiceOver and TalkBack, compact and split views. Verify mute, quiet hours, timezone changes, denied permissions and live signed push behavior on locked devices. A generic Apple alert identifies a profile to the app and should expose no contact or message.

## P2 · Profile and service boundaries

- Select two profiles with identically named contacts. Opt each into local counts separately. Verify no snippets, no hidden counts, explicit switching and the right sender on invitation, card preview and delayed picker returns. Counts can lag until refresh.
- Pause one Apple profile. Restart, read saved history, edit a draft, check the other profile, then resume on the original service. Existing registrations remain. Create a one-time reconnection from contact details. Test an unexpected key, a restart and an explicit mutual safety-code check. A successful connection is a separate chat. The original queue, groups and history do not move.

| Open decision | Recommendation and acceptance condition |
| --- | --- |
| Apple hidden inbox and alternate PINs | Keep unavailable until a separate protected history can atomically move all copies, including drafts, notes, groups, media and pending packets. Test interrupted migration, locked arrivals, alternate entry, relock, search, badges, backups, accessibility and cache eviction. An app lock alone covers the installation. |
| More than one service within an Apple profile, sponsorship and in-place replacement | Retain one service per profile for now. Bind each credential, queue, group and attachment to its original service before supporting multiple services. Require a transactional cutover with rollback, no unsettled sends, no dependent groups or grants and an exact verified identity match. Never silently reroute. |
| Device transfer | Start with a versioned Apple-to-Apple move to an empty destination. Freeze delivery, verify every record before activation, retire the previous writer and re-enrol local lock and push. A device-bound database copy cannot do this. Exclude any MLS identity or group, including closed groups and invitations. Never clone checkpoints. Review cross-platform import separately. |
| Browser grant | Scope a future link to one topic, revocable and expiring within 24 hours. Test offline expiry, revocation and no history or hidden access. Keep full device sync out of scope. |

## P3 · Identity, media and invitations

Check recipient-specific previews, accepted changes, a one-person nickname suggestion, reusable invitations without automatic naming, and clear mute, removal and block explanations. Check the profile and service before accepting a link. Use an ordinary browser invitation with someone without Sprigs before investing in other onboarding paths.

Keep pronouns and image descriptions optional and recipient-specific in a future versioned card. Test consent and older clients first. Reducing the use count of a live link needs a relay transaction racing the last claim. Keep manual voice retention and memory-only photo previews until encrypted offline storage has expiry, eviction and deletion tests. Defer external discovery and App Clip work pending demand and a metadata review. No external identity link by default.
