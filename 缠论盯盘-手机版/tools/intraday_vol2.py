# -*- coding: utf-8 -*-
"""低波端深挖：当日振幅细分 + ATR% 固有股性 + 二者交叉。

回答「波动太小=股性差」：区分临时缩量（当天低、ATR 正常）与长期死水（ATR 本身低）。
复用 intraday_vol 的面板口径，只统计可成交、路径有效样本。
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

    # ATR20：TR=max(H-L,|H-prevC|,|L-prevC|)，20 日均值
    pc = prev
    tr = np.maximum.reduce([
        H - L,
        np.abs(H - pc),
        np.abs(L - pc),
    ])
    atr = np.full_like(C, np.nan)
    W = 20
    for j in range(T):
        lo = max(0, j - W + 1)
        atr[:, j] = np.nanmean(tr[:, lo:j + 1], axis=1)
    atrp = atr / C * 100.0  # 固有股性：日均真实波幅占价格 %

    nets = {}
    for k in (1, 2, 3, 4):
        r = np.full((n, T), np.nan)
        r[:, :-k] = C[:, k:] / C[:, :-k] - 1.0 - COST
        nets[k] = r
    valid = trad & np.isfinite(nets[4]) & np.isfinite(atrp)

    def show(name, idx, labels):
        print("\n=== %s ===" % name)
        print("档            n     T+1胜率 T+1涨幅  T+4胜率 T+4涨幅")
        for bi in range(len(labels)):
            m = valid & (idx == bi)
            nn = int(m.sum())
            if nn < 200:
                continue
            row = [labels[bi], nn]
            for k in (1, 4):
                v = nets[k][m]; v = v[np.isfinite(v)]
                row.append("%.1f%%" % ((v > 0).mean() * 100))
                row.append("%+.2f%%" % (v.mean() * 100))
            print("%-10s %8d  %7s %8s %8s %8s" % tuple(row))

    # 1) 当日振幅低波端切细
    e1 = (1.0, 2.0, 4.0, 6.0, 9.0)
    i1 = np.digitize(np.nan_to_num(rng, nan=0), e1)
    show("当日振幅（低波切细）", i1, ["<1%", "1~2%", "2~4%", "4~6%", "6~9%", ">9%"])

    # 2) ATR% 固有股性分档
    e2 = (2.0, 3.0, 4.0, 6.0)
    i2 = np.digitize(np.nan_to_num(atrp, nan=0), e2)
    show("ATR% 固有股性（20日）", i2, ["<2%死水", "2~3%", "3~4%", "4~6%", ">6%活跃"])

    # 3) 交叉：当日低波(<2%) × ATR% 高/低
    low_today = rng < 2.0
    atr_med = np.nanmedian(atrp[valid])
    print("\n=== 交叉：当日振幅<2% 时，按固有股性 ATR 分（中位 {:.2f}）===".format(atr_med))
    print("类型                          n     T+1胜率 T+1涨幅  T+4胜率 T+4涨幅")
    for nm, cond in [
        ("当天缩量·股性活(ATR>=中位)", low_today & (atrp >= atr_med)),
        ("当天缩量·股性死(ATR< 中位)", low_today & (atrp < atr_med)),
    ]:
        m = valid & cond
        nn = int(m.sum())
        row = [nm, nn]
        for k in (1, 4):
            v = nets[k][m]; v = v[np.isfinite(v)]
            row.append("%.1f%%" % ((v > 0).mean() * 100))
            row.append("%+.2f%%" % (v.mean() * 100))
        print("%-26s %8d  %7s %8s %8s %8s" % tuple(row))
    return 0


if __name__ == "__main__":
    raise SystemExit(main() or 0)
