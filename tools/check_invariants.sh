#!/usr/bin/env bash
# 项目隐式不变量检查（要么修复，要么证明）。
# 用法：bash tools/check_invariants.sh [apk路径]
set -uo pipefail
cd "$(dirname "$0")/.."
APK="${1:-$(ls -t android/app/build/outputs/apk/release/*.apk 2>/dev/null | head -1)}"
VER="$(cat VERSION 2>/dev/null || echo 0.0.0)"
FAIL=0
ok()   { printf '  \033[32m✓\033[0m %s\n' "$1"; }
bad()  { printf '  \033[31m✗\033[0m %s\n' "$1"; FAIL=$((FAIL+1)); }
head_() { printf '\n\033[1m%s\033[0m\n' "$1"; }

head_ "INV-1 内核源码与打包进 APK 的 .so 一致（防「改了 Go 忘记重编」+ 构建可复现）"
TMP=$(mktemp -d)
if CGO_ENABLED=0 go build -trimpath -buildvcs=false -ldflags "-s -w -X main.version=$VER" -o "$TMP/core" . 2>/dev/null; then
  for abi in arm64-v8a x86_64; do
    so="android/app/src/main/jniLibs/$abi/libourplay.so"
    [ -f "$so" ] || { bad "$abi: 缺 libourplay.so"; continue; }
    if [ "$abi" = "arm64-v8a" ]; then
      if cmp -s "$TMP/core" "$so"; then ok "$abi: jniLibs 与源码编译产物一致"; else bad "$abi: jniLibs 过期（请重编 .so）"; fi
    fi
  done
else
  bad "Go 编译失败"
fi

head_ "INV-2 APK 内的 .so 与 jniLibs 一致"
if [ -f "$APK" ]; then
  rm -rf "$TMP/apk" && mkdir -p "$TMP/apk" && (cd "$TMP/apk" && unzip -q -o "$OLDPWD/$APK" 'lib/*/libourplay.so' 2>/dev/null)
  # abiFilters 只有 arm64-v8a（build.gradle），x86_64 不进包，只校验打进 APK 的 ABI
  for abi in arm64-v8a; do
    a="$TMP/apk/lib/$abi/libourplay.so"; b="android/app/src/main/jniLibs/$abi/libourplay.so"
    if [ -f "$a" ] && [ -f "$b" ] && cmp -s "$a" "$b"; then ok "$abi: APK 与 jniLibs 一致"; else bad "$abi: APK 内 .so 与 jniLibs 不一致"; fi
  done
  # 关键修复是否真的进了包
  # 注意：不能写成 `unzip | strings | grep -q`——pipefail 下 grep 提前退出会让 unzip 收到 SIGPIPE，
  # 整条管道被判失败（假阴性）。先落地再查。
  unzip -p "$APK" lib/arm64-v8a/libourplay.so > "$TMP/core-arm64.so" 2>/dev/null
  if strings "$TMP/core-arm64.so" > "$TMP/core-strings.txt" 2>/dev/null && grep -q "UDP ASSOCIATE" "$TMP/core-strings.txt"; then
    ok "APK 内核包含 UDP 中继代码"
  else bad "APK 内核缺少 UDP 中继代码"; fi
else
  bad "APK 不存在：$APK"
fi

head_ "INV-3 超时层级单调：内核等回包(10s) < SOCKS5 建连(25s)"
# ProtectedProxy.kt 已删除（保护通道改走 ProtectBridge + protect.go），
# 只校验现存的内核等待 < 建连预算两级。
C=$(grep -oE 'proxyDialTimeout = [0-9]+ \* time.Second' dialproxy.go | grep -oE '[0-9]+' | head -1)
D=$(grep -oE 'dialTimeout: +[0-9]+ \* time.Second' main.go | grep -oE '[0-9]+' | head -1)
echo "    内核等待=${C}s SOCKS5建连=${D}s"
if [ -n "${C:-}" ] && [ -n "${D:-}" ] && [ "${C:-0}" -lt "${D:-0}" ]; then
  ok "层级单调"
