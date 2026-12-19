#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
# Release binaries embed the browser at compile time. Build it from the same revision.
bash scripts/build-engine.sh
cd relay
mkdir -p ../build/bin
for target in linux/amd64 linux/arm64 linux/arm darwin/arm64 darwin/amd64; do
    echo "$target"
    CGO_ENABLED=0 GOARM=7 GOOS=${target%/*} GOARCH=${target#*/} go build -ldflags="-s -w" -o "../build/bin/relay-${target%/*}-${target#*/}" .
done
