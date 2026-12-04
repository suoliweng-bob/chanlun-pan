# -*- coding: utf-8 -*-
"""三口径表（maxexp.json）：净期望 / 净中值 / 四天上限 / 踩雷率。

口径与格子表 net 完全一致：次日开盘买、第 k 天收盘卖、扣 0.15% 双边，再去 clip 前原值。
每格存 6 个数（单位 0.01%）：
  [0] e_med   净中值：固定 T+4 收益的中位数
  [1] neg     踩雷率：四天取最大后仍 <=0 的比例（0.01%，3060 = 30.60%）
  [2] m_med   四天上限中位：四天取最大后的中位数
  [3] e_mean  净期望：固定 T+4 的均值
  [4] m_mean  四天上限均值：四天取最大后的均值
  [5] n       样本数

**四天上限不可实现**：它假设买入时已知哪天最高，只作展示，
不得当收益预期、排序键或门槛（实测按它排序比按 T+4 期望更差）。
**净中值为负是常态**：11 个格子 T+4 中位全为负，说明典型一笔在亏，均值靠少数暴涨票拉起。

用法：python3 gen_maxexp.py
"""
import io
import json
import os

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
LOOK = 250


def q(x, k):
    """百分数 → 0.01% 整数"""
    return int(round(float(x) * k))


def main():
    z = np.load(os.path.join(HERE, "nfq_samples.npz"), allow_pickle=True)
    f = z["f"].astype(np.float64)
    oo = z["oo"].astype(np.float64)
    ch = z["ch"].astype(np.float64)
    d = z["d"].astype(np.int64)
    day = z["day"].astype(np.int64)
    ok = z["ok"].astype(bool)
    t = z["t"].astype(np.int16)
    b = z["b"].astype(np.int16)

    net = np.stack([f[:, k] - oo - 0.15 for k in range(4)], 1)
    base = np.isfinite(net[:, 3]) & ok[:, 3] & (ch >= 1) & (ch <= 9)
    n_ = net[base]
    tt, bb, dd = t[base], b[base], d[base]
    mx = n_.max(1)
    ND = len(day)

    def pack(mask):
        e4 = n_[mask, 3]
        m = mx[mask]
        return [
            q(np.median(e4), 100),      # 净中值
            q((m <= 0).mean(), 10000),  # 踩雷率
            q(np.median(m), 100),       # 四天上限中位
            q(e4.mean(), 100),          # 净期望
            q(m.mean(), 100),           # 四天上限均值
            int(mask.sum()),
        ]

    cells = {}
    for g in range(3):
        row = {}
        for bi in range(5):
            s = (tt == g) & (bb == bi)
            if s.sum() >= 200:
                row[str(bi)] = pack(s)
        cells["ABC"[g]] = row

    glob = pack(np.ones(len(n_), dtype=bool))

    out = {
        "schema": "maxexp-1",
        "asof": int(day[-1]),
        "look": LOOK,
        "cost": 0.15,
        "unit": "0.01%",
        "samples": int(base.sum()),
        "cols": ["e_med", "neg", "m_med", "e_mean", "m_mean", "n"],
        "all": {"e_med": glob[0], "neg": glob[1], "m_med": glob[2],
                "e_mean": glob[3], "m_mean": glob[4], "n": glob[5]},
        "cells": cells,
        "note": "净中值=固定T+4中位；踩雷率=四天取最大后仍<=0的比例；"
                "四天上限=四天取最大（次日开盘买/收盘卖/扣0.15%）。"
                "四天上限是理论上限、不可实现，只作展示，不得当收益预期或排序键。"
                "净中值为负表示典型一笔在亏，均值靠少数暴涨票拉起。",
    }
    p = os.path.join(HERE, "maxexp.json")
    json.dump(out, io.open(p, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    k = os.path.getsize(p)
    print("已写 %s  %.1fKB  样本 %d  asof %d" % (p, k / 1024.0, base.sum(), day[-1]))
    print("全局：净中值 %+0.2f%%  踩雷率 %.1f%%  四天上限中位 %+0.2f%%  净期望 %+0.2f%%"
          % (glob[0] / 100.0, glob[1] / 100.0, glob[2] / 100.0, glob[3] / 100.0))
    for g in "ABC":
        line = []
        for bi in range(5):
            c = cells.get(g, {}).get(str(bi))
            line.append("-" if not c else "中%+.2f/雷%.0f%%/上%+.2f" % (c[0] / 100.0, c[1] / 100.0, c[2] / 100.0))
        print("  %s: %s" % (g, "  ".join(line)))


if __name__ == "__main__":
    main()
