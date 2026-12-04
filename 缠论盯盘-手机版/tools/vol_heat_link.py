# -*- coding: utf-8 -*-
"""波动 × 市场热度 联动回测：验证交互效应，为联动分值表提供依据。

市场热度（每个交易日，横截面可算，对齐 marketScore 思路）：
  up_ratio = 上涨家数占比；limit_n = 涨停家数。
  分三档：冰点 up<0.35 / 中性 / 过热 up>0.70。
二维：热度档 × 当日振幅档 → T+1/T+4 胜率与涨幅、样本量。
"""
import io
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

    # 每个交易日的市场热度：上涨家数占比、涨停家数（在有效票内统计）
    live = np.isfinite(C) & (C > 0) & (V > 0)
    up = (C > prev) & live
    up_ratio = np.where(live.sum(0) > 0, up.sum(0) / np.maximum(live.sum(0), 1), np.nan)
    limit_n = sealed & live
    limit_cnt = limit_n.sum(0)

    # 热度三档（固定阈值，可解释）
    heat = np.full(T, 1)  # 1 中性
    heat[up_ratio < 0.35] = 0   # 冰点
    heat[up_ratio > 0.70] = 2   # 过热
    heat2d = np.broadcast_to(heat[None, :], (n, T))

    rng_edges = (2.0, 4.0, 6.0, 9.0)
    rng_idx = np.digitize(np.nan_to_num(rng, nan=0), rng_edges)
    rng_lab = ["<2%", "2~4%", "4~6%", "6~9%", ">9%"]
    heat_lab = ["冰点", "中性", "过热"]

    nets = {}
    for k in (1, 2, 3, 4):
        r = np.full((n, T), np.nan)
        r[:, :-k] = C[:, k:] / C[:, :-k] - 1.0 - COST
        nets[k] = r
    valid = trad & np.isfinite(nets[4])

    print("各热度档交易日数：", {heat_lab[h]: int((heat == h).sum()) for h in range(3)})
    print("冰点档平均上涨占比 %.2f、涨停 %.0f 家；过热档 %.2f、涨停 %.0f 家" % (
        np.nanmean(up_ratio[heat == 0]), np.nanmean(limit_cnt[heat == 0]),
        np.nanmean(up_ratio[heat == 2]), np.nanmean(limit_cnt[heat == 2])))

    for k in (1, 4):
        print("\n===== T+%d 胜率 / 涨幅（n）=====" % k)
        print("振幅\\热度  " + "".join("%-22s" % heat_lab[h] for h in range(3)))
        for ri in range(5):
            cells = []
            for hh in range(3):
                m = valid & (rng_idx == ri) & (heat2d == hh)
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
