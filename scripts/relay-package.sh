#!/usr/bin/env bash
# Build the precompiled Go image without external container registry access.
set -euo pipefail
cd "$(dirname "$0")/.."
bash scripts/relay-build.sh
dest="$PWD/build/relay-image"
mkdir -p "$dest/data"
cp build/bin/relay-linux-amd64 "$dest/relay"
cp relay/Dockerfile.binary "$dest/Dockerfile"
# The scratch image needs public trust anchors for outbound SMTP and OIDC.
cat /usr/share/ca-certificates/mozilla/*.crt > "$dest/ca-certificates.crt"
docker build --network=none -t local-messaging-relay:alpha "$dest"
docker save local-messaging-relay:alpha | gzip > build/relay-linux-amd64-image.tar.gz
