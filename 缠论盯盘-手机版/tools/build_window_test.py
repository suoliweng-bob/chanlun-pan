#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""方案7 滚动窗口长度回测：规则 B（z=1、阈值0.30）固定，只变窗口 W。

每个 W 给出：
  · 逐年 net / 胜率 / 日均票数（坏环境 2026 是否仍不亏）
  · 2026 逐月出票数（短窗口转好响应是否更快）
  · 空窗天数占比（0 出票的交易日比例）
口径复用 recalc_gate（同一套 day_cells），只把 roll 的 W 参数化。
"""
import io
import json
import os

import numpy as np

from recalc_gate import panel, build_cells, day_cells, roll, NCELL

HERE = os.path.dirname(os.path.abspath(__file__))
WINDOWS = [60, 120, 180, 250]
THR = 0.30


def evaluate(W, codes, dates, trad, r4, C, H, L, V):
    cid, ch, C2, amt20 = build_cells(codes, C, H, L, V)
    net = r4 - 0.0015
    ok = np.isfinite(net) & trad
    n, T = net.shape

    d = day_cells(net, cid, ok)
    hav = (d["cnt"] > 0).astype(float)
    mu_day = np.where(d["cnt"] > 0, d["sum"] / np.maximum(d["cnt"], 1), 0)
    mu2_day = np.where(d["cnt"] > 0, (d["sum"] / np.maximum(d["cnt"], 1)) ** 2, 0)
    D = roll(hav, W)
    Ms = roll(mu_day, W)
    M2 = roll(mu2_day, W)
    mu = np.where(D > 0, Ms / np.maximum(D, 1), np.nan)
    var = np.where(D > 1, M2 / np.maximum(D, 1) - mu ** 2, np.nan)
    se = np.sqrt(np.maximum(var, 0) / np.maximum(D, 1))

    chpct = np.nan_to_num(ch, nan=0) * 100
    cand = (ok & (chpct >= -3) & (chpct <= 5.5)
            & np.isfinite(amt20) & (amt20 >= 5e7)
            & np.isfinite(C) & (C >= 3) & (C <= 150))

    years = np.array([x[:4] for x in dates])
    months = np.array([x[:6] for x in dates])
    bound = (mu - se) * 100.0
    yr, mo = {}, {}
    empty, total = 0, 0
    START = 250          # 统一评估起点，保证所有窗口时间段一致、可比
    for j in range(START, T):
        m = cand[:, j] & np.isfinite(mu[j, cid[:, j]])
        if m.sum() < 20:
            continue
        cc = cid[m, j]
        pas = bound[j, cc] >= THR
        pick = net[m, j][pas]
        pick = pick[np.isfinite(pick)]
        total += 1
        if pick.size == 0:
            empty += 1
        else:
            a = yr.setdefault(years[j], [[], []])
            a[0].extend(pick.tolist())
            a[1].append(pick.size)
            b = mo.setdefault(months[j], [[], []])
            b[0].extend(pick.tolist())
            b[1].append(pick.size)
    out = {"W": W, "yr": {}, "mo": {},
           "empty_ratio": round(empty / max(total, 1), 3)}
    for y, (vs, ks) in sorted(yr.items()):
        out["yr"][y] = {"net": round(float(np.mean(vs)) * 100, 3),
                        "win": round(float(np.mean([x > 0 for x in vs])) * 100, 1),
                        "pick": round(float(np.mean(ks)), 1)}
    for m, (vs, ks) in sorted(mo.items()):
        out["mo"][m] = {"net": round(float(np.mean(vs)) * 100, 3),
                        "pick": round(float(np.mean(ks)), 1)}
    return out


def main():
    codes, dates, trad, r4, C, H, L, V = panel()
    res = [evaluate(W, codes, dates, trad, r4, C, H, L, V) for W in WINDOWS]
    json.dump(res, io.open(os.path.join(HERE, "window_test.json"), "w", encoding="utf-8"),
              ensure_ascii=False, indent=1)

    print("%-6s %-10s %-26s %-10s" % ("窗口", "空窗占比", "逐年 net/胜率/票数", ""))
    for r in res:
        parts = []
        for y, v in sorted(r["yr"].items()):
            parts.append("%s %+.2f/胜%.0f/%d只" % (y, v["net"], v["win"], v["pick"]))
        print("W=%-4d %-10s %s" % (r["W"], r["empty_ratio"], "  ".join(parts)))

    print("\n2026 逐月（net / 日均票）：")
    print("%-8s" % "月份" + "".join("W=%-18d" % W for W in WINDOWS))
    allmo = sorted(set().union(*[set(r["mo"].keys()) for r in res]))
    for m in allmo:
        if not m.startswith("2026"):
            continue
        line = "%-8s" % m
        for r in res:
            v = r["mo"].get(m)
            line += "%-18s" % ("%+.2f/%d只" % (v["net"], v["pick"]) if v else "—")
        print(line)


if __name__ == "__main__":
    main()
