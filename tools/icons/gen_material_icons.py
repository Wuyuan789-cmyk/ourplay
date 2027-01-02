#!/usr/bin/env python3
"""把官方 Material Icons 的 24dp SVG 转成 Android vector drawable。

踩过的坑：SVG 里通常第一条 path 是透明的 24×24 占位框（`M0 0h24v24H0z` + fill="none"），
只取第一条会生成「实心方块」。这里改为：
- 解析所有 <path>，丢掉 fill="none" 的占位框与 `M0 0h24v24H0z` 这类整块矩形
- 多条路径合并成一条（各自以 M 开头，直接拼接就是合法的合成路径）
- 生成后用填充率自检：真正图标的墨迹覆盖率应明显小于整块（否则告警）
"""
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.abspath(os.path.join(HERE, "..", ".."))
DRAWABLE = os.path.join(REPO, "android/app/src/main/res/drawable")

# (输出名, 本地 svg 文件名)
ICONS = [
    ("ic_tab_power", "power.svg"),
    ("ic_tab_settings", "settings.svg"),
    ("ic_shield", "apps.svg"),              # 分应用代理：应用九宫格
    ("ic_vpn_key", "vpn_key.svg"),          # 连接模式
    ("ic_nodes", "hub.svg"),                # 节点：树状拓扑
    ("ic_theme", "brightness.svg"),         # 外观
    ("ic_style", "palette.svg"),            # 界面风格（与外观区分，避免重复图标）
    ("ic_perm_notifications", "notifications.svg"),
    ("ic_perm_battery", "battery.svg"),
    ("ic_perm_alarm", "alarm.svg"),
    ("ic_perm_admin", "verified_user.svg"),
    ("ic_log", "description.svg"),
    ("ic_update", "update.svg"),
    ("ic_check", "check.svg"),
    ("ic_refresh", "refresh.svg"),
    ("ic_power", "power.svg"),
    # 设置页语义拆分：同类条目不再共用同一个图标
    ("ic_route", "call_split.svg"),          # 分流模式：分叉
    ("ic_transition", "swap_horiz.svg"),     # 页面切换动画
    ("ic_motion", "slow_motion_video.svg"),  # 减少动效
    ("ic_festival", "auto_awesome.svg"),     # 节日主题：星光（celebration 礼花筒在小尺寸下辨识度差）
    ("ic_dark_mode", "dark_mode.svg"),       # 深色纯黑底
    ("ic_link", "link.svg"),                 # 实时连接
    ("ic_license", "article.svg"),           # 许可证全文
    ("ic_perm_popup", "open_in_new.svg"),    # 后台弹出界面
]

BOX_RE = re.compile(r"^M0[ ,.]?\d*\.?\d*[ ,.]?\d*v?24v?H0(\.\d+)?[hH]?0?z?$", re.I)


def extract_paths(svg: str) -> list[str]:
    out = []
    for tag in re.findall(r"<path[^>]*>", svg):
        d = re.search(r'\sd="([^"]+)"', tag)
        if not d:
            continue
        data = d.group(1).strip()
        fill_none = 'fill="none"' in tag or "fill='none'" in tag
        # 占位框：24x24 整块矩形（透明或无意义）
        is_box = re.match(r"^M\s*0[ ,.]+0?\d*[ ,.]+h\s*24[ ,.]+v\s*24[ ,.]*h\s*-?24[ ,.]*z?$", data, re.I) is not None
        if fill_none or is_box:
            continue
        out.append(data)
    return out


def coverage(d: str) -> float:
    """粗估墨迹覆盖率：用 cairosvg 光栅化后统计非透明像素比例。"""
    try:
        import cairosvg
        from PIL import Image
        import io
        svg = ('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" width="96" height="96">'
               f'<path d="{d}" fill="#000"/></svg>')
        png = cairosvg.svg2png(bytestring=svg.encode(), output_width=96, output_height=96)
        img = Image.open(io.BytesIO(png)).convert("RGBA")
        px = img.load()
        ink = sum(1 for y in range(96) for x in range(96) if px[x, y][3] > 40)
        return ink / (96 * 96)
    except Exception:
        return -1.0


def main():
    src_dir = sys.argv[1] if len(sys.argv) > 1 else "/tmp/micons"
    bad = []
    for out_name, svg_name in ICONS:
        path = os.path.join(src_dir, svg_name)
        if not os.path.exists(path):
            print(f"missing {svg_name}")
            continue
        paths = extract_paths(open(path).read())
        if not paths:
            print(f"!! {out_name}: 没有可用路径")
            bad.append(out_name)
            continue
        merged = " ".join(paths)
        cov = coverage(merged)
        xml = f'''<?xml version="1.0" encoding="utf-8"?>
<!-- 官方 Material Icons 24dp（Apache-2.0）；由 tools/icons/gen_material_icons.py 生成，勿手改 -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="24"
    android:viewportHeight="24">
    <path
        android:fillColor="#000000"
        android:pathData="{merged}" />
</vector>
'''
        os.makedirs(DRAWABLE, exist_ok=True)
        open(os.path.join(DRAWABLE, f"{out_name}.xml"), "w").write(xml)
        flag = ""
        if cov > 0.75:
            flag = "  ⚠ 覆盖率过高（疑似实心块）"
            bad.append(out_name)
        print(f"{out_name}: paths={len(paths)} coverage={cov*100:.1f}%{flag}")
    if bad:
        print("\n有问题的图标:", bad)
        sys.exit(1)


if __name__ == "__main__":
    main()
