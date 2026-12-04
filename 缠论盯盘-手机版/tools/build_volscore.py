# -*- coding: utf-8 -*-
"""波动联动分值产线（8.35.3）：从回测自动生成 assets/volscore.json。

设计（与用户确认）：
  - 主表 = 市场热度(3) × 当日振幅(5)，每个持有期 T+1~T+4 各一张；
    分值由「格子超额涨幅」经固定映射函数客观生成，不人工填，样本不足回退默认。
  - 修正项（独立、小幅、已回测验证方向）：板块红 +2、CLV 收低 +2/收高 −2、ATR 死水 −3。
  - 手机端只读表打分，逻辑不变；以后优化只重跑本脚本更新 json。
"""
import io
import json
import os

import numpy as np

from intraday_vol import panel, COST

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
ASSETS = os.path.join(ROOT, "assets")

RNG_EDGES = (2.0, 4.0, 6.0, 9.0)
UP_LO, UP_HI = 0.35, 0.70
MIN_N = 500


def map_score(excess):
    """超额涨幅（百分点）→ 分值。固定、客观、可复算。"""
    if excess >= 0.15:
        return 4
    if excess >= 0.05:
        return 2
    if excess > -0.05:
        return 0
    if excess > -0.15:
        return -2
    if excess > -0.30:
        return -4
    return -6


def main():
    codes, O, H, L, C, V = panel()
    n, T = C.shape
    cyb = np.array([c[:2] == "30" for c in codes])
    mult = np.where(cyb, 1.2, 1.1)[:, None]
    prev = np.full_like(C, np.nan); prev[:, 1:] = C[:, :-1]
    sealed = C >= np.round(prev * mult, 2) - 0.005
    trad = np.isfinite(C) & (C > 0) & (V > 0) & (~sealed)

    rng = (H - L) / prev * 100.0
    rng_idx = np.digitize(np.nan_to_num(rng, nan=0), RNG_EDGES)

    # 市场热度
    live = np.isfinite(C) & (C > 0) & (V > 0)
    up = (C > prev) & live
    up_ratio = np.where(live.sum(0) > 0, up.sum(0) / np.maximum(live.sum(0), 1), np.nan)
    heat = np.full(T, 1)
    heat[up_ratio < UP_LO] = 0
    heat[up_ratio > UP_HI] = 2
    heat2d = np.broadcast_to(heat[None, :], (n, T))

    nets = {}
    for k in (1, 2, 3, 4):
        r = np.full((n, T), np.nan)
        r[:, :-k] = C[:, k:] / C[:, :-k] - 1.0 - COST
        nets[k] = r

    main_tbl = {}
    for k in (1, 2, 3, 4):
        valid = trad & np.isfinite(nets[k])
        base = nets[k][valid].mean() * 100.0  # 全市场基准（百分点）
        grid = [[0] * 5 for _ in range(3)]
        for hh in range(3):
            for ri in range(5):
                m = valid & (heat2d == hh) & (rng_idx == ri)
                nn = int(m.sum())
                if nn < MIN_N:
                    grid[hh][ri] = 0  # 样本不足，默认中性（数据缺失放行）
                else:
                    cell = nets[k][m].mean() * 100.0
                    grid[hh][ri] = map_score(cell - base)
        main_tbl[str(k)] = grid

    out = {
        "v": "20261130",
        "cost": COST,
        "min_n": MIN_N,
        "rng_edges": list(RNG_EDGES),
        "up_edges": [UP_LO, UP_HI],
        "main": main_tbl,
        "adj": {
            "board_red": 2,       # 板块红：T+4 甜区 +0.30 验证
            "board_green": 0,     # 出清已由市场冰点主表覆盖，不重复计
            "clv_low": 2,         # CLV<0.25 T+1 胜率 49.7
            "clv_high": -2,       # CLV>0.75 T+1 胜率 43.4
            "atr_dead": -3,       # ATR%<2 死水，T+1 胜率 44.8
            "atr_dead_edge": 2.0,
        },
    }
    fp = os.path.join(ASSETS, "volscore.json")
    json.dump(out, io.open(fp, "w", encoding="utf-8"), ensure_ascii=False,
              separators=(",", ":"))

    # 打印 T+1 / T+4 主表核对
    for k in (1, 4):
        print("\nT+%d 主表（行=市场热度 冰点/中性/过热，列=振幅 <2/2~4/4~6/6~9/>9）" % k)
        for row in main_tbl[str(k)]:
            print("  " + " ".join("%+3d" % x for x in row))
    print("\nvolscore.json %d B" % os.path.getsize(fp))
    return 0


if __name__ == "__main__":
    raise SystemExit(main() or 0)
