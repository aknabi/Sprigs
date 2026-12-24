#!/usr/bin/env bash
# Isolated deployment lifecycle. Never run against an operator volume.
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD
umask 077
stage=$(mktemp -d)
base=sprigstest$(openssl rand -hex 6)
export SPRIGS_ADMIN_PORT=${TEST_ADMIN_PORT:-19391} SPRIGS_CLIENT_PORT=${TEST_CLIENT_PORT:-19390}
export SPRIGS_HTTPS_BIND="127.0.0.1:${TEST_TLS_PORT:-19443}"
export SCREEN_DIR=${SCREEN_DIR:-"$root/build/deployment/screens"}
export SPRIGS_BACKUP_KEY="$stage/offline.key" SPRIGS_BACKUPS="$stage/backups"
mkdir -p "$SCREEN_DIR"
if [[ ${1:-} == --package ]]; then
    unzip -q build/deployment/Sprigs-Deploy.zip -d "$stage"
    cd "$stage/Sprigs-Deploy"
    [[ ! -e .mode && ! -e backup.key && ! -d backups ]]
    [[ -z $(find integrations -type f ! -name .gitkeep) ]]
    sha256sum -c relay.sha256
else
    mkdir -p "$stage/test/integrations"
    cp deploy/{sprigs,compose.yaml,compose.https.yaml,backup.py} scripts/relay-backup.py "$stage/test"
    cd "$stage/test"
fi
function clean_project(){
    docker compose -p "$base$1" -f compose.yaml down -v --remove-orphans >/dev/null
}
function cleanup(){
    clean_project basic
    clean_project restore
    clean_project tls
    clean_project recovered
    clean_project mobile
    python3 -c 'import shutil,sys;shutil.rmtree(sys.argv[1])' "$stage"
}
trap cleanup EXIT
export COMPOSE_PROJECT_NAME="${base}basic"
bash sprigs start
# Exercise the deployed filesystem permissions without contacting a public CA.
CGO_ENABLED=0 GOOS=linux go build -o "$stage/check-image" "$root/scripts/check-relay-image.go"
chmod 0555 "$stage/check-image"
docker compose -f compose.yaml run --rm --no-deps -T \
  -v "$stage/check-image:/check-image:ro" --entrypoint /check-image relay
