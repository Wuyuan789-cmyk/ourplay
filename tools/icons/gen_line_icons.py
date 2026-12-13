#!/usr/bin/env python3
"""生成整套「线性（描边）」24dp 图标。

为什么自己画：Material 很多图标是填充形（filled/实心轮廓），24dp 下就是一团色块，
用户在深色主题里会觉得「图标全是方块/错的」。这里统一成 strokeWidth=1.7、无填充的线形，
视觉重量一致，配任何主题色都清楚。

跑法：python3 tools/icons/gen_line_icons.py
自检：每个图标光栅化后统计「墨迹占外接矩形比例」，>55% 判为过实。
"""
import io
import math
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.abspath(os.path.join(HERE, "..", ".."))
OUT = os.path.join(REPO, "android/app/src/main/res/drawable")

W = 24.0
C = 12.0
STROKE = 1.7


def n(v):
    s = f"{v:.2f}".rstrip("0").rstrip(".")
    return "0" if s in ("-0", "") else s


def pt(r, deg, cx=C, cy=C):
    a = math.radians(deg)
    return cx + r * math.cos(a), cy + r * math.sin(a)


def arc(r, a0, a1, cx=C, cy=C, steps=24):
    d = ""
    for i in range(steps + 1):
        x, y = pt(r, a0 + (a1 - a0) * i / steps, cx, cy)
        d += ("M" if i == 0 else "L") + f"{n(x)},{n(y)}"
    return d


def circle(r, cx=C, cy=C):
    x, y = pt(r, 180, cx, cy)
    return f"M{n(x)},{n(y)}a{n(r)},{n(r)} 0 1,0 {n(2*r)},0a{n(r)},{n(r)} 0 1,0 {n(-2*r)},0"


def line(x1, y1, x2, y2):
    return f"M{n(x1)},{n(y1)}L{n(x2)},{n(y2)}"


def rounded_rect(x, y, w, h, r):
    return (
        f"M{n(x+r)},{n(y)}H{n(x+w-r)}A{n(r)},{n(r)} 0 0 1 {n(x+w)},{n(y+r)}"
        f"V{n(y+h-r)}A{n(r)},{n(r)} 0 0 1 {n(x+w-r)},{n(y+h)}"
        f"H{n(x+r)}A{n(r)},{n(r)} 0 0 1 {n(x)},{n(y+h-r)}"
        f"V{n(y+r)}A{n(r)},{n(r)} 0 0 1 {n(x+r)},{n(y)}Z"
    )


ICONS = {}


def icon(name):
    def deco(fn):
        ICONS[name] = fn
        return fn
    return deco


@icon("ic_tab_power")
def _power():
    # 电源：缺口朝上的圆环 + 竖线
    return [arc(6.4, -35, 215), line(12, 4.6, 12, 11.4)]


@icon("ic_tab_settings")
def _settings():
    # 滑杆（比齿轮更清楚）：三条横线 + 三个旋钮
    parts = []
    for y, knob_x in ((6.5, 15.0), (12.0, 9.0), (17.5, 14.0)):
        parts.append(line(3.5, y, 20.5, y))
        parts.append(circle(1.9, knob_x, y))
    return parts


@icon("ic_shield")
def _shield():
    # 盾：上平下尖
    d = "M12,3.2L19.2,6.1V11.4C19.2,15.9 16.2,19.3 12,20.8C7.8,19.3 4.8,15.9 4.8,11.4V6.1Z"
    return [d]


@icon("ic_vpn_key")
def _key():
    return [circle(3.1, 9.2, 9.2), line(11.4, 12.4, 20.2, 12.4), line(17.4, 12.4, 17.4, 15.4), line(14.6, 12.4, 14.6, 14.6)]


@icon("ic_theme")
def _theme():
    # 太阳（外观）
    parts = [circle(4.6)]
    for k in range(8):
        a = k * 45.0
        x1, y1 = pt(7.4, a)
        x2, y2 = pt(9.8, a)
        parts.append(line(x1, y1, x2, y2))
    return parts


@icon("ic_power")
def _power_small():
    return [arc(6.0, -35, 215), line(12, 5.2, 12, 11.2)]


@icon("ic_perm_notifications")
def _bell():
    # 铃铛：拱形 + 底沿 + 铃舌
    d = ("M6.4,16.4V11.2C6.4,8.1 8.9,5.6 12,5.6C15.1,5.6 17.6,8.1 17.6,11.2V16.4"
         "M4.8,16.4H19.2")
    return [d, line(12, 18.6, 12, 19.6), arc(1.5, 0, 360, 12, 19.6, steps=12)]


