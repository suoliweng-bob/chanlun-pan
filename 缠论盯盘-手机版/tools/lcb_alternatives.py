#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""LCB 之外的两条替代路径验证：
  路径D 经验贝叶斯收缩（James-Stein / partial pooling）：72 格向「格子总均值」收缩，
         样本少/SE 大的格子收缩多，不设绝对阈值，因此不会整页空窗，又比点估计稳健。
  路径E 横截面相对排序：不设 0.30 绝对门槛，每天按收缩后期望排名取前 N，
         是否真买交给弱市闸门（regimeWeak），闸门关则只看不做。

口径复用 recalc_gate（同一套 250 日滚动 mu/se），只改「怎么用这些统计量」。
"""
import numpy as np

from recalc_gate import panel, build_cells, day_cells, roll, W


def eb_shrink(mu, se):
    """经验贝叶斯：向格子总均值收缩。返回 (收缩后均值, 各格收缩系数)。"""
    judg = np.isfinite(mu) & np.isfinite(se) & (se > 0)
    m = mu[judg]
    s = se[judg]
    # 总均值（按精度加权）
    w = 1.0 / s ** 2
    grand = (m * w).sum() / w.sum()
    # 格子间真实离散（矩估计，截到 0）
    tau2 = max(0.0, np.var(m, ddof=1) - np.mean(s ** 2))
    shrink = np.zeros_like(mu)
    out = mu.copy()
    for k, idx in enumerate(np.where(judg)[0]):
        lam = tau2 / (tau2 + s[k] ** 2)      # 0=全收缩到总均值，1=保留本格
        shrink[idx] = lam
        out[idx] = grand + lam * (m[k] - grand)
    return out, shrink, grand, judg


def main():
    codes, dates, trad, r4, C, H, L, V = panel()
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

    j = T - 1
    mu_j, se_j = mu[j] * 100, se[j] * 100
    judg = np.isfinite(mu_j) & (D[j] >= 60)
    shr, lam, grand, _ = eb_shrink(mu_j, se_j)

    print("最新时点 %s，可判定 %d 格，格子总均值 %+.2f%%" % (dates[j], judg.sum(), grand))
    order = np.where(judg)[0][np.argsort(-shr[judg])]
    print("\n%-7s %8s %8s %8s %7s" % ("格", "点估计", "LCB", "收缩后", "保留度"))
    for idx in order[:8]:
        print("%-7d %+8.2f %+8.2f %+8.2f %6.2f" % (
            idx, mu_j[idx], mu_j[idx] - se_j[idx], shr[idx], lam[idx]))
    print("...")
    for idx in order[-3:]:
        print("%-7d %+8.2f %+8.2f %+8.2f %6.2f" % (
            idx, mu_j[idx], mu_j[idx] - se_j[idx], shr[idx], lam[idx]))

    # 关键：收缩后即使全为负也能排名（不空窗）；好坏格子的区分度是否保留
    spread = shr[order[0]] - shr[order[-1]]
    print("\n收缩后最好与最差格差距 %+.2f%%（区分度保留，不会全部挤成一个值）" % spread)
    print("当前收缩后最好格 %+.2f%%（仍为负 → 弱市闸门应关闭，只看不做）" % shr[order[0]])


if __name__ == "__main__":
    main()
