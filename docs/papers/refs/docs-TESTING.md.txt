# Verification record

## Mobile parity candidate · 28 December 2026

See the [physical test sequence and open decisions](MOBILE-PARITY.md). The Apple host journey exercises durable queues, local clears, diagnostic limits, service pause and profile verification. The UI suite also checks a received photo and separate draft and unread routes. Treat simulator skips as gaps. These checks do not establish an installation on either phone.

## Returning to the iPhone inbox · 27 December 2026

On an iPhone with iOS 27.2, the inbox ignored taps on a chat after the app had been left. The tap did select the chat, but once the app had been inactive iOS no longer moved from the inbox to it. An inbox where no chat had been opened was affected too. On iOS 27, going back after Control Center also left the chat selected. The inbox now keeps the selected chat and the visible column together, in both directions.

`bash scripts/apple-ui-test.sh [iPhone|iPad] [iOS version]` needs a Mac with Xcode, XcodeGen, Go and JDK 17. It builds the real app, starts a disposable relay on this Mac and a new simulator, pairs two made-up people, and deletes the relay’s data and the simulator afterwards. The **Apple UI** workflow runs it on several systems for each pull request that changes the app.

- A chat with a draft is left with Home for 5, 1 and 5 seconds, then with Back. Each time the chat must first be gone and then open from the same row, with a draft that can be edited.
- An untouched inbox must open a chat after Home and after Control Center.
- Behind Control Center the chat must stay open. The test is skipped if the app’s own cover doesn’t show that Control Center opened, and on an iPad.
- A message that arrives while the app is away must stay unread until its chat is opened.
- A sheet over the inbox must keep what was typed in it.

**On an iPhone and an iPad, check:**

1. Open a chat, type a draft, go Home for five seconds and return without closing the app. The inbox shows. Tap the same chat. It opens with the draft. Repeat three times, and once after five minutes.
2. Open a chat, then open and close Control Center. The chat stays. Go back and tap the same chat. It opens. Repeat with airplane mode turned on and off there.
3. Start the app, open no chat, go Home and return. The first tap on a chat opens it.
4. Turn on app lock and repeat step 1. Nothing shows before Face ID, and the chat opens after it.
5. Open a chat from a notification, also while the app is locked. A generic alert should open only the intended profile after unlock. Verify the first tap on a chat works.
6. On an iPad, open a chat beside the inbox, rotate, and make the window narrow and wide again. The chat stays open.

Leaving the app with a chat’s contact details open closes them with the chat, as before. What wasn’t saved there is lost.

**Not tested:** app lock, notifications, Control Center on an iPad, changing window sizes and a real phone.

## Screens with real content · 26 December 2026

Screenshots of populated profiles at phone width led to these.

- `node scripts/screens.cjs` runs seven browser scenarios. Three profiles with different quiet times are opened in turn, reloaded, moved through a weekly time by the clock, replaced and erased. An entry of an earlier release must say that it is unknown. The line that says who a message goes out as is measured at 390 to 195 pixels, with the longest German name and in a group with a long topic. A recording from someone else gets its bars, length and slider at its first play, also when storing them is refused, and shares nothing with a message of the same ID in another chat. Only a loaded recording has a slider. Chromium’s heap must not keep the players of earlier redraws.
- The same suite opens every kind of pending work by keyboard, checks that the inbox repeats none of it, and reads the parts of the contact details, their contrast in both colour schemes, touch sizes and shared left edge.
- `protocol/fixtures/initials.json` lists names and their initials. `chat-rules.mjs`, `InitialsTest` and the Swift rules read the same file.
- `InvitationScreensTest` covers the Android equivalents, with a hidden inbox that has no Pending list. `PeopleJourney` covers what the Apple inbox leaves to Pending.
- `node scripts/sending.cjs`, `OfflineTest` and `sendingJourney` also send without any connection. Texts must wait and arrive once. Photos, files and recordings must fail visibly and leave nothing behind.

**Not tested:** the Apple screens are compiled and nobody has operated them. Text enlarged by the system was only simulated in the browser, by a narrower page. No phone was used.

## Voice messages · 25 December 2026

- `protocol/fixtures/voice-peaks.json` holds sounds and the 40 bars that every client must draw for them. JavaScript, Kotlin and Swift read the same file.
- `node scripts/voice.cjs` runs seven browser scenarios with Chromium’s simulated microphone: one button that records or sends, review and discard, leaving during a recording, permission that arrives too late, playing and speed, kept messages after the service deleted the file, cleanup, recall, and German screens at 320 pixels. It checks that nothing is fetched before someone plays it, and that bars, length and written words are in no request.
- `VoiceTest` covers the same rules in Kotlin, `voiceJourney` in Swift: kept copies that nobody can read without the message, a service that no longer has the file, cleanup that spares kept and unread messages, and a clock that is a day off.
- `ProfileFlowTest` and `ConnectedInboxTest` cover late permission, a lock and a profile switch during review, the cleanup question, and the words an accessibility service gets on Android.
- `node scripts/contacts.cjs` restarts its relay once more. A page needs about 40 files, and the relay allows one address 600 a minute.

- `node scripts/sending.cjs` makes the browser refuse to store at each step, in private and forwarded chats. With `--mls` and a relay that has the engine it adds MLS groups. It taps Send many times while an upload is held, discards, restarts, loses the service’s answers, and goes to another chat and back while a message waits. Exactly one message or none must exist on both sides. `node scripts/chat-rules.mjs` checks what a refused send takes back.
- `sendingJourney` does the same in Swift, with the engine also in an MLS group, through a hop that loses uploads or their answers, with storage that refuses each file in turn. It ends the app between the moment a connection takes an item of a group’s queue and the moment the queue is stored, and counts the packets that arrive.
- `node scripts/voice.cjs` also stops one recording while an earlier one is still being read, changes its mind about keeping a message during its download, and cancels a transcription at five points. No recognizer may start after that, and no audio may stay open.
- `VoiceTest` refuses a save in Kotlin and asks for the same recording three times. `ProfileFlowTest` turns cleanup on in the real settings page of a stored profile, and declines it first.

**On devices, check first:**

1. Send three texts in airplane mode in the same private chat. Each appears as waiting and clears the composer. Leave a fourth text as a draft. Close the app and reopen it offline. All three messages and the draft must still be there. Reconnect without tapping Send. The other phone receives the three messages once each, in order. The draft stays unsent.
2. Send a photo and a recording in airplane mode. Both must say that they weren’t sent. Keep the app open, turn the network on and send them again. Each arrives once. A recording that wasn’t sent is gone after the app was closed.
3. Switch the network off in the middle of a send, in a private chat and in both kinds of group. The message arrives once or stays unsent, never twice.
4. Tap Send twice quickly. No microphone indicator may appear.
5. Record while a call comes in, with a headset, and across a screen lock.
6. Play recordings from iPhone on the Pixel and the other way round, and both in a browser.
7. On iPhone, write a message out and cancel it. The microphone indicator must stay off.
8. Change your name without sending it. The line above each old chat keeps the earlier name.
9. Record, review and send with VoiceOver and TalkBack.
10. Open two profiles with different quiet times, and one without any. Each card shows its own time, whichever profile is open.
11. Set the largest text size. The header of a chat still shows every word of who you write as.
12. Play a recording from someone else for the first time. Its bars, length and position appear at once. Play another one, then go back.
13. On iPhone, open a request from **Pending**. It must open, although the inbox no longer lists it.

**Not tested:** any real speech recognizer. The browser suite uses a stand-in, and on Apple the code is only compiled. No real microphone, phone, Bluetooth headset, incoming call, TalkBack or VoiceOver was used. Recorder, decoder and player of Android and Apple were never run. Recordings were not exchanged between a browser, Android and Apple.

## Quiet time, shared names and photos · 25 December 2026

- `protocol/fixtures/quiet-hours.json` has 19 weekly cases and 16 real moments around clock changes in Madrid, New York, Lord Howe and Kathmandu. `cards.json` has names and photos that every client must accept or refuse. JavaScript, Kotlin and Swift read the same files. The browser rules are also compared with asking minute by minute.
- `node scripts/yours.cjs` runs six browser scenarios. One holds the relay’s answer, so that a newer offer arrives while a choice about the older one waits. It does the same for two competing saves, and for a contact who ends the connection while a new name is being sent. Another signs a changed name as earlier Android versions do. A late photo must not be saved after its editor was closed.
- `node scripts/connected.cjs` delivers a push during quiet time to a real service worker.
- `CardTest` and `QuietTest` cover the Kotlin rules, sealed offers in hidden chats, and queued messages, groups and rosters after a rename. `cardJourney` does the same in Swift, with storage that refuses, a restart and the count and time of the alert after quiet time.
- The web client of `main` was run against the new event. It ignores the card and shows the next message. For released Android and Apple versions this was only read in their code.

**Not tested:** phones, Safari’s push, the system’s photo pickers, delays of Android jobs in deep sleep, TalkBack and VoiceOver. The Apple screens are compiled in CI. Nobody has operated them.

## Pending and contact details · 24 December 2026

