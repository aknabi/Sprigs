#!/usr/bin/env bash
# Called by deploy-smoke.sh inside a disposable HTTPS project only.
set -euo pipefail
[[ $COMPOSE_PROJECT_NAME =~ ^sprigstest[0-9a-f]{12}tls$ && $SPRIGS_HTTPS_BIND == 127.0.0.1:* ]]
root=$1
export CURL_CA_BUNDLE=$2
image="sprigs-relay:$COMPOSE_PROJECT_NAME"
dc(){ docker compose -f compose.yaml -f compose.https.yaml "$@"; }
before=$(docker inspect --format '{{.Image}}' "$(dc ps -q relay)")
docker tag "$before" "$image"
cp compose.yaml compose.original
cleanup(){
    mv compose.original compose.yaml
    docker image rm "$image" "$image-previous" >/dev/null 2>&1 || true
}
trap cleanup EXIT
sed -i "s|^    image: .*|    image: $image|" compose.yaml
[[ $(dc config --images) == "$image" ]]
touch .sprigs-deployment
mkdir actions
cp "$root/deploy/actions/receive" actions/
sed "s/^COPY --chmod=0555 relay /COPY relay /" "$root/relay/Dockerfile.binary" >actions/Dockerfile.binary
echo chat.example.test >actions/hostname
receive(){ SSH_ORIGINAL_COMMAND="$1" bash actions/receive; }
receive check
if receive 'echo unexpected'; then exit 1; fi
revision=1234567890123456789012345678901234567890
credits="$root/relay/ui/legal/credits.txt"
upload(){
    local size digest notices
    size=$(stat -c %s "$1")
    digest=$(sha256sum "$1" | cut -d' ' -f1)
    notices=$(sha256sum "$credits" | cut -d' ' -f1)
    cat "$1" "$credits" | receive "deploy $2 $size $digest $notices"
}
touch actions/paused
if receive check; then exit 1; fi
rm actions/paused
bad=$(printf '%064d' 0)
if printf 'bad' | receive "deploy $revision 3 $bad $bad"; then exit 1; fi
[[ $(docker inspect --format '{{.Image}}' "$(dc ps -q relay)") == "$before" ]]
upload "$root/build/compose-test/relay" "$revision"
[[ $(cat actions/current) == "$revision" ]]
compgen -G 'actions/backups/daily-*.gpg' >/dev/null
good=$(docker inspect --format '{{.Image}}' "$(dc ps -q relay)")
[[ $good != "$before" ]]
echo 'PASS restricted deployment, pause, digest rejection, backup and HTTPS update'
# An invalid executable must never become the recorded release.
printf 'invalid executable' >broken
if upload broken "${revision/1/2}"; then exit 1; fi
[[ $(cat actions/current) == "$revision" ]]
[[ $(docker inspect --format '{{.Image}}' "$(dc ps -q relay)") == "$good" ]]
[[ $(dc exec -T relay /relay probe) == running ]]
echo 'PASS failed replacement rolls back to the running image'
