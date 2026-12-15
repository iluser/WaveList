#!/bin/bash
# Build penuh: Rust -> binding -> .so -> APK debug.
set -euo pipefail
cd "$(dirname "$0")/.."
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
echo "sdk.dir=$ANDROID_HOME" > local.properties
./scripts/build-rust.sh
./gradlew assembleDebug --console=plain
ls -lh app/build/outputs/apk/debug/
