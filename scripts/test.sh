#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
node_modules/kotlin-compiler/bin/kotlinc shared/src/commonMain/kotlin shared/src/jvmTest/kotlin -include-runtime -d build/tests.jar
java -jar build/tests.jar
