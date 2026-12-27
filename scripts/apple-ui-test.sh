#!/usr/bin/env bash
# Run the Apple UI tests in a new simulator against a disposable local relay.
# Usage: scripts/apple-ui-test.sh [iPhone|iPad] [iOS version, such as 18]
set -euo pipefail
cd "$(dirname "$0")/.."
umask 077
family="${1:-iPhone}"
version="${2:-}"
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
cd iosApp
xcodegen generate --spec uitests.yml
run() {
  xcodebuild -project MessengerUITests.xcodeproj -scheme MessengerUITests -configuration Debug \
    -derivedDataPath ../build/apple/ui CODE_SIGN_IDENTITY=- ARCHS="$(uname -m)" "$@"
}
# Before the simulator starts, because a new one keeps the machine busy for minutes.
run -destination "generic/platform=iOS Simulator" build-for-testing
# The newest iOS that is installed, or the newest of one version, on a recent model.
read -r model runtime < <(xcrun simctl list -j | python3 -c '
import json, re, sys
family, wanted = sys.argv[1:]
all = json.load(sys.stdin)
runtimes = [r for r in all["runtimes"] if r["isAvailable"] and r["platform"] == "iOS"
    and (r["version"] + ".").startswith(wanted + "." if wanted else "")]
if not runtimes: sys.exit("No such iOS simulator is installed")
# Some models have a runtime of their own beside the common one, with a longer name.
newest = max(runtimes, key=lambda r: ([int(n) for n in r["version"].split(".")], -len(r["identifier"])))
age = {d["identifier"]: d.get("minRuntimeVersion", 0) for d in all["devicetypes"]}
# An ordinary phone. A folding one shows the inbox and a chat side by side.
plain = lambda d: family != "iPhone" or re.fullmatch(r"iPhone \d+( Pro)?", d["name"])
models = [d for d in newest["supportedDeviceTypes"] if d["productFamily"] == family and plain(d)]
print(max(models, key=lambda d: age.get(d["identifier"], 0))["identifier"], newest["identifier"])
' "$family" "$version")
echo "Testing on $model with $runtime"
device="$(xcrun simctl create SprigsUITest "$model" "$runtime")"
xcrun simctl bootstatus "$device" -b
echo "Simulator is ready"
# Give this simulator an enrolled face that matches whenever an app asks. Nothing else hears it.
notify() { xcrun simctl spawn "$device" notifyutil "$@" >/dev/null 2>&1 || true; }
notify -s com.apple.BiometricKit.enrollmentChanged 1 -p com.apple.BiometricKit.enrollmentChanged
while sleep 2; do notify -p com.apple.BiometricKit_Sim.pearl.match; done &
face=$!
run -destination "id=$device" -parallel-testing-enabled NO -resultBundlePath "$work/result" \
  -only-testing:MessengerUITests/ResumeTests/testDiagnostic test-without-building
