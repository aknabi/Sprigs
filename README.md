# Sprigs · 0.4.0-alpha.1

**Start with fresh test data.** [Set up the 0.4 builds](docs/FOUNDATION.md) · [PDF guide](docs/Foundation.pdf) · [Read the MLS paper](docs/papers/foundation.html) · [Check the protocol](protocol/FOUNDATION.md). Keep `sprigs-0.3.8-baseline` and its data separate. The Go relay now uses SQLite WAL. Android, Apple and packaged browser builds default to MLS for new same-relay groups. They share a Rust engine, versioned events and resumable uploads. The Swift inbox model runs in a host test. Its UI still needs Xcode validation. Ordinary and federated chats keep the earlier protocol.

Select a person or group to resume your last draft, jump to the newest unread message or open **Main**, in that order. Each **topic** has its own history, draft and unread count. The project is organized for one Git repository with independent app, relay and firmware builds.

**Use sample data only.** Android, the connected browser and Swift transport exchange encrypted text over the Go relay. Android, SwiftUI and the connected browser include optional @handles for a private or shared directory. First messages land in Requests. Private chats still require an invitation, a safety-code comparison and two approvals. Ordinary pair chats lack forward secrecy. Creating or joining an MLS chat disables profile transfer. Turn off **Chat while the owner is offline** for older builds or federation. An independent audit, Apple platform validation and production infrastructure are outstanding.

![The connected web client showing a test group and separate topics](docs/screens/connected.png)

## Start here

