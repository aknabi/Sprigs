#!/usr/bin/env bash
# Local, invitation-only starter for the prebuilt packages or a source checkout.
set -euo pipefail
umask 077
here=$(cd "$(dirname "$0")" && pwd)
case "$(uname -s)-$(uname -m)" in
  Darwin-arm64) target=darwin-arm64 ;;
  Darwin-x86_64) target=darwin-amd64 ;;
  Linux-aarch64|Linux-arm64) target=linux-arm64 ;;
  Linux-armv7l) target=linux-arm ;;
  Linux-x86_64) target=linux-amd64 ;;
  *) echo "Unsupported system. See OPERATIONS.md for source builds." >&2; exit 1 ;;
esac
relay="$here/bin/relay-$target"
if [[ ! -x "$relay" ]]; then relay="$here/../build/bin/relay-$target"; fi
if [[ ! -x "$relay" ]]; then
    echo "Missing executable relay-$target. From the repository root run bash scripts/relay-build.sh." >&2
    exit 1
fi
root=${SPRIGS_RELAY_HOME:-"$HOME/.sprigs/friends"}
printf 'Private operator file: %s/operator\n' "$root"
printf 'Open the console in your browser and paste the token from that file. Keep this terminal open. Stop with Ctrl+C.\n'
push=()
if [[ -n ${SPRIGS_PUSH_CONFIG:-} ]]; then push=(-push-config "$SPRIGS_PUSH_CONFIG"); fi
exec "$relay" "${push[@]}" -managed -name Friends -registration invite \
    -data "$root/data" -operator-file "$root/operator" \
    -listen 127.0.0.1:8790 -admin-listen 127.0.0.1:8791
