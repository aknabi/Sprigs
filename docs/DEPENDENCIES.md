# Sprigs · Third-party software and credits

[Rust engine inventory](../LICENSES/third-party/Foundation.txt) · [Go SQLite notices](../LICENSES/third-party/Go-SQLite.txt). The check covers Cargo.toml, Cargo.lock, go.mod, go.sum and both inventories. OpenMLS is MIT licensed. The bundled HPKE Rust components are unmodified MPL-2.0 files. Keep their license and exact upstream source locations with binaries, provide the corresponding sources and re-review any modifications. The Rust graph is in addition to the Gradle graph. The SQLite driver and translated SQLite module run without cgo. Recheck both the Go and browser payload when building a combined image.

**0.4.0-alpha.1 · 16 December 2026**

Sprigs contributors license their own work under the [project terms](../LICENSING.md). Third-party licenses travel with their components. Keep [LICENSE](../LICENSE), [NOTICE](../NOTICE), the [license directory](../LICENSES/) and [bundled credits](../relay/ui/legal/credits.txt) with source distributions. When distributing binaries, include the applicable license texts and notices even if you rename the project or remove the settings screen.

The [optional Firebase graph](../LICENSES/android-firebase-runtime.txt) has 154 module versions and [116 external archives](../LICENSES/android-firebase-artifacts.sha256). Its Google Play services components have additional provider terms. Keep the default distribution Google messaging SDK free. Before distributing an optional Firebase APK, review the SDK agreements and supply variant-specific notices. The optional build was compiled for testing and is excluded from the downloadable APK. The Go gateway reuses the existing OAuth module and standard library.

Run `python3 scripts/engine-licenses.py` to compare active dependencies for all seven Rust targets with the reviewed inventory. This complements the manifest hash check. It cannot replace review of source terms.

## Finding the credits

- In Android, tap your initials and scroll to **Licenses and credits**. The text is bundled in the app.
- In the browser inbox, open **Settings**. In the relay console, open **System**. Choose **Licenses and credits**. The local relay serves the text at `/ui/legal/credits.txt` without fetching anything from Sprigs or another website. The standalone demo ships a copy under `legal/`.
- The Go executables embed the same file. The Linux image also includes `/usr/share/licenses/sprigs/credits.txt`. The iOS and Mac projects include a local resource and an information button. Verify both on Apple hardware before release.

## What was reviewed

### Android and Kotlin

The [Android inventory](../LICENSES/android-runtime.txt) records 104 unique module versions for each of the debug and release runtime graphs. This includes platforms, aliases and metadata. The [archive manifest](../LICENSES/android-artifacts.sha256) identifies the 70 external AAR and JAR inputs by SHA-256. The rest of the compiled app includes first-party code and platform tooling.

The default graph adds the Apache-2.0 UnifiedPush connector 3.3.6, Tink 1.24.0 and Protobuf Java 4.33.6 under its [BSD license](../LICENSES/third-party/Protobuf-LICENSE.txt). The other reviewed module declarations use Apache-2.0. They cover AndroidX, Compose, Material, Kotlin, kotlinx, Google libraries, JSpecify and ZXing. The review included parent POMs for ListenableFuture and ZXing Core, plus a search for embedded licenses and notices in the archives and their nested JARs. The shared [Apache text](../LICENSE) and [Kotlin notice](../LICENSES/third-party/Kotlin-NOTICE.txt) are included. Android simulation and test tools such as Robolectric are outside the runtime inventory.

### Go and Docker

The portable relay binaries use Go 1.27.5. The Go standard library, its included golang.org/x packages and the linked x/crypto v0.61.0, x/net v0.64.0, x/text v0.45.0, x/sys v0.51.0 and x/oauth2 v0.28.0 modules use the [Go BSD terms](../LICENSES/third-party/Go-BSD.txt). Keep the [Go patent grant](../LICENSES/third-party/Go-PATENTS.txt) too. The dependency list is in [go.mod](../relay/go.mod) with checksums in [go.sum](../relay/go.sum).

- The [administrator dependency inventory and notices](../LICENSES/third-party/Go-Admin.txt) include go-webauthn v0.18.2 and go-webauthn/x under BSD 3-Clause, the MIT-licensed QR encoder, and their linked dependencies under MIT, BSD or Apache 2.0. Preserve the complete notices in binary redistributions. The QR integration test can use the existing Android ZXing Core dependency.
- CoreOS go-oidc/v3 v3.15.0 uses Apache-2.0 with a [separate notice](../LICENSES/third-party/CoreOS-NOTICE.txt).
- go-jose/v4 v4.0.5 uses Apache-2.0. Its JSON package carries a separate [2012 BSD notice](../LICENSES/third-party/Go-JOSE-JSON.txt).