- `node scripts/pending.cjs` runs four browser scenarios with six people. One person uses a code just before it ends while its creator is away. Another scenario lets an invitation end while its screen is open, and makes the browser refuse to store a nickname. It follows a saved invitation, two requests and an unused code through the Pending list, and checks the count at each step. It gives a contact a nickname and a note with long unique names, searches every request and both contacts’ stored profiles for them, starts a group, and finds the contact again by either name, note or invitation. A code whose guest has sent a key and no name must be spent on every screen.
- `InvitationJourneyTest` covers the same rules in Kotlin, with chats and topics hidden behind a PIN and a decoy PIN. `InvitationScreensTest` covers the Android screens.
- `PeopleJourney` runs the Apple rules in the Swift harness, including storage that refuses, and a code whose service gives no, a negative and a positive answer.

## Profile cards, looks and single codes · 24 December 2026

- `node scripts/identity.cjs` runs eight browser scenarios. It looks for a private label, colour and photo in every request, in the stored profile and on the contact’s page. It reads Chromium’s accessibility tree while a code is presented, sends a message and a second invitation at that moment, and uses or expires the code. That message must stay unread until nothing covers its chat. It also covers a profile that is erased, or replaced by another one with the same name, while its card or editor is open. Slow pictures are finished out of order, also after the editor was left. The rest covers two guests of one invitation with long unique names, German screens at 320 pixels, and a page file that the relay refuses.
- `ProfileFlowTest` and `InvitationScreensTest` cover the same on Android: looks beside the encrypted profile, a replaced profile with the same name, photos that arrive late or after a lock, cards that leave with their unlocked profile, storage that can’t be read, and the words an accessibility service gets while a code is shown.
- `LookJourney` runs the Apple rules in the Swift harness, with real profiles and a relay.
- `node scripts/chat-rules.mjs` covers the count of active invitations and damaged looks.

**Not covered.** No screen reader was used. Chromium’s tree shows what it would receive. CI compiles the Apple screens, and no test opens them. No phone was used, so check there: VoiceOver and TalkBack while a code is shown, photos from the system picker with the app lock on, and scanning the shown code at arm’s length.

## Profiles and contact invitations · 24 December 2026

Run these against a relay build with browser assets. All of them use invented profiles and disposable relays.

- `go test -race ./...` in `relay/` covers the use limit under concurrent claims, a failed disk write, repeated requests, expiry, revocation, a guest who leaves, per-device limits, a restart and an older reader opening the database after a rollback.
- `node scripts/contacts.cjs` runs eleven browser scenarios, including review before use, separate requests, QR codes from a picture and from Chromium’s simulated camera, separate profile data and push addresses, notes and removal. With `BASE_RELAY` set to a build of the previous release, it first creates a profile there and then updates that relay in place.
- `protocol/fixtures/invitation-links.json` lists accepted and refused links. `scripts/chat-rules.mjs`, `InvitationsTest` and the Swift rules read the same file, so the three parsers can’t drift apart unnoticed.
- `InvitationsTest` and `InvitationJourneyTest` cover the strict parser, refused links, several services, hidden notes and withdrawal in Kotlin. The same journey connects Kotlin with a browser and with the Swift client. The Swift part runs on macOS in CI.
- `ProfileListTest` and `InvitationScreensTest` run the Android profile list, link intake and screens under Robolectric. `ProfileFlowTest` opens several stored profiles there. It covers forged and real alert routes, locked profiles, an alert during a removal, refused and failed moves, arrivals in the middle of a switch or an erasure, reused setups, and camera and picker results across a lock, a rotation and a lost process. Memory replaces the Android Keystore.
- The Swift harness covers parsing, invitations waiting before registration, separate requests, notes, withdrawal and a closed profile that can no longer save. Its profile journey switches profiles at every wait of a removal, and checks files, keys, alerts and push calls of the others. It also covers push registration with offline, unreadable, unfinished and erased profiles.

**Not covered.** CI compiles the Apple screens, profile folders, Keychain entries, live camera and alert routing. No test exercises them. The rules behind them run in the Swift harness. Robolectric does not simulate a real camera app, the system’s task list or a phone that kills the process. No physical phone, installed web app, signed app link, Associated Domain or real push provider was used. Universal Links and Android App Links need the operator’s own signing identities. German screens were checked in the browser only.

## Notification clicks · r8

- Build the relay with browser assets and set `TEST_RELAY` to its path. Run `node scripts/chat-rules.mjs`, `node scripts/connected.cjs`, `node scripts/operator.cjs` and `node scripts/admin-passkey.cjs`. Verify direct and group destinations, draft preservation, muted exceptions, superseded references, moves, recalls, duplicate IDs, disabled alerts and the dashboard lock.
- Chromium runs the production inbox and service workers with disposable profiles and encrypted messages. The test harness simulates notification clicks, the vendor push event, tab visibility and the OS creating a cold window. Check the destination and highlight on real devices separately.
- In an isolated r8 run on Linux, Firefox received a real test through Mozilla. After navigating to Overview, a click on Firefox’s displayed banner returned the owner to System and displayed confirmation. The server still reported one test. A separate local Docker rehearsal applied the r7-to-r8 updater with SSH and HTTPS redirected to the disposable instance. The original owner token, browser signing key, settings and invitation survived. HTTPS health returned 204 and the deployed scripts matched the build.
- On Safari, close old tabs after updating and keep the private tunnel available. Open a new dashboard test from Notification Center with the dashboard locked. Verify sign-in precedes confirmation and no second send appears. With the chat app closed, send an ordinary message to a named group topic from another approved device. Tap the alert and check the topic, highlight and draft. Repeat with the inbox open in the background. Check that temporary muted alerts reveal no destination.

## Browser delivery diagnostics · r7

The Go tests check per-origin VAPID reuse and renewal, distinct test and ordinary headers, provider rejection, redaction of unknown reasons and classification of transport errors. The dashboard exercise simulates a successful alert, an Apple 403 and a DNS failure. The passkey test performs the signed retry against a private relay. A separate local relay sent a genuine test to Firefox using Mozilla’s delivery service and received browser confirmation. Apple responses were simulated. A separate pilot owner reported seeing the Safari test in macOS Notification Center. That check predates r8 click handling.

## Notification test after passkey confirmation · r6

- Run `scripts/admin-passkey.cjs` against a fresh build. Grant notification permission before starting. The test fails if the page requests permission again. Cancel the first confirmation, retry with a virtual authenticator, and check that the server consumes the proof. A reserved, unsupported endpoint exercises the real rejection path without sending a notification. Verify the explanation remains on the card after Refresh.
- Run `scripts/operator.cjs` to simulate provider acceptance, deliver a push to the real dashboard worker and confirm cleanup. Test registration remains independent of the inbox and the result survives a redraw. These tests use separate, disposable browser profiles.
- In an additional isolated run, Firefox 146 with a virtual display subscribed to Mozilla using a local relay’s generated application key. The dashboard recorded one accepted test and the worker confirmed the alert. That run used the local operator credential. Safari with Touch ID remains a separate device check.

## Live Web Push and Chromium 156 · r5

The r4 pilot served the release inbox and worker over HTTPS, returned 204 on the health check and advertised Web Push. In a separate send with the receiving browser fully closed, the recipient retrieved one matching encrypted envelope after restart. The browser acknowledged it and displayed the message once.

- Chromium 156 produced a real Google address on `jmt17.google.com`. The built-in r4 relay rejected registration with 400. The r5 gateway admits that exact host alongside the earlier Google host. Tests reject a lookalike and a neighboring hostname. Chromium 156 registered a real Google endpoint with the local r5 binary (204), reported confirmation in the inbox and successfully opted out. A local Docker upgrade from r4 kept the same private key, enabled setting, owner and existing invitation.
- Firefox 146 could register with Mozilla, but its browser build failed to evaluate the shipped Sprigs module worker. A separate local diagnostic worker subscribed using the live relay’s public application key. A temporary registration on the recipient’s test device replaced no previous subscription. Its chat browser was shut down and the receiver had no open app tab. The Firefox process remained running.
- The provider delivered empty pushes in both diagnostic runs. The first headless display call failed. Using a virtual desktop, the worker received the second event roughly 2.6 seconds after send began and displayed one generic test notification. The recipient reopened the inbox, decrypted and acknowledged the matching message. The temporary registrations were withdrawn.
- This isolates vendor delivery from chat processing. The diagnostic worker had no inbox keys and did not run Sprigs mute, badge or decryption logic. Confirm the unmodified client on a supported browser and physical phones separately. A stopped desktop browser cannot be assumed to receive notifications.

## Browser notifications · r4

