#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""因子格 LCB 下界表（外置资产，Java 只查表）。

口径与 recalc_gate.py 完全一致（直接复用其 panel / build_cells / day_cells / roll）：
  · 格子 = 板块(2) × 涨幅档(6) × ATR档(2) × 位置档(3) = 72 个因子格
  · 每个 walk-forward 日只用 [t-250, t-1] 的日级格子均值
  · 格子 SE = 每日格子均值标准差 / √天数；规则 B：LCB = 均值 − SE ≥ 0.30（%）

本脚本只产「最新交易日」的快照资产 assets/lcb.json，并附最近 120 天规则 B 覆盖
用于自检（应与 recalc_gate.json 的规则 B 趋势一致）。不修改任何 Java 判定逻辑。
"""
import io
import json
import os

import numpy as np

from recalc_gate import panel, build_cells, day_cells, roll, W, NCELL

HERE = os.path.dirname(os.path.abspath(__file__))
ASSET = os.path.join(HERE, "..", "assets", "lcb.json")
THR = 0.30           # 规则 B 阈值（%）
MIN_DAYS = 60        # 格子有效观测天数下限，低于则视为不可判


def cell_stats_at(net, ok, cid, j):
    """返回评估日 j 上每个因子格的 (均值%, SE%, 天数)。"""
    lo = max(0, j - W)
    out = []
    for cell in range(NCELL):
        mday = []
        for q in range(lo, j):
            mm = ok[:, q] & (cid[:, q] == cell)
            if mm.sum() >= 3:
                mday.append(float(net[mm, q].mean()))
        if len(mday) < MIN_DAYS:
            out.append((None, None, len(mday)))
            continue
        dm = np.array(mday)
        m = float(dm.mean()) * 100
        se = float(dm.std(ddof=1) / np.sqrt(len(dm))) * 100
        out.append((round(m, 3), round(se, 3), len(mday)))
    return out


def main():
    codes, dates, trad, r4, C, H, L, V = panel()
    cid, ch, C2, amt20 = build_cells(codes, C, H, L, V)
    net = r4 - 0.15 / 100.0
    ok = np.isfinite(net) & trad
    T = net.shape[1]
    j = T - 1

    stats = cell_stats_at(net, ok, cid, j)
    cells = []
    n_pass = 0
    for cell, (m, se, d) in enumerate(stats):
        if m is None:
            cells.append({"d": d})
            continue
        lcb = round(m - se, 3)
        p = bool(lcb >= THR)
        n_pass += int(p)
        cells.append({"m": m, "se": se, "lcb": lcb, "ok": p, "d": d})

    out = dict(schema=1, date=dates[j], window=W, threshold=THR,
               cost=0.15, n_cells=NCELL, n_pass=n_pass, cells=cells)
    json.dump(out, io.open(ASSET, "w", encoding="utf-8"), ensure_ascii=False)

    # ---- 自检：最近 120 天规则 B 覆盖（通过格数），与 recalc_gate 趋势对照 ----
    print("评估日 %s，规则 B 通过因子格 %d / %d" % (dates[j], n_pass, NCELL))
    print("最近 120 天规则 B 通过格数趋势：")
    for q in range(T - 120, T, 20):
        st = cell_stats_at(net, ok, cid, q)
        k = sum(1 for (m, se, d) in st if m is not None and (m - se) >= THR)
        print("  %s 通过 %2d 格" % (dates[q], k))
    print("写出 %s（%d B）" % (ASSET, os.path.getsize(ASSET)))


if __name__ == "__main__":
    main()
