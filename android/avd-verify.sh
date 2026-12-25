#!/usr/bin/env bash
# ourplay-cli Android AVD 验收链：装机 → VpnService 授权 → 硬门判据 → 停止释放。
# 在 CI 由 reactivecircus/android-emulator-runner 的 script: 调起（adb 已在 PATH）。
#
# 硬门（任一失败 exit 1）：tun0 接管 / libourplay.so 进程存活 / SOCKS5 1080 监听 /
# 经 SOCKS5 从外部服务取到真实出口 IP 且 ≠ 直连出口。
# 出口 IP 只能来自外部服务；核心日志里的节点地址禁止当出口证据。
set -uo pipefail

[ "${AVD_VERIFY_FAST:-0}" = "1" ] && sleep() { :; }

PKG=com.wuyuan.haveplay
ACT="$PKG/com.callacat.ourplay.MainActivity"
SOCKS_PORT=1080
# /proc/net/tcp 端口是 4 位十六进制：1080 = 0x0438
SOCKS_HEX=":0438 "
APK=${APK_PATH_OVERRIDE:-}
if [ -z "$APK" ]; then
    shopt -s nullglob
    candidates=(app/build/outputs/apk/debug/ourplay-*-debug.apk)
    shopt -u nullglob
    if [ "${#candidates[@]}" -ne 1 ]; then
        echo "FATAL: 期望恰好 1 个 debug APK，实际 ${#candidates[@]} 个：${candidates[*]:-<none>}" >&2
        exit 1
    fi
    APK="${candidates[0]}"
