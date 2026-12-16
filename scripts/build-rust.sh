#!/bin/bash
# Bangun inti Rust + generate binding Kotlin + cross-compile .so arm64.
set -euo pipefail
cd "$(dirname "$0")/.."
export PATH="$HOME/.cargo/bin:$PATH"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/27.2.12479018}"
export RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"

echo "== cargo test (host) =="
cargo test --manifest-path core/Cargo.toml

echo "== build host lib untuk metadata UniFFI =="
cargo build --manifest-path core/Cargo.toml

echo "== generate binding Kotlin =="
(cd core && cargo run --features cli --bin uniffi-bindgen -- generate \
  --library target/debug/libwavelist_core.so \
  --language kotlin --no-format \
  --out-dir ../app/src/main/java)

echo "== cross-compile arm64-v8a + armeabi-v7a (release) =="
(cd core && cargo ndk -t arm64-v8a -t armeabi-v7a --platform 24 \
  -o ../app/src/main/jniLibs \
  build --release)

ls -lh app/src/main/jniLibs/arm64-v8a/ app/src/main/jniLibs/armeabi-v7a/
