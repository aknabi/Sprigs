#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
node scripts/chat-rules.mjs
compiler="$PWD/node_modules/kotlin-compiler"
sources=(shared/src/commonMain/kotlin shared/src/commonTest/kotlin/Suite.kt scripts/RunScenarios.kt)
mkdir -p build
"$compiler/bin/kotlinc" "${sources[@]}" -include-runtime -d build/tests.jar
java -jar build/tests.jar

# Execute the same Kotlin code with the browser compiler and JS runtime.
mkdir -p build/test-klib build/test-js
common=(-libraries "$compiler/lib/kotlin-stdlib-js.klib" -ir-output-name scenarios)
"$compiler/bin/kotlinc-js" "${common[@]}" -Xir-produce-klib-file -ir-output-dir "$PWD/build/test-klib" "${sources[@]}"
"$compiler/bin/kotlinc-js" "${common[@]}" -Xir-produce-js -Xir-dce -Xinclude="$PWD/build/test-klib/scenarios.klib" -ir-output-dir "$PWD/build/test-js" -main call
node build/test-js/scenarios.js