- Run `go test -race ./...` and `go vet ./...` from the relay directory. The lifecycle test uses a local replacement for provider transport. It checks signed empty requests, access controls, invalid or stale changes, file-managed configuration, cooldown, failure counts, address retirement, pause, restart and key loss.
- Point `TEST_RELAY` at a fresh build and run `node scripts/operator.cjs` and `node scripts/admin-passkey.cjs`. An owner enabled Web Push, tested a temporary admin subscription, got worker confirmation and paused delivery. The browser vendor and delivery event are simulated. An invited member used the generated public key to register a simulated endpoint through the real relay API. Status showed one active browser and hid its address. Opting out returned the count to zero. The test checks cleanup, role isolation, passkey confirmation and compact English and German screens.
- Run `node scripts/connected.cjs` using the same build. A 390-pixel viewport verified the manifest, launch URL, decoded icons and opt-in from alerts off. After leaving the inbox, a real service worker received a synthetic push, opened local encrypted storage and produced one generic notification. Reopening showed the group message. The test keeps Chromium running. The MLS suite separately checked group conversations and attachments.
- `bash scripts/deploy-smoke.sh --package` covered private setup, TLS, updates, encrypted backup, restore and reuse of the Web Push key. In a separate rehearsal, an isolated Docker project ran the r3 ZIP, updated to r4 and ran `scripts/deploy-ui.cjs --https --restored --enable-web` with its test operator token on stdin. The original owner, policy and invitation survived. Web Push was off before explicit activation.
- **Field check outstanding.** Use the [phone walkthrough](WEB-PUSH.md) on iPhone and Android with real providers. Test the dashboard separately from the chat inbox. Check permission denial, muted topics, Focus, registration renewal, browser restart and notification taps. The local tests did not send commercial push requests or modify a public relay.

## Guided approval · 19 December 2026

Run `scripts/operator.cjs` and `scripts/admin-passkey.cjs` against a newly built local relay with `TEST_RELAY` set. Set `SCREEN_DIR` to capture the test screens. The applicant and dashboard use different browser contexts and different ports.

- A new browser requested access, copied the code, reloaded and checked again. The administrator found the request by pasting the grouped code. Incomplete, altered and extra characters blocked approval. Changing the code or closing in-person comparison cleared confirmation. A nickname conflict or invalid nickname prevented approval. A valid approval saved the nickname, and the original browser joined with its own chat name.
- English and German dashboard layouts were checked for overflow at 320, 390 and 768 pixels. Virtual passkeys exercised enrollment, permissions, session removal and recovery. The chat tests covered MLS, ordinary group chats, encrypted attachments and delivery across services.
- The Android debug build, unit tests, lint and runtime license checks passed. The Kotlin test `MessengerTest.approvalUsesTheSavedDeviceCodeWithoutGivingAwayTheChatName` checked a saved and reopened request against the Go relay and verified the name stayed off the registration. The Swift model preserved the pending key on Linux. SwiftUI passed parsing only. Xcode and physical phone checks are still required.
- The packaged Docker setup, two-device delivery, HTTPS, passkeys, backup and restore checks passed in disposable projects. A separate local update rehearsal started with the r2 package and loaded r3 through a simulated SSH connection. The admin key, volume, settings and invitation were preserved. The admin JavaScript matched the build, the HTTPS health check returned 204 and the inbox returned 200. No live upgrade was performed.

## MLS group default · 19 December 2026

**Passed on loopback and through the live group endpoint.** Run `bash scripts/test-foundation.sh` for the local suite. With its environment and binaries in place, select `./gradlew :shared:jvmTest --tests messaging.client.FoundationTest.mixedGroup`. CI uses synthetic profiles and a disposable Go relay. It never needs a live credential.

1. Android’s Kotlin messenger on JVM/JNI creates a group with the iOS Swift model on Linux. Verify MLS is selected without a flag and the group can grow. Admit a Chromium WebAssembly client later.
2. Pause the owner after the first post. Swift replies with a quote. Chromium checks the original and the quote under distinct author names, then sends a Unicode reply. Verify the two guests remain unconnected privately.
3. Reopen the owner from saved state. Check both texts, authors and reply reference, then send a final message and verify it on both guests.

For the live run, an isolated adapter used three previously approved test sessions on `relay.sprigs.net`. Registration, pair approvals, invitation controls, wake requests and static web assets stayed local. The adapter forwarded the clients’ MLS commands to the live `/v4/group` endpoint. Two admissions, four application sends, eight matching recipient reads and eight acknowledgements passed. Each received ciphertext matched its outbound digest. No test message appeared in the corresponding wire bytes. The first run stopped when a quoted phrase matched two browser rows. Both temporary routes were closed and the corrected test passed from the beginning.

Local regression checks passed for all 42 JVM tests and 15 Android unit tests. The browser suite exercised the preselected MLS checkbox, explicit compatibility mode, interrupted file recovery, owner absence, removal and three-relay forwarding. The Android debug APK built for arm64 and x86-64. An isolated Docker rehearsal updated revision r1 to r2 with the same volume, settings, operator token and pending invitation. It verified the HTTPS health response, inbox and embedded WebAssembly hashes. The live test did not update the Droplet.

This covers interoperability of three bindings to the same OpenMLS implementation. It leaves native app login, Apple signing and UI, device storage, notifications, independent MLS implementations and external security review unverified. For device acceptance repeat the three steps with the packaged web client, a physical Android and an iPhone, rotating who creates the group. Verify the default before inviting, compare safety codes, test background and restart delivery, remove one guest and check that only remaining members see the next message.

## 0.4.0-alpha.1 · 16 December 2026

Use the [build guide](FOUNDATION.md). Local observations were made on Linux with synthetic data. Historical results further down concern earlier builds.

- `bash scripts/test-foundation.sh` exercises Rust tests, C and JNI adapters and Chromium WebAssembly. Kotlin, Swift and Chromium agreed on membership and private group replies, rejected unauthorized changes and isolated a removed member. A Swift process on Linux is not an iPhone simulator.
- `FoundationTest` uses the real Kotlin messenger, a disposable Go process and a Chromium UI. The Kotlin model exchanged 600,000 attachment bytes both ways with Chromium and again with the connected Swift model. Three Swift model profiles verified offline-owner delivery, restart, a 710,000-byte file, recall and removal. ARM64 iOS, simulator and macOS static libraries cross-compiled. SwiftUI code was parsed on Linux. Xcode generation and Apple hardware tests remain open. Three Kotlin accounts exercised owner absence, restart, removal, stale pending sends and recovery after a changed epoch.
- `TEST_RELAY=build/foundation/relay node scripts/connected.cjs --mls` uses three independent browser profiles. The second PUT of a 715,000-byte file deliberately returns 503. Check that the retry after reload takes one PUT, verifies all bytes and does not duplicate the post. Also exercise direct enrollment, group recall and removal.
- Go module verification, vet and race tests cover rollback, durable ordering, expiry, retry conflict, owner-only admission and guest revocation. The backup exercise restores an invitation and rejects a wrong secret or truncated copy. The Docker package test caught an empty-volume rejection caused by premature database creation. After moving SQLite initialization behind the setup gate, wizard onboarding, image update, restore, mobile administration, passkeys and two-operator checks passed.
- Run `node scripts/pilot-load.cjs` and `node scripts/pilot-load.cjs --push` separately with TEST_RELAY set. The loopback run used 100 devices, 50 ordinary pairs and 100 one-KiB messages. The send/read/ack median was 174 ms, p95 was 191 ms and zero remained queued. This short run measures neither group fan-out nor sustained server capacity.
- Ordinary chat, push, federation, operator pause, directory mirror, recovery, common JVM/JS rules and firmware host checks passed. Continue to require physical device, public-network and external review gates.

The final Gradle run used the optional native bridge, Go test service, Swift model and Chromium peers. All 41 JVM tests and 15 Android tests passed with no skips. Android lint reported zero errors and two dependency version warnings. The Android MLS privacy scenario verified ordinary silence, an empty alternate-PIN view and restoration under the primary PIN after restart. The 12 ordinary Kotlin and Swift transport checks also passed independently.

For the four-page test guide, install Pandoc and run `node scripts/print-foundation.cjs`. For the complete paper collection use [the publishing instructions](../scripts/whitepapers/README.md).

## Earlier verification

13 December 2026 · Linux x86-64 · Kotlin 2.2.21 · Java 21 for CLI tests · JDK 17 for Gradle · Go 1.27.5 · Playwright 1.58.2 with system Chromium.

## Cross-codebase review

Baseline `b378626`. The [review](CODE-REVIEW.md) lists the behavior changes and residual risks. The full packaged deployment run checks that a second initialize request stays closed, HTTPS chat and management remain separate, QR enrollment works, and an encrypted restore requires an archived owner code. Use disposable profiles and local services. Run from the repository root with the build tools described in [engineering](ENGINEERING.md).

- The seven browser reducer tests cover arrival identity across topics, unchanged counts, inactive groups, deleted posts, consent and topic names. Twenty shared scenarios run on both JVM and Kotlin/JS. The browser demo also runs desktop, narrow layout and multi-person tests.
- The connected run passed 37 JVM tests and 14 Android unit and Robolectric tests with no skips. The additional two-device Compose exercise passed on Robolectric API 35. Android debug and unsigned release builds succeeded. The Swift harness exercised moves and recalls across a delivery batch, cold wake, both expiry clocks, cancellation and topic rules. Lint reported no errors and two version notices for ZXing and Robolectric. Neither dependency changed.
- Go checks include the race detector, failed JSON replacement, owner confirmation on device restoration, pending administrator and passkey limits, failed account writes, structured push failures and writer and mirror continuity. The local 100-device test used 50 pairs, sent 100 separate 1 KiB envelopes and finished with an empty queue. It is a functional exercise and says little about sustained capacity.
- Browser scenarios cover standalone and managed administration, connected chats, closed-tab wake, simulated push, cross-home delivery, groups, offline mirror operation and encrypted backup recovery. The test scripts wait for relay shutdown before reading final counters or removing temporary state.
- The firmware harness rejects invalid time, duplicate IDs, oversized and revoked records and retains acknowledgement markers. The Droplet harness uses stubbed provisioning and SSH commands.

