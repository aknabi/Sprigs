#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build/firmware
src=firmware/esp32p4
cc -std=c11 -Wall -Wextra -Werror -pedantic -I "$src/components/mailbox/include" \
    "$src/components/mailbox/mailbox.c" "$src/test/host.c" -o build/firmware/host
build/firmware/host
