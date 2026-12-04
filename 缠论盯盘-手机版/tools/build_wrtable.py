# -*- coding: utf-8 -*-
"""胜率/涨幅格子表（选股两个客观维度）。

口径与 label_build_full / pi 完全一致：
  格子 = 板块(main/cyb) × 涨幅档 ch(6) × 波动档 atr(2) × 位置档 pos(3)
  每个格子对 T+1~T+4 给：
    wr  = 净胜率 P(r_k - COST > 0)，单位 0.1%
    exp = 平均净涨幅 mean(r_k - COST)*100，单位 0.01%
  只统计可成交（trad，剔封板）且路径有效样本。

输出 assets/wrtable.json（紧凑，随 APK 内置）。
"""
import glob
import io
import json
import os

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
CACHE = os.path.join(HERE, "cache", "bars_nfq")
WIN = 520
COST = 0.0015
PREFIX = ("60", "00", "30")
MIN_N = 500

CH_EDGES = (-9.9, -3.0, 0.0, 2.0, 5.5, 9.5, 99.0)


def main():
    nm = json.load(io.open(os.path.join(HERE, "cache", "names.json"), encoding="utf-8"))
    codes, rows = [], []
    DATES = set()
    for fp in sorted(glob.glob(os.path.join(CACHE, "*.json"))):
        code = os.path.basename(fp)[:-5]
        if code[:2] not in PREFIX:
            continue
        n0 = str(nm.get(code, ""))
        if "ST" in n0 or "退" in n0:
            continue
        try:
            d = json.load(io.open(fp, encoding="utf-8"))[-WIN:]
        except Exception:
            continue
        if len(d) < 60:
            continue
        codes.append(code)
        rows.append(d)
        DATES.update(x[0] for x in d)

    dates = sorted(DATES)
    di = {d: i for i, d in enumerate(dates)}
    n, T = len(codes), len(dates)
    O = np.full((n, T), np.nan); H = np.full((n, T), np.nan)
    L = np.full((n, T), np.nan); C = np.full((n, T), np.nan)
    V = np.full((n, T), np.nan)
    for i, d in enumerate(rows):
        for x in d:
            j = di[x[0]]
            O[i, j] = float(x[1]); H[i, j] = float(x[2])
            L[i, j] = float(x[3]); C[i, j] = float(x[4]); V[i, j] = float(x[5])
    del rows

    dens = np.isfinite(C).sum(axis=0)
    keep = np.where(dens >= 0.6 * np.nanmax(dens))[0]
    a, b = int(keep[0]), int(keep[-1]) + 1
    O, H, L, C, V = O[:, a:b], H[:, a:b], L[:, a:b], C[:, a:b], V[:, a:b]
    while np.isfinite(C[:, -1]).sum() < 0.5 * np.isfinite(C[:, -2]).sum():
        O, H, L, C, V = O[:, :-1], H[:, :-1], L[:, :-1], C[:, :-1], V[:, :-1]
    n, T = C.shape

    cyb = np.array([c[:2] == "30" for c in codes])
    mult = np.where(cyb, 1.2, 1.1)[:, None]
    prev = np.full_like(C, np.nan); prev[:, 1:] = C[:, :-1]
    sealed = C >= np.round(prev * mult, 2) - 0.005
    trad = np.isfinite(C) & (C > 0) & (V > 0) & (~sealed)

    # 特征档（与 label_build 同公式）
    ch = np.where(np.isfinite(prev), C / prev - 1.0, np.nan)
    tr = np.fmax(H - L, np.fmax(np.abs(H - prev), np.abs(L - prev)))
    atr = np.full((n, T), np.nan)
    for j in range(20, T):
        atr[:, j] = np.nanmean(tr[:, j - 19:j + 1], axis=1) / C[:, j]
    mn = np.full((n, T), np.nan); mx = np.full((n, T), np.nan)
    for j in range(60, T):
        mn[:, j] = np.nanmin(L[:, j - 59:j + 1], axis=1)
        mx[:, j] = np.nanmax(H[:, j - 59:j + 1], axis=1)
    pos = (C - mn) / np.where(mx > mn, mx - mn, np.nan)
    chb = np.digitize(np.nan_to_num(ch, nan=-99) * 100.0, CH_EDGES[1:-1])
    posb = np.digitize(np.nan_to_num(pos, nan=-1), (0.34, 0.67))
    atrb = (np.nan_to_num(atr, nan=0) >= 0.035).astype(int)
    boardb = cyb.astype(int)

    # 各持有期净收益（扣成本）
    nets = {}
    for k in (1, 2, 3, 4):
        r = np.full((n, T), np.nan)
        r[:, :-k] = C[:, k:] / C[:, :-k] - 1.0 - COST
        nets[k] = r
    valid = np.isfinite(nets[4]) & trad

    cells = []
    grid = [(bd, ch_i, at_i, po)
            for bd in (0, 1) for ch_i in range(6) for at_i in (0, 1) for po in (0, 1, 2)]
    for bd, ch_i, at_i, po in grid:
        m = valid & (boardb[:, None] == bd) & (chb == ch_i) & (atrb == at_i) & (posb == po)
        nn = int(m.sum())
        if nn < MIN_N:
            continue
        rec = [bd, ch_i, at_i, po, nn]
        for k in (1, 2, 3, 4):
            v = nets[k][m]
            v = v[np.isfinite(v)]
            rec.append(int(round((v > 0).mean() * 1000)))       # wr 0.1%
            rec.append(int(round(v.mean() * 10000)))            # exp 0.01%
        cells.append(rec)

    # 全局基准（T+1，可成交）
    base = {}
    for k in (1, 2, 3, 4):
        v = nets[k][valid]
        v = v[np.isfinite(v)]
        base[k] = [int(round((v > 0).mean() * 1000)),
                   int(round(v.mean() * 10000)), int(v.size)]

    out = os.path.join(ROOT, "assets", "wrtable.json")
    json.dump({"cost": 0.15, "min_n": MIN_N, "base": base, "cells": cells},
              io.open(out, "w", encoding="utf-8"),
              ensure_ascii=False, separators=(",", ":"))
    print("格子数", len(cells), "文件", os.path.getsize(out), "B")
    print("基准 wr/exp/n (T+1..4):", base)
    # T+1 区分度
    w1 = sorted((c[5] / 10.0 for c in cells))
    e1 = sorted((c[6] / 100.0 for c in cells))
    print("T+1 胜率区间 %.1f~%.1f%%" % (w1[0], w1[-1]))
    print("T+1 涨幅区间 %.2f~%.2f%%" % (e1[0], e1[-1]))
    return 0


if __name__ == "__main__":
    raise SystemExit(main() or 0)
