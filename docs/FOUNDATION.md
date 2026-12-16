# Sprigs 0.4.0-alpha.1 · Private test guide

Use invented accounts and messages. Keep 0.3.8 on its own host and data directory. This release intentionally starts with empty client stores and an empty relay. It has no production security sign-off.

## Try a conversation

1. Use a Foundation Android or Apple build, or a browser served by a relay built with the WebAssembly module. Use separate browser profiles for different people. Create a test profile on the same managed relay as your contact.
2. Connect normally, compare the complete safety codes over a second channel and approve on both devices. A shared group membership never approves a direct connection.
3. In a connected browser open the person's details and choose **Start MLS chat**, or choose **New MLS group** under Connect. On Android or Apple choose **New group**, enter a name, select approved people and enable **Use MLS (test)**. A single recipient creates a two-person conversation. The new chat has its own Main and topics. Earlier history stays in the original conversation.
4. On the other device select the invitation and choose **Join group**, including for a two-person test. Keep both clients online through enrollment. The owner approves membership by inviting each person. After joining, two members can keep talking with the owner's phone switched off.
5. Send an invented file up to 8 MiB. Interrupt the connection during upload, reconnect and select the identical file with the same type in the same conversation within 15 minutes. A different file starts over. For a hidden Android chat the upload key stays in memory during transfer, so a failed upload starts over. Recipients can retry a download. An expired file needs a fresh send.
6. Remove a member as owner. Check that the remaining participants can exchange a new message. A former member can keep anything they saw before removal. If **Delivery unconfirmed** appears, review the new membership and ask if the original arrived before deciding whether to resend.

**Keep the test profile disposable.** Creating or accepting an MLS chat disables account transfer for the profile. A copied checkpoint could reuse sending keys. Closing a chat does not re-enable export. There is no supported way to recover an MLS identity after losing the device. Hidden history, media keys and alert choices have no companion sync path. The browser does not implement Android's separate hidden PIN vault.

## What runs where

| Component | Available in this build | Limit |
| --- | --- | --- |
| Android and Chromium | New two-person and group conversations, replies, topics, moves, recalls, file chunks and retry checkpoints | Explicit selection, same relay, single device per participant |
| Swift | Connected model and optional SwiftUI controls. Three simulated users, owner absence, restart, removal and file delivery tested on Linux. | Verify the Xcode targets, Keychain, SQLite, UI and background delivery on Apple hardware. The test harness uses temporary files. |
| Go | SQLite mailboxes for existing and new delivery. One write fans out encrypted group packets. | One active process per local data directory. Operators can observe membership, sizes, timing and availability. |
| Existing clients | Ordinary private chats, federated groups, handles, notifications, admin and onboarding | Existing pair encryption lacks forward secrecy. Ordinary groups depend on owner forwarding. No automatic history conversion. |
| Shared engine | Device and route grants signed by a person key, version checks, MLS commits and versioned events | No public registry migration, cross-relay MLS, automatic failover, account recovery or companion enrollment UI. |

## Build from a checkout

Start with the toolchains in [Engineering](ENGINEERING.md). Use Rust 1.91 or compatible, Go 1.27.5, JDK 17, Android SDK, Swift, Node, Chromium and locked dependencies. The release browser module is generated locally before Go embeds it. A Go-only checkout still serves the ordinary browser.

```sh
npm ci
mkdir -p build
rustup target add wasm32-unknown-unknown
cargo install wasm-bindgen-cli --version 0.2.130 --locked
bash scripts/build-engine.sh
(cd relay && go build -o ../build/relay-04 .)
export RELAY_ADMIN="$(openssl rand -hex 32)"
build/relay-04 -managed -registration open -listen 127.0.0.1:8789 -data "$(mktemp -d)"
```

Open `http://127.0.0.1:8789/ui/` locally. Keep open registration confined to the loopback test. Use restricted admission and HTTPS on a real network. The browser requires a secure context. Build the module before running the [Docker packaging script](../scripts/deploy-package.sh) to include it in the image. Never point Compose at a 0.3 volume.

```sh
rustup target add aarch64-linux-android x86_64-linux-android
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.3.13750724"
bash scripts/android-engine.sh
./gradlew -Pandroid -PsprigsFoundation=true :androidApp:assembleDebug
```

The test APK has a separate application ID ending in `.foundation`. Choose the private service under delivery settings. Desktop loopback is local to the desktop. Use the existing Android forwarding instructions for an attached device. Builds without the native library omit the experimental controls.

```sh
rustup target add aarch64-apple-ios aarch64-apple-ios-sim aarch64-apple-darwin
SPRIGS_FOUNDATION=1 bash scripts/apple-build.sh ios
SPRIGS_FOUNDATION=1 bash scripts/apple-build.sh macos
```

On an Apple Silicon Mac with Xcode and XcodeGen, the optional build assembles an XCFramework under `build/foundation/apple-libs` and generates `MessengerFoundation.xcodeproj` from `iosApp/foundation.yml`. It links the library statically and uses separate app identifiers. Linux can cross-compile the static archives with `bash scripts/apple-engine.sh`. The host tests exercise the connected Swift model. They leave the native screens, signing and OS services unverified.

## Rehearse failure before a pilot

Run `bash scripts/test-foundation.sh` on Linux with the development dependencies installed, JAVA_HOME set and the WebAssembly target available. Set CHROMIUM if Chromium is outside /usr/bin. Run `(cd relay && go test -race -count=1 ./...)` separately. Use the [test record](TESTING.md) to compare expected results.

1. Keep a clean copy of the test profiles and closed relay for diagnosis. Never operate two live copies. Restore an entire relay only on a separate network with synthetic keys. A restored older snapshot can have stale membership and acknowledgments.
2. Interrupt enrollment, writes, reads, uploads and acknowledgments. Check the recipient sees one copy after reconnecting and the sender never silently changes recipients. If a necessary commit expired, create a fresh invitation and verify both devices. Do not copy the sender's state.
3. Repeat with hidden chats, no timer and a short timer followed by emergency cancellation. Check notification history, search, backups, logs and companion devices. Reject a release that leaks content.
4. Require independent cryptographic and storage review, physical Apple and Android tests, recovery after owner loss and explicit cross-service authorization before wider rollout.

See the [protocol contract](../protocol/FOUNDATION.md), [white paper](papers/foundation.html) and [offline license notices](../relay/ui/legal/credits.txt).
