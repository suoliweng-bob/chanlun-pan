#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""LCB 参数敏感性：在 recalc_gate 同一套 walk-forward 框架上，扫描 z（减几个 SE）
与阈值，给出每种组合逐年 net / 胜率 / 日均票数，支撑「选哪一档」的决策。

口径与 recalc_gate.py 完全一致（复用其 panel/build_cells/day_cells/roll）：
  规则 = (mu - z*se)*100 >= 阈值；mu/se 为 250 日滚动日级均值与其标准误。
  z=0 等价于纯点估计；z=1 即已验证的规则 B。
"""
import io
import json
import os

import numpy as np

from recalc_gate import panel, build_cells, day_cells, roll, W, NCELL

HERE = os.path.dirname(os.path.abspath(__file__))


def main():
    codes, dates, trad, r4, C, H, L, V = panel()
    cid, ch, C2, amt20 = build_cells(codes, C, H, L, V)
    net = r4 - 0.15 / 100.0
    ok = np.isfinite(net) & trad
    n, T = net.shape

    d = day_cells(net, cid, ok)
    hav = (d["cnt"] > 0).astype(float)
    mu_day = np.where(d["cnt"] > 0, d["sum"] / np.maximum(d["cnt"], 1), 0.0)
    mu2_day = np.where(d["cnt"] > 0, (d["sum"] / np.maximum(d["cnt"], 1)) ** 2, 0.0)
    D = roll(hav, W)
    Ms = roll(mu_day, W)
    M2 = roll(mu2_day, W)
    mu = np.where(D > 0, Ms / np.maximum(D, 1), np.nan)
    var = np.where(D > 1, M2 / np.maximum(D, 1) - mu ** 2, np.nan)
    se = np.sqrt(np.maximum(var, 0) / np.maximum(D, 1))
    cnt = roll(d["cnt"], W)

    # 候选硬条件（同 recalc_gate）
    chpct = np.nan_to_num(ch, nan=0) * 100
    cand = (ok & (chpct >= -3) & (chpct <= 5.5)
            & np.isfinite(amt20) & (amt20 >= 5e7)
            & np.isfinite(C) & (C >= 3) & (C <= 150))

    years = np.array([x[:4] for x in dates])
    zs = [0.0, 0.5, 1.0, 1.5]
    thrs = [0.0, 0.15, 0.30]

    res = []
    for z in zs:
        for thr in thrs:
            bound = (mu - z * se) * 100.0
            by = {}
            for j in range(60, T):
                m = cand[:, j] & np.isfinite(mu[j, cid[:, j]])
                if m.sum() < 20:
                    continue
                cc = cid[m, j]
                pas = bound[j, cc] >= thr
                pick = net[m, j][pas]
                pick = pick[np.isfinite(pick)]
                if pick.size == 0:
                    y = years[j]
                    a = by.setdefault(y, [0, 0, []])
                    a[0] += 0
                    a[1] += 1
                    continue
                y = years[j]
                a = by.setdefault(y, [0, 0, []])
                a[0] += pick.size
                a[1] += 1
                a[2].extend(pick.tolist())
            row = {"z": z, "thr": thr, "yr": {}}
            for y, (k, nd, vs) in sorted(by.items()):
                row["yr"][y] = {
                    "net": round(float(np.mean(vs)) * 100, 3) if vs else None,
                    "win": round(float(np.mean([x > 0 for x in vs])) * 100, 1) if vs else None,
                    "pick": round(k / nd, 1),
                }
            res.append(row)

    json.dump(res, io.open(os.path.join(HERE, "lcb_sensitivity.json"), "w", encoding="utf-8"),
              ensure_ascii=False, indent=1)

    hdr = "z\\阈值"
    print("%-8s" % hdr + "".join("%-28s" % ("阈值%+.2f" % t) for t in thrs))
    for z in zs:
        line = "%-8s" % ("z=%.1f" % z)
        for thr in thrs:
            r = next(x for x in res if x["z"] == z and x["thr"] == thr)
            parts = []
            for y in sorted(r["yr"]):
                v = r["yr"][y]
                if v["net"] is None:
                    parts.append("%s 空" % y)
                else:
                    parts.append("%s %+.2f/胜%.0f/%d只" % (y, v["net"], v["win"], v["pick"]))
            line += "%-28s" % " ".join(parts)
        print(line)


if __name__ == "__main__":
    main()
