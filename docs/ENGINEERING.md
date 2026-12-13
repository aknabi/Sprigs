# Engineering guide

## Product language

Each person or group has Main and a list of named topics. An accepted connection creates a `DirectChat` for exactly two people. A `GroupChat` has an owner, a member list and pending invitations. Both expose Main first, followed by their topics. A `Branch` holds the history for Main (reserved ID `main`) or one topic. Address a message by profile, chat ID, branch ID and message ID. Titles can repeat across people and groups.

## Selecting a person or group

The shared model computes each destination from the active profile and viewer’s visible messages. A name selects the most recently edited nonblank draft for that person or group. Otherwise it selects the newest unread incoming message across Main and all visible topics, then falls back to Main. Tapping the unread count skips drafts. Capture the target message ID before marking the selected branch read so a newer outgoing message cannot displace it. Opening one branch preserves the others’ unread counts and drafts.

Draft order is local and independent of message IDs. Reopening a draft leaves its priority unchanged. Sending or clearing it reveals the next most recent draft. In this prototype drafts disappear on reload. Message order follows local arrival order, independent of the displayed clock. Recalled, locally deleted, pre-join and suppressed messages are ineligible. Closed conversations supply no draft or unread destination.

The name shows `unread`, the total across all visible branches, including muted ones. `badgeUnread` omits muted branches. Hidden branches never contribute a count, draft indicator or destination. Device alerts and the protected hidden-chat store are planned features.

## Components and trust boundaries

- `shared/src/commonMain` contains an in-memory Kotlin domain model. One Inbox object represents one profile. A direct chat requires an accepted request. A group has an owner. Invitations can be issued to the owner’s approved contacts. The invited person alone accepts or declines. Group membership never grants direct messaging rights. Each topic has a stable ID independent of its title. User-level state tracks drafts, unread markers, muted topics and local deletions.
- `shared/src/jsMain` exposes the Kotlin model to the browser. The plain JavaScript client renders the selected view and delegates mutations to Kotlin. It does not open a transport. The sample people and profiles are intentionally accessible to the test harness.
- `MobileSession` exposes a small native interface for profile selection, search, topic creation, per-topic mute, drafts and local text messages. The native sample inbox simulates only Alex. The browser has additional consent, group administration and message-management controls. Profile data is in memory.
- `relay` is a separate Go module. It handles opaque bytes and mailbox tokens only. See its [operating guide](../relay/README.md) and [protocol](../protocol/README.md).
- `scripts/people.cjs` runs in Node, outside the app. It creates a private test relay and forwards ordered synthetic actions between isolated Chromium contexts. The temporary per-recipient test keys are known to the runner. This does not implement MLS.
- `firmware/esp32p4` is an implementation brief for a separate, limited endpoint.

## Tooling

The verified development path uses Java 21, Node, npm, Python 3, Go 1.27.5 and Linux Chromium. Run the README commands first. The pinned Kotlin CLI builds the same common sources for JVM tests and Kotlin/JS. The CLI avoids requiring Android tooling for browser work. Gradle files define the native project. Use a recent JDK supported by Gradle and a JDK 17 toolchain for the Android target.

### Android

Use JDK 17, Android SDK 36, Build Tools 35.0.0 and the included Gradle wrapper. Set `ANDROID_HOME` to the SDK directory. The Android app consumes the JVM variant of the pure Kotlin core. The project property enables the optional Android app module.

```sh
./gradlew -Pandroid :shared:jvmTest :androidApp:assembleDebug :androidApp:testDebugUnitTest :androidApp:lintDebug
```

The generated APK is `androidApp/build/outputs/apk/debug/androidApp-debug.apk`. On a development device with debugging enabled, install with `adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk`. The prototype package ID is `org.example.messaging.preview`. Never distribute a debug build as a secure service. Test data stays in memory. The debug variant needs Internet permission for the local test. Cleartext traffic is restricted to 127.0.0.1. The release manifest omits Internet permission.

