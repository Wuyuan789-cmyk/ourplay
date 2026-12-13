#!/usr/bin/env python3
"""生成穆夏风格 App 图标（Android 自适应图标，108dp 画布，安全区 66dp）。

母题：圆形勋章 + 放射点环（穆夏光环）+ 中央电源符号（加速/开关语义）+ 左右卷草。
跑法：python3 tools/mucha/gen_app_icon.py   （幂等，重跑覆盖）
"""
import math
import os

HERE = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(HERE, "..", "..", "android", "app", "src", "main", "res")

W = 108.0          # 自适应图标画布
C = 54.0           # 圆心
SAFE = 33.0        # 安全区半径（66dp 直径）

GOLD = "#007AFF"          # FlClash 主色（iOS 蓝）
GOLD_DEEP = "#0061A4"       # 深一档蓝（描边/阴影）
GOLD_SOFT = "#9FCAFF"       # 浅蓝（内环）
PAPER = "#F7F9FF"            # FlClash 表面色
PAPER_DEEP = "#D6E3FF"       # primaryContainer
TERRACOTTA = "#4FA9FF"       # 渐变高光蓝（原赤陶位）


def n(v):
    s = f"{v:.2f}".rstrip("0").rstrip(".")
    return "0" if s in ("-0", "") else s


def pt(r, deg, cx=C, cy=C):
    a = math.radians(deg)
    return cx + r * math.cos(a), cy + r * math.sin(a)


def circle(r, cx=C, cy=C):
    x0, y0 = pt(r, 180, cx, cy)
    return f"M{n(x0)},{n(y0)}a{n(r)},{n(r)} 0 1,0 {n(2 * r)},0a{n(r)},{n(r)} 0 1,0 {n(-2 * r)},0"


def arc(r, from_deg, to_deg, cx=C, cy=C, steps=32):
    """圆弧采样成折线（不用 A 弧语法：部分渲染器/老 WebView 解析不稳，折线到处都能画）。"""
    pts = []
    for i in range(steps + 1):
        a = from_deg + (to_deg - from_deg) * i / steps
        pts.append(pt(r, a, cx, cy))
    d = f"M{n(pts[0][0])},{n(pts[0][1])}"
    for x, y in pts[1:]:
        d += f"L{n(x)},{n(y)}"
    return d


def dot_ring(r, count, dot_r, cx=C, cy=C, phase=-90.0):
    parts = []
    for i in range(count):
        x, y = pt(r, phase + 360.0 * i / count, cx, cy)
        parts.append(circle(dot_r, x, y))
    return " ".join(parts)


def petal(angle_deg, r_base, r_tip, half_w, cx=C, cy=C):
    """放射叶瓣：从 r_base 到 r_tip 的尖叶。"""
    ux, uy = math.cos(math.radians(angle_deg)), math.sin(math.radians(angle_deg))
    px_, py_ = -uy, ux
    bx, by = cx + r_base * ux, cy + r_base * uy
    tx, ty = cx + r_tip * ux, cy + r_tip * uy
    mid = (r_base + r_tip) / 2
    mx, my = cx + mid * ux, cy + mid * uy
    l1x, l1y = mx + half_w * px_, my + half_w * py_
    l2x, l2y = mx - half_w * px_, my - half_w * py_
    return (
        f"M{n(bx)},{n(by)}Q{n(l1x)},{n(l1y)} {n(tx)},{n(ty)}"
        f"Q{n(l2x)},{n(l2y)} {n(bx)},{n(by)}Z"
    )


def leaf_curl(sign, cx=C, cy=C):
    """左右对称卷草：从勋章内侧伸出，末端勾卷。sign=+1 右、-1 左。"""
    def m(x, y):
        return cx + sign * x, cy + y
    p = [
        ("M", m(23.0, 5.5)),
        ("C", m(28.0, 3.4), m(31.0, 7.0), m(30.6, 11.2)),
        ("C", m(30.2, 15.0), m(27.4, 17.4), m(25.2, 16.4)),
    ]
    out = []
    for seg in p:
        if seg[0] == "M":
            out.append(f"M{n(seg[1][0])},{n(seg[1][1])}")
        else:
            out.append(
                "C" + " ".join(f"{n(x)},{n(y)}" for x, y in seg[1:])
            )
    return " ".join(out)


def vector(width, height, viewport, body):
    return (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        "<!-- 穆夏风格 App 图标：由 tools/mucha/gen_app_icon.py 生成，改参数请改脚本并重跑 -->\n"
        f'<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        f'    android:width="{width}dp"\n    android:height="{height}dp"\n'
        f'    android:viewportWidth="{viewport}"\n    android:viewportHeight="{viewport}">\n'
        + body
        + "\n</vector>\n"
    )


