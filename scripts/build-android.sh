#!/usr/bin/env bash
# One command to build the Android app: Rust core -> Kotlin bindings -> APK.
# Usage: scripts/build-android.sh [debug|release]   (default: debug)
set -euo pipefail

MODE="${1:-debug}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"

# Toolchain locations (override with env vars if yours differ).
export JAVA_HOME="${JAVA_HOME:-$HOME/code/Android/jdk}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/code/Android/Sdk}"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$(ls -d "$ANDROID_HOME"/ndk/* | sort -V | tail -1)}"
# shellcheck disable=SC1091
. "$HOME/.cargo/env" # use rustup's Rust (has the Android targets), not the system one

cd "$ROOT"
JNI_DIR="android/app/src/main/jniLibs"
BINDINGS_DIR="android/app/build/generated/uniffi/kotlin"

echo "==> 1/3 Building Rust core for Android"
rm -rf "$JNI_DIR"
cargo ndk -t arm64-v8a -t x86_64 --platform 26 -o "$JNI_DIR" build --release -p ct-ffi

echo "==> 2/3 Generating Kotlin bindings"
cargo build -p ct-ffi --lib
rm -rf "$BINDINGS_DIR"
cargo run -q -p ct-ffi --bin uniffi-bindgen -- generate \
    --library target/debug/libct_ffi.so --language kotlin --out-dir "$BINDINGS_DIR" \
    --config core/ffi/uniffi.toml --no-format

echo "==> 3/3 Building APK ($MODE)"
TASK="assemble${MODE^}"
(cd android && ./gradlew --console=plain "$TASK")

APK="android/app/build/outputs/apk/$MODE/app-$MODE.apk"
cp "$APK" "$HOME/calorie-tracker-$MODE.apk"
echo "==> Done: $APK (copy at ~/calorie-tracker-$MODE.apk)"
