# First-user release checklist

This is the working checklist for the 0.3.8 alpha. Use synthetic identities until the security and device gates pass. Each feature change should include a user instruction, its security limits and a repeatable check in the same commit.

| Area | In this tree | Required before a real pilot |
| --- | --- | --- |
| Identity and encryption | Mutual consent, signed profiles, public handle introductions, encrypted mobile and browser transport | Reviewed protocol with forward secrecy and safe session renewal. Independent assessment. Xcode and physical cross-platform tests. |
| Privacy | Android hidden inbox, separate encrypted history, additional PINs, silence, biometric UI gate | Check real keyboards, backgrounding, notification history, caches, timing, work profiles and key release. Protect any remaining queued plaintext. |
| Messaging | Topics, drafts, search, local message management and owner-mediated groups | Complete platform parity. Deliver group messages independently of the owner with authenticated membership changes. Never give members direct contact privileges. |
| Delivery | [Gateway, simulator and alerts](PUSH.md), Android time limits, alternate PIN and emergency stop, Web Push and APNs client source | Run end-to-end trials with live providers, phones, locks, launcher badges and watches. Verify default silence, authorized windows and cancellation. |
| Service isolation | [Local pause, peer quotas, fair delivery, separate push grants and recovery](RESILIENCE.md) | Rehearse upstream filtering, cost alarms, directory succession, stale restores and emergencies on the intended infrastructure. |
| Federation | [Signed opt-in between homes](../protocol/FEDERATION.md), browser and native transport tests with separate memberships, offline queue and mirror-only chat | Test independent HTTPS hosts, mobile networks, policy rollover, prolonged outages and media limits. Verify devices and operator procedures. |
| Recovery | Android manual direct reconnection and encrypted device moves, same-site browser restore, limited live browser link, independent service selection | Test separate per-device keys, revocation, offline sync and approved secondary routes after permanently disabling the original host. Never sync hidden history. |
| Operations | [Docker wizard, Droplet installer](../deploy/DEPLOY.md), private registration, [passkeys, multiple administrators, work sign-in and emergency recovery](ADMINISTRATION.md), encrypted offline backups, signed directory and mirrors | Verify live TLS issuance, renewal and a resize. Repeat the [100-device exercise](TESTING.md#local-pilot-sizing-check) and recovery drill on the intended host. Verify provider sign-in and mail using real configuration. Verify physical passkeys, iPhone Safari, provider MFA, durable external audit logging and root recovery. |
| Distribution | Local builds, English and German resources, credits and papers | Test folded and wide windows, VoiceOver and TalkBack. Verify signing, dependencies and attribution before publishing. |

The [31-item backlog](Backlog.xlsx) records implementation evidence and completion checks. Items 27 and 28 track the ESP32-P4 relay and LoRa bridge. Update the workbook and this checklist together when a test passes or a limitation changes.

See the [setup guide](CONNECTED.md), [test record](TESTING.md), [risk register](SECURITY.md), [continuity exercise](CONTINUITY.md) and [implementation plan](PLAN.md).

## Upgrade and verification

1. Stop the relay and [create an encrypted backup](../relay/OPERATIONS.md#encrypted-offline-backup). Restore a test copy separately. Preserve the original pairing secret and TLS configuration.
2. Upgrade the Go relay and its embedded browser together. Named operators are optional. Older clients may keep polling normally. For federation, upgrade all participating relays before enabling the signed policy and update both clients. Reload browser tabs before using new features. Save a browser export before moving profiles.
3. Install the Android update with the same signing key. Unlock existing hidden history with the primary PIN once to migrate it. Prior exports retain their former security properties. If replacing a lost service, read the [manual recovery limits](CONTINUITY.md) first.
4. Build the iOS and Mac targets on a Mac. Check biometric prompts, activation, real camera and microphone, connectivity loss, idle delivery, links and assistive technologies with sample users before release.

## Hardware work retained after the MVP

| Project | Existing work to keep passing | Next acceptance test |
| --- | --- | --- |
| [ESP32-P4 relay](papers/esp32.html) | [Portable mailbox index and board plan](../firmware/esp32p4/README.md). Run `bash scripts/firmware-test.sh` after mailbox contract changes. | Record board and companion Wi-Fi chip, bring up TLS and trusted time, then interrupt power during writes, acknowledgements and revocation. Verify bounded storage, restart and flash wear on hardware. |
| [LoRa private delivery and optional Wi-Fi bridge](papers/lora.html) | Keep the packet budget, routing policy and retry assumptions in the technical paper aligned with transport changes. | Measure packet loss, airtime and power under local radio limits. Demonstrate duplicate rejection and expiry across a restart. Disconnect Wi-Fi and verify local-only messages never leave the radio network when it returns. |

Board networking, physical persistence and the radio bridge need hardware validation. Neither project is on the critical path for mobile delivery. Keep optional direct peer transport, native Windows and Linux builds, and a Cloudflare-specific deployment as separate follow-up workstreams.
