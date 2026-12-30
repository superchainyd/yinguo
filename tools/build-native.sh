#!/bin/bash
# 编译两个原生核心（抖音 Rust、红果 Go），输出到 app/src/main/jniLibs。
# 需要：Rust 的 aarch64-linux-android 目标、Go、NDK。首次下载依赖要能访问外网。
set -euo pipefail
cd "$(dirname "$0")/.."
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
NDK="${ANDROID_NDK_HOME:-$(ls -d "$SDK"/ndk/* | sort -V | tail -1)}"
BIN="$(ls -d "$NDK"/toolchains/llvm/prebuilt/*/bin)"
CLANG="$BIN/aarch64-linux-android28-clang"
OUT="$PWD/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$OUT"

(cd native/rust-core && CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CLANG" \
  CC_aarch64_linux_android="$CLANG" AR_aarch64_linux_android="$BIN/llvm-ar" \
  RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384" \
  cargo build --release --locked --target aarch64-linux-android)
cp native/rust-core/target/aarch64-linux-android/release/libmydouyin_rust.so "$OUT/"

(cd native/hg-bridge && CGO_ENABLED=1 GOOS=android GOARCH=arm64 CC="$CLANG" \
  CGO_LDFLAGS="-Wl,-z,max-page-size=16384" \
  go build -trimpath -ldflags="-s -w" -buildmode=c-shared -o "$OUT/libhg_bridge.so" ./jni)
rm -f "$OUT/libhg_bridge.h"
ls -l "$OUT"
