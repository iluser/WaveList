#!/bin/bash
# Build debug + rilis (R8 + shrinkResources; rilis bertanda tangan bila
# ~/wavelist-signing.properties ada di mesin build — keystore TIDAK di repo).
set -euo pipefail
cd "$(dirname "$0")/.."
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
echo "sdk.dir=$ANDROID_HOME" > local.properties
./scripts/build-rust.sh
./gradlew assembleDebug assembleRelease --console=plain
ls -lh app/build/outputs/apk/debug/ app/build/outputs/apk/release/