```sh
npm test && npm run build
bash scripts/firmware-test.sh
(cd relay && go vet ./... && go test -race -count=1 ./...)
bash scripts/relay-lab.sh check
export TEST_RELAY="$PWD/build/interop/relay"
export SPRIGS_GO_TEST_RELAY="$TEST_RELAY"
export SPRIGS_SWIFT_PEER="$PWD/build/interop/swift-build/debug/ApplePeer"
export SPRIGS_HANDLE_BROWSER="$PWD/scripts/native-handles.cjs"
export SPRIGS_LINK_TEST="$PWD/scripts/linked.cjs"
"$SPRIGS_SWIFT_PEER" rules protocol/fixtures/titles.json
./gradlew -Pandroid :shared:jvmTest :androidApp:assembleDebug :androidApp:testDebugUnitTest :androidApp:lintDebug :androidApp:verifyRuntimeLicenses
bash scripts/relay-lab.sh ui
node scripts/pilot-load.cjs
node scripts/pilot-load.cjs --push
node scripts/connected.cjs
node scripts/operator.cjs
node scripts/directory.cjs
node scripts/directory.cjs --federation
python3 scripts/recovery-test.py
```

Run the administrator and Docker checks below as well. See [CI](../.github/workflows/check.yml) for the temporary HTTP server and sample browser journeys. Linux parses the SwiftUI sources and builds the Swift host peer. Native Apple UI, Keychain, live push, public DNS and certificates, production identity providers and physical ESP32-P4 storage need separate validation.

## Administrator passkeys and iPhone layouts

The HTTPS part starts its browser only after Linux has finished checking the IPv6 addresses of new interfaces. Docker creates one with every container. The check ends one to two seconds later, and Chromium then drops all HTTP/2 requests in flight with `ERR_NETWORK_CHANGED`. If a dashboard page doesn’t start, the test names the file and the reason from fixed lists. It quotes no page text, address or error message. Run `node scripts/page-start-test.cjs` and `node --test scripts/host-network-test.cjs` after changing either helper.

The [dashboard guide](ADMINISTRATION.md) covers the phone and private tunnel flows. This run used temporary identities, a disposable Docker volume, a local TLS certificate and Chromium WebAuthn virtual authenticators. No live relay or corporate account was required.

- [Go tests](../relay/console_test.go) cover private bootstrap, origin checks, pending links, server-side timeouts, one-use action proofs, role boundaries and lockout protection. A local TLS OpenID Connect provider exercises discovery, signed tokens, PKCE, browser binding, invalid nonce, unmapped identity and replay refusal.
- [Browser tests](../scripts/admin-passkey.cjs) use separate virtual authenticators and 320 and 390 CSS-pixel phone layouts plus desktop. They check enrollment and confirmation, recovery code acknowledgement, token retirement, setup link removal and single use, role changes, session revocation, key removal, recovery rotation and removing an administrator. The browser checks that the session stays out of persistent web storage.
- [Packaged Compose tests](../scripts/deploy-smoke.sh) repeat the flow on a dedicated management hostname. They check phone-only initialization and existing installations, consent, no repeat bootstrap, delivery isolation, restart and restore with a valid archived owner code. The run with ZXing decoded the QR image and matched its private link. Set `ZXING_JAR` to the reviewed ZXing Core 3.5.3 JAR to repeat the optional QR assertion.
- Run the commands below with the prerequisites in the Docker section. The package test uses its own locally trusted certificate fixture. Real Safari, Face ID, Touch ID, passkey synchronization, hardware keys, public certificate issuance and renewal and a live enterprise MFA policy still need device and operations tests.

```sh
mkdir -p build
(cd relay && go build -o ../build/test-relay .)
TEST_RELAY=./build/test-relay node scripts/admin-passkey.cjs
bash scripts/deploy-package.sh
bash scripts/deploy-smoke.sh --package
```

## Docker setup and Droplet deployment

0.3.8 alpha · The [deployment guide](../deploy/DEPLOY.md) covers local, self-hosted and DigitalOcean installations. Tests used disposable Linux Docker projects, temporary keys, synthetic devices and local browser profiles.

- [Go tests](../relay/deploy_test.go) cover credentials, request origins, rejected limits, domain validation, required consent, concurrent setup, saved policy, owner identity and mode protection. Race tests and vet passed.
- The [offline Droplet rehearsal](../scripts/droplet-test.py) restricts its command search path to test doubles and local utilities. It checked the optional purchase gate, address validation, file allowlist, SSH forwarding, reconnect and recovery paths, installer commands and checksum refusal. Parsed the cloud-init YAML locally. Real doctl, SSH, cloud-init, package repositories, systemd scheduling and DigitalOcean infrastructure were outside this test.
- The [Compose test](../scripts/deploy-smoke.sh) loaded the extracted release image. [Chromium](../scripts/deploy-ui.cjs) exercised English and German setup, including 320-pixel layout, the invalid-domain error, defaults, custom storage and transfer warning, review, launch and lock. Two synthetic keys redeemed invitations, paired and exchanged a 1 KiB opaque envelope. The operator, two devices, queued envelope and a pending invitation survived update, restart and restore. Tested both manual and daily backup commands, integrity verification and refusal to overwrite an existing volume.
- Ran the same local setup, delivery, TLS and recovery flow on a second image built from Go source. The cloud build proxy required a temporary BuildKit trust mount during module download. The distributed image instead uses the reviewed Debian trust bundle. Inspection of its layers found only the matching relay executable, public CA bundle and credits.
- The HTTPS test used a private test certificate in the persistent ACME cache. It verified the TLS hostname, HTTP authority, inbox, discovery, restart and separation of admin routes. It did not contact a public CA. Live public DNS, issuance, renewal, cost and sizing under sustained traffic still need a real pilot.
- Rechecked the standalone management console, managed Docker TLS service, simulated push and cross-relay messaging with three homes. GitHub Actions now includes the offline installer and Compose tests. No hosted CI run was performed here.

For a release rehearsal use the repository root, an isolated Docker context, the [reviewed build environment](DEPENDENCIES.md), Compose v2.24.4+, OpenSSL, curl, unzip, GnuPG, Python 3, Node 22+, Playwright and Chromium. Set `CHROMIUM` if needed. The script uses loopback ports 19390, 19391 and 19443 and removes only its disposable projects. Image export updates local development tags.

```sh
(cd relay && go test -race -count=1 ./... && go vet ./...)
python3 scripts/droplet-test.py
bash scripts/deploy-package.sh
bash scripts/deploy-smoke.sh --package
```

## Server usage panel

0.3.8 alpha · Updated embedded console. Tests used a disposable data directory on Linux. No cloud account was used.

- Go race tests and vet passed. The [resource fixtures](../relay/resources_linux_test.go) cover host counters, a fractional CPU allocation, a memory ceiling, inactive file cache and unlimited groups. The [usage tests](../relay/usage_test.go) check missing information, pressure duration, UTC rollover, concurrent reporting, persistence, partial transfers and a damaged ledger. Policy tests cover validation, an older client omitting the target and explicit removal.
- The [console rehearsal](../scripts/operator.cjs) checked the transfer count against a known response size. It also checked the owner-only target editor, restricted roles, absence of counters from public discovery, light and dark themes, English and German layouts, and phone widths down to 320 pixels. The browser received synthetic high-use readings to verify the warnings without exhausting real resources.
- The [three-home test](../scripts/federation.cjs) confirmed that forwarding encrypted file data raised the sending relay’s total and that the total survived a process restart. Delivery and group checks passed under the Go race detector. The single-relay 100-device exercise again acknowledged all 100 envelopes and left zero queued.
- The [managed Docker smoke test](../scripts/managed-smoke.sh) checked authenticated CPU, memory, disk and outgoing traffic over local TLS. This rootless Docker host has no per-container quota driver. Even a requested 1 GiB container saw a shared 16 GiB group. Separate quotas were checked using fixtures. Linux and macOS binaries cross-compiled. A real constrained Droplet and native Mac telemetry remain unverified.

## Resilience and isolation

