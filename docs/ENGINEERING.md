# Engineering guide

## 0.4 implementation

See [build instructions](FOUNDATION.md) and [the transition contract](../protocol/FOUNDATION.md). One shared Rust library owns MLS credentials, ratchets, author checks and revision ordering. Kotlin, Swift and JavaScript own outboxes and local views. Go owns an opaque transactional mailbox. `mailstore.go` handles mail and delivery markers. File replacement remains in use for configuration, admin and directory records. The following connected pair and demo descriptions apply to their respective paths.

The [connected Android client](../protocol/MOBILE.md) uses a persistent JVM repository and device-specific vault. The shared sample model below remains the basis for the browser, Apple demo and isolated Android regression tests.

## Product language

Each person or group has Main and a list of named topics. An accepted connection creates a `DirectChat` for exactly two people. A `GroupChat` has an owner, a member list and pending invitations. Both expose Main first, followed by their topics. A `Branch` holds the history for Main (reserved ID `main`) or one topic. Address a message by profile, chat ID, branch ID and message ID. Titles can repeat across people and groups.

## Selecting a person or group

The shared model computes each destination from the active profile and viewer’s visible messages. A name selects the most recently edited nonblank draft for that person or group. Otherwise it selects the newest unread incoming message across Main and all visible topics, then falls back to Main. Tapping the unread count skips drafts. Capture the target message ID before marking the selected branch read so a newer outgoing message cannot displace it. Opening one branch preserves the others’ unread counts and drafts.

Draft order is local and independent of message IDs. Reopening a draft leaves its priority unchanged. Sending or clearing it reveals the next most recent draft. Sample drafts disappear on reload. Android launcher drafts survive process restart. Message order follows local arrival order, independent of the displayed clock. Recalled, locally deleted, pre-join and suppressed messages are ineligible. Closed conversations supply no draft or unread destination.

The name shows `unread`, the total across all visible branches, including muted ones. `badgeUnread` omits muted branches. Hidden branches never contribute a count, draft indicator or destination. Android supports in-app alerts in the foreground. Push hints and periodic checks use the same background decision. Android compares the new posts with the pre-sync identifiers after the sealed inbox commit. It rechecks boot, elapsed time, expiry and cancellation before an exceptional alert. See the [delivery guide](PUSH.md).

## Code ownership

See the [cross-codebase review](CODE-REVIEW.md) for recent changes and test coverage. The offline demo and connected Kotlin client share the topic label rule in `commonMain/kotlin/messaging/client/TopicTitle.kt`. Visibility rules for the offline simulation belong to the common inbox. The connected client uses its own authenticated state and visibility projection.

For Apple platforms, `Connected.swift` hosts access, setup and inbox selection. `AppleConversation.swift` owns the topic view and export, `AppleAttachment.swift` owns media input and `AppleFiles.swift` owns the per-installation vault. The Linux Swift package includes the model, credential-independent timer rules and transport under `Sources/Relay`. XcodeGen includes the native views and Keychain integration from `Sources`.

In the relay, `storage.go` stages replacements in a private file in the same directory. File synchronization and close precede rename. Callers update live state only after success. Directory snapshots and other callers of `writePrivateJSON` also sync the parent directory. If this final sync fails, the name may already have changed. Inspect the on-disk generation before retrying. This is single-file persistence. Multiple files can still require reconciliation after power loss.

## Components and trust boundaries

The [managed contract](../protocol/MANAGED.md) describes the connected clients, distinct from the in-memory demos below. The JVM client and Compose UI use serialized writes. The Swift peer uses an actor. The connected browser uses Web Crypto and IndexedDB. These implementations interoperate at the wire layer. KMP shares the original model and its tests. The connected clients still duplicate application rules. Keep common fixtures and cross-language integration tests as a compatibility gate.

- `shared/src/commonMain` contains an in-memory Kotlin domain model. One Inbox object represents one profile. A direct chat requires an accepted request. A group has an owner. Invitations can be issued to the owner’s approved contacts. The invited person alone accepts or declines. Group membership never grants direct messaging rights. Each topic has a stable ID independent of its title. User-level state tracks drafts, unread markers, muted topics and local deletions.
- `shared/src/jsMain` exposes the Kotlin model to the browser. The plain JavaScript client renders the selected view and delegates mutations to Kotlin. It does not open a transport. The sample people and profiles are intentionally accessible to the test harness.
- `MobileSession` exposes a small native interface for profile selection, search, topic creation, per-topic mute, drafts and local text messages. The native sample inbox simulates only Alex. The browser has additional consent, group administration and message-management controls. Profile data is in memory.
- `relay` is a separate Go module. It handles ciphertext, admission records and delivery metadata. See [managed operations](../relay/OPERATIONS.md). See its [operating guide](../relay/README.md) and [protocol](../protocol/README.md).
- `scripts/people.cjs` runs in Node, outside the app. It creates a private test relay and forwards ordered synthetic actions between isolated Chromium contexts. The temporary per-recipient test keys are known to the runner. This does not implement MLS.
- `firmware/esp32p4` contains the host-tested portable mailbox index and integration brief for an ESP-IDF endpoint.

## Tooling

The verified development path uses Java 21, Node, npm, Python 3, Go 1.27.5 and Linux Chromium. Run the README commands first. The pinned Kotlin CLI builds the same common sources for JVM tests and Kotlin/JS. The CLI avoids requiring Android tooling for browser work. Gradle files define the native project. Use a recent JDK supported by Gradle and a JDK 17 toolchain for the Android target.

### Android

Use JDK 17, Android SDK 36, Build Tools 35.0.0 and the included Gradle wrapper. Set `ANDROID_HOME` to the SDK directory. The Android app consumes the JVM variant of the pure Kotlin core. The project property enables the optional Android app module.

