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
- `MobileSession` exposes a small native interface for profile selection, existing threads, reading and sending sample texts. Native screens currently simulate only Alex. Profile data is in memory. Desktop and browser controls are ahead of mobile.
- `relay` is a separate Go module. It handles opaque bytes and mailbox tokens only. See its [operating guide](../relay/README.md) and [protocol](../protocol/README.md).
- `scripts/people.cjs` runs in Node, outside the app. It creates a private test relay and forwards ordered synthetic actions between isolated Chromium contexts. The temporary per-recipient test keys are known to the runner. This does not implement MLS.
- `firmware/esp32p4` is an implementation brief for a separate, limited endpoint.

## Tooling

The verified development path uses Java 21, Node, npm, Python 3, Go 1.27.5 and Linux Chromium. Run the README commands first. The pinned Kotlin CLI builds the same common sources for JVM tests and Kotlin/JS. The CLI avoids requiring Android tooling for browser work. Gradle files define the native project. Use a recent JDK supported by Gradle and a JDK 17 toolchain for the Android target.

### Android

Start with Gradle 8.13, Android SDK 36 and a compatible Android Studio. Use `gradle -Pandroid :androidApp:assembleDebug` from the root. The optional module is enabled with the android property. The Compose starter uses the adaptive pane directive, with a window-aware contact list and row of topics. Move to the complete navigation scaffold in the design for production foldable handling. Validate resize continuity, process restoration and accessibility on physical hardware. This build path has not run in the current Linux workspace.

### iOS

Use macOS, Xcode, XcodeGen, Gradle and the iOS simulator SDK. Run `python3 scripts/brand.py`, then `cd iosApp && xcodegen generate`. Open Messenger.xcodeproj and build the Messenger target. Its prebuild phase invokes the shared framework Gradle task. Xcode must have Gradle and Java on its PATH. Configure your own identifiers and signing before hardware builds. Check the generated Swift interface against the pinned Kotlin version. This has not been compiled on macOS.

### Browser

The sidebar groups direct chats under People and group chats under Groups. Requests appear above both. The sidebar and header use the same selection rules. The explicit Main row and topic rows always select their own branch. The disclosure arrow expands the list without marking messages as read. Below 741 CSS pixels the same navigation opens as a drawer. The conversation behind it is inert. Search matches visible names and branch titles in the active profile. Each action targets the selected chat ID and branch ID, including when several names are expanded.

The static site in `build/web` contains the compiled core and presentation files. Serve only this directory over localhost or HTTPS. Browser source in `web` has no runtime package downloads, analytics, local persistence or real delivery. Keep test tools separate from a real build. The current content security policy deliberately blocks network requests from scripts. A real linked client needs an account-bound device key, audited crypto bindings and explicit origin and update protections.

### Visual design and readability

The browser uses warm ivory surfaces, espresso for sent messages and orange for selected actions. The topic title, bold row and edge marker indicate the active conversation. Message direction also has a fixed position. Keep the 16 px message size, allow zoom and check both foreground and background colors when changing the CSS variables in `web/style.css`.

The browser serves DM Sans for text and Newsreader for display type from `web/fonts`. The unmodified Latin and extended Latin WOFF2 assets come from Fontsource variable packages version 5.3.1. Preserve both SIL Open Font License files when redistributing them. Other scripts use system fallbacks. Native screens use platform-scaled text, serif headings and separate light and dark colors. Verify text size, contrast, controls and increased contrast settings on each OS.

## Branding and languages

The sidebar and browser tab share `web/mark.svg`. The iPhone Home Screen uses an opaque PNG with space for rounded corners. After changing the vector, regenerate this asset from the project root using Inkscape.

```sh
inkscape web/mark.svg --export-area=-7:-7:47:47 --export-width=180 --export-height=180 --export-background=#f3f0e9 --export-background-opacity=1 --export-filename=web/apple-touch-icon.png
```

Change `PRODUCT_NAME` in `shared/src/commonMain/kotlin/messaging/Prototype.kt`, run `python3 scripts/brand.py`, rebuild, and commit the generated Android and iOS labels. Browser branding reads the Kotlin value. Names allow letters, spaces, numbers and hyphens. The example package identifiers are placeholders. Pick stable production IDs before distributing the first signed build. Repository and documentation titles can change independently.

Use semantic keys in `web/strings.js`, Android values folders and iOS Localizable.strings. Test English and German after changes. Browser language follows the browser initially and the globe toggles UI text. Content supplied by users is never translated. Extend the locale selector, pluralization and bidirectional layout checks before adding more locales. Localize the accessibility labels as well.

## Production data model

Replace mutable sample storage with a transactional, encrypted per-profile database. Bind an authenticated actor, profile, chat ID, membership generation and event ID on each mutation. A group invitation must have its own single-use ID and signed validity. Bind a direct request to a distinct direct chat. Use an MLS epoch boundary for new members, even when old packets arrive late. Persist consumed IDs with state and the outbox atomically. Never infer admission from the arrival sequence alone. Keep media keys out of unprotected caches. See pages 12–17 of the [design](Design.pdf).
