#!/usr/bin/env python3
"""在 uiautomator dump 里按文案找节点并点击。

匹配顺序：text 精确 → content-desc 精确 → text 包含 → content-desc 包含。
优先 clickable=true 的节点；--exclude-bottom 跳过屏幕底部 20% 的节点（底部导航栏页签）。
Compose 的合并语义会把一行里的多个 Text 用换行拼在一起，所以包含匹配是必要的。
"""
import re
import subprocess
import sys
import xml.etree.ElementTree as ET


def main() -> int:
    args = sys.argv[1:]
    if len(args) < 2:
        print("usage: ui_tap.py <dump.xml> [--exclude-bottom] <pattern>...")
        return 2
    dump = args[0]
    exclude_bottom = "--exclude-bottom" in args[1:]
    patterns = [a for a in args[1:] if a != "--exclude-bottom"]
    try:
        root = ET.parse(dump).getroot()
    except Exception as e:
        print(f"dump 不可解析: {e}")
        return 1

    nodes = []
    for n in root.iter("node"):
        m = re.findall(r"-?\d+", n.get("bounds") or "")
        if len(m) != 4:
            continue
        x1, y1, x2, y2 = map(int, m)
        nodes.append(
            dict(
                text=n.get("text") or "",
                desc=n.get("content-desc") or "",
                clickable=n.get("clickable") == "true",
                cx=(x1 + x2) // 2,
                cy=(y1 + y2) // 2,
                y2=y2,
            )
        )
    if not nodes:
        print("dump 里没有可点击节点")
        return 1
    screen_h = max(n["y2"] for n in nodes) or 1

    def match_level(n, p):
        if n["text"] == p:
            return 0
        if n["desc"] == p:
            return 1
        if p in n["text"]:
            return 2
        if p in n["desc"]:
            return 3
        return None

    def visible(n):
        return not (exclude_bottom and n["cy"] > screen_h * 0.80)

    for p in patterns:
        hits = []
        for n in nodes:
            lv = match_level(n, p)
            if lv is not None and visible(n):
                hits.append((lv, n))
        if hits:
            # 可点击节点优先：同一段文案可能同时出现在不可点的分组标题和可点行里；
            # 同档再看匹配等级与纵向位置
            hits.sort(key=lambda t: (not t[1]["clickable"], t[0], t[1]["cy"]))
            n = hits[0][1]
            print(f"tap {p!r} at ({n['cx']},{n['cy']}) text={n['text']!r} desc={n['desc']!r}")
            subprocess.run(
                ["adb", "shell", "input", "tap", str(n["cx"]), str(n["cy"])], check=True
            )
            return 0
    print(f"not found: {patterns}")
    return 1


if __name__ == "__main__":
    sys.exit(main())
