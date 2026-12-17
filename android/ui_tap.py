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
    exact = "--exact" in args[1:]
    patterns = [a for a in args[1:] if a not in ("--exclude-bottom", "--exact")]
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
                x1=x1,
                y1=y1,
                x2=x2,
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
        # desc:/text: 前缀限定匹配来源：纯图标按钮（FAB）只能按 content-desc 找，
        # 否则「连接」会先命中顶部状态药丸的「未连接」。
        if p.startswith("desc:"):
            p = p[5:]
            if n["desc"] == p:
                return 0
            return 3 if p in n["desc"] else None
        if p.startswith("text:"):
            p = p[5:]
            if n["text"] == p:
                return 0
            return 2 if p in n["text"] else None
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

    def clickable_owner(n):
        # Compose 的 dump 里文字常在不可点子节点上、clickable=true 在父容器上：
        # 找包含该节点中心点的最小可点击节点；找不到返回 None
        if n["clickable"]:
            return n
        owners = [
            c for c in nodes
            if c["clickable"] and c["x1"] <= n["cx"] <= c["x2"] and c["y1"] <= n["cy"] <= c["y2"]
        ]
        return min(owners, key=lambda c: (c["x2"] - c["x1"]) * (c["y2"] - c["y1"])) if owners else None

    # fab: 兜底——点右下角最靠近角上的可点击节点（纯图标 FAB 没有文案时的保险）
    if "fab:" in patterns:
        max_x = max(x["x2"] for x in nodes) or 1
        cands = [
            n for n in nodes
            if n["clickable"] and n["cy"] < screen_h * 0.88 and n["cx"] > max_x * 0.70
        ]
        if cands:
            target = max(cands, key=lambda n: n["cx"] + n["cy"])
            print(f"tap fab: at ({target['cx']},{target['cy']}) desc={target['desc']!r}")
            subprocess.run(["adb", "shell", "input", "tap", str(target["cx"]), str(target["cy"])], check=True)
            return 0

    for p in patterns:
        hits = []
        for n in nodes:
            lv = match_level(n, p)
            if lv is None or (exact and lv > 1):
                continue
            if visible(n):
                owner = clickable_owner(n)
                hits.append((owner is None, lv, n["cy"], n, owner))
        if hits:
            # 能落到可点击节点的优先（同一段文案可能同时出现在分组标题和可点行里），
            # 同档再看匹配等级与纵向位置
            hits.sort(key=lambda t: (t[0], t[1], t[2]))
            _, _, _, n, owner = hits[0]
            target = owner if owner is not None else n
            print(f"tap {p!r} at ({target['cx']},{target['cy']}) text={n['text']!r} desc={n['desc']!r}")
            subprocess.run(
                ["adb", "shell", "input", "tap", str(target["cx"]), str(target["cy"])], check=True
            )
            return 0
    print(f"not found: {patterns}")
    return 1


if __name__ == "__main__":
    sys.exit(main())
