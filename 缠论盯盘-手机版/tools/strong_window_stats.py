#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""跟踪窗口数据实测：用 nfq_samples 历史样本，复算强榜家族掩码，
统计 T+1~T+4 逐日收益/回撤/顶点天数/掉队天数/边际增量，按梯队分层。
只读离线样本，不在线取数；不构成买卖建议。"""
import json, os, numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, "cache", "bars_nfq")
z = np.load(os.path.join(HERE, "nfq_samples.npz"), allow_pickle=True)
d = z["d"].astype(np.int64); sk = z["sk"].astype(np.int64)
f = z["f"].astype(np.float64); mae = z["mae"].astype(np.float64)
ch = z["ch"].astype(np.float64); day = z["day"].astype(np.int64)
codes = z["codes"]; ok = z["ok"].astype(np.int8)
DIX = {int(x): i for i, x in enumerate(day)}

LU = np.zeros((len(codes), len(day)), np.int16)
for si, code in enumerate(codes):
    p = os.path.join(CACHE, str(code) + ".json")
    if not os.path.exists(p):
        continue
    try:
        arr = json.load(open(p))
    except Exception:
        continue
    c = str(code)
    thr = 29.5 if c.startswith(("8", "4", "92")) else (19.5 if c.startswith(("30", "688", "689")) else 9.5)
    prev, streak = 0.0, 0
    for it in arr:
        try:
            dt = int(it[0]); cl = float(it[4])
        except Exception:
            continue
        di = DIX.get(dt)
        if di is None or prev <= 0:
            prev = cl; continue
        g = (cl / prev - 1) * 100
        if g >= thr:
            streak += 1; LU[si, di] = min(streak, 200)
        else:
            streak = 0
        prev = cl

lu = LU[sk, d]
prev_lu = np.where(d > 0, LU[sk, np.maximum(d - 1, 0)], 0)
brk = (prev_lu >= 1) & (lu == 0)
shou = (prev_lu >= 2) & (lu == 0) & (ch <= -4)
pb = brk & (((prev_lu >= 3) & (ch >= -6) & (ch <= 6)) | ((prev_lu == 1) & (ch >= -2) & (ch <= 3)))
POOLS = {"回踩承接": pb, "首阴回调": shou, "断板整体": brk}

def row(mask, name):
    n = int(mask.sum())
    print("\n## %s  n=%d" % (name, n))
    if n == 0:
        return
    F = f[mask]; M = mae[mask]; O = ok[mask].astype(bool)
    for i in range(4):
        fi = F[:, i]; mi = M[:, i]; oi = O[:, i]
        fi, mi = fi[oi], mi[oi]
        if len(fi) == 0:
            continue
        print("  T+%d  均收 %6.2f%%  上涨率 %5.1f%%  均回撤 %6.2f%%  有效 %d"
              % (i + 1, fi.mean(), (fi > 0).mean() * 100, mi.mean(), len(fi)))
    # 边际增量（相邻两天 f 差）
    for i in range(3):
        oi = O[:, i] & O[:, i + 1]
        if oi.sum() == 0:
            continue
        delta = (F[oi, i + 1] - F[oi, i])
        print("  边际 T+%d→T+%d：平均增量 %6.2f%%（正占比 %.1f%%）"
              % (i + 1, i + 2, delta.mean(), (delta > 0).mean() * 100))
    # 走妖子集：T+4 ≥15%
    good = O[:, 3] & (F[:, 3] >= 15)
    if good.sum() > 0:
        G = F[good]
        apex = G.argmax(axis=1)  # 顶点落在第几天（0..3）
        ax = dict(zip(*np.unique(apex, return_counts=True)))
        print(f"  走妖(T+4≥15%) n={good.sum()}：顶点天数分布 {ax}")
        for i in range(4):
            gi = G[:, i]
            print(f"      T+{i + 1} 均收 {gi.mean():6.2f}%")
    # 掉队子集：T+4 ≤ -4%
    bad = O[:, 3] & (F[:, 3] <= -4)
    if bad.sum() > 0:
        B = F[bad]
        first_neg = (B < 0).argmax(axis=1)
        fn = dict(zip(*np.unique(first_neg, return_counts=True)))
        print(f"  掉队(T+4≤-4%) n={bad.sum()}：首次收负天数分布 {fn}")

for k, m in POOLS.items():
    row(m, k)

# 按梯队分层（断板整体内）
print("\n## 按梯队分层（断板整体）")
for label, m in [("1板承接", brk & (prev_lu == 1)), ("≥3板高标", brk & (prev_lu >= 3))]:
    row(m, label)
