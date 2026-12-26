#!/usr/bin/env bash
# Builds libpocketbnet.so (the Battle.net downloader) for 64-bit ARM Android phones.
# Usage: tools/build-pocketbnet.sh <Android NDK folder>
# Needs Rust with: rustup target add aarch64-linux-android
set -euo pipefail
ndk="${1:?give the Android NDK folder}"
root="$(cd "$(dirname "$0")/.." && pwd)"
bin="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
export CC_aarch64_linux_android="$bin/aarch64-linux-android29-clang"
export AR_aarch64_linux_android="$bin/llvm-ar"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CC_aarch64_linux_android"
# 16 KB pages, which newer phones use.
export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"
cd "$root/app/src/main/cpp/pocketbnet"
cargo build --release --locked --lib --target aarch64-linux-android
out="$root/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$out"
cp target/aarch64-linux-android/release/libpocketbnet.so "$out/"
ls -la "$out/libpocketbnet.so"
