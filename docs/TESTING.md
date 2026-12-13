# Verification record

13 December 2026 · Linux x86-64 · Kotlin 2.2.21 · Java 21 for CLI tests · JDK 17 for Gradle · Go 1.27.5 · Playwright 1.58.2 with system Chromium.

## Observed results

| Check | Result |
| --- | --- |
| Kotlin JVM and JavaScript | All 19 shared scenarios passed on each runtime. Main first, same-named topics with separate audiences, direct approval, separate drafts, limits, unread counts, hidden-topic suppression, move, recall, local deletion, group consent, blocking, profile isolation, native search, topic creation, stale form rejection and mobile state. |
| Android | Debug APK built with Gradle 8.13 and SDK 36. APK signature verified. Android lint found no errors and six dependency update warnings. The manifest has no Internet permission. Five Robolectric tests passed on simulated API 35. |
| Apple | The Swift source parsed and the English and German keys matched. Xcode compilation and Kotlin/Native tests still need a Mac. |
| Browser | Desktop and 390-pixel mobile viewport passed. Person and group names, multiple drafts, count shortcuts, exact unread message selection, explicit Main rows, vertical sidebar, search by topic, expanded people and groups, phone drawer, draft retention, role switching, German UI, recall, group creation, owner invitations, joining and independent direct messaging consent. |
| Readability | Chromium compared 19 foreground and background pairs in the initial view. Minimum contrast was 5.80 to 1. The sidebar fit 320, 390 and 430 CSS pixels. This check covers the sampled states only. |
| Four isolated browser contexts | Passed the synthetic stories below. Go loopback transport with an explicitly controlled test runner. |
| Relay | Three Go tests under the race detector and go vet passed. Scope, quotas, deduplication, disk reopen, expiration, revocation and concurrent retry covered. |
| Packaging | Go built for Linux amd64, ARMv7, ARM64, macOS Intel and Apple Silicon. Only Linux amd64 ran. A scratch Docker image built from that binary passed the protocol probe. |
| Outstanding | iOS and macOS builds, real iPhones, foldables, installed Android devices, Safari, physical ESP32-P4 and Pi hardware, cloud hosting, production security and load tests. |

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
