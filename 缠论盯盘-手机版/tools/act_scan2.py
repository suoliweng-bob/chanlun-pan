# -*- coding: utf-8 -*-
"""台账层面：门槛上调后名单会变成几只（真实名单，不是全市场事件）"""
import json
import os
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
JOBS = [("pick_hist.jsonl", "6% 阈值口径"), ("pick_hist_strict.jsonl", "严格笔口径")]
THS = [0.3, 0.5, 0.8, 1.0, 1.2]


def load(fn):
    days = []
    for ln in open(os.path.join(HERE, fn), encoding="utf-8"):
        ln = ln.strip()
        if not ln:
            continue
        d = json.loads(ln)
        nets = [float(r.get("net") or 0) for r in d.get("rows", [])]
        days.append((d["day"], nets, int(d.get("n_pick") or 12)))
    return days


def main():
    L = ["# 台账层面：门槛上调后的名单规模", "",
         "来源 pick_hist*.jsonl（每天实际选出的 12 只及其 net），net 单位 %", ""]
    for fn, name in JOBS:
        days = load(fn)
        if not days:
            continue
        L.append("### %s（%d 个交易日，%s ~ %s）" % (name, len(days), days[0][0], days[-1][0]))
        L.append("")
        L.append("| 门槛 | 日均可选只数 | 可选只数中位 | 当日 0 只占比 | 当日 <3 只占比 | 原 12 只名单里被剔掉 |")
        L.append("|---|---|---|---|---|---|")
        for th in THS:
            cnt = []
            drop = []
            for day, nets, npick in days:
                c = sum(1 for n in nets if n >= th)
                cnt.append(c)
                base = len(nets)
                drop.append((base - c) / base if base else 0.0)
            cnt = np.array(cnt, dtype=float)
            L.append("| ≥%.1f%% | %.1f 只 | %.0f 只 | %.1f%% | %.1f%% | %.0f%% |"
                     % (th, cnt.mean(), np.median(cnt),
                        100.0 * (cnt == 0).mean(), 100.0 * (cnt < 3).mean(),
                        100.0 * float(np.mean(drop))))
        L.append("")
        # 现行 0.3 下每天 net 分布
        allnet = np.array([n for _, nets, _ in days for n in nets], dtype=float)
        qs = np.percentile(allnet, [10, 25, 50, 75, 90])
        L.append("现行 0.3%% 时 12 只名单 net 分位：P10 %.2f / P25 %.2f / 中位 %.2f / P75 %.2f / P90 %.2f"
                 % tuple(qs))
        L.append("")
    p = os.path.join(HERE, "..", "ACT门槛_名单规模.md")
    open(p, "w", encoding="utf-8").write("\n".join(L) + "\n")
    print("\n".join(L))


if __name__ == "__main__":
    main()
