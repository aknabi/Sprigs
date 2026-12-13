#!/usr/bin/env bash
# Requires the local dev image and a free loopback port. A random admin token
# and a disposable private volume live for the duration of this test.
set -euo pipefail
cd "$(dirname "$0")/.."
export RELAY_ADMIN=$(python3 -c 'import secrets;print(secrets.token_hex(32))')
instance=$(docker run --rm -d -e RELAY_ADMIN -p 127.0.0.1::8787 "${IMAGE:-local-messaging-relay:dev}")
trap 'docker stop "$instance" >/dev/null' EXIT
export RELAY_URL="http://$(docker port "$instance" 8787/tcp | head -1)"
python3 protocol/check.py