The deployment ZIP and the portable relay ZIP include the matching Mozilla files under `sources/mozilla/`. All 148 packaged PEM certificates matched source entries. The packaged Linux amd64 image contains Mozilla trust anchors converted to PEM by Debian ca-certificates 20250419+deb13u1. Keep the [MPL 2.0 terms](../LICENSES/third-party/MPL-2.0.txt) and access to the matching [Mozilla data](https://sources.debian.org/src/ca-certificates/20250419%2Bdeb13u1/mozilla/) and [package sources](https://snapshot.debian.org/package/ca-certificates/20250419%2Bdeb13u1/). If the sources move, provide another working source location. The scratch image omits the conversion scripts. Changes to the covered source remain subject to MPL 2.0.

The offline image script checks the exact [PEM bundle](../LICENSES/container-ca.sha256). On changes, review the new package version, data and source location, update the credits and record the SHA-256 of the concatenated files in C locale. Keep security updates current. The separate source [Dockerfile](../relay/Dockerfile) uses an Alpine builder. For that path record the builder digest, installed ca-certificates version, upstream data, patches and corresponding source links for the actual image before distribution.

### Web, design files and build tools

The browser inbox draws QR codes with qrcode-generator 2.0.4 (MIT) and reads them with the browser's own detector or jsQR 1.4.0 (Apache-2.0). Both are unmodified npm files in [`relay/ui/vendor`](../relay/ui/vendor/) with a [combined notice](../LICENSES/third-party/Browser-QR.txt). The relay serves them itself. No QR content leaves the browser.

DM Sans and Newsreader use SIL OFL 1.1. Both web distributions include their respective copyright and OFL files beside the fonts. Keep them there. Check reserved names and modification conditions before changing a font. The design PDF embeds subsets of Open Sans under Apache-2.0 and DejaVu Serif under the [Bitstream Vera terms](../LICENSES/third-party/DejaVu.txt). Send the applicable notices along when sharing the guide separately.

The Gradle 8.13 wrapper has its own license and [upstream notice](../LICENSES/third-party/Gradle-NOTICE.txt). The full Gradle distribution is downloaded separately. The npm lock lists Kotlin compiler 2.2.21, Playwright and Playwright Core 1.58.2 under Apache-2.0, with optional fsevents 2.3.2 under MIT. The demo contains compiled Kotlin/JS runtime code. The release archives omit the compiler, npm installations, browser executables, SDKs and build caches.

The Swift transport test on Linux uses Swift Crypto 3.12.3 and Swift ASN.1 1.3.1. The source package includes their [Crypto](../LICENSES/third-party/SwiftCrypto-NOTICE.txt) and [ASN.1](../LICENSES/third-party/SwiftASN1-NOTICE.txt) notices. A separate review of bundled BoringSSL, Fiat and other embedded code is needed before redistributing that test executable. The Apple apps use system frameworks. Review the final Apple archives, store terms, native runtime and any third-party SDKs on macOS. The ESP32-P4 sources contain the prototype mailbox. Check ESP-IDF, radio firmware and board-specific libraries before distributing a firmware image.

## Release checklist

1. Inspect direct, transitive and embedded dependencies, copied code, fonts, icons, test tools and generated files. Record exact sources, versions, modifications, applicable licenses and whether each is distributed. Check copyright, notice, patent, source availability, naming and store requirements. Hold any component with missing or incompatible terms until resolved or replaced.
2. Run the checks below from a clean checkout. Use the Android SDK, NDK, Go and Rust targets in the [build guide](FOUNDATION.md#build-from-a-checkout), including wasm-bindgen-cli. Build the JNI bridge with `bash scripts/android-engine.sh` first.

```sh
python3 scripts/licenses.py
./gradlew -Pandroid :androidApp:verifyRuntimeLicenses
npm ls --all --package-lock-only
(cd relay && go mod verify && go list -m all)
bash scripts/relay-build.sh
go version -m build/bin/relay-linux-amd64
```

3. If a reviewed input changed, inspect the difference before editing the [review manifest](../LICENSES/reviewed-inputs.sha256). For Android, compare both variants against the candidate reports in `androidApp/build/reports/license-review/`. Inspect upstream POMs, inherited terms, nested archive contents and licenses before updating either Android manifest. Record reviewed input hashes using `sha256sum`. Preserve upstream texts and update [component details](../LICENSES/third-party/components.txt) and generator sections when necessary.
4. Regenerate with `python3 scripts/licenses.py --write`, then rerun the checks. Open the credits in each app. Compare the packaged text to the source file, inspect linked binaries and verify any source offers. Include credits and indicate changes in forks.
5. The checks detect changes in the listed inputs and Android dependency graph. They cannot decide legal compatibility, identify every piece of copied code or certify a future build. Review each new release and seek legal review for unclear rights.

© 2026 Sprigs contributors · [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Code examples use Apache-2.0.
