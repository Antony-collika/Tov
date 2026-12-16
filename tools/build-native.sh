#!/usr/bin/env bash
# Build the adblock-rust JNI library for every shipped ABI and drop
# the .so files where Gradle packages them (app/src/main/jniLibs).
# Used by CI; also runnable locally with Rust + cargo-ndk + an NDK.
# Fails loudly when any ABI is missing: a release APK without the
# native engine would silently stop blocking ads.
set -euo pipefail

cd "$(dirname "$0")/.."

ABIS=(arm64-v8a armeabi-v7a x86_64)
OUT="app/src/main/jniLibs"

if ! command -v cargo >/dev/null 2>&1; then
    echo "error: cargo not found; install Rust first" >&2
    exit 1
fi
if ! cargo ndk --version >/dev/null 2>&1; then
    echo "error: cargo-ndk not found; run: cargo install cargo-ndk --locked" >&2
    exit 1
fi
if [ -z "${ANDROID_NDK_HOME:-}" ] && [ -z "${ANDROID_NDK_ROOT:-}" ]; then
    echo "error: ANDROID_NDK_HOME/ANDROID_NDK_ROOT not set" >&2
    exit 1
fi

targets=()
for abi in "${ABIS[@]}"; do
    targets+=(-t "$abi")
done

# minSdk 26 matches the app; cargo-ndk takes the platform level.
cargo ndk "${targets[@]}" --platform 26 -o "$OUT" \
    build --release --manifest-path rust/adblock-jni/Cargo.toml

missing=0
for abi in "${ABIS[@]}"; do
    so="$OUT/$abi/libtov_adblock.so"
    if [ -s "$so" ]; then
        echo "ok: $so ($(stat -c%s "$so" 2>/dev/null || stat -f%z "$so") bytes)"
    else
        echo "error: missing $so" >&2
        missing=1
    fi
done
if [ "$missing" -ne 0 ]; then
    echo "error: native adblock library incomplete; refusing to continue" >&2
    exit 1
fi
