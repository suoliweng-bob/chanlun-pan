# -*- coding: utf-8 -*-
"""第一层全口径：空仓季按 0 计入（不丢弃），比较 OLD / 中位数确认 / LCB / LCB2。"""
import os
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
K = 3
COST = 0.15
MIN_DAY_CNT = 3


def yq_of(x):
    return (x // 10000) * 10 + ((x // 100) % 100 - 1) // 3


def evaluate(npz, act_on, nm):
    z = np.load(os.path.join(HERE, npz))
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
    rules = ("OLD", "MED", "LCB", "LCB2")
    qret = {r: [] for r in rules}
    for si in range(2, NQ):
        te = qidx == si
        if te.sum() < 1000:
            continue
        tr = qidx < si
        dec = {r: set() for r in rules}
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
            med = np.median(F[m])
            net = mean - COST
            if net >= act_on:
                dec["OLD"].add(g)
                if med - COST >= 0:
                    dec["MED"].add(g)
            if net - 1.96 * se >= act_on:
                dec["LCB"].add(g)
                if med - COST >= 0:
                    dec["LCB2"].add(g)
        for r in rules:
            mm = te & np.isin(gb, list(dec[r]))
            qret[r].append((F[mm].mean() - COST) if mm.sum() else 0.0)
    print("=" * 70)
    print(nm, " 测试季 %d" % len(qret["OLD"]))
    base = np.array(qret["OLD"])
    for r in rules:
        v = np.array(qret[r])
        empty = 100 * (np.array(qret[r]) == 0).mean()
        diff = v - base
        rng = np.random.default_rng(5)
        bs = np.array([rng.choice(diff, len(diff), True).mean() for _ in range(2000)])
        print("  %-4s 全季均 %+.3f  空仓季 %.0f%%  对OLD差 %+.3f 95%%[%+.3f,%+.3f]"
              % (r, v.mean(), empty, diff.mean(), np.percentile(bs, 2.5), np.percentile(bs, 97.5)))


evaluate("nfq_samples_strict.npz", 0.50, "严格笔")
evaluate("nfq_samples.npz", 0.30, "6%口径")
