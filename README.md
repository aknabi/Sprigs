# Sprigs · prototype

Select a person or group to resume your last draft, jump to the newest unread message or open **Main**, in that order. Each **topic** has its own history, draft and unread count. The project is organized for one Git repository with independent app, relay and firmware builds.

**Use sample data only.** Android now starts with an empty inbox. Create a profile, invite someone, compare security codes and exchange encrypted messages through a local Go relay. Contacts, group chats, drafts and hidden items persist on that installation. The browser and Apple screens remain separate simulations. Security review and public deployment are pending.

## Start here

- [Android quick start and browser demo](docs/USER-GUIDE.md) · [Deutsch](docs/BENUTZERHANDBUCH.md)
- [Platform choices and release order](docs/PLATFORMS.md) · [Build plan](docs/PLAN.md) · [Technical guide](docs/ENGINEERING.md)
- [First-party security audit](docs/SECURITY.md) · [Verification record](docs/TESTING.md)
- [Development relay](relay/README.md) · [Mailbox protocol](protocol/README.md) · [ESP32-P4 plan](firmware/esp32p4/README.md)
- [Full product design](docs/Design.pdf) · [Editable design](docs/Design.docx)

## Run in a browser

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
./gradlew -Pandroid :shared:jvmTest :androidApp:assembleDebug :androidApp:testDebugUnitTest :androidApp:lintDebug
# On macOS, build the iOS simulator app and optional Mac target
scripts/apple-build.sh ios
scripts/apple-build.sh macos
```

## Try encrypted messages

Start `scripts/mobile-relay.sh` from the repository root with Go 1.24+ and OpenSSL. Install the Android APK on two test devices. For each device run `adb -s SERIAL reverse tcp:8789 tcp:8789`. Follow the [quick start](docs/USER-GUIDE.md#android-quick-start). See the [development contract](protocol/MOBILE.md) and [technical guide](docs/ENGINEERING.md#android). Keep the HTTP listener on loopback.

### Separate transport diagnostics

With the prerequisites above, run `bash scripts/relay-lab.sh android` for two independent Kotlin processes, `bash scripts/relay-lab.sh ui` for the Android screens or `bash scripts/relay-lab.sh check` to include Swift. See the [test format and limits](protocol/PAIR.md).

## What runs

| Component | State |
| --- | --- |
| Shared Kotlin | Same scenarios verified on the JVM and Kotlin/JS |
| Browser | Responsive English and German demo with test identities and two sample profiles |
| Android | Keystore-backed profile, invitation approval, text, topics, owner-forwarded groups and local privacy controls. Hardware checks pending |
| iOS and macOS | Shared SwiftUI source. Swift peer tested against Kotlin on Linux. Xcode builds and simulator checks pending |
| Windows and Linux | Use the web demo. Native desktop clients deferred |
| Go relay | Independent test spool, loopback HTTP. Linux container tested, cross-builds produced |
| ESP32-P4 | Target specification and contract test only |
| Secure production delivery | Planned. See the [security gates](docs/SECURITY.md) |

## Git and identity

The default branch is `main`. No hosting account, app registration, remote or license has been selected. Do not publish private materials or sign a release until the project owner chooses distribution terms and production identifiers. Rename the app with [one display-name setting](docs/ENGINEERING.md#branding-and-languages). **Sprigs** is the provisional display name. **Sprigs Messenger** is the proposed store listing name. Neither has been reserved or cleared for trademark use.
