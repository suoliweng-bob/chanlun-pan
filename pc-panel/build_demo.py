#!/usr/bin/env python3
"""把 core 跑出的 panel.json 渲染成一个自包含的 index.html（数据内嵌，双击即开）。"""
import os
import sys

import panel_lib

ROOT = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(ROOT, "web", "index.html")


def main():
    try:
        data = panel_lib.pack(cost_ms=os.environ.get("RUN_COST_MS", ""))
    except FileNotFoundError:
        print("缺 panel.json，先跑 Runner", file=sys.stderr)
        return 1
    data.pop("ver", None)
    data.pop("tblver", None)
    html = panel_lib.render(data)
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    open(OUT, "w", encoding="utf-8").write(html)
    print(f"OK {OUT} {len(html)/1024:.1f}KB rows={len(data['rows'])}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