else bad "超时层级被破坏（内核等待必须 < 建连预算）"; fi

head_ "INV-4 SS2017 帧上限（每 0x3FFF 帧换 salt）有实现且被测试覆盖"
grep -q "func (s \*ssConn) rekeyWriter" main.go && ok "写方向 rekey 已实现" || bad "缺 rekeyWriter"
grep -q "func (s \*ssConn) rekeyReader" main.go && ok "读方向 rekey 已实现" || bad "缺 rekeyReader"
if OUT=$(CGO_ENABLED=0 go test -count=1 -run TestSSRekeyAtFrameLimit . 2>&1); then
  ok "边界测试通过"
else
  bad "边界测试失败：$(printf '%s' "$OUT" | tail -2 | tr '\n' ' ')"
fi

head_ "INV-5 Kotlin 引用的 R.string / R.drawable / R.color 全部存在"
python3 - <<'PY'
import re, glob, os, sys
java = glob.glob('android/app/src/main/java/**/*.kt', recursive=True)
src = '\n'.join(open(f).read() for f in java)
res = 'android/app/src/main/res'
def names(path, tag):
    out = set()
    for f in glob.glob(f'{res}/**/*.xml', recursive=True):
        out |= set(re.findall(rf'<{tag} name="(\w+)"', open(f).read()))
    return out
strings, colors = names(res, 'string'), names(res, 'color')
drawables = {os.path.splitext(os.path.basename(p))[0]
             for p in glob.glob(f'{res}/drawable*/*') + glob.glob(f'{res}/mipmap*/*')}
bad = []
for ref in set(re.findall(r'(?<!android\.)R\.string\.(\w+)', src)):
    if ref not in strings: bad.append('string/' + ref)
for ref in set(re.findall(r'(?<!android\.)R\.color\.(\w+)', src)):
    if ref not in colors: bad.append('color/' + ref)
for ref in set(re.findall(r'(?<!android\.)R\.drawable\.(\w+)', src)):
    if ref not in drawables and 'ic_launcher' not in ref: bad.append('drawable/' + ref)
print(('  \033[31m✗ 缺失: ' + ', '.join(bad) + '\033[0m') if bad else '  \033[32m✓\033[0m 引用完整')
sys.exit(1 if bad else 0)
PY
[ $? -ne 0 ] && FAIL=$((FAIL+1))

head_ "INV-6 生成物 XML 声明唯一；装饰资源已彻底清除"
DUP=0; N=0
for f in android/app/src/main/res/drawable/ic_launcher_*.xml; do
  [ -f "$f" ] || continue
  N=$((N+1))
  n=$(grep -c '<?xml' "$f" || true)
  [ "$n" -gt 1 ] && { bad "$(basename "$f") 有 $n 个 XML 声明"; DUP=1; }
done
[ "$DUP" -eq 0 ] && ok "已检查 $N 个生成物，声明唯一"
# 装饰资源应已全部删除（用户要求）：目录里不该再有 mucha_* 资源
LEFT=$(ls android/app/src/main/res/drawable*/ 2>/dev/null | grep -c 'mucha_' || true)
if [ "${LEFT:-0}" -eq 0 ]; then ok "无 mucha_* 装饰资源残留"; else bad "仍有 $LEFT 个 mucha_* 资源"; fi
# 装饰绘制代码也应已删除
if [ -f android/app/src/main/java/com/callacat/ourplay/ui/components/Mucha.kt ]; then
  bad "ui/components/Mucha.kt 仍存在（装饰代码未删净）"
else ok "装饰组件 Mucha.kt 已删除"; fi

head_ "INV-8 Kotlin 单元测试通过（含订阅解析三种格式）"
# 默认读已有测试报告（快、不联网）；RUN_TESTS=1 时真的跑一遍。
# 不能用 ./gradlew —— wrapper 会联网下载发行包，离线环境会卡死。
TESTS_XML_DIR="android/app/build/test-results/testReleaseUnitTest"
if [ ! -d "$TESTS_XML_DIR" ] && [ -d "android/app/build/test-results/testDebugUnitTest" ]; then
  TESTS_XML_DIR="android/app/build/test-results/testDebugUnitTest"
