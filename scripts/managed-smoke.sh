#!/usr/bin/env bash
# Disposable TLS endpoint and throwaway identity. No credentials in the image.
set -euo pipefail
export RELAY_ADMIN=$(openssl rand -hex 32)
temp=$(mktemp -d)
instance=
finish(){
    if [[ -n "$instance" ]]; then docker stop "$instance" >/dev/null; fi
    rm -f "$temp/server.crt" "$temp/server.key" "$temp/nonce"
    rmdir "$temp"
}
trap finish EXIT
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes \
  -subj '/CN=localhost' -addext 'subjectAltName=IP:127.0.0.1' -days 1 \
  -keyout "$temp/server.key" -out "$temp/server.crt" 2>/dev/null
# Only the container and the creating user can traverse the temporary directory.
chmod 644 "$temp/server.key" "$temp/server.crt"
instance=$(docker run --rm -d -e RELAY_ADMIN -p 127.0.0.1::8787 \
    -v "$temp/server.crt:/cert:ro" -v "$temp/server.key:/key:ro" \
    local-messaging-relay:alpha -managed -registration invite -cert /cert -key /key)
origin="https://$(docker port "$instance" 8787/tcp |head -1)"
curl --retry-connrefused --retry 5 --silent --show-error --fail --cacert "$temp/server.crt" \
    -H 'Content-Type: application/json' --data '{}' "$origin/v3/nonce" > "$temp/nonce"
grep -q '"methods":\["invite"\]' "$temp/nonce"
curl -fsS --cacert "$temp/server.crt" "$origin/v3/capabilities" | grep -q '"chat":"same-relay"'
for route in ui/ ui/admin.html ui/inbox.js ui/wake-worker.js ui/mail.js ui/notifications.js ui/manifest.webmanifest; do
    curl -fsS --cacert "$temp/server.crt" "$origin/$route" -o /dev/null
done
curl -fsS --cacert "$temp/server.crt" "$origin/ui/legal/credits.txt" | cmp - relay/ui/legal/credits.txt
echo 'PASS isolated TLS container, invitation-only enrollment and both web interfaces'
