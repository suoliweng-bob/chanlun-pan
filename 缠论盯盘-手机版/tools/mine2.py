# -*- coding: utf-8 -*-
"""在不复权重建的日线缓存上重挖高胜格子（向量化）。
不复权原价 → 除权日（|涨跌|>21%）做连续化；停牌断点（相邻交易日间隔>20自然日）后 21 日内不出样本。
输出 cells_nfq.json。
"""
import glob, json, os, time, datetime as dt
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
BARS = os.path.join(HERE, "cache", "bars_nfq")

R1 = [-100, -3, 0, 3, 6, 100]
V20 = [0, 1.5, 2.5, 3.5, 100]
BI = [-100, -8, -2, 3, 8, 100]
VR = [0, 0.8, 1.5, 2.5, 100]
KS = [1, 2, 3, 4]
SHAPE = (len(R1) - 1, len(V20) - 1, len(BI) - 1, len(VR) - 1)
YRS = [str(y) for y in range(2021, 2027)]
NB = int(np.prod(SHAPE))


def load(fp):
    rows = json.load(open(fp))
    rows.sort(key=lambda r: r[0])
    if len(rows) < 40:
        return None
    d = [r[0] for r in rows]
    a = np.array([[float(x) for x in r[1:6]] for r in rows])
    return d, a[:, 0], a[:, 1], a[:, 2], a[:, 3], a[:, 4]


def main():
    files = sorted(glob.glob(os.path.join(BARS, "*.json")))
    print("files %d" % len(files), flush=True)
    t0 = time.time()
    N = np.zeros((NB, 4))
    W = np.zeros((NB, 4))
    S = np.zeros((NB, 4))
    YN = {y: np.zeros((NB, 4)) for y in YRS}
    YW = {y: np.zeros((NB, 4)) for y in YRS}
    used = 0
    for fi, fp in enumerate(files):
        s = load(fp)
        if s is None:
            continue
        d, o, h, lo, c, v = s
        n = len(c)
        chg = np.zeros(n)
        prev = np.where(c[:-1] > 0, c[:-1], 1.0)
        chg[1:] = (c[1:] / prev - 1) * 100
        exdiv = np.abs(chg) > 21
        chg[exdiv] = 0.0
        rr = chg / 100.0
        adj = 100.0 * np.cumprod(1 + rr)
        sc = adj / np.where(c > 0, c, 1)
        c, o, h, lo = c * sc, o * sc, h * sc, lo * sc

        days = np.array([dt.date(int(x[:4]), int(x[4:6]), int(x[6:8])).toordinal() for x in d])
        brk = np.zeros(n, bool)
        brk[1:] = np.diff(days) > 20
        brk |= exdiv
        last = np.maximum.accumulate(np.where(brk, np.arange(n), 0))

        cs = np.cumsum(np.insert(c, 0, 0.0))
        m20 = np.full(n, np.nan)
        m20[19:] = (cs[20:] - cs[:-20]) / 20.0
        cs2 = np.cumsum(np.insert(chg, 0, 0.0))
        csq = np.cumsum(np.insert(chg * chg, 0, 0.0))
        v20 = np.full(n, np.nan)
        cnt = 20.0
        mu = (cs2[20:] - cs2[:-20]) / cnt
        mu2 = (csq[20:] - csq[:-20]) / cnt
        v20[19:] = np.sqrt(np.maximum(mu2 - mu * mu, 0))
        cv = np.cumsum(np.insert(v, 0, 0.0))
        mv5 = np.full(n, np.nan)
        mv5[5:] = (cv[6:] - cv[:-6]) / 5.0 if n > 6 else np.nan
        ok = np.arange(n) >= 21
        ok &= (np.arange(n) + 4 < n)
        ok &= (np.arange(n) - last >= 21)
        ok &= np.isfinite(m20) & np.isfinite(v20) & np.isfinite(mv5)
        ok &= mv5 > 0
        t = np.flatnonzero(ok)
        if len(t) == 0:
            continue
        used += 1
        bias = (c[t] / m20[t] - 1) * 100
        vol = v20[t]
        vr = v[t] / mv5[t]
        i = np.clip(np.searchsorted(R1, chg[t], side="right") - 1, 0, SHAPE[0] - 1)
        j = np.clip(np.searchsorted(V20, vol, side="right") - 1, 0, SHAPE[1] - 1)
        k = np.clip(np.searchsorted(BI, bias, side="right") - 1, 0, SHAPE[2] - 1)
        l = np.clip(np.searchsorted(VR, vr, side="right") - 1, 0, SHAPE[3] - 1)
        flat = ((i * SHAPE[1] + j) * SHAPE[2] + k) * SHAPE[3] + l
        yr = np.array([x[:4] for x in d])[t]
        for z, kk in enumerate(KS):
            yv = (c[t + kk] / o[t + 1] - 1) * 100
            np.add.at(N[:, z], flat, 1.0)
            np.add.at(S[:, z], flat, yv)
            win = yv > 0
            np.add.at(W[:, z], flat[win], 1.0)
            for y in YRS:
                msk = yr == y
                if msk.any():
                    np.add.at(YN[y][:, z], flat[msk], 1.0)
                    np.add.at(YW[y][:, z], flat[msk & win], 1.0)
        if (fi + 1) % 1000 == 0:
            print("  %d/%d  %.0fs" % (fi + 1, len(files), time.time() - t0), flush=True)
    print("used %d  %.0fs" % (used, time.time() - t0), flush=True)
    rs = lambda A: [A.reshape(SHAPE + (4,))[..., z].tolist() for z in range(4)]
    out = {"shape": SHAPE, "r1": R1, "v20": V20, "bi": BI, "vr": VR,
           "n": rs(N), "w": rs(W), "s": rs(S),
           "yn": {y: rs(YN[y]) for y in YRS}, "yw": {y: rs(YW[y]) for y in YRS}}
    json.dump(out, open(os.path.join(HERE, "cells_nfq.json"), "w"))


if __name__ == "__main__":
    main()
