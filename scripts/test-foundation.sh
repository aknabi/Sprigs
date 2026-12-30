#!/usr/bin/env bash
# Linux host verification. Requires Rust, JDK, Kotlin, Swift, Go, Node, Chromium
# and wasm-bindgen-cli matching engine/Cargo.lock.
set -euo pipefail
cd "$(dirname "$0")/.."
dest="$PWD/build/foundation"
mkdir -p "$dest"
export LD_LIBRARY_PATH="$PWD/engine/target/debug:$dest:${LD_LIBRARY_PATH:-}"
(
 cd engine
 cargo test --locked
 cargo build --locked
 CARGO_PROFILE_DEV_DEBUG=0 cargo build --locked --target wasm32-unknown-unknown
 wasm-bindgen target/wasm32-unknown-unknown/debug/sprigs_engine.wasm --target web --out-dir "$dest/browser"
)
bash scripts/build-engine.sh
python3 scripts/engine-licenses.py
(cd relay && CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o "$dest/relay" .)
cc -Wall -Werror -fPIC -shared -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" engine/bindings/jni.c \
  -Lengine/target/debug -lsprigs_engine -o "$dest/libsprigs_jni.so"
node_modules/kotlin-compiler/bin/kotlinc engine/bindings/Engine.kt scripts/interop/v4/Driver.kt -include-runtime -d "$dest/jvm.jar"
swiftc -Iengine/bindings -Lengine/target/debug engine/bindings/Engine.swift scripts/interop/v4/main.swift -o "$dest/apple"
node scripts/foundation.cjs
export SPRIGS_GO_TEST_RELAY="$dest/relay" SPRIGS_MLS_TEST=1
export SPRIGS_MLS_BROWSER="$PWD/scripts/interop/v4/inbox.cjs"
swift build --package-path iosApp --scratch-path "$dest/swift-build" -j 4 \
  -Xswiftc -I"$PWD/engine/bindings" -Xlinker -L"$PWD/engine/target/debug"
export SPRIGS_SWIFT_PEER="$dest/swift-build/debug/ApplePeer"
./gradlew :shared:jvmTest --tests messaging.client.FoundationTest --tests messaging.client.MessengerTest.appleConnectedModel
TEST_RELAY="$dest/relay" node scripts/connected.cjs --mls
TEST_RELAY="$dest/relay" node scripts/sending.cjs --mls
