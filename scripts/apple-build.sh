#!/usr/bin/env bash
# Build the sample apps without a developer identity or a device.
set -euo pipefail
cd "$(dirname "$0")/../iosApp"
case "${1:-ios}" in
  ios) scheme=Messenger; destination="generic/platform=iOS Simulator" ;;
  macos) scheme=MessengerMac; destination="platform=macOS,arch=$(uname -m)" ;;
  *) echo "Use ios or macos" >&2; exit 2 ;;
esac
project=Messenger
if [[ ${SPRIGS_FOUNDATION:-0} == 1 ]]; then
  bash ../scripts/apple-engine.sh
  xcodegen generate --spec foundation.yml
  project=MessengerFoundation
else
  xcodegen generate
fi
xcodebuild -project "$project.xcodeproj" -scheme "$scheme" \
  -configuration Debug -destination "$destination" \
  -derivedDataPath "../build/apple/$scheme" CODE_SIGNING_ALLOWED=NO build
