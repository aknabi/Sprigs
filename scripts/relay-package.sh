#!/usr/bin/env bash
# Build the precompiled Go image without external container registry access.
set -euo pipefail
cd "$(dirname "$0")/.."
python3 scripts/licenses.py
bash scripts/relay-build.sh
dest="$PWD/build/relay-image"
mkdir -p "$dest/data"
cp build/bin/relay-linux-amd64 "$dest/relay"
cp relay/ui/legal/credits.txt "$dest/credits.txt"
cp relay/Dockerfile.binary "$dest/Dockerfile"
# The scratch image needs public trust anchors for outbound SMTP and OIDC.
export LC_ALL=C
cat /usr/share/ca-certificates/mozilla/*.crt > "$dest/ca-certificates.crt"
# Keep these public files readable even when the packaging host uses umask 077.
chmod 0644 "$dest/ca-certificates.crt" "$dest/credits.txt"
# Keep the release image consistent with the MPL source offer in its credits.
# Recheck attribution on trust-store changes. Never roll back trusted roots.
if ! (cd "$dest" && sha256sum -c ../../LICENSES/container-ca.sha256); then
    echo "Review the new Mozilla bundle and record its package version and source. See docs/DEPENDENCIES.md." >&2
    exit 1
fi
docker build --network=none -t local-messaging-relay:alpha "$dest"
docker save local-messaging-relay:alpha | gzip > build/relay-linux-amd64-image.tar.gz