fi
if [ "${RUN_TESTS:-0}" = "1" ]; then
  GRADLE_BIN="${GRADLE_BIN:-$(command -v gradle || echo /opt/gradle/gradle-8.11.1/bin/gradle)}"
  if (cd android && "$GRADLE_BIN" -q testReleaseUnitTest --console=plain --no-daemon >/dev/null 2>&1); then
    ok "已重跑 testReleaseUnitTest，通过"
  else
    bad "单元测试失败（可能有引用已删符号的失配测试）"
  fi
else
  TOTAL_F=$(grep -ho 'failures="[0-9]*"' "$TESTS_XML_DIR"/*.xml 2>/dev/null | grep -o '[0-9]*' | awk '{s+=$1} END {print s+0}')
  TOTAL_E=$(grep -ho 'errors="[0-9]*"' "$TESTS_XML_DIR"/*.xml 2>/dev/null | grep -o '[0-9]*' | awk '{s+=$1} END {print s+0}')
  if [ -d "$TESTS_XML_DIR" ] && [ "${TOTAL_F:-0}" -eq 0 ] && [ "${TOTAL_E:-0}" -eq 0 ]; then
    ok "最近一次测试报告无失败（失败 $TOTAL_F / 错误 $TOTAL_E）"
  else
    bad "测试报告缺失或有失败（失败 ${TOTAL_F:-?} / 错误 ${TOTAL_E:-?}）：先跑 RUN_TESTS=1 bash tools/check_invariants.sh"
  fi
fi

head_ "INV-10 全仓无零引用的 Kotlin 符号（死代码防线）"
# 每个 private/internal const val 与 private fun 至少要有 2 处出现（声明 + 使用）。
# 历史踩坑：5.4.4 之前的 egress 自测被删后，它的 3 个常量残留了 3 个版本，
# 靠人眼根本发现不了 —— 这次做成不变量。
python3 - <<'PYINV'
import re, glob, os
files = glob.glob('android/app/src/main/java/**/*.kt', recursive=True)
allt = '\n'.join(open(f).read() for f in files)
dead = []
for f in files:
    t = open(f).read()
    for i, line in enumerate(t.split('\n'), 1):
        for pat in (r'^\s*private const val (\w+)', r'^\s*private fun (\w+)'):
            m = re.match(pat, line)
            if not m: continue
            n = m.group(1)
            refs = len(re.findall(r'\b' + re.escape(n) + r'\b', allt))
            if refs <= 1:
                dead.append(f'{os.path.basename(f)}:{i} {n}')
print('\n'.join(dead) if dead else '')
PYINV

if OUT=$(python3 - <<'PYINV2'
import re, glob, os
files = glob.glob('android/app/src/main/java/**/*.kt', recursive=True)
allt = '\n'.join(open(f).read() for f in files)
dead = []
for f in files:
    t = open(f).read()
    for i, line in enumerate(t.split('\n'), 1):
        for pat in (r'^\s*private const val (\w+)', r'^\s*private fun (\w+)'):
            m = re.match(pat, line)
            if not m: continue
            n = m.group(1)
            refs = len(re.findall(r'\b' + re.escape(n) + r'\b', allt))
            if refs <= 1:
                dead.append(f'{os.path.basename(f)}:{i} {n}')
print('\n'.join(dead))
PYINV2
); then
  if [ -z "$OUT" ]; then ok "无零引用的 private const/fun"; else bad "死代码：$(echo "$OUT" | tr '\n' ' ')"; fi
fi

head_ "INV-9 minSdk 与代码里的 API 级别一致（lint NewApi 零错误）"
# minSdk 降低后，任何 API>minSdk 的调用都必须有 SDK_INT 守卫，否则低版本崩溃。
# Android Lint 的 NewApi 检查是这件事的权威判定 —— 默认读报告，RUN_LINT=1 时重跑。
LINT_TXT="android/app/build/intermediates/lint_intermediate_text_report/release/lintReportRelease/lint-results-release.txt"
# assembleRelease 只跑 lintVital（关键问题门），产物在 lint_vital_* 目录
LINT_VITAL_TXT="android/app/build/intermediates/lint_vital_intermediate_text_report/release/lintVitalReportRelease/lint-results-release.txt"
if [ ! -f "$LINT_TXT" ] && [ -f "$LINT_VITAL_TXT" ]; then
  LINT_TXT="$LINT_VITAL_TXT"
fi
if [ "${RUN_LINT:-0}" = "1" ]; then
  GRADLE_BIN="${GRADLE_BIN:-$(command -v gradle || echo /opt/gradle/gradle-8.11.1/bin/gradle)}"
  if (cd android && "$GRADLE_BIN" -q lintRelease --console=plain --no-daemon >/dev/null 2>&1); then
    ok "已重跑 lintRelease，通过"
  else
    bad "lintRelease 失败（有 API 级别或安全问题）"
  fi
elif [ -f "$LINT_TXT" ]; then
  ERRS=$(grep -c "Error:" "$LINT_TXT" 2>/dev/null | head -1)
  ERRS=${ERRS:-0}
  MIN=$(grep -oE "minSdkVersion:'[0-9]+'" "$APK" 2>/dev/null | head -1)
  if [ "${ERRS:-0}" -eq 0 ]; then
    ok "lint 报告零错误（minSdk=$(grep -oE 'minSdk [0-9]+' android/app/build.gradle | head -1 | cut -d' ' -f2)）"
  else
    bad "lint 报告有 $ERRS 个 Error"
  fi
else
  bad "没有 lint 报告：先跑 RUN_LINT=1 bash tools/check_invariants.sh"
fi

head_ "INV-11 注释里提到的符号仍然存在（防「注释描述已删除的机制」）"
# 历史踩坑两次：
#   ① 「排除策略：标准自排除/反向白名单」—— 该策略早已删除
#   ② 「看门狗：探测间隔/失败阈值/宽限」—— 注释错位到 EGRESS_PROBES 上
# 做法：把注释里出现的 UPPER_SNAKE 标识符提取出来，要求它在同类源码里真实存在。
RES=$(python3 - <<'PYINV11B'
import re, glob, os
roots = ['android/app/src/main/java', 'android/app/src/main/res']
files = []
for r in roots:
    for pat in ('**/*.kt', '**/*.xml'):
        files += glob.glob(os.path.join(r, pat), recursive=True)
texts = {f: open(f, errors='replace').read() for f in files}
alltext = '\n'.join(texts.values())
declared = set(re.findall(r'\b([A-Z][A-Z0-9_]{3,})\b', alltext))
bad = []
for f, t in texts.items():
    if not f.endswith('.kt'):
        continue
    in_comment = False
    for i, line in enumerate(t.split('\n'), 1):
        stripped = line.strip()
        if stripped.startswith('/*') or stripped.startswith('*'):
            in_comment = True
        elif in_comment and ('*/' in stripped or stripped == ''):
            in_comment = False
        if not (in_comment or stripped.startswith('//')):
            continue
        for name in re.findall(r'\b([A-Z][A-Z0-9_]{4,})\b', line):
            if '_' not in name:
                continue
            if name in declared:
                continue
            bad.append(f'{os.path.basename(f)}:{i} {name}')
print(' '.join(bad))
PYINV11B
)
if [ -z "$RES" ]; then ok "注释里引用的常量都存在"; else bad "注释引用不存在的常量：$RES"; fi

head_ "INV-7 go vet 无告警"
if CGO_ENABLED=0 go vet . >/dev/null 2>&1; then ok "go vet 通过"; else bad "go vet 有问题"; fi

rm -rf "$TMP"
printf '\n'
[ "$FAIL" -eq 0 ] && { printf '\033[32m全部不变量成立\033[0m\n'; exit 0; } || { printf '\033[31m%d 项不成立\033[0m\n' "$FAIL"; exit 1; }