```sh
# Install the Rust targets and NDK listed in docs/FOUNDATION.md first.
bash scripts/android-engine.sh
./gradlew -Pandroid :shared:jvmTest :androidApp:assembleDebug :androidApp:testDebugUnitTest :androidApp:lintDebug
```

The MLS launcher uses `org.example.messaging.preview.foundation`, API 26 or newer. Run the following in a terminal at the repository root with Bash, Go 1.26+ and OpenSSL.

```sh
scripts/mobile-relay.sh
```

The service listens on 127.0.0.1 port 8789. Its untracked operator credential and development spool live in `build/phone-delivery`. Keep that directory private and retain it between restarts. Clearing the build directory can lose connections. Do not start a second writer. Stop the foreground process with Ctrl-C when finished.

In another terminal use Android Platform Tools. Replace SERIAL with each test device's serial from the first command.

```sh
adb devices
adb -s SERIAL reverse tcp:8789 tcp:8789
adb -s SERIAL install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
adb -s SERIAL shell am start -n org.example.messaging.preview/messaging.android.MainActivity
```

Repeat for the second phone. Open the [quick start](USER-GUIDE.md#android-quick-start). Forwarding must be re-established after disconnects. Remove it with `adb -s SERIAL reverse --remove tcp:8789`. To test independently of a user's installation add `-PisolatedTest` to the Gradle invocation. This adds the package suffix `.qa`. Use pasted codes when both packages register the link scheme.

The launcher's Compose layout switches to a side-by-side inbox and conversation when at least 700 dp are available after insets and padding. The view model retains the selection and text during a size change. The Android Keystore protects the encrypted application file. Both variants require network permission. Plain HTTP is restricted to the loopback destination. The unexported sample activity and original lab only compile in debug builds.

For a reproducible three-installation test run

```sh
mkdir -p build/interop
(cd relay && go build -o ../build/interop/mobile-relay .)
SPRIGS_GO_TEST_RELAY="$PWD/build/interop/mobile-relay" ./gradlew :shared:jvmTest
```

### iOS and macOS

Follow the [engine setup](FOUNDATION.md#build-from-a-checkout) on an Apple Silicon Mac with JDK 17, Xcode, an iOS simulator SDK and XcodeGen. Run `scripts/apple-build.sh ios` or `scripts/apple-build.sh macos` from the repository root. These generate the Xcode project and build unsigned debug apps. For interactive testing, open the generated `iosApp/MessengerFoundation.xcodeproj` and choose the Messenger or MessengerMac scheme. Select a simulator or This Mac. Use your own identifiers and signing configuration for physical devices.

Both targets use `iosApp/Sources` and the same SwiftUI connected inbox, topic selector and composer. The original sample remains in source. The iOS deployment target is 17.0 and the Mac target is 14.0. The Xcode build phase runs the Gradle wrapper to build the static MessagingCore framework. The new Keychain-backed store and adaptive navigation require validation with signed Apple builds. The Swift harness exercises group handling, media and manual enrollment. Desktop commands, Apple hidden items and background delivery remain future work.

The workflow in `.github/workflows/native.yml` defines Android, iOS Simulator and macOS build checks. The macOS job also runs the shared scenarios on Kotlin/Native for the runner architecture. It requires a macOS runner. See the [platform plan](PLATFORMS.md) and [verification record](TESTING.md) for what has actually run.

## Two-device relay test

This earlier [pair protocol](../protocol/PAIR.md) runs separately from the launcher. Android uses a non-exported debug sample activity for the automated UI checks. The SwiftUI debug source still includes the manual lab. A physical iPhone cannot reach the host over loopback. Keep the listener private.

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

## Relay administration

Start with the [iPhone and dashboard guide](ADMINISTRATION.md) and [authentication protocol](../protocol/MANAGED.md#dashboard-authentication). The Go service separates account and session state (`relay/console.go`), WebAuthn (`console_passkey.go`), hostname selection (`console_site.go`), SSH pairing (`console_phone.go`) and optional corporate login (`console_oidc.go`). The shared administration UI lives in `relay/ui/admin*.js`. Run the [passkey and deployment checks](TESTING.md#administrator-passkeys-and-iphone-layouts) after changes.

## Browser

The connected inbox is embedded in the Go binary under `relay/ui`. Use the [operator guide](../relay/OPERATIONS.md) to start it. The remainder of this section covers the separate offline demo.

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

Change `PRODUCT_NAME` in `shared/src/commonMain/kotlin/messaging/Prototype.kt`, run `python3 scripts/brand.py`, rebuild, and commit the generated Android and Apple labels. The offline demo reads the Kotlin value. The generator updates the managed client and operator page titles and copies the shared icon. Keep protocol labels stable for compatibility. Names allow letters, spaces, numbers and hyphens. The example package identifiers are placeholders. Pick stable production IDs before distributing the first signed build. Repository and documentation titles can change independently.

Use semantic keys in `web/strings.js`, Android values folders and iOS Localizable.strings. Test English and German after changes. Browser language follows the browser initially and the globe toggles UI text. Content supplied by users is never translated. Extend the locale selector, pluralization and bidirectional layout checks before adding more locales. Localize the accessibility labels as well.

## Production data model

Replace mutable sample storage with a transactional, encrypted per-profile database. Bind an authenticated actor, profile, chat ID, membership generation and event ID on each mutation. A group invitation must have its own single-use ID and signed validity. Bind a direct request to a distinct direct chat. Use an MLS epoch boundary for new members, even when old packets arrive late. Persist consumed IDs with state and the outbox atomically. Never infer admission from the arrival sequence alone. Keep media keys out of unprotected caches. See pages 12–17 of the [design](Design.pdf).
