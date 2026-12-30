#!/bin/bash
# 编译原生部分（抖音 Rust、红果 Go、H.265 软件解码），输出到 app/src/main/jniLibs。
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

# H.265 软件解码：FFmpeg 只留这一个解码器（LGPL），静态编进 libyg_hevc.so。
FF=ffmpeg-8.1.4
FF_SHA=8155bdaf6640bfcec206d543a152832d1737a225eb64edf7d9e4f912f0f04bac
B="$PWD/native/hevc/build"
mkdir -p "$B/obj"
[ -f "$B/$FF.tar.xz" ] || curl -fL --retry 5 -C - -o "$B/$FF.tar.xz" "https://ffmpeg.org/releases/$FF.tar.xz"
echo "$FF_SHA  $B/$FF.tar.xz" | shasum -a 256 -c -
[ -d "$B/$FF" ] || tar xf "$B/$FF.tar.xz" -C "$B"
if [ ! -f "$B/out/lib/libavcodec.a" ]; then
  (cd "$B/obj" && "../$FF/configure" --prefix="$B/out" --target-os=android --arch=aarch64 --cpu=armv8-a \
    --enable-cross-compile --cc="$CLANG" --ar="$BIN/llvm-ar" --nm="$BIN/llvm-nm" --ranlib="$BIN/llvm-ranlib" --strip="$BIN/llvm-strip" \
    --disable-everything --disable-autodetect --disable-programs --disable-doc --disable-avdevice --disable-avformat \
    --disable-avfilter --disable-swscale --disable-swresample --enable-decoder=hevc --enable-pic --disable-debug \
    && make -j8 install)
fi
"$CLANG" -shared -O3 -fPIC -Wall -fvisibility=hidden -I"$B/out/include" native/hevc/hevc_jni.c -o "$OUT/libyg_hevc.so" \
  "$B/out/lib/libavcodec.a" "$B/out/lib/libavutil.a" -lm -lnativewindow -landroid -Wl,--no-undefined -Wl,-Bsymbolic -Wl,--gc-sections -Wl,--exclude-libs,ALL \
  -Wl,-z,max-page-size=16384 -Wl,-soname,libyg_hevc.so -s
ls -l "$OUT"