Compose selects a single pane or a two-pane inbox using Material 3 Adaptive. A ViewModel retains navigation and unfinished text across configuration changes. New topic forms check the original chat ID before sending. The launcher mark uses a vector resource derived from the browser logo. Test hinge occlusion, font scaling, rotation and process death separately.

### iOS and macOS

Use a Mac with JDK 17, Xcode, an iOS simulator SDK and XcodeGen. Run `scripts/apple-build.sh ios` or `scripts/apple-build.sh macos` from the repository root. These generate the Xcode project and build unsigned debug apps. For interactive testing, run `cd iosApp && xcodegen generate`, open `Messenger.xcodeproj` and choose the Messenger or MessengerMac scheme. Select a simulator or This Mac. Use your own identifiers and signing configuration for physical devices.

Both targets use `iosApp/Sources` and the same SwiftUI navigation, search and topic editor. The iOS deployment target is 17.0 and the Mac target is 14.0. The Xcode build phase runs the Gradle wrapper to build the static MessagingCore framework. Desktop-specific menu commands, multiple-window state sharing, device linking and secure storage remain future work.

The workflow in `.github/workflows/native.yml` defines Android, iOS Simulator and macOS build checks. The macOS job also runs the shared scenarios on Kotlin/Native for the runner architecture. It requires a macOS runner. See the [platform plan](PLATFORMS.md) and [verification record](TESTING.md) for what has actually run.

## Two-device relay test

The **Relay test** button belongs to debug Android and debug iOS only. It opens a separate two-person text session. Neither the sample inbox nor the browser connects to the relay. The conversation shows Main and optional topic labels in one timeline. No group, media, push, history import or durable storage is attached to this test.

### Run locally

Use macOS or Linux with Bash, Python 3 and Go 1.24 or newer. From the repository root, run

```sh
bash scripts/relay-lab.sh demo
```

Leave this terminal open. The script starts the existing Go server on 127.0.0.1 port 8787 with disposable storage. Keep the two setup strings secret. Each contains different read and write capabilities. Do not copy them into command-line arguments, logs or chat. The script exits and removes its temporary directory when you press Return.

For each Android phone or emulator install the debug APK and forward that device’s loopback port to the same host. Use Android SDK Platform Tools in a second terminal and substitute a serial listed by `adb devices`.

```sh
adb devices
adb -s SERIAL install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
adb -s SERIAL reverse tcp:8787 tcp:8787
```

For two Android clients repeat both commands with the second serial. For Android and iOS, run the Go command on the Mac that hosts the iOS Simulator. Use the Android commands once, then run the iOS **Messenger** Debug scheme in Xcode. The iOS Simulator should reach the Mac over loopback. Native Apple testing is pending. A physical iPhone cannot use this host address directly. Do not expose the HTTP listener to work around that restriction.

