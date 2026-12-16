#!/usr/bin/env bash
# Produce independent device, Apple Silicon simulator and Mac libraries.
set -euo pipefail
cd "$(dirname "$0")/.."
dest="$PWD/build/foundation/apple-libs"
mkdir -p "$dest/include"
cp engine/bindings/sprigs.h "$dest/include/"
sed '/link "sprigs_engine"/d' engine/bindings/module.modulemap >"$dest/include/module.modulemap"
args=()
for target in aarch64-apple-ios aarch64-apple-ios-sim aarch64-apple-darwin; do
  (cd engine && cargo rustc --release --locked --target "$target" --lib --crate-type staticlib)
  args+=(-library "$PWD/engine/target/$target/release/libsprigs_engine.a" -headers "$dest/include")
done
if [[ $(uname -s) == Darwin ]]; then
  stage="$(mktemp -d "$dest/stage.XXXXXXXX")"
  xcodebuild -create-xcframework "${args[@]}" -output "$stage/SprigsEngine.xcframework"
  if [[ -d "$dest/SprigsEngine.xcframework" ]]; then
    mv "$dest/SprigsEngine.xcframework" "$stage/previous.xcframework"
  fi
  mv "$stage/SprigsEngine.xcframework" "$dest/"

fi
