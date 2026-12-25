#!/usr/bin/env bash
# Builds libtara_core.so for arm64-v8a with cargo-ndk and generates the
# UniFFI Kotlin bindings into android-app/app/src/main/java.
#
# Requirements:
#   - rustup target: aarch64-linux-android
#   - cargo-ndk (cargo install cargo-ndk)
#   - Android NDK: set ANDROID_NDK_HOME (or ANDROID_HOME with an ndk/ directory)
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

# cargo-ndk runs `cargo metadata` in the current directory, and uniffi-bindgen
# 0.33 invokes `cargo metadata` in cwd too, so run both from inside tara-core
# (the script may be invoked from anywhere).
cd "$ROOT/tara-core"

cargo ndk -t arm64-v8a -o "$ROOT/android-app/app/src/main/jniLibs" build --release

cargo run --bin uniffi-bindgen -- generate \
  --library target/aarch64-linux-android/release/libtara_core.so \
  --language kotlin \
  --no-format \
  --out-dir "$ROOT/android-app/app/src/main/java"
