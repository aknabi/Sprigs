#!/usr/bin/env bash
# Development only. Connect each test device using adb reverse tcp:8789 tcp:8789.
set -euo pipefail
cd "$(dirname "$0")/.."
umask 077
dir="$PWD/build/phone-delivery"
mkdir -p "$dir" build/interop
(cd relay && go build -o ../build/interop/mobile-relay .)
if [[ ! -e "$dir/operator" ]]; then
    (set -o noclobber; openssl rand -hex 32 > "$dir/operator")
fi
export RELAY_ADMIN
RELAY_ADMIN=$(< "$dir/operator")
exec build/interop/mobile-relay -listen 127.0.0.1:8789 -managed -registration open,trusted -data "$dir/spool"
