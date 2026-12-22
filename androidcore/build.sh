#!/bin/sh
# 构建 mihomo 内核（Android arm64, c-shared）到 jniLibs。
#
# 为什么是 c-shared + 自写 JNI 而不是 gomobile：
#   datapath.aar 也是 gomobile 产物，两个 AAR 会各自带 go.SO 的 go.Seq 类与
#   libgojni.so，装不进同一个 APK。c-shared 输出独立命名的 libmihomo.so。
#
# 环境：Go 1.23+、Android NDK（默认读 $ANDROID_NDK_HOME）。
set -eu

NDK="${ANDROID_NDK_HOME:-${ANDROID_HOME:-/root/workspace/android-sdk}/ndk/28.2.13676358}"
CC_BIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android24-clang"
[ -x "$CC_BIN" ] || { echo "找不到 NDK clang: $CC_BIN" >&2; exit 1; }

cd "$(dirname "$0")"
OUT=../android/app/src/main/jniLibs/arm64-v8a/libmihomo.so
mkdir -p "$(dirname "$OUT")"

# cmfa 构建标签：mihomo 默认的 Android 分支会去读 /data/system/packages.xml（需 root），
# 打了 cmfa 标签才是 ClashMetaForAndroid / FlClash 的宿主回调路径。
CGO_ENABLED=1 GOOS=android GOARCH=arm64 CC="$CC_BIN" \
  go build -tags "cmfa with_gvisor" -buildmode=c-shared -trimpath -ldflags "-s -w" -o "$OUT" .

ls -la "$OUT"
