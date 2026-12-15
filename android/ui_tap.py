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

    def candidates(pred):
        hits = [n for n in nodes if pred(n) and not (exclude_bottom and n["cy"] > screen_h * 0.80)]
        hits.sort(key=lambda n: (not n["clickable"], n["cy"]))
        return hits

    for p in patterns:
        for pred in (
            lambda n, p=p: n["text"] == p,
            lambda n, p=p: n["desc"] == p,
            lambda n, p=p: p in n["text"],
            lambda n, p=p: p in n["desc"],
        ):
            hits = candidates(pred)
            if hits:
                n = hits[0]
                print(f"tap {p!r} at ({n['cx']},{n['cy']}) text={n['text']!r} desc={n['desc']!r}")
                subprocess.run(
                    ["adb", "shell", "input", "tap", str(n["cx"]), str(n["cy"])], check=True
                )
                return 0
    print(f"not found: {patterns}")
    return 1


if __name__ == "__main__":
    sys.exit(main())
