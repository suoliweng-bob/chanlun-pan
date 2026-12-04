# -*- coding: utf-8 -*-
"""读 cells_nfq.json，输出各持有期的基准与高胜格子（含分年一致性、净期望、Wilson 下限）。"""
import json, os
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
D = json.load(open(os.path.join(HERE, "cells_nfq.json")))
N = np.array(D["n"])   # (4, i,j,k,l)
W = np.array(D["w"])
S = np.array(D["s"])
YN = {y: np.array(v) for y, v in D["yn"].items()}
YW = {y: np.array(v) for y, v in D["yw"].items()}
R1, V20, BI, VR = D["r1"], D["v20"], D["bi"], D["vr"]
SH = tuple(D["shape"])
YRS = sorted(YN)
COST = 0.15


def lab(i, j, k, l):
    return "涨幅%g~%g | 波动%g~%g | 偏离%g~%g | 量比%g~%g" % (R1[i], R1[i + 1], V20[j], V20[j + 1], BI[k], BI[k + 1], VR[l], VR[l + 1])


def wilson(p, n, z=1.96):
    if n <= 0:
        return 0, 0
    d = 1 + z * z / n
    c = (p + z * z / (2 * n)) / d
    h = z * np.sqrt(p * (1 - p) / n + z * z / (4 * n * n)) / d
    return (c - h) * 100, (c + h) * 100


for z, k in enumerate([1, 2, 3, 4]):
    n = N[z]
    w = W[z]
    s = S[z]
    base = w.sum() / n.sum() * 100
    print("\n===== T+%d  样本 %d  基准 %.2f%%  =====" % (k, n.sum(), base))
    idx = np.argwhere(n >= 300)
    rows = []
    for i, j, kk, l in idx:
        nn = n[i, j, kk, l]
        wr = w[i, j, kk, l] / nn * 100
        net = s[i, j, kk, l] / nn - COST
        lo, hi = wilson(wr / 100, nn)
        yrs = []
        ok = 0
        for y in YRS:
            yn = YN[y][z][i, j, kk, l]
            if yn >= 20:
                ywr = YW[y][z][i, j, kk, l] / yn * 100
                yrs.append("%s %.0f" % (y[2:], ywr))
                if ywr > base:
                    ok += 1
        rows.append((wr - base, wr, net, nn, lo, hi, ok, len(yrs), lab(i, j, kk, l), yrs))
    rows.sort(reverse=True)
    print("-- 全部格 n>=300 共 %d 个；Δ>0 且净>0 的有 %d 个" % (len(rows), sum(1 for r in rows if r[2] > 0)))
    print("-- 胜率最高 12 格：")
    for r in rows[:12]:
        print("  Δ%+5.1fpp  wr %.1f%%  net %+.2f%%  n %5d  wilson[%.1f,%.1f]  年正 %d/%d  %s | %s"
              % (r[0], r[1], r[2], r[3], r[4], r[5], r[6], r[7], r[8], ",".join(r[9])))
    print("-- 稳健优先（净>0 且 年正>=4/5）前 8 个：")
    st = [r for r in rows if r[2] > 0 and r[6] >= 4 and r[7] >= 4]
    st.sort(key=lambda r: -r[2])
    for r in st[:8]:
        print("  net %+.2f%%  wr %.1f%% (Δ%+5.1f)  n %5d  年正 %d/%d  %s | %s"
              % (r[2], r[1], r[0], r[3], r[6], r[7], r[8], ",".join(r[9])))
print("\n分年基准：")
for z, k in enumerate([1, 2, 3, 4]):
    s = "T+%d " % k
    for y in YRS:
        s += "%s %.1f%%(%d)  " % (y[2:], YW[y][z].sum() / max(1, YN[y][z].sum()) * 100, YN[y][z].sum())
    print(s)
