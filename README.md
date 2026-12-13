# Sprigs · prototype

Select a person or group to resume your last draft, jump to the newest unread message or open **Main**, in that order. Each **topic** has its own history, draft and unread count. The project is organized for one Git repository with independent app, relay and firmware builds.

**Use sample data only.** The browser runs a local simulation. Anyone using the demo can switch identities. Reloading clears all changes. The separate **Relay test** in the Android and iOS debug sources supports encrypted two-person text through a local Go relay. It uses short-lived keys and requires a safety code comparison. No production security or persistent identity is available.

## Start here

- [Try the demo](docs/USER-GUIDE.md) · [Deutsch](docs/BENUTZERHANDBUCH.md)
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

## Run the native demos

Use JDK 17 and the checked-in Gradle 8.13 wrapper. Android needs SDK 36 and Build Tools 35.0.0. The Apple builds need a Mac with Xcode and XcodeGen. See [native setup](docs/ENGINEERING.md#android) and the [demo walkthrough](docs/USER-GUIDE.md#native-demo).

```sh
./gradlew -Pandroid :shared:jvmTest :androidApp:assembleDebug :androidApp:testDebugUnitTest :androidApp:lintDebug
# On macOS, build the iOS simulator app and optional Mac target
scripts/apple-build.sh ios
scripts/apple-build.sh macos
```

## Try encrypted messages

Run `bash scripts/relay-lab.sh demo` with Go 1.24+ and Python 3, then follow [device setup](docs/ENGINEERING.md#two-device-relay-test) and [the walkthrough](docs/USER-GUIDE.md#relay-test). Use two Android clients or, once built on a Mac, an Android client and the iOS Simulator. The test discards keys and history on process exit.

With the prerequisites above, run `bash scripts/relay-lab.sh android` for two independent Kotlin processes, `bash scripts/relay-lab.sh ui` for the Android screens or `bash scripts/relay-lab.sh check` to include Swift. See the [test format and limits](protocol/PAIR.md).

## What runs

| Component | State |
| --- | --- |
| Shared Kotlin | Same scenarios verified on the JVM and Kotlin/JS |
| Browser | Responsive English and German demo with test identities and two sample profiles |
| Android | Compose debug APK, local encrypted pairing, two-way text and Robolectric screen tests verified. Hardware checks pending |
| iOS and macOS | Shared SwiftUI source. Swift peer tested against Kotlin on Linux. Xcode builds and simulator checks pending |
| Windows and Linux | Use the web demo. Native desktop clients deferred |
| Go relay | Independent test spool, loopback HTTP. Linux container tested, cross-builds produced |
| ESP32-P4 | Target specification and contract test only |
| Secure production delivery | Planned. See the [security gates](docs/SECURITY.md) |

## Git and identity

The default branch is `main`. No hosting account, app registration, remote or license has been selected. Do not publish private materials or sign a release until the project owner chooses distribution terms and production identifiers. Rename the app with [one display-name setting](docs/ENGINEERING.md#branding-and-languages). **Sprigs** is the provisional display name. **Sprigs Messenger** is the proposed store listing name. Neither has been reserved or cleared for trademark use.