- [Federation risk assessment and implementation plan](docs/RESILIENCE.md) · [Isolate a relay](relay/OPERATIONS.md#emergency-peer-isolation) · [Illustrated resilience paper](docs/papers/resilience.html) · [Checks and remaining work](docs/TESTING.md#resilience-and-isolation)

- [Check push and contact reach before joining a relay](docs/CONNECTED.md#check-a-relay-before-joining) · [Discovery API](protocol/MANAGED.md#relay-capabilities)
- [Home Screen setup and browser notifications](docs/WEB-PUSH.md) · [Two-page guide](docs/WebPush.pdf)
- [Notifications and emergency cancellation](docs/CONNECTED.md#notifications-and-temporary-alerts) · [Provider setup and simulation](docs/PUSH.md) · [Illustrated push paper](docs/papers/push.html)

- [First-user checklist and hardware roadmap](docs/MVP.md) · [Updated user guide](docs/CONNECTED.md) · [Verification](docs/TESTING.md)

- [Cross-codebase review and cleanup](docs/CODE-REVIEW.md) · [PDF](docs/Code-review.pdf) · [Test record](docs/TESTING.md#cross-codebase-review) · [Operator changes](docs/ADMINISTRATION.md#manage-people-and-devices)
- [What changed in 0.3.5 and how to upgrade](docs/REFACTORING.md) · Upgrade the Go relay before the clients. The owner and returning member both need current group support for a new invitation.

**[Read the illustrated white papers](docs/index.html)** · Product, privacy, networks and operations. Each paper has a printable PDF.

- [If a relay shuts down or its domain changes hands](docs/CONTINUITY.md) · [LoRa feasibility and the optional Wi-Fi bridge](docs/papers/lora.html) · [Third-party notices](relay/ui/legal/credits.txt)

- [App review, hosting choices and device linking](docs/APP-REVIEW.md) · [Hosting cost calculator](docs/Hosting.xlsx) · [Android inbox](docs/screens/android-chats.png) · [Mobile browser](docs/screens/browser-conversation.png)

- [Connected app guide](docs/CONNECTED.md) · [Running a personal or company relay](relay/OPERATIONS.md) · [Device and message protocol](protocol/MANAGED.md)
- [Android quick start and browser demo](docs/USER-GUIDE.md) · [Deutsch](docs/BENUTZERHANDBUCH.md)
- [Platform choices and release order](docs/PLATFORMS.md) · [Build plan](docs/PLAN.md) · [Technical guide](docs/ENGINEERING.md)
- [First-party security audit](docs/SECURITY.md) · [Verification record](docs/TESTING.md)
- [Development relay](relay/README.md) · [Mailbox protocol](protocol/README.md) · [ESP32-P4 component](firmware/esp32p4/README.md)
- [Full product design](docs/Design.pdf) · [Editable design](docs/Design.docx)

## Handles and message requests

**Chat across relays.** When two operators enable [federation](protocol/FEDERATION.md) in a signed shared directory, Alex can look up @hans, request a connection and exchange messages, topics, attachments and group invitations. Each person stays registered only at home. See the [walkthrough](docs/CONNECTED.md#chat-with-hans-on-another-relay), [illustrated paper](docs/papers/federation.html) and [two-relay tests](docs/TESTING.md#federated-private-messaging). Standalone relays and existing directory policies keep their previous behavior. To try both sides on one Mac or Linux machine, run `bash start-relay.sh --federation-demo` from the extracted [relay package](protocol/FEDERATION.md#local-rehearsal).

For ordinary private use, start the managed relay. On Android tap your initials, on Apple open the profile menu, or in the connected browser use Settings. Choose **My handle** to reserve a name. The default allows nobody to contact you. To find someone, choose **+ → Find by handle** on mobile or **Connect → Find by handle** in the browser. See [message requests](docs/CONNECTED.md#handles-and-message-requests). Shared directories require an explicit operator decision. The [directory manual](protocol/DIRECTORY.md) explains signed claims, cross-service requests, independent mirrors and recovery. The [white paper sources](scripts/whitepapers/README.md) include instructions for rebuilding the static collection.

## Run your own relay

**[Dashboard and iPhone guide](docs/ADMINISTRATION.md)** · [PDF](docs/Administration.pdf) · [Phone layout](docs/screens/admin-team.png). Choose **Set up passkeys** after deployment. Use localhost with your tunnel or enable a dedicated HTTPS name for Safari. Scan the private QR code and save a personal emergency code. On an HTTPS server, `bash sprigs phone` can also onboard the first owner from an iPhone SSH terminal. The first verified passkey retires token login. Owners can invite administrators, assign roles, revoke keys or sessions and configure [corporate sign-in](relay/OPERATIONS.md#corporate-dashboard-sign-in).

**[Docker setup and DigitalOcean guide](deploy/DEPLOY.md)** · [PDF](docs/Deployment.pdf) · [See the wizard](docs/screens/deploy-domain.png). In a checkout, run `cd deploy`, then `bash sprigs start` and `bash sprigs token`. Open [the private console](http://127.0.0.1:8791/admin). The wizard starts with ten devices, invitation-only enrollment and seven days of retention. For a fresh Ubuntu 24.04 x86-64 Droplet, run `bash droplet IP` from the extracted deployment ZIP on your computer. Use your own domain and allow direct HTTPS on TCP 443. Only the optional `create` command purchases a server.

The [operator review](relay/REVIEW.md) lists fixes and remaining limitations. The [operator guide](relay/OPERATIONS.md) covers the invitation-only launcher, device approvals, suspension, recovery, company sign-in and Docker. With Go and the [browser engine toolchain](docs/FOUNDATION.md#build-from-a-checkout) run `bash scripts/relay-build.sh` and then `bash scripts/start-relay.sh`. The [console](http://127.0.0.1:8791/admin) and [inbox](http://127.0.0.1:8790/ui/) use separate local ports. See the [desktop](docs/screens/relay-overview.png) and [phone](docs/screens/relay-phone.png) layouts with synthetic devices.

The [server usage panel](relay/OPERATIONS.md#server-usage) shows CPU, memory, free disk and estimated monthly transfers. Set a warning target under **Access & limits**. The estimate includes retries and is separate from billing and enforced download limits.

## Run the connected client

Use Bash, Go 1.27.5 and OpenSSL. For MLS, [build the web module](docs/FOUNDATION.md#build-from-a-checkout) first. Run `scripts/mobile-relay.sh` from the repository root. Open [the local inbox](http://127.0.0.1:8789/ui/) in two separate browser profiles, or connect an Android emulator with `adb reverse tcp:8789 tcp:8789`. The app creates an independent identity per browser storage profile. Use **Connect** to exchange an invitation. The [operator review](relay/REVIEW.md) lists fixes and remaining limitations. The [operator guide](relay/OPERATIONS.md) covers private services, company sign-in, Docker and revocation.

## Run the separate browser demo

Use a JDK 21 installation, Node.js 22+, npm, Bash and Python 3. From the project root run

```sh
npm ci --ignore-scripts
npm test
npm run build
python3 -m http.server 3000 --bind 127.0.0.1 --directory build/web
```

Open [the local app](http://127.0.0.1:3000/). Use localhost or HTTPS for the browser UUID API. The browser build uses a pinned Kotlin compiler and the common Kotlin sources. No Android SDK, Xcode or relay is required for this demo.

## Build the native apps

Use JDK 17 and the checked-in Gradle 8.13 wrapper. Android needs SDK 36 and Build Tools 35.0.0. The Apple builds need a Mac with Xcode and XcodeGen. See [native setup](docs/ENGINEERING.md#android) and the [demo walkthrough](docs/USER-GUIDE.md#native-demo).

```sh
# Install the Rust targets and NDK listed in docs/FOUNDATION.md first.
bash scripts/android-engine.sh
./gradlew -Pandroid :shared:jvmTest :androidApp:assembleDebug :androidApp:testDebugUnitTest :androidApp:lintDebug
# On macOS, build the iOS simulator app and optional Mac target
scripts/apple-build.sh ios
scripts/apple-build.sh macos
```

## Try encrypted messages

Start `scripts/mobile-relay.sh` from the repository root with Go 1.26+ and OpenSSL. Install the Android APK on two test devices. For each device run `adb -s SERIAL reverse tcp:8789 tcp:8789`. Follow the [quick start](docs/USER-GUIDE.md#android-quick-start). See the [development contract](protocol/MOBILE.md) and [technical guide](docs/ENGINEERING.md#android). Keep the HTTP listener on loopback.

### Separate transport diagnostics

With the prerequisites above, run `bash scripts/relay-lab.sh android` for two independent Kotlin processes, `bash scripts/relay-lab.sh ui` for the Android screens or `bash scripts/relay-lab.sh check` to include Swift. See the [test format and limits](protocol/PAIR.md).

## What runs

| Component | State |
| --- | --- |
| Shared Kotlin | Same scenarios verified on the JVM and Kotlin/JS |
| Browser | Web Crypto inbox, optional Web Push, independent profiles, groups, topics, attachments and one optional Android topic link. A separate offline Kotlin demo remains |
| Android | Keystore-backed profiles, multiple services, topics, MLS and owner-forwarded groups, media, transfer, hidden chats with time-limited exceptions, optional UnifiedPush, Firebase and periodic checks. Hardware checks pending |
| iOS and macOS | SwiftUI direct chats, groups, media, app lock and APNs integration. Swift model and transport tested on Linux. Xcode builds and Apple platform tests pending |
| Windows and Linux | Use the connected browser. Native desktop clients deferred |
| Go relay | Managed enrollment, sponsorship, operator UI, optional OIDC, SMTP, TLS and opaque file storage. Linux container tested, cross-builds produced |
| ESP32-P4 | ESP-IDF queue component tested on Linux. Firmware, storage and radio integration pending |
| Secure production delivery | Planned. See the [security gates](docs/SECURITY.md) |

## License and attribution

The [software](LICENSE) is licensed under Apache 2.0. Original documentation and artwork use [CC BY 4.0](LICENSES/CC-BY-4.0.txt). Credit **Sprigs contributors** and preserve applicable [notices](NOTICE). Commercial use and independent forks are welcome. Read [licensing and contribution terms](LICENSING.md) and [third-party credits](docs/DEPENDENCIES.md).

## Git and identity

The default branch is `main`. No hosting account, app registration or remote has been selected. Use your own production identifiers and signing credentials. Keep private materials out of public releases. Rename the app with [one display-name setting](docs/ENGINEERING.md#branding-and-languages). **Sprigs** is the provisional display name. **Sprigs Messenger** is the proposed store listing name. Neither has been reserved or cleared for trademark use.
