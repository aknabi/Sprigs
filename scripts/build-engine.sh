#!/usr/bin/env bash
# Build the browser module before embedding relay/ui in a Go binary.
set -euo pipefail
cd "$(dirname "$0")/.."
(cd engine && cargo build --locked --release --target wasm32-unknown-unknown)
wasm-bindgen engine/target/wasm32-unknown-unknown/release/sprigs_engine.wasm \
    --no-typescript --target web --out-dir relay/ui/engine
