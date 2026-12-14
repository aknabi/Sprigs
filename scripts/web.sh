#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
kotlindir="$PWD/node_modules/kotlin-compiler"
mkdir -p build/{klib,web}
common=(-libraries "$kotlindir/lib/kotlin-stdlib-js.klib" -ir-output-name messaging)
"$kotlindir/bin/kotlinc-js" "${common[@]}" -Xir-produce-klib-file -ir-output-dir "$PWD/build/klib" shared/src/commonMain/kotlin shared/src/jsMain/kotlin
"$kotlindir/bin/kotlinc-js" "${common[@]}" -Xir-produce-js -Xir-dce -Xinclude="$PWD/build/klib/messaging.klib" -ir-output-dir "$PWD/build/web"
cp -R web/. build/web/
cp -R relay/ui/legal build/web/
