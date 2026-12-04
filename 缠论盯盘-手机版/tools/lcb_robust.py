# -*- coding: utf-8 -*-
"""LCB 稳健性：每测试季入选格数、LCB vs OLD 配对差与自助区间。"""
import os
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
K = 3
COST = 0.15
MIN_DAY_CNT = 3


def yq_of(x):
    return (x // 10000) * 10 + ((x // 100) % 100 - 1) // 3


z = np.load(os.path.join(HERE, "nfq_samples_strict.npz"))
F = z["f"][:, K].astype(np.float64)
t, b, d, day = z["t"], z["b"], z["d"], z["day"]
keep = np.isfinite(F) & (d >= 0) & (d < len(day))
codes, sk = z["codes"], z["sk"]
keep &= np.array([str(codes[i]).startswith("30") for i in sk])
F, t, b, d = F[keep], t[keep], b[keep], d[keep]
gb = t * 5 + b
yq = yq_of(day[d])
segs = np.unique(yq)
qidx = np.searchsorted(segs, yq)
NQ = len(segs)
ACT = 0.50

per = []
for si in range(2, NQ):
    te = qidx == si
    if te.sum() < 1000:
        continue
    tr = qidx < si
    old_c, lcb_c = [], []
    for g in range(15):
        m = tr & (gb == g)
        if m.sum() < 200:
            continue
        dd = d[m]
        ds = np.bincount(dd, weights=F[m])
        dc = np.bincount(dd)
        u = dc >= MIN_DAY_CNT
        if u.sum() < 10:
            continue
        dm = ds[u] / dc[u]
        mean = dm.mean()
        se = dm.std(ddof=1) / np.sqrt(len(dm))
        net = mean - COST
        if net >= ACT:
            old_c.append(g)
        if net - 1.96 * se >= ACT:
            lcb_c.append(g)
    def ret(cells):
        mm = te & np.isin(gb, cells)
        return (F[mm].mean() - COST, mm.sum())
    ro, no = ret(old_c)
    rl, nl = ret(lcb_c)
    per.append((int(segs[si]), len(old_c), len(lcb_c), ro, rl, no, nl, lcb_c))

print("季 | OLD格数 LCB格数 | OLD净 LCB净 | 差 | LCB事件数")
diffs = []
for q, a, bq, ro, rl, no, nl, cells in per:
    d = rl - ro
    diffs.append(d)
    print("%d | %d %d | %+.2f %+.2f | %+.2f | %d  格%s" % (q, a, bq, ro, rl, d, nl, cells))
diffs = np.array(diffs)
rng = np.random.default_rng(3)
boots = np.array([rng.choice(diffs, len(diffs), True).mean() for _ in range(3000)])
print("\n配对差(LCB-OLD) 均值 %+.3f  自助95%% [%+.3f,%+.3f]  胜出季 %.0f%%"
      % (diffs.mean(), np.percentile(boots, 2.5), np.percentile(boots, 97.5),
         100 * (diffs > 0).mean()))
print("LCB 入选格数 中位数 %.0f 范围 %d~%d" % (np.median([p[2] for p in per]),
      min(p[2] for p in per), max(p[2] for p in per)))
