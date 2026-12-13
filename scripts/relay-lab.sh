#!/usr/bin/env bash
# Run from the repository root with Go, Python 3, JDK 17+ and npm ci installed.
set -euo pipefail
cd "$(dirname "$0")/.."
mode="${1:-check}"
mkdir -p build/interop
(cd relay && go build -o ../build/interop/relay .)
if [[ "$mode" = check || "$mode" = android ]]; then
    node_modules/kotlin-compiler/bin/kotlinc shared/src/jvmMain/kotlin/messaging/relay \
        scripts/interop/AndroidPeer.kt -include-runtime -d build/interop/android-peer.jar
    if [[ "$mode" = check ]]; then
        swift build --package-path iosApp --scratch-path "$PWD/build/interop/swift-build" -j 3
    fi
fi
exec python3 scripts/interop/lab.py "$mode"