# No public data before setup. A guess cannot claim the installation.
[[ $(curl --noproxy '*' -s -o /dev/null -w '%{http_code}' -X POST "http://127.0.0.1:$SPRIGS_ADMIN_PORT/v3/admin") == 403 ]]
if curl --noproxy '*' --max-time 2 -sf "http://127.0.0.1:$SPRIGS_CLIENT_PORT/v3/capabilities"; then exit 1;fi
function wizard(){
  bash sprigs token | node "$root/scripts/deploy-ui.cjs" "$@"
}
wizard
curl --noproxy '*' -fsS "http://127.0.0.1:$SPRIGS_CLIENT_PORT/v3/capabilities" | grep -q same-relay
[[ $(curl --noproxy '*' -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:$SPRIGS_CLIENT_PORT/admin") == 404 ]]
before=$(bash sprigs token)
if [[ -f relay.tar.gz ]]; then
  bash sprigs update
  [[ $before == "$(bash sprigs token)" ]]
  echo "PASS packaged image load and update"
fi
bash sprigs stop
bash sprigs start
[[ $before == "$(bash sprigs token)" ]]
wizard --restored
bash sprigs backup
archive=("$SPRIGS_BACKUPS"/sprigs*.gpg)
bash sprigs verify "${archive[0]}"
bash sprigs backup --daily
compgen -G "$SPRIGS_BACKUPS/daily-sprigs-*.gpg" >/dev/null
if bash sprigs restore "${archive[0]}" 2>"$stage/error"; then exit 1;fi
grep -q 'Refusing to overwrite' "$stage/error"
bash sprigs stop
export COMPOSE_PROJECT_NAME="${base}restore"
bash sprigs restore "${archive[0]}"
bash sprigs start
[[ $before == "$(bash sprigs token)" ]]
wizard --restored
bash sprigs stop
echo "PASS encrypted offline restore into a fresh volume, existing volume protected"
export COMPOSE_PROJECT_NAME="${base}tls"
if [[ -f relay.tar.gz ]]; then
  mkdir "$stage/public"
  cp sprigs compose*.yaml relay.tar.gz relay.sha256 "$stage/public"
else
  mkdir -p "$stage/public/integrations"
  cp sprigs compose*.yaml "$stage/public"
fi
cp backup.py relay-backup.py "$stage/public"
cd "$stage/public"
bash sprigs start --https
# Test the real TLS listener using the ACME cache format and a private test
# certificate. This needs no real name, DNS lookup, or certificate authority.
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes \
  -subj '/CN=chat.example.test' -addext 'subjectAltName=DNS:chat.example.test,DNS:manage.example.test' -days 180 \
  -keyout "$stage/key" -out "$stage/cert" 2>/dev/null
mkdir "$stage/certificates"
cat "$stage/key" "$stage/cert" >"$stage/certificates/chat.example.test"
cp "$stage/certificates/chat.example.test" "$stage/certificates/manage.example.test"
cid=$(docker compose -f compose.yaml -f compose.https.yaml ps -q relay)
tar -C "$stage" --owner=65532 --group=65532 -cf - certificates | docker cp -a - "$cid:/data"
if printf 'Cedar House\nchat.example.test\nmanage.example.test\nAlex\nNO\n' | bash sprigs phone > "$stage/decline" 2>&1;then exit 1;fi
grep -q cancelled "$stage/decline"
wizard --https
printf 'manage.example.test\nAlex\nACCEPT\n' | bash sprigs phone > "$stage/link"
grep -q 'https://manage.example.test/ui/admin.html#join=' "$stage/link"
echo "PASS terminal setup consent and phone pairing"
function public(){
  curl --noproxy '*' --max-time 10 --cacert "$stage/cert" -sS \
   --connect-to "chat.example.test:443:$SPRIGS_HTTPS_BIND" "https://chat.example.test$1" "${@:2}"
}
public /v3/capabilities -f |grep -q same-relay
public /ui/ -f -o /dev/null
public /ui/manifest.webmanifest -f | grep -q standalone
for icon in icon-192.png icon-512.png apple-touch-icon.png; do public "/ui/$icon" -f -o /dev/null; done
for route in /admin /ui/admin.html /ui/admin-setup.js /ui/admin-security.js /ui/admin-alerts.js /ui/admin-push-worker.js /ui/admin.webmanifest /v3/console /v3/console/callback /v3/admin;do
  [[ $(public "$route" -o /dev/null -w '%{http_code}') == 404 ]]
done
[[ $(public /ui/ -H 'Host: wrong.example.test' -o /dev/null -w '%{http_code}') == 421 ]]
bash sprigs stop
bash sprigs start
public /healthz -f
wizard --https --restored
echo "PASS cached HTTPS, private management isolation, host binding, restart"
if [[ ${1:-} != --package ]]; then bash "$root/scripts/test-actions.sh" "$root" "$stage/cert"; fi

# Chromium verifies worker downloads separately. Trust only this run's test key.
TEST_ADMIN_SPKI=$(openssl x509 -in "$stage/cert" -pubkey -noout | openssl pkey -pubin -outform DER | openssl dgst -sha256 -binary | openssl base64 -A)
export TEST_ADMIN_SPKI
node "$root/scripts/network-probe.cjs" "$stage" || true
bash sprigs start
export TEST_RECOVERY="$stage/admin-restore.code"
bash sprigs token | node "$root/scripts/admin-passkey.cjs" --https
public /v3/capabilities -f | grep -q '"web"'
function signing_key_digest(){
  docker compose -f compose.yaml -f compose.https.yaml cp relay:/data/web-push.pem "$stage/web-push.pem"
  sha256sum "$stage/web-push.pem" | cut -d' ' -f1
}
signingKey=$(signing_key_digest)
function dashboard(){
  curl --noproxy '*' --max-time 10 --cacert "$stage/cert" -sS \
   --connect-to "manage.example.test:443:$SPRIGS_HTTPS_BIND" "https://manage.example.test$1" "${@:2}"
}
[[ $(public /admin -o /dev/null -w '%{http_code}') == 404 ]]
[[ $(dashboard /ui/inbox.js -o /dev/null -w '%{http_code}') == 404 ]]
[[ $(dashboard /v3/capabilities -o /dev/null -w '%{http_code}') == 404 ]]
[[ $(dashboard /admin -H 'Host: chat.example.test' -o /dev/null -w '%{http_code}') == 421 ]]
bash sprigs stop
bash sprigs start
bash sprigs token | grep -q 'Passkey sign-in is active'
dashboard /ui/admin.html -f -o /dev/null
export SPRIGS_BACKUPS="$stage/admin-archives"
bash sprigs backup
protected=("$SPRIGS_BACKUPS"/sprigs*.gpg)
bash sprigs stop
export COMPOSE_PROJECT_NAME="${base}recovered"
printf 'wrong\n' >"$stage/wrong"
if SPRIGS_RESTORE_CODE_FILE="$stage/wrong" bash sprigs restore "${protected[0]}" 2>"$stage/error"; then exit 1;fi
grep -q 'Owner confirmation failed' "$stage/error"
SPRIGS_RESTORE_CODE_FILE="$TEST_RECOVERY" bash sprigs restore "${protected[0]}"
bash sprigs start
dashboard /ui/admin.html -f -o /dev/null
bash sprigs token | grep -q 'Passkey sign-in is active'
public /v3/capabilities -f | grep -q '"web"'
[[ $(signing_key_digest) == "$signingKey" ]]
echo "PASS dedicated phone origin, restart, original Web Push key and restore with owner proof"
if printf 'manage.example.test\nOther\nACCEPT\n' | bash sprigs phone > "$stage/locked" 2>&1;then exit 1;fi
grep -q 'passkeys already enabled' "$stage/locked"
bash sprigs stop
export COMPOSE_PROJECT_NAME="${base}mobile"
bash sprigs start
printf 'Cedar House\nchat.example.test\nmanage.example.test\nAlex\nACCEPT\n' | bash sprigs phone > "$stage/fresh"
grep -q 'https://manage.example.test/ui/admin.html#join=' "$stage/fresh"
bash sprigs status | grep -q running
echo "PASS phone-only first setup and no reactivation after enrollment"
