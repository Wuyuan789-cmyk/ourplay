#!/usr/bin/env python3
"""生成 App 图标（Android 自适应图标，108dp 画布，安全区半径 33dp）。

母题：实心盾牌 + 负空间闪电（安全 + 加速），配蓝紫渐变背景与左上柔光。
前景与单色层共用同一几何，单色层交给系统按主题着色。
跑法：python3 tools/mucha/gen_app_icon.py   （幂等，重跑覆盖）
"""
import os

HERE = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(HERE, "..", "..", "android", "app", "src", "main", "res")

W = 108.0          # 自适应图标画布
SAFE = 33.0        # 安全区半径（66dp 直径，系统遮罩不会裁掉）

BLUE = "#4C7DFF"        # 渐变起点（左上）
VIOLET = "#6B3BF0"      # 渐变终点（右下）
WHITE = "#FFFFFF"

# 盾牌：上沿平直，两侧收腰后向下汇成尖角，所有点都在安全区内
SHIELD = (
    "M54,24 L32,33 L32,50 Q32,70 54,85 Q76,70 76,50 L76,33 Z "
    # 负空间闪电（evenOdd 挖孔）：上下两段错位，形成加速符号
    "M57,37 L43,58 L52,58 L49,74 L65,52 L56,52 Z"
)


def vector(body, comment):
    return (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        f"<!-- {comment}：由 tools/mucha/gen_app_icon.py 生成，改参数请改脚本并重跑 -->\n"
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        f'    android:width="{W:g}dp"\n    android:height="{W:g}dp"\n'
        f'    android:viewportWidth="{W:g}"\n    android:viewportHeight="{W:g}">\n'
        + body
        + "\n</vector>\n"
    )


def gen_background():
    """背景：蓝紫线性渐变 + 左上径向柔光，给扁平色面一点纵深。"""
    return vector(
        f'''    <path android:pathData="M0,0h108v108h-108z">
        <aapt:attr xmlns:aapt="http://schemas.android.com/aapt" name="android:fillColor">
            <gradient
                android:type="linear"
                android:startX="4"
                android:startY="4"
                android:endX="104"
                android:endY="104"
                android:startColor="{BLUE}"
                android:endColor="{VIOLET}" />
        </aapt:attr>
    </path>
    <path android:pathData="M54,54m-46,0a46,46 0 1,0 92,0a46,46 0 1,0 -92,0">
        <aapt:attr xmlns:aapt="http://schemas.android.com/aapt" name="android:fillColor">
            <gradient
                android:type="radial"
                android:centerX="38"
                android:centerY="34"
                android:gradientRadius="62"
                android:startColor="#3DFFFFFF"
                android:endColor="#00FFFFFF" />
        </aapt:attr>
    </path>''',
        "App 图标背景（蓝紫渐变 + 柔光）",
    )


def gen_foreground():
    """前景：白色实心盾牌，闪电以负空间挖空，透出背景渐变。"""
    return vector(
        f'''    <path
        android:fillColor="{WHITE}"
        android:fillType="evenOdd"
        android:pathData="{SHIELD}" />''',
        "App 图标前景（盾牌 + 负空间闪电）",
    )


def gen_monochrome():
    """Android 13+ 主题图标：单一颜色，系统按主题着色，保留同样的挖孔。"""
    return vector(
        f'''    <path
        android:fillColor="#000000"
        android:fillType="evenOdd"
        android:pathData="{SHIELD}" />''',
        "App 图标单色层（主题图标）",
    )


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
        "<!-- 自适应图标：盾牌 + 负空间闪电（背景渐变 / 前景 / 主题单色层） -->\n"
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