0.3.8 alpha · Controlled Linux rehearsal using only disposable keys, profiles and services. The [assessment](RESILIENCE.md) and [operating procedure](../relay/OPERATIONS.md#emergency-peer-isolation) describe limits and recovery.

| Check | Result and boundary |
| --- | --- |
| [Go isolation tests](../relay/resilience_test.go) | Independent incoming and outgoing limits, rotating worker selection, controlled-time backoff, single recovery attempt, pause cancellation, key and origin checks, failed storage, stale owner edits, viewer refusal, persistence, signed removal and directory cache and budget rollover passed. Queue and file shares use local fixtures. |
| [Gateway](../relay/push/clients_test.go) | Two synthetic credentials could send a wake using a mock transport. Removing one left the other valid. Invalid configurations and exhausted credential windows were refused. No real provider tokens, devices or requests were involved. |
| [Operator and chat](../scripts/federation.cjs) | While Alex’s relay paused Hans’s home, Bea’s service still delivered. The pause survived restart, discovery omitted the paused origin, removal resumed the queued message once and both changes appeared in the operator audit. The 390-pixel console had no horizontal overflow. Repeated the entire federation run with Go race instrumentation and saw no race report. |
| Regression | Go vet and race tests passed. Repeated directory admission, outage, signed succession, local private pairing, browser notifications, attachments, recall, owner-mediated groups and management regressions. The local push simulation and encrypted recovery checks passed. |
| Native | 35 JVM and 14 Android unit tests passed with no skips. Android built with and without Firebase, runtime licenses matched, lint and APK v2 signature verification passed. Kotlin and Swift exchanged encrypted files across separate Go services. Swift models ran on Linux and Apple UI source was parsed. |
| Local sizing | 100 synthetic device keys, 50 pairs, one 1 KiB envelope each. All were fetched and acknowledged. Zero remained queued. One run measured 271 ms for the concurrent phase, 216 ms median and 253 ms p95. This exercise uses a single loopback home. It establishes neither internet throughput nor DDoS capacity. |

Reproduce from the project root using the existing Go, Playwright and Python test prerequisites. These scripts create disposable local services. Use the Gradle setup below for native checks.

```sh
mkdir -p build/resilience
(cd relay && go vet ./... && go test -race -count=1 ./... && go build -o ../build/resilience/relay . && go build -race -o ../build/resilience/relay-race .)
export TEST_RELAY="$PWD/build/resilience/relay"
TEST_RELAY="$PWD/build/resilience/relay-race" node scripts/directory.cjs --federation
node scripts/directory.cjs
node scripts/connected.cjs
node scripts/operator.cjs
node scripts/pilot-load.cjs --push
python3 scripts/recovery-test.py
node scripts/pilot-load.cjs
```

Outstanding controls require a separate deployment rehearsal with authorized hosts, edge limits, separate networks, real phones, provider accounts, long interruptions and offline recovery. No traffic was directed at an external service for these checks.

## Federated private messaging

The federation build passed 35 JVM tests and 14 Android unit tests with zero skips, both Android build variants, lint, dependency verification, Go vet and race tests. The Swift harness used Swift Crypto on Linux. SwiftUI received syntax checks only. All people, credentials and conversations here are synthetic.

```sh
mkdir -p build/federation
(cd relay && go vet ./... && go test -race -count=1 ./... && go build -o ../build/federation/relay .)
export TEST_RELAY="$PWD/build/federation/relay"
node scripts/directory.cjs --federation
node scripts/directory.cjs
node scripts/connected.cjs
node scripts/operator.cjs
```

The browser exercises require Playwright, Chromium and free loopback ports 18931–18934. Run the directory cases sequentially. Run the Gradle environment described below with `SPRIGS_GO_TEST_RELAY` and `SPRIGS_SWIFT_PEER` set. Select `./gradlew :shared:jvmTest --tests '*federatedSwift*'` to isolate the native exchange.

| Exercise | Observed result |
| --- | --- |
| [Local launcher](../scripts/start-relay.sh) | Ran the two-home demo with a temporary demo directory. Only Hans reserved a handle. A fresh Alex profile connected, compared codes, approved and exchanged messages. Both processes stopped and restarted with their own original keys, credentials and policy. |
| [Browser journey](../scripts/federation.cjs) | Each context rejected requests outside its own origin. Alex and Hans each enrolled at one home. The codes matched. One approval left both composers unavailable. They exchanged Main and topic messages, compared 151,000 downloaded bytes and recalled the file. Only Hans’s home sent his simulated push. |
| Outage | Stopped Hans’s relay. Two messages queued at Alex’s relay. Restarted Alex’s relay, then Hans’s. The forwarding count returned to zero. Hans saw the ordered messages without a duplicate. |
| Group and writer outage | Alex invited Hans and Bea via separate homes. Both joined. Bea’s message reached both. No private edge appeared between the members. With the writer stopped, Bea and Hans then requested and approved an independent connection via the two mirrors and exchanged messages. |
| [Native journey](../shared/src/jvmTest/kotlin/messaging/client/IndependenceTest.kt) | Kotlin Alex and Swift Mina enrolled at separate Go processes. They used a handle request, invitation, safety-code comparison, bilateral approval, topic and two-way encrypted file transfer. Both downloaded byte strings matched. |
| [Go checks](../relay/federation_test.go) | Required signed opt-in and verified renewal and disablement. Rejected unknown senders, wrong accounts, wrong direction, expired or changed policy, unclaimed delivery, suspended or revoked recipients, tampering, conflicting media and unsigned success. Replayed claims and packets did not duplicate mail. |
| Compatibility | Repeated without the flag. The other service could exchange an introduction and a single reply. The UI offered no remote private invitation. Local pairing, directory recovery, browser push and operator scenarios still passed. |

These checks use loopback processes. Repeat with separately operated HTTPS relays, network loss, slow files, policy updates, provider credentials and physical phones before a public pilot.

## Checking relay features

The discovery update passed 34 JVM tests and 14 Android tests without skips. The Go, Android, Apple transport and browser checks use disposable identities and relay state. Apple views received syntax checks only. Physical devices and real push providers remain pending.

- Run the Go race tests and the signed push rehearsal below. Check the anonymous report before and after registration. Confirm that registration is visible only to its own session, stale directories return no peers and forwarder secrets are absent.
- Run the Gradle checks below. The discovery cases cover paused origins, no requests to advertised addresses, a display-only list in the Android preview, unsupported delivery, withdrawal, browser handle exchange and the Swift connected model.
- Run `node scripts/directory.cjs` with `TEST_RELAY` pointing to the new binary. Three participating nodes and one local installation exercise a shared listing, the legacy fallback, a named destination, private approval and a cross-relay introduction with one reply. The browser only contacts its selected origin. Run `node scripts/connected.cjs` to check the Web Push opt-in, simulation and closed-tab exercise. Use `node scripts/operator.cjs` for console regressions.

## Push and temporary alerts

15 December 2026 · 0.3.7 alpha · Linux. The full Gradle run passed 33 JVM and 13 Android tests without skips. Android assembled with and without Firebase. Both dependency graphs matched. Swift Crypto compiled the connected model on Linux. Native SwiftUI, AppKit, UIKit, entitlements and vendor delivery require Apple tooling.

- Build the Go executable and run the [signed two-device simulation](PUSH.md#first-rehearsal). Run `go vet ./...` and `go test -race -count=1 ./...` in `relay`. Cases cover binding to the caller, rejection of extra fields, profile renewal after restart, expiry, suspension, configuration, redaction, data-only requests, gateway bearer checks and permanent provider errors. Test secrets are generated locally.
- With the environment below, run `./gradlew -Pandroid :shared:jvmTest :androidApp:testDebugUnitTest :androidApp:lintDebug :androidApp:assembleDebug :androidApp:verifyRuntimeLicenses`. Journey cases exercise muted and hidden topics, a hidden contact, encrypted delivery, all four durations, cancellation between decision and display, alternate access, same-boot process recreation, reboot and export. The Android tests use Robolectric API 35 for the timer dialog and notification channel. The dialog offers only the four fixed choices for a topic or contact. It checks timeout, local-only flag, generic body, badge suppression and the emergency shortcut preserving an ordinary notification.
- The three-person Swift journey also verifies ordinary, muted and temporary decisions, a clean stop and cold-start suppression of older unread posts. Run the separate Firebase build from [client provisioning](PUSH.md#android-build). No live credentials are required to compile.
- Set `TEST_RELAY` to the binary and run `node scripts/connected.cjs`. The real Chromium worker handles a synthetic push after the tab leaves the inbox. Only the vendor subscription and wake event are simulated. The test verifies one generic alert and subsequent conversation recovery. The open-tab exercise also starts and ends a muted timer. Run `node scripts/operator.cjs` and `node scripts/directory.cjs` to cover management and contact handshakes.

Pending hardware checks include revoked permissions, locked background execution, killed apps, slow networks, watch and launcher history, power limits, clock changes, distribution signing, live APNs, FCM, UnifiedPush and browser subscriptions. These simulations do not establish reliable delivery or forensic concealment.

## First-user verification · 0.3.6

The Linux regression run passed the Swift host model and conversation rules, managed Kotlin/Swift media and group replies, Android debug assembly, lint and dependency checks, the two Android screen clients, Chromium browser profiles, operator access controls, directory recovery, Go vet and race tests. Docker checks covered an isolated TLS container and invitation-only startup. Android lint reported two dependency update warnings. Physical iOS, Android and macOS verification, external identity providers, remote uptime and an independent audit are still outstanding. See the [new test cases](#036-first-user-regression-cases).

## Refactor verification · 0.3.5 · 14 December 2026

Linux x86-64 ran 25 JVM tests and 11 Android tests with zero failures or skips. The 15 live integration cases are included in the JVM total. Swift Crypto, Kotlin, the linked browser and browser handles were enabled. The debug APK signature and embedded credits passed verification. Android lint reported seven dependency-update warnings and zero errors. The dependency review still matched 100 entries and 66 archives for debug and release.

A separate Robolectric API 35 screen test completed the pairing flow with two simulated Android peers. The transport lab ran Kotlin to Kotlin and Kotlin to Swift. It exercised replaced keys, two approvals, Unicode, relay restart, a lost acknowledgement, offline retry, altered ciphertext and envelope IDs, and boundary sizes. It now waits for the relay health endpoint and bounds the complete peer response.

The [journey tests](../shared/src/jvmTest/kotlin/messaging/client/JourneyTest.kt) cover app and relay restarts, retained history, late claims, failed cleanup, stale request actions and policy changes. The test clock advances independently of the relay. The Go test advances server time for unclaimed expiry. The [browser checks](../scripts/chat-rules.mjs) and Kotlin tests consume shared author and title examples. Swift reads the same title examples and tests replay, author-only edits and restoration. Peer reads and shutdown have deadlines.

Go module verification, vet and the race suite passed. The local queue test verifies refusal, restart and failed publication of a new index on a write error. Chromium covered the operator, groups, cross-service requests, lost responses and explicit review of a new policy. The five portable Go builds and the Linux amd64 Docker image were rebuilt. The loopback container tests covered TLS, invitation-only enrollment, both interfaces, retries and revocation. The host firmware test and 19 common scenarios on JVM and JS also passed.

With an optimized Linux Swift executable and 8,000 unique synthetic events, the median of three reads of the existing conversation projection fell from 194 ms to below the 1 ms timer resolution. Fixture construction, cold replay, disk, layout and device rendering are excluded. This is a measurement of a warm read. SwiftUI was syntax-checked only. Apple build and hardware checks remain outstanding.

After building the Go relay and Swift host peer as described below, run from the project root. Optional peers are printed as enabled or skipped. The dedicated task requires a relay. The ordinary JVM task also runs these cases when the relay is configured.

```sh
export SPRIGS_GO_TEST_RELAY="$PWD/build/interop/relay"
export SPRIGS_SWIFT_PEER="$PWD/build/interop/swift-build/debug/ApplePeer"
export SPRIGS_HANDLE_BROWSER="$PWD/scripts/native-handles.cjs"
export SPRIGS_LINK_TEST="$PWD/scripts/linked.cjs"
"$SPRIGS_SWIFT_PEER" rules protocol/fixtures/titles.json
node scripts/chat-rules.mjs
./gradlew :shared:integrationTest
```

## Native handles and security checks · 0.3.4 · 14 December 2026

The Linux run passed nine JVM and eleven Android tests with no skips. The Android debug APK built against API 36. Its signature and embedded credits were verified. Lint showed no errors and seven dependency update warnings. The runtime license check matched 100 reviewed entries and 66 archives in both debug and release. No new runtime dependency was introduced.

- **Android UI.** The Compose test on a simulated 390 × 844 dp Android API 35 screen checked closed by default, disabled short names, @Hans normalization and explicit selection of requests or public messages. [See the rendered form](screens/android-handles.png). This was a Robolectric test. The screen was given a synthetic shared-directory response. A second UI test supplied a stale count of two requests. The ordinary inbox opened the request list and lookup, while both the hidden and alternate PIN views omitted the controls and count.
- **Kotlin and Swift.** The [native scenario](../shared/src/jvmTest/kotlin/messaging/client/IndependenceTest.kt) used a real disposable Go process. It verified a closed lookup, duplicate claim, a stale policy, local pin changes, requests without text, dual approval, blocking, restart and isolation of hidden and paused states. Kotlin and Swift exchanged independently encrypted introductions and Unicode replies. Swift read a Kotlin invitation after reloading, both compared the same safety code and a single approval left the chat closed. Swift Crypto ran on Linux. SwiftUI passed syntax parsing. The Apple builds, CryptoKit and hardware security still require macOS and Xcode.
- **Connected browser.** [The interop scenario](../scripts/native-handles.cjs) drove the browser controls to claim a handle, read and answer Kotlin, then look up Alex and send a new message. [Four local services](../scripts/directory.cjs) exercised continuity and proof checks, cross-service requests, dismissal, blocking, independent namespaces, writer replacement and mirror recovery. The operator, private conversation and group browser scenarios passed.
- **Relay.** Module verification, vet and the full race-enabled Go suite passed. Tests covered receiving-key continuity on the writer and mirror and durable one-reply handling including retries after restart. The five portable builds and Linux amd64 container were rebuilt. Loopback container tests covered TLS, invitation-only admission, both web interfaces, delivery and revocation.

To reproduce, use the commands under the directory and connected runs below. Set all four SPRIGS variables in the same shell for the combined run. The Android CI job includes the browser peer. The macOS job builds the Swift peer using CryptoKit. Neither proves behavior on a physical phone.

## Directories, independent services and distribution · 0.3.3 · 14 December 2026

- Four local managed services used independent keys, three participating nodes, a separate private namespace and a two-of-three offline signing policy. The [browser run](../scripts/directory.cjs) covered a duplicate claim, independent @hans names, closed and requests-only modes, public text, one encrypted reply, dismissal, blocking and a transition to private messaging only after both people approved. After the writer stopped, the approved successor served the signed change to a mirror using its old configuration. The test delivered another request and registered a new name. This uses synthetic identities and loopback HTTP. It does not measure internet performance or DNS behavior.
- Go module verification, vet and race-enabled tests passed. Directory checks exercised eight concurrent claims, cryptographic tampering, renewal, replay, stale versions, ownership, quorum and a second process lock attempt. The race detector found an early read by the test fixture. It now constructs the contenders before releasing the start barrier. The corrected directory tests passed eight consecutive race runs.
- Eight JVM tests and nine Android tests passed on the host. A two-relay shutdown test kept old history, delivered a topic, group message and attachment on the independent service, and observed zero requests to a replacement listener after pause and restart. An old pending message arrived once after the original service returned. The UI tests checked confirmation on resume and opening offline credits. Lint reported zero errors and seven warnings. A release build with test public-key pins was inspected at the resource level. No live device certificate-chain test has run.
- Android debug and release resolved the same 100 module versions and 66 reviewed external archives. The debug APK signature and embedded credits were checked. The standalone browser demo and both relay interfaces exposed the credits. Swift transport and Chromium exchanged encrypted messages. Native Apple validation remains outstanding.
- The [radio model](papers/lora.html) observed 208 and 246 sealed bytes for the same short text in Main and a new topic. Fragment loss, duplication and reordering were simulated on a copy of the ciphertext. No radio, physical channel or bridge was used. The existing HTTP delivery path carried the actual message.

Run the commands below from the repository root with the documented SDKs, Chromium and Playwright installed. The optional Apple peer and browser linking controls are described in the connected runs section.

```sh
python3 scripts/licenses.py
mkdir -p build/continuity
(cd relay && go mod verify && go vet ./... && go test -race ./... && go build -o ../build/continuity/relay .)
export TEST_RELAY="$PWD/build/continuity/relay"
export SPRIGS_GO_TEST_RELAY="$TEST_RELAY"
./gradlew -Pandroid :androidApp:verifyRuntimeLicenses :shared:jvmTest :androidApp:assembleDebug :androidApp:testDebugUnitTest :androidApp:lintDebug
node scripts/directory.cjs
node scripts/operator.cjs
node scripts/connected.cjs
```

## App and traffic controls · 0.3.2 · 14 December 2026

- Five JVM tests and seven Android unit and Robolectric tests passed. The connected Compose inbox at 390 × 844 dp used a synthetic view with a group, a draft and a separate unread message. Tests checked filtering, tap targets and the message ID selected by the count. The debug APK built. Lint reported zero errors and seven dependency update warnings. The Gradle release configuration generated the supplied example HTTPS address. The distributed debug APK keeps the loopback setting.
- The full Kotlin scenario used a disposable Go process, Swift peer and Chromium. It included hiding the delegated topic, loss of browser access and reload. The SwiftUI source passed a syntax parse only. This run used Linux, without an Apple SDK or physical phones.
- Chromium exercised direct messages, group owner invitations without a new direct chat, a draft alongside unread messages, a menu covering incoming text, moving and deleting the last post, replies, recall, and a 32,000-byte file. It simulated a download denial and verified successful retry. An isolated expiry check covered the browser queue and staged ciphertext. Layout checks covered 320, 390, 768 and 1280 CSS pixels.
- Go vet and race-enabled tests passed. Two 512 KiB downloads used a 1 MiB test budget. Reopening the meter preserved the limit, an additional download returned 429, and an authenticated mailbox still returned a queued envelope. The next UTC month admitted a download. Corrupt meter data prevented reopening.
- The operator scenario checked a configured 50 GiB meter. Cross-compiled Linux and macOS packages and the local Linux amd64 Docker image built. Container smoke tests passed with temporary credentials. No provider deployment, throughput benchmark or third-party security review was performed.

## Relay console review · 14 December 2026

The operator checks use real local relay processes with disposable keys and synthetic identities. They run separately from the phone preview.

- Go vet and the race-enabled tests passed. Coverage includes management port isolation, token file handling, rejected settings conflicts, strict email and ticket admission, active session invalidation, recovery after suspension, revoked mailbox collection, sponsorship cancellation, expiry, usage reporting and bounded history.
- Chromium exercised first sign-in, a rejected token, manual approval and denial, search and labels, suspension and restoration, revocation, issue and cancellation, and a real second browser profile redeeming a ticket. It tested dirty settings, competing updates, quick setup, closing admission, activity export, cleanup, immediate lock and the idle lock.
- Layout checks covered English at 390 and 1340 CSS pixels and German at 320 and 768. Screenshots include light and dark desktop views. A phone-sized browser cannot verify Safari on a physical iPhone.
- The Linux amd64 launcher started with a new operator file. A stopped directory was copied to a fresh location. After restart the policy, pending ticket and history were present and the ticket could be cancelled. The TLS container, mailbox protocol and browser plus Swift message flows passed again. The Kotlin JVM suite also passed with three installations, two relays, a Swift peer and a scoped Chromium link. Live provider sign-in and external email delivery were outside this run.

Run `TEST_RELAY=./build/interop/mobile-relay node scripts/operator.cjs` after the Go build below. The operator test uses loopback ports 18862 and 18863. Set SCREEN_DIR to an existing directory to save synthetic screenshots.

## Connected 0.3 results

These are local observations using sample data. The earlier scenario table below describes the separate demo, lab and preceding alpha.

| Run | Evidence |
| --- | --- |
| Android and browser | An isolated Android QA installation on an emulator handled a connection link, displayed the same eight groups as Chromium and received a question. The reply survived a browser reload. The QA package was removed. Both private emulators then received the signed 0.3 debug APK. |
| Kotlin, Swift and Go | Managed device sessions, signed profile cards, safety-code agreement, mutual approval, Unicode text, named topic, reply and two Swift process-state reloads passed. Swift used Swift Crypto on Linux. The UI was parsed for iOS and macOS, with no Apple SDK type check or Keychain evaluation. |
| Three Android engines and two services | Enrollment, sponsor key binding, copied invitation rejection, separate device keys, service isolation after shutdown, failed commit and replay, group rules, silent hidden items, empty alternate PIN, blocking, archive validation and 160,000-byte encrypted file passed. |
| Browser link | A real Chromium profile connected to the JVM messaging client. It received one new message in the selected topic, replied to the other user and stopped on hide. The JVM suite separately checked wrong code, wrong scope, repeated message ID and cancellation of pending linked text. |
| Connected browser | Three isolated Chromium profiles plus Swift. Reload, topic draft, 32,000-byte file, recall, owner adding another member, replies across the owner, no new direct relationship, 390-pixel layout, operator login, invitation and lock all passed. A separate mobile-width check verified the private preview routing and exclusion of admin endpoints. |
| Go | Race detector and vet passed. Tests include nonce consumption, key mismatch, cross-device mailbox denial, revocation, pending approval, persisted policy, fake mail delivery and a disposable issuer signing a real OIDC token. No live Google, Apple or SMTP account was used. |
| Build and container | Debug and unsigned release assembled. Debug APK signature verified. Lint found zero errors, seven dependency notices and two Kotlin convenience suggestions. Local scratch image passed a mailbox probe and managed TLS check. Cross-builds completed for Linux x86-64, ARMv7, ARM64 and macOS x86-64 and ARM64. Only Linux x86-64 was executed. |

The ESP32-P4 mailbox component passed the separate `bash scripts/firmware-test.sh` host test with an in-memory index and injected commit failures. No board, radio, TLS, physical journal or ESP-IDF build was tested.

### Reproduce connected runs

Use the [engineering setup](ENGINEERING.md) with the Android SDK, JDK 17, Go, Node, Chromium and Swift. Set CHROMIUM to the path of a compatible Chromium binary when it is outside /usr/bin. Run in the repository root.

```sh
npm ci --ignore-scripts
mkdir -p build/interop
(cd relay && go vet ./... && go test -race ./... && go build -o ../build/interop/mobile-relay .)
bash scripts/relay-lab.sh check
export SPRIGS_GO_TEST_RELAY="$PWD/build/interop/mobile-relay"
export SPRIGS_SWIFT_PEER="$PWD/build/interop/swift-build/debug/ApplePeer"
export SPRIGS_LINK_TEST="$PWD/scripts/linked.cjs"
export SPRIGS_HANDLE_BROWSER="$PWD/scripts/native-handles.cjs"
./gradlew -Pandroid :shared:jvmTest :androidApp:assembleDebug :androidApp:assembleRelease :androidApp:testDebugUnitTest :androidApp:lintDebug
node scripts/connected.cjs
node scripts/operator.cjs
bash scripts/relay-lab.sh ui
```

The JVM harness runs Swift, linked Chromium and handle browser paths only when the corresponding variables are set. Without SPRIGS_GO_TEST_RELAY the live relay tests are skipped. A previous Android QA run also used a real emulator and a separate app ID via `-PisolatedTest`. For manual reproduction follow the [guided test](CONNECTED.md#start-with-two-people) with the browser as one participant. Inspect [the actual exchange](screens/android-connected.png).

## Earlier observed results

| Check | Result |
| --- | --- |
| Kotlin JVM and JavaScript | All 19 shared scenarios passed on each runtime. Main first, same-named topics with separate audiences, direct approval, separate drafts, limits, unread counts, hidden-topic suppression, move, recall, local deletion, group consent, blocking, profile isolation, native search, topic creation, stale form rejection and mobile state. |
| Android | Debug APK built with Gradle 8.13 and SDK 36. APK signature verified. Android lint found no errors and six dependency update warnings. Both variants request network access for the local service. The unsigned release build also completed. One first-use test, five isolated inbox regression tests and one separate relay screen test passed on simulated API 35. |
| Apple | Swift 6.1.2 compiled and ran the peer with Apple Swift Crypto 3.12.3 on Linux. SwiftUI source parsed for iOS 17 and the English and German keys matched. Xcode compilation and Kotlin/Native tests still need a Mac. |
| Browser | Desktop and 390-pixel mobile viewport passed. Person and group names, multiple drafts, count shortcuts, exact unread message selection, explicit Main rows, vertical sidebar, search by topic, expanded people and groups, phone drawer, draft retention, role switching, German UI, recall, group creation, owner invitations, joining and independent direct messaging consent. |
| Readability | Chromium compared 19 foreground and background pairs in the initial view. Minimum contrast was 5.80 to 1. The browser also verified orange initials in DM Sans. The sidebar fit 320, 390 and 430 CSS pixels. This check covers the sampled states only. |
| Four isolated browser contexts | Passed the synthetic stories below. Go loopback transport with an explicitly controlled test runner. |
| Relay | Four Go tests under the race detector and go vet passed. Scope, quotas, deduplication, disk reopen, expiration, revocation and concurrent retry covered. |
| Packaging | Go built for Linux amd64, ARMv7, ARM64, macOS Intel and Apple Silicon. Only Linux amd64 ran. A scratch Docker image built from that binary passed the protocol probe. |
| Outstanding | iOS and macOS builds, real iPhones, foldables, physical Android devices, Safari, physical ESP32-P4 and Pi hardware, cloud hosting, production security and load tests. |

## Connected Android alpha

The Android launcher uses the [development invitation protocol](../protocol/MOBILE.md). Tests used synthetic data on Linux. No independent audit, physical device, public-network, push-delivery, hardware biometric or iOS build claim follows from these checks.

| Check | Observed outcome |
| --- | --- |
| First use | Two API 28 Android emulators running the isolated test package started with empty profiles. Alex invited Hans. Hans pasted the link, both saw matching security codes and both accepted. Main messages passed in both directions, including emoji. |
| Topics and privacy | Alex created Drinks next week. Hans saw one unread on the name and topic. Tapping the name landed on the new question. After Alex hid the topic, the reply left the ordinary preview and unread count unchanged. The primary PIN exposed the hidden reply. An alternate PIN showed an empty inbox after process restart. |
| Storage and layout | Both test installations recovered their own history after an APK update. A reply with a same-topic quote reached the other phone. Resizing the emulator displayed the inbox and conversation together without losing the selection. This does not test a real hinge. |
| Three independent JVM clients | Real Go process and separate in-memory vaults. Checked invitation cancellation, bilateral approval, restart, durable draft, simulated persistence failure before ACK, deduplication, reply references, move, recall, muting, suppressed alerts, PIN views after restart, group admission and forwarding, no implicit private chat, expulsion, block, repeat attempt and unblock. |
| Build and handoff | Debug and unsigned release compiled. Signature verification passed for the debug APK. Removed the isolated test package. The two installed launcher APK hashes matched the exported APK. The private viewer and both fresh setup screens loaded in an iPhone-sized Chromium session against the local service. |
| Go service | Race detector and vet passed. The invitation test covers single claimant, creator rejection, idempotent retry, cancellation, expiration, scoped credentials, restart and checks for accidentally stored raw secrets. |

Reproduce the automated and device checks using the [Android instructions](ENGINEERING.md#android) and [quick start](USER-GUIDE.md#android-quick-start). Run with `-PisolatedTest` to avoid touching an existing profile. Use the same keystore to update the test installation.

## Encrypted relay checks

The [local harness](ENGINEERING.md#two-device-relay-test) started the repository’s Go binary against a temporary directory. Each client had its own mailbox capabilities, key pair, pending upload and history. The host runner provided synthetic plaintext, issued actions and read the results. It did not supply the session keys.

| Pair | What actually ran |
| --- | --- |
| Kotlin ↔ Kotlin | Two separate JVM processes with the Android peer code. Passed all six scenarios below. |
| Kotlin ↔ Swift | One JVM process and the same Swift peer source used by the iOS app, compiled on Linux. Passed the same six scenarios. |
| Android screen ↔ Android screen | Two separate view models on one simulated API 35 Compose display. Connected to Go, checked identical codes, required approvals, sent Main, replied under Drinks next week and ended the test. [See the reply](screens/android-relay.png). |

1. An unrelated public key substituted in the temporary spool changed the displayed code and prevented confirmation.
2. Both peers agreed on the normal safety code. Sending before each approval failed.
3. Unicode text and a topic label traveled in both directions. The stored envelope contained neither plaintext string. A relay restart preserved delivery. Restoring a pre-acknowledgment snapshot produced no duplicate.
4. An unavailable relay left a pending upload. Sync delivered it after restart. An oversized body was rejected locally.
5. Both clients rejected a damaged authentication tag and a changed envelope ID without displaying or acknowledging the item. The original still decrypted.
6. Both accepted a 128-byte topic and 16,384-byte text with multibyte characters. Oversized topics and blank messages were rejected.

These runs do not establish device-level security, durable app restart, iOS Simulator behavior, Android hardware provider behavior or compatibility with Apple CryptoKit. The browser scenarios below use a separate delivery mechanism.

## Historical two-emulator diagnostic

On 13 December 2026 two independent Google Android Emulator 37.3.10 instances each installed the Sprigs debug APK from commit `7f58abc`. Both ran the Android 9 AOSP x86 system image (API 28) with a 432 × 900 display. Both installed APK files matched the original SHA-256 digest `0554a76220fb747da9a173ba5c53f863a4d257defc5cf5df1dd3a87765a3ce9c`. This was a separate end-to-end smoke test of the packaged app. The six scripted protocol cases above ran on the host.

- Both emulators forwarded their local port 8787 to one disposable Go relay. Each received a different setup string. An initial attempt to type the first string with simulated keystrokes failed. Pasting each full string worked. The clipboard was cleared after use.
- The eight safety code groups matched. Both users approved on their own screens. Phone A sent “Free on Thursday?” in Main. Phone B received it and replied “Yes, at seven?” under Drinks next week. [Phone A](screens/emulator-a.png) and [Phone B](screens/emulator-b.png) each displayed both messages with the correct direction and label.
- Both relay mailboxes contained three acknowledged records and no pending payloads. The test ended on both phones and the temporary relay was stopped.
- This Linux host used software CPU emulation without KVM. System UI briefly stopped responding during startup. Both cold launches exceeded the Android activity manager wait timeout before the app rendered and accepted input. These timings do not predict performance on a phone.

The current Android launcher goes to profile setup. The original diagnostic remains available through `bash scripts/relay-lab.sh ui` on a simulated display. Follow the [connected app instructions](ENGINEERING.md#android) for a new emulator run.

## Native UI checks

The Android Gradle task runs Compose with Robolectric and native graphics. The tests cover a 390 dp phone, a 360 dp German phone and a 1000 dp wide window.

- Create a topic while another draft exists. Recreate the activity with the form open, submit, mute and resume the other draft.
- Expand and collapse a person, then tap their unread number without losing a draft.
- Search for August picks, open the group and check the audience before cancelling a new topic.
- Reject the reserved German title Allgemein without creating a topic.
- Keep the conversation and the inbox visible together in a wide window.

See the [inbox](screens/android-inbox.png), [topic](screens/android-topic.png), [German](screens/android-de.png) and [wide layout](screens/android-wide.png) captures. These tests do not exercise a physical hinge, biometric sensor, live delivery or notifications.

## People and stories

- Alex has several unfinished replies. Tapping a name resumes the last one edited. The count opens the newest unread message even if a more recent outgoing message follows. Each explicit row still opens its own conversation. The shared tests cover hidden and blank drafts, muted totals, local deletion and recall.

- Alex accepts Jo’s pending request. Jo replies and Alex receives the message.
- Alex leaves a draft in Drinks next week and posts in Job hunting. Hans sees it only in Job hunting, replies, and never receives Alex’s private draft.
- Alex creates Meetup in Book club. Hans replies while Mina is offline. The runner deliberately repeats each upload. Mina reconnects and receives both messages once, in order, and replies. Jo is still outside this group and cannot read or post. Hans moves and recalls a post. Alex blocks Hans and the simulated shared group freezes.
- In a separate local UI scenario, Alex invites Jo. Jo joins without a vote and sees no old messages. Hans sees Jo’s new group post, has no direct conversation with Jo and cannot invite anyone. A separate request and acceptance creates a private conversation. Jo also creates a new group.

The browser test driver controls synthetic delivery order, temporarily encrypts test events with runner-held keys and injects commands through the demo adapter. It does not negotiate keys, simulate all forms of packet reordering or provide production synchronization. An offline context has its deliveries withheld until reconnection. These are scripted tests, not human usability results.

## Reproduce

See the [native instructions](ENGINEERING.md#android) for Android and Apple. The Gradle JVM and Mac test tasks use the same common suite as the npm command. The Android UI tests save snapshots under `androidApp/build`.

After `npm ci --ignore-scripts`, run `npm test` and `npm run build`. Install or select Chromium. For the Linux test runner use

```sh
(cd relay && go vet ./... && go test -race ./... && go build -o ../build/test-relay .)
python3 -m http.server 3000 --bind 127.0.0.1 --directory build/web
```

In another terminal at the repository root

```sh
export APP_URL=http://127.0.0.1:3000/
export TEST_RELAY=./build/test-relay
export CHROMIUM=/usr/bin/chromium
node scripts/ui-test.cjs
node scripts/people.cjs
```

Use a trusted local build only. The test scripts use a privileged demo adapter. Override TEST_RELAY_PORT if 18787 is occupied. See the [relay guide](../relay/README.md) for the disposable Docker check. CI is provided as a starting point and has not run on GitHub.

## 0.3.6 first-user regression cases

Run `./gradlew -Pandroid :shared:jvmTest --tests messaging.client.JourneyTest` with the Go test relay enabled. The sealed-inbox case checks saved bytes before Android Keystore wrapping, receives while locked, checks alternate access, processes a recall, restores an archive and rejects a substituted encrypted row. The topic case checks local names, archive constraints, clearing and restoration by incoming messages. Repeat on Android with a physical camera, failed capture, an oversized image, a second profile, a locked screen and actual launcher badges.

The connected Chromium suite uses a synthetic microphone and isolated browser profiles. It records, stops, previews and sends a voice attachment, renames a topic locally, archives it, receives a new message and checks the private name stays local. It downloads an encrypted browser export, closes the sender, refuses a wrong code in a fresh profile, restores the correct archive and sends another group message. A camera chooser, microphone permission and audio codec interoperability still need testing on phones.

The Swift host harness now compiles the connected model, event projection, media transport and group logic. The three-profile test checks separate approvals, group invitations, a local title, archive and restore, topic reply, recall, removal and blocking. A temporary file adapter replaces Apple Keychain storage only in the harness. The mixed Kotlin/Swift test verifies file bytes in both directions, a restart with file metadata and rejection of an altered MIME type. A SwiftUI syntax parse does not validate Xcode compilation, entitlements, Keychain, LocalAuthentication or camera and microphone behavior.

For a managed relay binary set `TEST_RELAY` to its absolute path and run `python3 scripts/recovery-test.py`. The disposable relay refuses backup while running. The drill restores a live ticket and attachment timestamp, refuses overwrites and rejects a wrong key and a truncated archive. Go permission tests reject duplicate hashes, missing owners and denied commands. `node scripts/operator.cjs` opens separate owner, registrar and viewer sessions and checks available controls.

Two Android-engine journeys renew a direct session. One stays on the same service and tests an outstanding send. The other stops the original relay completely, rejects another profile, tests one-sided approval and restart, checks new safety codes, keeps a hidden draft and original messages, receives a new hidden message silently and refuses a prior file download through a paused origin.

The Swift registration journey starts a manual enrollment, restarts before approval and proves the same public device ID is presented and the inbox remains unavailable. Live external sign-in, mail and provider callback testing remain deployment checks.

### Local pilot sizing check

With a standalone Go binary, run `TEST_RELAY=/absolute/path/to/relay node scripts/pilot-load.cjs`. The test starts its own invitation-only service on an ephemeral loopback port. It signs 100 registrations, pairs 50 sets of two, checks the device cap, then sends one random 1 KiB envelope from each device concurrently, verifies the bytes and acknowledges each. A local Linux run finished the transfer phase in 186 ms. Median upload through acknowledgment took 153 ms and the 95th percentile took 176 ms. No envelopes remained queued. This short synthetic burst excludes registration time, TLS, wide-area latency, large media, long histories and sustained churn. Repeat it on the target disk and host. It cannot predict monthly spend or support a 10,000-user capacity claim.