@icon("ic_perm_battery")
def _battery():
    # 只画外框 + 电极 + 一道闪电折线（折线比实心闪电细得多）
    return [
        rounded_rect(3.2, 7.4, 13.6, 9.2, 2.0),
        line(18.6, 10.6, 18.6, 13.4),
        "M11.0,9.2L9.4,12.0H11.2L10.0,14.8",
    ]


@icon("ic_perm_alarm")
def _alarm():
    return [
        circle(7.6),
        line(12, 7.0, 12, 12.0),
        line(12, 12.0, 15.2, 13.6),
        "M4.6,4.0L2.8,5.9", "M19.4,4.0L21.2,5.9",
    ]


@icon("ic_perm_admin")
def _admin():
    return [
        "M12,3.4L19.0,6.2V11.4C19.0,15.7 16.1,19.0 12,20.6C7.9,19.0 5.0,15.7 5.0,11.4V6.2Z",
        "M9.2,11.9L11.3,14L15.2,10.1",
    ]


@icon("ic_log")
def _log():
    # 折角文档 + 两条短线，比满框三行细
    return [
        "M6.2,3.6H13.0L17.8,8.4V19.2C17.8,19.9 17.2,20.4 16.5,20.4H6.2C5.5,20.4 4.9,19.9 4.9,19.2V4.8C4.9,4.1 5.5,3.6 6.2,3.6Z",
        "M13.0,3.6V8.4H17.8",
        line(7.8, 13.2, 14.8, 13.2),
        line(7.8, 16.6, 12.4, 16.6),
    ]


@icon("ic_refresh")
def _refresh():
    # 环形箭头（重新测速）
    return [arc(6.6, -60, 200), "M12,3.0L15.0,6.0L12,9.0", arc(6.6, 120, 380) if False else "M12,20.8L9.0,17.8L12,14.8"]


@icon("ic_back")
def _back():
    return ["M14.6,5.4L8.0,12.0L14.6,18.6"]


@icon("ic_check")
def _check():
    return ["M4.8,12.6L9.8,17.6L19.2,6.8"]


@icon("ic_nodes")
def _nodes():
    # 节点：三圆 + 连线（拓扑感）
    return [
        circle(2.1, 6.0, 6.0),
        circle(2.1, 18.0, 6.0),
        circle(2.1, 12.0, 18.2),
        line(7.9, 6.9, 10.3, 16.6),
        line(16.1, 6.9, 13.7, 16.6),
        line(8.1, 6.0, 15.9, 6.0),
    ]


@icon("ic_update")
def _update():
    return [
        line(12, 4.0, 12, 13.6),
        "M7.6,9.4L12,13.8L16.4,9.4",
        "M4.6,17.2H19.4",
        line(8.4, 20.2, 15.6, 20.2),
    ]


def coverage(d: str, stroke: str) -> float:
    try:
        import cairosvg
        from PIL import Image
        svg = ('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" width="96" height="96">'
               f'<path d="{d}" fill="none" stroke="#000" stroke-width="{stroke}" '
               'stroke-linecap="round" stroke-linejoin="round"/></svg>')
        png = cairosvg.svg2png(bytestring=svg.encode(), output_width=96, output_height=96)
        img = Image.open(io.BytesIO(png)).convert("RGBA")
        px = img.load()
        pts = [(x, y) for y in range(96) for x in range(96) if px[x, y][3] > 40]
        if not pts:
            return -1.0
        xs = [a for a, _ in pts]
        ys = [b for _, b in pts]
        box = (max(xs) - min(xs) + 1) * (max(ys) - min(ys) + 1)
        return len(pts) / box
    except Exception:
        return -1.0


def main():
    bad = []
    for name, fn in ICONS.items():
        parts = fn()
        merged = " ".join(parts)
        cov = coverage(merged, str(STROKE))
        xml = f'''<?xml version="1.0" encoding="utf-8"?>
<!-- 线性图标（自绘描边）；由 tools/icons/gen_line_icons.py 生成，勿手改 -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="24"
    android:viewportHeight="24">
    <path
        android:pathData="{merged}"
        android:strokeColor="#000000"
        android:strokeWidth="{STROKE}"
        android:strokeLineCap="round"
        android:strokeLineJoin="round"
        android:fillColor="#00000000" />
</vector>
'''
        open(os.path.join(OUT, f"{name}.xml"), "w").write(xml)
        flag = ""
        if cov > 0.55:
            flag = "  ⚠ 过实"
            bad.append(name)
        print(f"{name:22s} coverage={cov*100:5.1f}%{flag}")
    if bad:
        print("\n需要再调细的图标:", bad)
        sys.exit(1)


if __name__ == "__main__":
    main()
