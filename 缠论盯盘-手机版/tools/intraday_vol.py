# -*- coding: utf-8 -*-
"""日内波动因子探索：当日振幅 + 收盘位置(CLV)，看 T+1~T+4 胜率/净涨幅区分度。

不直接进模型，先验证有没有单调关系；只统计可成交、路径有效样本。
"""
import glob
import io
import json
import os

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, "cache", "bars_nfq")
WIN = 520
COST = 0.0015
PREFIX = ("60", "00", "30")


def panel():
    nm = json.load(io.open(os.path.join(HERE, "cache", "names.json"), encoding="utf-8"))
    codes, rows, DATES = [], [], set()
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
        codes.append(code); rows.append(d); DATES.update(x[0] for x in d)
    dates = sorted(DATES); di = {d: i for i, d in enumerate(dates)}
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
    return codes, O, H, L, C, V


def main():
    codes, O, H, L, C, V = panel()
    n, T = C.shape
    cyb = np.array([c[:2] == "30" for c in codes])
    mult = np.where(cyb, 1.2, 1.1)[:, None]
    prev = np.full_like(C, np.nan); prev[:, 1:] = C[:, :-1]
    sealed = C >= np.round(prev * mult, 2) - 0.005
    trad = np.isfinite(C) & (C > 0) & (V > 0) & (~sealed)

    # 当日振幅（相对昨收）与收盘位置 CLV
    rng = (H - L) / prev * 100.0
    span = (H - L)
    clv = np.where(span > 0, (C - L) / np.where(span > 0, span, np.nan), np.nan)

    # 净收益
    nets = {}
    for k in (1, 2, 3, 4):
        r = np.full((n, T), np.nan)
        r[:, :-k] = C[:, k:] / C[:, :-k] - 1.0 - COST
        nets[k] = r
    valid = trad & np.isfinite(nets[4])

    def show(name, band_idx, labels):
        print("\n=== %s ===" % name)
        print("档            n     T+1胜率 T+1涨幅  T+4胜率 T+4涨幅")
        for bi in range(len(labels)):
            m = valid & (band_idx == bi)
            nn = int(m.sum())
            if nn < 200:
                continue
            row = [labels[bi], nn]
            for k in (1, 4):
                v = nets[k][m]; v = v[np.isfinite(v)]
                row.append("%.1f%%" % ((v > 0).mean() * 100))
                row.append("%+.2f%%" % (v.mean() * 100))
            print("%-10s %8d  %7s %8s %8s %8s" % tuple(row))

    # 振幅分档（%）
    rng_edges = (2.0, 4.0, 6.0, 9.0)
    rng_idx = np.digitize(np.nan_to_num(rng, nan=0), rng_edges)
    show("当日振幅 (H-L)/昨收", rng_idx, ["<2%", "2~4%", "4~6%", "6~9%", ">9%"])

    # CLV 分档
    clv_edges = (0.25, 0.5, 0.75)
    clv_idx = np.digitize(np.nan_to_num(clv, nan=-1), clv_edges)
    show("收盘位置 CLV=(C-L)/(H-L)", clv_idx, ["<0.25", "0.25~0.5", "0.5~0.75", ">0.75"])
    return 0


if __name__ == "__main__":
    raise SystemExit(main() or 0)
