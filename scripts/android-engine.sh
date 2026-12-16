#!/usr/bin/env bash
# Build the JNI bridge for Android API 26+ with the official NDK.
set -eu
cd "$(dirname "$0")/.."
ndk=${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to an installed Android NDK}
case $(uname -s) in
  Darwin) host=darwin-x86_64;;
  Linux) host=linux-x86_64;;
  *) exit 1;;
esac
for target in aarch64-linux-android x86_64-linux-android; do
  abi=arm64-v8a
  if [[ $target == x86_64* ]]; then abi=x86_64; fi
  dest="$PWD/build/foundation/jni/$abi"
  mkdir -p "$dest"
  (cd engine && cargo rustc --release --locked --target "$target" --lib --crate-type staticlib)
  "$ndk/toolchains/llvm/prebuilt/$host/bin/${target}26-clang" -shared -fPIC -Wall -Werror \
    -Wl,-z,max-page-size=16384,-z,defs,--exclude-libs,ALL -o "$dest/libsprigs_jni.so" \
    engine/bindings/jni.c "engine/target/$target/release/libsprigs_engine.a" -llog -ldl -lm -landroid
done