Follow the [in-app steps](USER-GUIDE.md#relay-test). End the test on both screens, press Return in the relay terminal and run `adb -s SERIAL reverse --remove tcp:8787` for each Android device. If a process ends unexpectedly or the codes differ, discard the pair and start the entire test again.

### Reproduce the automated checks

Use the same host tools plus JDK 17 or 21, Node.js 22+ and `npm ci --ignore-scripts`. The UI test needs the Android SDK and JDK 17 setup above. Stop any manual lab using 8787 before the UI test. The mixed test needs Swift 5.9+ with CryptoKit on macOS 14+ or Swift and Apple Swift Crypto on Linux. We tested Swift 6.1.2 and Swift Crypto 3.12.3 on Linux. The first Linux build normally fetches the Swift package and its dependencies.

```sh
bash scripts/relay-lab.sh android
bash scripts/relay-lab.sh ui
bash scripts/relay-lab.sh check
```

- **android** runs two separate JVM processes with the Android peer implementation.
- **ui** drives two independent Android view models through the Compose screens on one Robolectric API 35 display. It provisions the clients automatically and writes a synthetic screenshot to `androidApp/build/relay.png`.
- **check** repeats the JVM pairing, then replaces one client with the Swift implementation. Linux uses Apple Swift Crypto. Apple platforms import CryptoKit. The command-line driver excludes SwiftUI.

The Kotlin peer is in `shared/src/jvmMain/kotlin/messaging/relay`. The Swift peer is in `iosApp/Sources/Relay`. Each generates its own secrets. The [format and trust model](../protocol/PAIR.md) include key comparison, encrypted confirmations, message framing, retries and limits. These adapters are temporary. Keep the shared Kotlin inbox rules separate from transport tests until a reviewed production protocol and durable store are in place.

## Browser

The sidebar groups direct chats under People and group chats under Groups. Requests appear above both. The sidebar and header use the same selection rules. The explicit Main row and topic rows always select their own branch. The disclosure arrow expands the list without marking messages as read. Below 741 CSS pixels the same navigation opens as a drawer. The conversation behind it is inert. Search matches visible names and branch titles in the active profile. Each action targets the selected chat ID and branch ID, including when several names are expanded.

The static site in `build/web` contains the compiled core and presentation files. Serve only this directory over localhost or HTTPS. Browser source in `web` has no runtime package downloads, analytics, local persistence or real delivery. Keep test tools separate from a real build. The current content security policy deliberately blocks network requests from scripts. A real linked client needs an account-bound device key, audited crypto bindings and explicit origin and update protections.

### Visual design and readability

The browser uses warm ivory surfaces, espresso for sent messages and orange for selected actions. The topic title, bold row and edge marker indicate the active conversation. Message direction also has a fixed position. Keep the 16 px message size, allow zoom and check both foreground and background colors when changing the CSS variables in `web/style.css`.

Initials use dark ink (`#24190e`) on orange (`#f87832`) with DM Sans in the browser and the system sans-serif face on mobile. The browser serves DM Sans for text and Newsreader for display type from `web/fonts`. The unmodified Latin and extended Latin WOFF2 assets come from Fontsource variable packages version 5.3.1. Preserve both SIL Open Font License files when redistributing them. Other scripts use system fallbacks. Native screens use platform-scaled text, serif headings and separate light and dark colors. Verify text size, contrast, controls and increased contrast settings on each OS.

## Branding and languages

The sidebar and browser tab share `web/mark.svg`. The iPhone Home Screen uses an opaque PNG with space for rounded corners. After changing the vector, regenerate this asset from the project root using Inkscape.

```sh
inkscape web/mark.svg --export-area=-7:-7:47:47 --export-width=180 --export-height=180 --export-background=#f3f0e9 --export-background-opacity=1 --export-filename=web/apple-touch-icon.png
```

Change `PRODUCT_NAME` in `shared/src/commonMain/kotlin/messaging/Prototype.kt`, run `python3 scripts/brand.py`, rebuild, and commit the generated Android and Apple labels. Browser branding reads the Kotlin value. Names allow letters, spaces, numbers and hyphens. The example package identifiers are placeholders. Pick stable production IDs before distributing the first signed build. Repository and documentation titles can change independently.

Use semantic keys in `web/strings.js`, Android values folders and iOS Localizable.strings. Test English and German after changes. Browser language follows the browser initially and the globe toggles UI text. Content supplied by users is never translated. Extend the locale selector, pluralization and bidirectional layout checks before adding more locales. Localize the accessibility labels as well.

## Production data model

Replace mutable sample storage with a transactional, encrypted per-profile database. Bind an authenticated actor, profile, chat ID, membership generation and event ID on each mutation. A group invitation must have its own single-use ID and signed validity. Bind a direct request to a distinct direct chat. Use an MLS epoch boundary for new members, even when old packets arrive late. Persist consumed IDs with state and the outbox atomically. Never infer admission from the arrival sequence alone. Keep media keys out of unprotected caches. See pages 12–17 of the [design](Design.pdf).