fi
echo "APK=$APK"
EGRESS_URL=${EGRESS_URL:-https://www.cloudflare.com/cdn-cgi/trace}
EXPECT_LOC=${EXPECT_LOC:-HK}
HERE="$(cd "$(dirname "$0")" && pwd)"
SHOTS="$HERE/screenshots"
mkdir -p "$SHOTS"

say() { echo "=== $* ==="; }
FAILURES=()
fail() { echo "FAIL: $*"; FAILURES+=("$*"); }

capture_main() {
    adb shell am force-stop "$PKG" >/dev/null 2>&1
    adb shell am start -W -n "$ACT" >/dev/null 2>&1
    sleep 3
    adb exec-out screencap -p > "$SHOTS/main-dark.png" 2>/dev/null
    echo "screenshot: $SHOTS/main-dark.png ($(stat -c%s "$SHOTS/main-dark.png" 2>/dev/null || echo 0) bytes)"
    adb shell uiautomator dump /sdcard/du.xml >/dev/null 2>&1
    adb pull /sdcard/du.xml "$SHOTS/main-dark.xml" >/dev/null 2>&1
}

# 设置入口行硬门：按文案找节点，再找包含它的可点击节点（兼容 Compose 合并/未合并两种 dump 结构），
# 高度 ≥ 48dp。bounds 是物理像素，48dp = 48 * density / 160 px。
check_entry_rows() {
    python3 - "$1" "$2" "$3" <<'PY'
import re, sys, xml.etree.ElementTree as ET
dump, density, label = sys.argv[1], int(sys.argv[2]), sys.argv[3]
need = 48 * density / 160.0
try:
    root = ET.parse(dump).getroot()
except Exception as e:
    print(f"FAIL: uiautomator dump 不可解析（{e}）")
    sys.exit(1)
nodes = []
for n in root.iter("node"):
    m = re.findall(r"-?\d+", n.get("bounds") or "")
    if len(m) != 4:
        continue
    x1, y1, x2, y2 = map(int, m)
    nodes.append(dict(text=n.get("text") or "", desc=n.get("content-desc") or "",
                      clickable=n.get("clickable") == "true",
                      x1=x1, y1=y1, x2=x2, y2=y2,
                      cx=(x1 + x2) // 2, cy=(y1 + y2) // 2))

def summary():
    for n in nodes[:40]:
        print(f"  node text={n['text']!r} desc={n['desc']!r} clickable={n['clickable']} "
              f"bounds=[{n['x1']},{n['y1']}][{n['x2']},{n['y2']}]")

text_nodes = [n for n in nodes if label in (n["text"] + "|" + n["desc"])]
if not text_nodes:
    print(f"未找到文案「{label}」")
    summary()
    sys.exit(1)
# 同一文案可能既是分组标题又是可点行里的文字：对每个文案节点找包含它中心点的可点击节点
click = []
for t in text_nodes:
    click += [n for n in nodes if n["clickable"]
              and n["x1"] <= t["cx"] <= n["x2"] and n["y1"] <= t["cy"] <= n["y2"]]
if not click:
    print(f"FAIL: 「{label}」所在位置没有可点击节点")
    summary()
    sys.exit(1)
c = min(click, key=lambda n: (n["x2"] - n["x1"]) * (n["y2"] - n["y1"]))
h = c["y2"] - c["y1"]
print(f"{label}: bounds=[{c['x1']},{c['y1']}][{c['x2']},{c['y2']}] clickable=True "
      f"height={h}px ({h * 160 // density}dp)")
if h < need:
    print(f"FAIL: {label} 高度 {h}px < 48dp（{need:.0f}px @ density {density}）")
    sys.exit(1)
sys.exit(0)
PY
}

# dump 后断言给定文本全部出现（可带重试：页面跳转/弹窗有动画延迟）
wait_ui_text() {
    local dump=$1; shift
    local i pat
    for i in 1 2 3 4 5; do
        adb shell uiautomator dump "/sdcard/$dump" >/dev/null 2>&1
        adb pull "/sdcard/$dump" "/tmp/$dump" >/dev/null 2>&1
        for pat in "$@"; do
            grep -q -- "$pat" "/tmp/$dump" 2>/dev/null || { pat=""; break; }
        done
        [ -n "$pat" ] && return 0
        sleep 1
    done
    return 1
}

is_ip() {
    local v=$1
    [[ "$v" =~ ^[0-9]{1,3}(\.[0-9]{1,3}){3}$ ]] && return 0
    [[ "$v" == *:* && "$v" =~ ^[0-9a-fA-F:]+$ ]]
}

# 按文案点击：支持 --exclude-bottom（跳过底部导航栏），匹配规则见 ui_tap.py
tap_via_uiautomator() {
    local dump="$1"; shift
    adb shell uiautomator dump "/sdcard/${dump}" >/dev/null 2>&1
    adb pull "/sdcard/${dump}" "/tmp/${dump}" >/dev/null 2>&1
    python3 "$HERE/ui_tap.py" "/tmp/${dump}" "$@"
}

# 只认 ourplay 原生可执行（libourplay.so）。Kotlin 壳进程也叫 com.callacat.ourplay，
# 不能 grep 包名，否则 native 死了壳还在会误判 PASS。
native_pids() {
    adb shell "ps -A 2>/dev/null | grep -E 'libourplay\.so' | grep -v grep" | tr -d '\r'
}

socks5_listen() {
    adb shell "grep -i '${SOCKS_HEX}' /proc/net/tcp /proc/net/tcp6 2>/dev/null" | tr -d '\r'
}

tun0_up() {
    adb shell "ip -o addr show tun0 2>/dev/null" | tr -d '\r'
}

say "adb devices"
adb devices
say "wait-for-device"
adb wait-for-device
say "unlock + 保持唤醒"
adb shell input keyevent KEYCODE_WAKEUP || true
adb shell wm dismiss-keyguard || true

say "install APK"
adb install -r "$APK" || fail "APK 安装失败"

# 预授权通知权限：Android 13+ 首次启动会弹系统授权框（GrantPermissionsActivity），
# 挡住主界面 uiautomator 断言。壳首次进入也会自行申请，这里只是在 CI 里预置。
adb shell "pm grant $PKG android.permission.POST_NOTIFICATIONS" >/dev/null 2>&1 || true

# 预置 Doze 白名单：否则点「连接」后 MainActivity 会拉起电池优化引导页，
# 该页落在同一 task 栈顶，后续 uiautomator 点不到「连接」。
adb shell "dumpsys deviceidle whitelist +$PKG" >/dev/null 2>&1 || true
adb shell "cmd deviceidle whitelist +$PKG" >/dev/null 2>&1 || true

say "launch MainActivity + 主界面截图（深色）"
adb shell am start -W -n "$ACT"
sleep 5
capture_main

say "UI 硬门：四页底栏 + 设置入口行 ≥48dp + 分应用页/外观对话框"
DENSITY=$(adb shell wm density 2>/dev/null | sed -n 's/.*Physical density: *\([0-9]*\).*/\1/p' | head -1)
[ -z "$DENSITY" ] && DENSITY=420
echo "density=${DENSITY}dpi"
SIZE=$(adb shell wm size 2>/dev/null | head -1 | awk '{print $NF}')
W=$(echo "${SIZE:-1080x1920}" | cut -dx -f1)
H=$(echo "${SIZE:-1080x1920}" | cut -dx -f2)
swipe_up()   { adb shell input swipe $((W / 2)) $((H * 72 / 100)) $((W / 2)) $((H * 28 / 100)) 300 >/dev/null 2>&1 || true; }
swipe_down() { adb shell input swipe $((W / 2)) $((H * 28 / 100)) $((W / 2)) $((H * 72 / 100)) 300 >/dev/null 2>&1 || true; }

# 底栏「设置」页签（Compose NavigationBar，文本 = 设置）
tap_via_uiautomator ui_tab_settings.xml "设置" || fail "底栏未找到「设置」页签"
sleep 2

# 设置页可滚动：分应用代理在「网络」分组首行，外观在「外观」分组靠下
find_entry_row() { # $1 = 文案；从顶部开始向下滚，直到该入口行出现并通过 48dp 硬门
    local label="$1" i
    for _ in 1 2 3; do swipe_down; done
    sleep 1
    for i in 1 2 3 4 5 6; do
        adb shell uiautomator dump /sdcard/ui_settings.xml >/dev/null 2>&1
        adb pull /sdcard/ui_settings.xml "$SHOTS/settings.xml" >/dev/null 2>&1
        if check_entry_rows "$SHOTS/settings.xml" "$DENSITY" "$label"; then return 0; fi
        swipe_up
        sleep 1
    done
    return 1
}
find_entry_row "分应用代理" || fail "设置入口行触控目标 <48dp 或不可点击：分应用代理"
if tap_via_uiautomator ui_perapp.xml "分应用代理"; then
    if wait_ui_text ui_perapp2.xml "全量模式" "仅选中"; then
        echo "PASS: 点击「分应用代理」进入选择页"
    else
        fail "点击「分应用代理」未进入选择页"
    fi
    adb shell input keyevent 4
    sleep 1
else
    fail "uiautomator 未找到「分应用代理」入口节点"
fi

find_entry_row "外观" || fail "设置入口行触控目标 <48dp 或不可点击：外观"
if tap_via_uiautomator ui_appearance.xml "外观"; then
    # 单选项同时出现「白天」「夜间」= 外观对话框已弹出
    if wait_ui_text ui_appearance2.xml "白天" "夜间"; then
        echo "PASS: 点击「外观」弹出外观对话框"
    else
        fail "点击「外观」未弹出外观对话框"
    fi
    adb shell input keyevent 4
    sleep 1
else
    fail "uiautomator 未找到「外观」入口节点"
fi

say "节点页：底栏「节点」→ 自定义节点页 → 返回「连接」"
tap_via_uiautomator ui_tab_nodes.xml "节点" || fail "底栏未找到「节点」页签"
sleep 2
if wait_ui_text ui_nodes.xml "自定义节点"; then
    echo "PASS: 底栏「节点」进入自定义节点页"
    adb exec-out screencap -p > "$SHOTS/node-list.png" 2>/dev/null
    echo "screenshot: $SHOTS/node-list.png ($(stat -c%s "$SHOTS/node-list.png" 2>/dev/null || echo 0) bytes)"
else
    fail "「节点」页未显示「自定义节点」"
fi
tap_via_uiautomator ui_tab_connect.xml "连接" || fail "底栏未找到「连接」页签"
sleep 2

say "tap 连接按钮 -> VpnService.prepare 弹窗"
# 连接按钮是纯图标 FAB（右下角），只能按 content-desc 找；按文案会点到顶部「未连接」状态药丸
if ! tap_via_uiautomator ui.xml --exclude-bottom "desc:连接" "desc:Connect" "fab:"; then
    echo "WARN: uiautomator 未命中 FAB，用右下角坐标兜底"
    adb shell input keyevent KEYCODE_WAKEUP
    adb shell input tap $((W * 86 / 100)) $((H * 84 / 100))
fi
sleep 2

say "tap 授权对话框（OK/确定/允许/Allow）"
AUTH_TAPPED=0
for i in 1 2 3 4 5; do
    if tap_via_uiautomator "ui2_${i}.xml" "OK" "确定" "允许" "Allow"; then
        AUTH_TAPPED=1
        echo "authorization tapped at attempt $i"
        break
    fi
    sleep 2
done
if [ "$AUTH_TAPPED" = "0" ]; then
    echo "WARN: 授权弹窗按钮未出现，尝试中心坐标兜底"
    SIZE=$(adb shell wm size | head -1 | awk '{print $NF}')
    W=$(echo "${SIZE%%x*}"); H=$(echo "${SIZE##*x}")
    adb shell input tap $((W/2)) $((H/2))
fi
sleep 3

say "logcat / 核心启动日志"
adb logcat -d -s ourplay-runtime:D ourplay-vpn:D ourplay-main:D | tail -80
adb logcat -d | grep -iE "libourplay|ourplay-cli|VpnService|avc:.*denied|AndroidRuntime" | tail -40

say "硬门：tun0 / libourplay.so / SOCKS5 127.0.0.1:${SOCKS_PORT}（最多等 120s）"
TUN0=""; NATIVE=""; SOCKS=""
for i in {1..60}; do
    TUN0=$(tun0_up)
    NATIVE=$(native_pids)
    SOCKS=$(socks5_listen)
    if [ -n "$TUN0" ] && [ -n "$NATIVE" ] && [ -n "$SOCKS" ]; then
        echo "core gates ready after $((i * 2))s"
        break
    fi
    sleep 2
done
echo "--- tun0 ---";   echo "${TUN0:-<none>}"
echo "--- native ---"; echo "${NATIVE:-<none>}"
echo "--- socks5 ---"; echo "${SOCKS:-<none>}"
[ -n "$TUN0" ]   || fail "tun0 未接管"
[ -n "$NATIVE" ] || fail "ourplay-cli native 进程未存活（未见 libourplay.so）"
[ -n "$SOCKS" ]  || fail "SOCKS5 127.0.0.1:${SOCKS_PORT} 未监听"

# 连接成功后的 UI 截图（状态灯应为绿色「已连接」）
sleep 2
adb exec-out screencap -p > "$SHOTS/main-connected.png" 2>/dev/null
echo "screenshot: $SHOTS/main-connected.png ($(stat -c%s "$SHOTS/main-connected.png" 2>/dev/null || echo 0) bytes)"

EGRESS_SKIPPED=0
DIRECT_IP=""
say "硬门：经 SOCKS5 从外部服务取真实出口（$EGRESS_URL）"
if ! command -v curl >/dev/null 2>&1; then
    fail "runner 无 curl，无法验证真实出口"
fi
for i in 1 2 3; do
    DIRECT_IP="$(curl -s -m 20 "$EGRESS_URL" 2>/dev/null | sed -n 's/^ip=//p' | head -1 | tr -d '\r\n ')"
    is_ip "$DIRECT_IP" && break
    echo "direct egress attempt $i failed (${DIRECT_IP:-empty})"
    sleep 3
done
echo "直连出口基线 (runner/AVD NAT): ${DIRECT_IP:-<empty>}"

if ! is_ip "$DIRECT_IP"; then
    echo "SKIP: 直连出口不可达 —— 模拟器环境无外网，出口门本次跳过（不得记为 PASS）"
    EGRESS_SKIPPED=1
elif [ -z "$SOCKS" ]; then
    fail "SOCKS5 未监听，无法验证真实出口"
else
    TUNNEL_TRACE=""
    adb forward tcp:$SOCKS_PORT tcp:$SOCKS_PORT >/dev/null 2>&1
    # 节点选路 + 首连可能几十秒，给 120s 窗口
    for i in {1..20}; do
        TUNNEL_TRACE=$(curl -s -m 20 --socks5-hostname 127.0.0.1:$SOCKS_PORT "$EGRESS_URL" 2>/dev/null | tr -d '\r')
        if echo "$TUNNEL_TRACE" | grep -q '^ip='; then break; fi
        echo "socks5 egress attempt $i/20 failed"
        sleep 5
    done
    adb forward --remove tcp:$SOCKS_PORT >/dev/null 2>&1
    TUNNEL_IP=$(echo "$TUNNEL_TRACE" | sed -n 's/^ip=//p' | head -1 | tr -d '\r\n ')
    TUNNEL_LOC=$(echo "$TUNNEL_TRACE" | sed -n 's/^loc=//p' | head -1 | tr -d '\r\n ')
    echo "经 SOCKS5 出口 IP: ${TUNNEL_IP:-<empty>} loc=${TUNNEL_LOC:-<empty>}"
    if ! is_ip "$TUNNEL_IP"; then
        # 区分「环境到节点不通」与「App 假通」：runner 直连节点端口都不通 ⇒ 环境限制，显式 SKIP。
        NODE_ADDR=$(adb logcat -d 2>/dev/null | grep -oE '节点 [0-9.]+:[0-9]+' | tail -1 | awk '{print $2}')
        if [ -n "$NODE_ADDR" ] && ! timeout 6 bash -c "exec 3<>/dev/tcp/${NODE_ADDR%:*}/${NODE_ADDR#*:}" 2>/dev/null; then
            echo "SKIP: 节点 $NODE_ADDR 从 runner 不可达 —— 环境限制，出口门 SKIP（不计 PASS）"
            EGRESS_SKIPPED=1
        else
            echo "runner 到节点 ${NODE_ADDR:-unknown} 可达（或未解析到节点）"
            fail "经 SOCKS5 取出口 IP 失败（TCP 假通/数据零返回）"
        fi
    elif [ "$TUNNEL_IP" = "$DIRECT_IP" ]; then
        fail "经 SOCKS5 的出口 IP 与直连相同（$TUNNEL_IP），未真正经隧道出网"
    else
        echo "PASS: 隧道出口 $TUNNEL_IP ≠ 直连 $DIRECT_IP"
        if [ -n "$TUNNEL_LOC" ]; then
            echo "出口地区 loc=$TUNNEL_LOC（期望 ${EXPECT_LOC}）"
            [ "$TUNNEL_LOC" = "$EXPECT_LOC" ] \
                && echo "PASS: 出口地区与所选地区一致" \
                || echo "WARN: 出口地区 $TUNNEL_LOC ≠ 期望 $EXPECT_LOC（线路调度以服务端为准）"
        fi
    fi
fi

say "停止：force-stop 后 tun0 必须释放"
adb shell "am force-stop $PKG" 2>/dev/null || true
sleep 3
if adb shell "ip -o addr show tun0" 2>/dev/null | grep -q "tun0"; then
    fail "停止后 tun0 仍在"
else
    echo "stop: tun0 已释放 OK"
fi

say "结果"
if [ "${#FAILURES[@]}" -gt 0 ]; then
    echo "RESULT: FAIL（${#FAILURES[@]} 项硬门未过）"
    for f in "${FAILURES[@]}"; do echo "  - $f"; done
    exit 1
fi
if [ "$EGRESS_SKIPPED" = "1" ]; then
    echo "RESULT: SKIP（核心 3 门通过；出口门 SKIP：环境无外网，未验证真实出口，不计 PASS）"
    exit 0
fi
echo "RESULT: PASS（核心 3 门 + SOCKS5 真实出口均通过）"