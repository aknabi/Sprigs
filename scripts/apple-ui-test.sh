#!/usr/bin/env bash
# Run the Apple UI tests in a new simulator against a disposable local relay.
# Usage: scripts/apple-ui-test.sh [iPhone|iPad]
set -euo pipefail
cd "$(dirname "$0")/.."
umask 077
family="${1:-iPhone}"
work="$(mktemp -d)"
relay=""
device=""
face=""
finish() {
  [[ -z "$face" ]] || kill "$face" 2>/dev/null || true
  [[ -z "$relay" ]] || kill "$relay" 2>/dev/null || true
  [[ -z "$device" ]] || xcrun simctl delete "$device" >/dev/null 2>&1 || true
  rm -rf "$work"
}
trap finish EXIT
(cd relay && go build -o "$work/relay" .)
RELAY_ADMIN="$(openssl rand -hex 32)" "$work/relay" -listen 127.0.0.1:8789 -managed \
  -registration open -data "$work/data" >"$work/relay.log" 2>&1 &
relay=$!
# The newest iOS that is installed, on the newest model of the family.
read -r model runtime < <(xcrun simctl list -j | python3 -c '
import json, sys
family = sys.argv[1]
all = json.load(sys.stdin)
runtimes = [r for r in all["runtimes"] if r["isAvailable"] and r["platform"] == "iOS"]
newest = max(runtimes, key=lambda r: [int(n) for n in r["version"].split(".")])
models = [d for d in newest["supportedDeviceTypes"] if d["productFamily"] == family]
print(models[-1]["identifier"], newest["identifier"])
' "$family")
echo "Testing on $model with $runtime"
device="$(xcrun simctl create SprigsUITest "$model" "$runtime")"
xcrun simctl bootstatus "$device" -b >/dev/null
# Give this simulator an enrolled face that matches whenever an app asks. Nothing else hears it.
notify() { xcrun simctl spawn "$device" notifyutil "$@" >/dev/null 2>&1 || true; }
notify -s com.apple.BiometricKit.enrollmentChanged 1 -p com.apple.BiometricKit.enrollmentChanged
while sleep 2; do notify -p com.apple.BiometricKit_Sim.pearl.match; done &
face=$!
cd iosApp
xcodegen generate --spec uitests.yml
xcodebuild -project MessengerUITests.xcodeproj -scheme MessengerUITests -configuration Debug \
  -destination "id=$device" -derivedDataPath ../build/apple/ui -resultBundlePath "$work/result" \
  CODE_SIGN_IDENTITY=- ARCHS="$(uname -m)" test
