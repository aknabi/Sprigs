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
# Two separate installations on loopback. Nothing is written to the normal
# service directory. Each browser origin has its own persistent test profile.
if [[ ${1:-} == --federation-demo ]]; then
    command -v curl >/dev/null || { echo "Install curl for demo readiness checks." >&2; exit 1; }
    unset RELAY_ADMIN
    demo=${SPRIGS_DEMO_HOME:-"$HOME/.sprigs/federation-demo"}
    mkdir -p "$demo"
    # Keep an existing demo's signed directory paired with its original second home.
    second=petra
    network="$demo/network.json"
    if [[ -e "$network" && ! -e "$demo/$second.key" ]]; then
        for key in "$demo"/*.key; do
            [[ -d "${key%.key}" && "$key" != "$demo/makers.key" ]] || continue
            second=$(basename "$key" .key)
            break
        done
    fi
    if [[ ! -e "$network" ]]; then
        rootKey=$("$relay" directory key -key "$demo/custodian.key")
        a=$("$relay" directory key -key "$demo/makers.key")
        b=$("$relay" directory key -key "$demo/petra.key")
        "$relay" directory create -file "$demo/proposal.json" -federation -roots "$rootKey" -primary "$a" \
            -nodes "$a=http://127.0.0.1:8792,$b=http://127.0.0.1:8794"
        "$relay" directory sign -file "$demo/proposal.json" -key "$demo/custodian.key"
        mv "$demo/proposal.json" "$network"
    fi
    "$relay" directory inspect -file "$network"
    children=()
    stop_demo() {
        for pid in "${children[@]}"; do kill "$pid" 2>/dev/null || true; done
        wait || true
    }
    start_home() {
        local home=$1 name=$2 port=$3 pid
        "$relay" -managed -registration open -name "$name" -data "$demo/$home" \
            -operator-file "$demo/$home.operator" -directory "$network" -directory-key "$demo/$home.key" \
            -listen "127.0.0.1:$port" -admin-listen "127.0.0.1:$((port+1))" &
        pid=$!
        children+=("$pid")
        for ((attempt=0;attempt<50;attempt++)); do
            sleep 0.1
            kill -0 "$pid" 2>/dev/null || break
            if curl --noproxy '*' -fs --max-time 1 "http://127.0.0.1:$port/v3/capabilities" | grep -q '"chat":"federated"'; then return 0; fi
        done
        echo "Could not start $name. Check ports 8792–8795 and the signed demo policy." >&2
        return 1
    }
    trap stop_demo EXIT
    trap 'exit 0' INT TERM
    start_home makers Makers 8792
    start_home "$second" Petra 8794
    printf '%s\n' 'Local demo only. Registration is open to users on this computer. Use invented details.' \
        'Petra   http://127.0.0.1:8794/ui/   Choose Settings, My handle and allow requests at @petra.' \
        'Alex    http://127.0.0.1:8792/ui/   Choose Connect, Find by handle and enter @petra.' \
        'Use Message requests to invite and accept. Compare codes, then both approve.' \
        "Press Ctrl+C to stop both relays. Demo data stays in $demo."
    while kill -0 "${children[0]}" 2>/dev/null && kill -0 "${children[1]}" 2>/dev/null; do sleep 1; done
    echo "A demo relay stopped." >&2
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
