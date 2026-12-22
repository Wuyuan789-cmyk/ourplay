#!/bin/sh
# 构建 mihomo 内核（Android arm64, c-shared）到 jniLibs。
#
# 为什么是 c-shared + 自写 JNI 而不是 gomobile：
#   datapath.aar 也是 gomobile 产物，两个 AAR 会各自带 go.SO 的 go.Seq 类与
#   libgojni.so，装不进同一个 APK。c-shared 输出独立命名的 libmihomo.so。
#
# 环境：Go 1.23+、Android NDK（默认读 $ANDROID_NDK_HOME）。
set -eu

# 定位 NDK：runner 的系统环境变量只有 shell 能读到，不能依赖 workflow 表达式注入
#（${{ env.X }} 读不到 ANDROID_HOME/ANDROID_SDK_ROOT 时会解析成空路径）。
# 依次尝试 ANDROID_NDK_HOME / ANDROID_SDK_ROOT / ANDROID_HOME：
# 既接受它们本身就是 NDK 根目录（含 toolchains/），也接受它们是 SDK 根目录（含 ndk/<ver>）。
NDK_VER="28.2.13676358"
find_ndk() {
  for base in "${ANDROID_NDK_HOME:-}" "${ANDROID_SDK_ROOT:-}" "${ANDROID_HOME:-}"; do
    [ -n "$base" ] || continue
    [ -d "$base/toolchains/llvm/prebuilt" ] && { echo "$base"; return 0; }
    for d in "$base/ndk/$NDK_VER" "$base"/ndk/*; do
      [ -d "$d/toolchains/llvm/prebuilt" ] && { echo "$d"; return 0; }
    done
  done
  return 1
}
NDK="$(find_ndk)" || { echo "找不到 NDK（已尝试 ANDROID_NDK_HOME/ANDROID_SDK_ROOT/ANDROID_HOME）" >&2; exit 1; }

PREBUILT="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
CC_BIN="$PREBUILT/aarch64-linux-android24-clang"
if [ ! -x "$CC_BIN" ]; then
  # 兜底：取任意 aarch64-linux-android*-clang（API 级别只决定最低支持版本，24 起均兼容）
  CC_BIN="$(ls "$PREBUILT"/aarch64-linux-android*-clang 2>/dev/null | sort -V | tail -1)"
fi
[ -x "$CC_BIN" ] || { echo "找不到 NDK clang: $CC_BIN" >&2; exit 1; }

cd "$(dirname "$0")"
OUT=../android/app/src/main/jniLibs/arm64-v8a/libmihomo.so
mkdir -p "$(dirname "$OUT")"

# cmfa 构建标签：mihomo 默认的 Android 分支会去读 /data/system/packages.xml（需 root），
# 打了 cmfa 标签才是 ClashMetaForAndroid / FlClash 的宿主回调路径。
CGO_ENABLED=1 GOOS=android GOARCH=arm64 CC="$CC_BIN" \
  go build -tags "cmfa with_gvisor" -buildmode=c-shared -trimpath -ldflags "-s -w" -o "$OUT" .

ls -la "$OUT"
