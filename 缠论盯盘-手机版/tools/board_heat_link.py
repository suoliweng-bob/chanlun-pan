# -*- coding: utf-8 -*-
"""板块热度 × 当日振幅 联动回测。

板块热度：用 board.json 把票按行业聚合，每个交易日算行业等权平均涨幅（成分≥5 只才采用），
分三档：板块绿（行业均值 <−1%）/ 中性 / 板块红（>+1%）。
交叉：板块热度 × 当日振幅 → T+1/T+4 胜率与涨幅。
"""
import io
import json
import os

import numpy as np

from intraday_vol import panel, COST


def main():
    codes, O, H, L, C, V = panel()
    n, T = C.shape
    cyb = np.array([c[:2] == "30" for c in codes])
    mult = np.where(cyb, 1.2, 1.1)[:, None]
    prev = np.full_like(C, np.nan); prev[:, 1:] = C[:, :-1]
    sealed = C >= np.round(prev * mult, 2) - 0.005
    trad = np.isfinite(C) & (C > 0) & (V > 0) & (~sealed)

    rng = (H - L) / prev * 100.0
    dret = C / prev - 1.0  # 个股当日涨幅（小数）

    # 行业归属
    board = json.load(io.open(os.path.join(os.path.dirname(os.path.abspath(__file__)),
                                          "cache", "board.json"), encoding="utf-8"))
    ind_of = np.array([str(board.get(c, "")) for c in codes])
    inds = sorted(set(x for x in ind_of if x))
    ind_id = {x: i for i, x in enumerate(inds)}
    ii = np.array([ind_id.get(x, -1) for x in ind_of])

    # 每个行业每日等权平均涨幅
    I = len(inds)
    ind_ret = np.full((I, T), np.nan)
    live = np.isfinite(dret) & (C > 0) & (V > 0)
    for gi in range(I):
        members = np.where(ii == gi)[0]
        if len(members) < 5:
            continue
        sub = dret[members]; ok = live[members]
        cnt = ok.sum(0)
        sm = np.where(ok, sub, np.nan)
        m = np.nanmean(sm, axis=0)
        ind_ret[gi] = np.where(cnt >= 5, m, np.nan)

    # 每只票对应行业的当日板块涨幅
    board_ret = np.where(ii[:, None] >= 0, ind_ret[np.maximum(ii, 0)], np.nan)
    board_ret = np.broadcast_to(board_ret, (n, T)).copy()
    board_ret[ii < 0] = np.nan
    bh = np.full((n, T), 1)  # 1 中性
    bh[board_ret * 100 < -1.0] = 0
    bh[board_ret * 100 > 1.0] = 2

    rng_edges = (2.0, 4.0, 6.0, 9.0)
    rng_idx = np.digitize(np.nan_to_num(rng, nan=0), rng_edges)
    rng_lab = ["<2%", "2~4%", "4~6%", "6~9%", ">9%"]
    bh_lab = ["板块绿", "中性", "板块红"]

    nets = {}
    for k in (1, 2, 3, 4):
        r = np.full((n, T), np.nan)
        r[:, :-k] = C[:, k:] / C[:, :-k] - 1.0 - COST
        nets[k] = r
    valid = trad & np.isfinite(nets[4]) & np.isfinite(board_ret)

    for k in (1, 4):
        print("\n===== T+%d 胜率 / 涨幅（n）=====" % k)
        print("振幅\\板块  " + "".join("%-22s" % bh_lab[h] for h in range(3)))
        for ri in range(5):
            cells = []
            for hh in range(3):
                m = valid & (rng_idx == ri) & (bh == hh)
                nn = int(m.sum())
                if nn < 200:
                    cells.append("样本不足(%d)" % nn)
                else:
                    v = nets[k][m]; v = v[np.isfinite(v)]
                    cells.append("%.1f%% / %+.2f%% (%d)" % ((v > 0).mean() * 100, v.mean() * 100, nn))
            print("%-9s " % rng_lab[ri] + "".join("%-22s" % x for x in cells))
    return 0


if __name__ == "__main__":
    raise SystemExit(main() or 0)
