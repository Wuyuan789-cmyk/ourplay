#!/usr/bin/env python3
"""生成 App 图标（Android 自适应图标，108dp 画布，安全区半径 33dp）。

Material 图标语言：纯色背景（无渐变、无柔光）、前景只用一种实色、形状靠负空间表达。
母题：实心盾牌 + 负空间闪电（安全 + 加速），两臂等粗，全部落在 66dp 安全圆内。
前景与单色层共用同一几何，单色层交给系统按主题着色。
跑法：python3 tools/mucha/gen_app_icon.py   （幂等，重跑覆盖）
"""
import os

HERE = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(HERE, "..", "..", "android", "app", "src", "main", "res")

W = 108.0          # 自适应图标画布
SAFE = 33.0        # 安全区半径（66dp 直径，系统遮罩不会裁掉）

BLUE = "#4C7DFF"          # 背景实色（Material 单色底）
WHITE = "#FFFFFF"

# 新年档：朱砂渐变底 + 鎏金盾牌（与新年色板 headerStart/headerEnd、goldTrim 同源）
CINNABAR_START = "#B52924"
CINNABAR_END = "#DE5A37"
GOLD = "#FFE7B8"

# 盾牌：平顶 + 3.5dp 圆角，两侧收腰后向下汇成圆底尖；所有点在安全区内
# 闪电用 evenOdd 挖孔透出背景，上下两臂等粗（≈5.5dp），肩宽一档水平错位
SHIELD = (
    "M39.5,32 L68.5,32 Q72,32 72,35.5 L72,48 Q72,65.5 54,77 "
    "Q36,65.5 36,48 L36,35.5 Q36,32 39.5,32 Z "
    "M56.5,40 L46,58.5 L50.6,58.5 L50.5,69 L62,51 L56.5,51 Z"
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
    """背景：单色铺满画布。Material 图标不用渐变/柔光，靠前景对比拉开层次。"""
    return vector(
        f'''    <path android:fillColor="{BLUE}" android:pathData="M0,0h108v108h-108z" />''',
        "App 图标背景（实色）",
    )


def gen_foreground():
    """前景：白色实心盾牌，闪电以负空间挖空，透出下面的实色背景。"""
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


def gen_newyear_background():
    """新年背景：朱砂斜向渐变（普通档是纯色，节日这套允许一层渐变）。"""
    body = f'''    <path android:pathData="M0,0h108v108h-108z">
        <aapt:attr name="android:fillColor">
            <gradient
                android:type="linear"
                android:startX="0"
                android:startY="0"
                android:endX="{W:g}"
                android:endY="{W:g}">
                <item android:offset="0" android:color="{CINNABAR_START}" />
                <item android:offset="1" android:color="{CINNABAR_END}" />
            </gradient>
        </aapt:attr>
    </path>'''
    out = vector(body, "App 图标背景（新年·朱砂渐变）")
    return out.replace(
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"',
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n    xmlns:aapt="http://schemas.android.com/aapt"',
    )


def gen_newyear_foreground():
    """新年前景：同一枚盾牌，改成鎏金实色；闪电仍是负空间。"""
    return vector(
        f'''    <path
        android:fillColor="{GOLD}"
        android:fillType="evenOdd"
        android:pathData="{SHIELD}" />''',
        "App 图标前景（新年·鎏金盾牌 + 负空间闪电）",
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
        "<!-- 自适应图标：实色背景 + 盾牌/负空间闪电 + 主题单色层 -->\n"
        '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
        '    <background android:drawable="@drawable/ic_launcher_background" />\n'
        '    <foreground android:drawable="@drawable/ic_launcher_foreground" />\n'
        '    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />\n'
        "</adaptive-icon>\n"
    )
    for name in ("ic_launcher", "ic_launcher_round"):
        write(os.path.join(RES, "mipmap-anydpi-v26", f"{name}.xml"), adaptive)

    # ---- 新年档（activity-alias LauncherNewYear 用）----
    write(os.path.join(RES, "drawable", "ic_launcher_background_newyear.xml"), gen_newyear_background())
    write(os.path.join(RES, "drawable", "ic_launcher_foreground_newyear.xml"), gen_newyear_foreground())
    write(os.path.join(RES, "drawable", "ic_launcher_monochrome_newyear.xml"), gen_monochrome())
    festive = (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        "<!-- 自适应图标（新年档）：朱砂渐变底 + 鎏金盾牌 + 主题单色层 -->\n"
        '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
        '    <background android:drawable="@drawable/ic_launcher_background_newyear" />\n'
        '    <foreground android:drawable="@drawable/ic_launcher_foreground_newyear" />\n'
        '    <monochrome android:drawable="@drawable/ic_launcher_monochrome_newyear" />\n'
        "</adaptive-icon>\n"
    )
    for name in ("ic_launcher_newyear", "ic_launcher_newyear_round"):
        write(os.path.join(RES, "mipmap-anydpi-v26", f"{name}.xml"), festive)


if __name__ == "__main__":
    main()