#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""两套口径的格子表对照：全市场 / 6% 阈值池 / 严格笔池。

只读三份 winrate*.json，输出 markdown 表格 + 一句话结论。不改任何数据。

用法：python3 compare_bi.py            # 打到 stdout
     python3 compare_bi.py --md out.md
"""
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
FILE = [("全市场（线上旧表）", "winrate.json"),
        ("6% 阈值池", "winrate_zigzag_pool.json"),
        ("严格笔池", "winrate_strict.json")]


def load(name):
    p = os.path.join(HERE, name)
    if not os.path.exists(p):
        return None
    try:
        return json.load(open(p, encoding="utf-8"))
    except Exception:
        return None


def fmt(v):
    return "—" if v is None else "%+.2f" % v


def main():
    out = []
    data = [(lb, load(fn)) for lb, fn in FILE]
    avail = [(lb, d) for lb, d in data if d]
    out.append("# 格子表对照（结构档 × 加分档 → 净期望，扣 0.15% 成本）\n")
    meta = []
    for lb, d in avail:
        m = d.get("meta") or {}
        meta.append("- %s：样本 %s 条 / 股票 %s / 区间 %s，近250日样本见各格"
                    % (lb, m.get("sample"), m.get("stocks"), m.get("span")))
    out.append("\n".join(meta) + "\n")

    # 每格：n 与 exp[3]（T+4）
    for col, idx, title in (("n", None, "样本数"), ("exp", 3, "T+4 净期望 %"), ("wr", 3, "T+4 胜率 %")):
        head = "| 格子 | " + " | ".join(lb for lb, _ in avail) + " |"
        sep = "|---" * (len(avail) + 1) + "|"
        rows = [head, sep]
        keys = sorted(set(k for _, d in avail for k in (d.get("cells") or {})))
        for k in keys:
            vals = []
            for lb, d in avail:
                c = (d.get("cells") or {}).get(k)
                if not c:
                    vals.append("—")
                elif col == "n":
                    vals.append(str(c.get("n")))
                else:
                    v = (c.get(col) or [])
                    vals.append(fmt(v[idx]) if len(v) > idx and v[idx] is not None else "—")
            rows.append("| %s | %s |" % (k, " | ".join(vals)))
        out.append("## %s\n" % title + "\n".join(rows) + "\n")

    # 近 250 日 T+4
    head = "| 格子 | " + " | ".join(lb for lb, _ in avail) + " |"
    sep = "|---" * (len(avail) + 1) + "|"
    rows = [head, sep]
    keys = sorted(set(k for _, d in avail for k in (d.get("cells") or {})))
    for k in keys:
        vals = []
        for lb, d in avail:
            c = (d.get("cells") or {}).get(k) or {}
            r = c.get("r250") or {}
            e = r.get("exp") or []
            vals.append(fmt(e[3]) if len(e) > 3 else "样本不足")
        rows.append("| %s | %s |" % (k, " | ".join(vals)))
    out.append("## 近 250 个交易日 T+4 净期望 %\n" + "\n".join(rows) + "\n")

    # 一句话结论：两套池子在多少格上符号相反
    if len(avail) >= 3:
        a = avail[1][1].get("cells") or {}
        b = avail[2][1].get("cells") or {}
        both = [k for k in a if k in b and (a[k].get("exp") or [0] * 4)[3] is not None
                and (b[k].get("exp") or [0] * 4)[3] is not None]
        flip = [k for k in both if (a[k]["exp"][3] > 0) != (b[k]["exp"][3] > 0)]
        pos_a = [k for k in both if a[k]["exp"][3] > 0]
        pos_b = [k for k in both if b[k]["exp"][3] > 0]
        out.append("## 结论\n")
        out.append("- 6%% 阈值池 T+4 净期望为正的格子 %d 个；严格笔池 %d 个；两边符号相反的格子 %d 个（%s）"
                   % (len(pos_a), len(pos_b), len(flip), "、".join(flip) if flip else "无"))
        out.append("- 符号相反的格子说明：同一档位在两套口径下结论不同，不能共用一张表。\n")

    txt = "\n".join(out)
    md = None
    if "--md" in sys.argv:
        md = sys.argv[sys.argv.index("--md") + 1]
        open(md, "w", encoding="utf-8").write(txt)
        print("写出 %s" % md)
    else:
        print(txt)


if __name__ == "__main__":
    main()
