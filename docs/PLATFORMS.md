# Sprigs platform plan

## Recommendation

Keep the six clients in one repository. Share messaging rules in Kotlin Multiplatform (KMP) and release in stages. **iOS and Android come first.** Maintain the web demo while building mobile. Prepare macOS from the same SwiftUI views, then test it as the first linked desktop device. Windows and Linux can use the browser while demand for native desktop features becomes clear.

| Platform | Presentation | Current state | Next gate |
| --- | --- | --- | --- |
| Android | Jetpack Compose and Material 3 Adaptive | Connected Android alpha with persistent profile, local Go relay, private requests, topics and groups | Verify on a phone and a physical foldable |
| iOS | SwiftUI and NavigationSplitView | SwiftUI source, framework targets and Swift relay client tested on Linux | Build on macOS and test an iPhone |
| macOS | The Apple SwiftUI sources with Mac-specific layout and commands | Separate Xcode target, Kotlin targets for Apple silicon and Intel | Verify a Mac build, keyboard navigation, lock and device revocation |
| Web | HTML, CSS and Web Crypto | Connected standalone inbox, scoped Android link and a separate offline Kotlin/JS simulation | Review origin security, client updates and browser device keys |
| Windows and Linux | Browser initially, optionally a common Compose Multiplatform desktop app on the JVM | No desktop app packaged | Validate installer, update, key storage, notification and accessibility requirements on each OS |

The connected browser has an independent profile. An optional Android grant covers future text in a single direct topic for 24 hours. The [two-device test](../protocol/PAIR.md) exchanges encrypted sample messages over loopback. Private use is unsafe at this stage. The current Go relay and the proposed ESP32-P4 firmware have separate build and security requirements.

## What to share

- **Common Kotlin** owns contacts and invitation rules, group membership, topic history, drafts, unread selection and message operations. Use one suite of representative conversations for every client. Keep shared protocol validation and retry rules here as delivery is implemented.
- **Apple** shares SwiftUI source across iPhone, iPad and Mac. Keep the system sidebar and adaptive navigation, with compact navigation on a phone and keyboard, menu and window behavior on a Mac. SwiftUI handles many layout changes. Test focus, resizing and accessibility explicitly.
- **Android** uses Compose and window information. Changing the number of visible panes preserves the selected person, topic and unfinished reply. A wide-window test cannot prove a device hinge will leave the controls usable.
- **Web** keeps accessible browser-native controls and the existing sidebar. Kotlin/JS runs the offline demo. The connected client currently implements the shared wire contract separately. The site can continue independently of mobile release dates.
- **Platform adapters** must handle device credentials, protected key storage, biometric prompts, local encrypted storage, background execution, push, file access and media capture. Verify library support for each target before relying on an encryption or persistence dependency. The shared core should see opaque key references when the platform supports them.

## Release sequence

1. **Validate the phone apps.** Build iOS and Android in CI. Connect two test phones through a single-use invitation. Exercise consent, topic delivery, offline retry, app restart and protected storage with a reviewed encryption library. Keep the sample build isolated.
2. **Link a second device.** Give the Mac an independent device key. The phone must verify and authorize it. Explicitly decide which prior history, if any, the new device can receive. Demonstrate revocation, key rotation and that a revoked device cannot decrypt subsequent messages. Test that hidden chats produce no badge, alert, search result or preview on another device. Keep drafts local until a secure synchronization policy exists.
3. **Support a linked browser.** Reuse the enrollment and revocation tests. Treat delivery of new browser code, storage eviction, origin compromise and a lost session as separate risks. Defer real browser access if the required guarantees cannot be met.
4. **Evaluate native Windows and Linux together.** Build a shared Compose desktop interface only if users need features such as offline startup, OS keyring integration or desktop notifications beyond what the browser provides. Budget separate packaging, signing, updates and tests.

The first release can stay phone-only even when the Mac build compiles. The main cost of adding a device is managing its trust, local data and notifications throughout its lifetime.

See the [build instructions](ENGINEERING.md), [implementation plan](PLAN.md) and [verification record](TESTING.md).