def path(name, data, color, alpha=None, stroke=None, fill=None):
    attrs = [f'android:name="{name}"']
    if fill or (fill is None and stroke is None):
        attrs.append(f'android:fillColor="{color}"')
        if alpha is not None:
            attrs.append(f'android:fillAlpha="{alpha}"')
    if stroke:
        attrs.append('android:fillColor="#00000000"')
        attrs.append(f'android:strokeColor="{color}"')
        attrs.append(f'android:strokeWidth="{n(stroke)}"')
        attrs.append('android:strokeLineCap="round"')
        attrs.append('android:strokeLineJoin="round"')
        if alpha is not None:
            attrs.append(f'android:strokeAlpha="{alpha}"')
    attrs.append(f'android:pathData="{data}"')
    return "    <path\n        " + "\n        ".join(attrs) + " />"


def gen_background():
    """背景：羊皮纸径向渐变 + 一圈极淡金环（勋章外沿）。"""
    body = f'''    <path android:pathData="M0,0h108v108h-108z">
        <aapt:attr xmlns:aapt="http://schemas.android.com/aapt" name="android:fillColor">
            <gradient
                android:type="radial"
                android:centerX="54"
                android:centerY="46"
                android:gradientRadius="78"
                android:startColor="{PAPER}"
                android:endColor="{PAPER_DEEP}" />
        </aapt:attr>
    </path>
''' + path("halo", circle(37.5), GOLD_SOFT, alpha=0.55, stroke=1.2)
    return vector(W, W, W, body)


def gen_foreground():
    parts = []
    # 外勋章环 + 放射点环 + 内细环（穆夏光环）
    parts.append(path("ring_outer", circle(30.0), GOLD, alpha=0.95, stroke=1.5))
    parts.append(path("dots", dot_ring(26.0, 20, 0.95), GOLD, alpha=0.9))
    parts.append(path("petals", " ".join(petal(-90 + i * 30, 27.6, 31.4, 1.15) for i in range(12)), GOLD_DEEP, alpha=0.55))
    parts.append(path("ring_inner", circle(21.5), GOLD_SOFT, alpha=0.9, stroke=0.8))
    # 左右卷草
    parts.append(path("curl_left", leaf_curl(-1), GOLD_DEEP, alpha=0.75, stroke=1.15))
    parts.append(path("curl_right", leaf_curl(1), GOLD_DEEP, alpha=0.75, stroke=1.15))
    # 中央闪电（加速语义）：赤陶填充 + 金色描边，压在勋章中央
    bolt = "M57.5,30.5L41.5,57.5H51.5L48.5,77.5L70.5,48.5H57.5Z"
    parts.append(path("bolt_outline", bolt, GOLD_DEEP, alpha=0.95, stroke=2.2))
    parts.append(path("bolt", bolt, TERRACOTTA, alpha=1.0))
    # 花蕊点
    parts.append(path("core_dot", circle(1.8), GOLD_DEEP, alpha=0.9))
    # 整体缩 96%（以圆心为基准）：实测最外墨点 33.6dp，略超自适应图标安全区 33dp
    body = (
        '    <group android:scaleX="0.96" android:scaleY="0.96" '
        'android:pivotX="54" android:pivotY="54">\n'
        + "\n".join("    " + line for line in "\n".join(parts).split("\n"))
        + "\n    </group>"
    )
    return vector(W, W, W, body)


def gen_monochrome():
    """Android 13+ 主题图标（单色）：只保留轮廓，系统按主题着色。"""
    parts = [
        path("ring_outer", circle(30.0), "#000000", stroke=1.5),
        path("dots", dot_ring(26.0, 20, 0.95), "#000000"),
        path("ring_inner", circle(21.5), "#000000", stroke=0.8),
        path("curl_left", leaf_curl(-1), "#000000", stroke=1.15),
        path("curl_right", leaf_curl(1), "#000000", stroke=1.15),
        path("bolt", "M57.5,30.5L41.5,57.5H51.5L48.5,77.5L70.5,48.5H57.5Z", "#000000"),
    ]
    return vector(W, W, W, "\n".join(parts))


def write(path_, content):
    os.makedirs(os.path.dirname(path_), exist_ok=True)
    with open(path_, "w", encoding="utf-8") as f:
        f.write(content)
    print("wrote", os.path.relpath(path_, RES))


def main():
    write(os.path.join(RES, "drawable", "ic_launcher_background.xml"), gen_background())
    write(os.path.join(RES, "drawable", "ic_launcher_foreground.xml"), gen_foreground())
    write(os.path.join(RES, "drawable", "ic_launcher_monochrome.xml"), gen_monochrome())
    adaptive = (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        "<!-- 穆夏风格自适应图标：背景(羊皮纸+金环) + 前景(勋章+点环+电源符号) + 主题单色层 -->\n"
        '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
        '    <background android:drawable="@drawable/ic_launcher_background" />\n'
        '    <foreground android:drawable="@drawable/ic_launcher_foreground" />\n'
        '    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />\n'
        "</adaptive-icon>\n"
    )
    for name in ("ic_launcher", "ic_launcher_round"):
        write(os.path.join(RES, "mipmap-anydpi-v26", f"{name}.xml"), adaptive)


if __name__ == "__main__":
    main()
