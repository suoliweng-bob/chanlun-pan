# -*- coding: utf-8 -*-
"""可执行口径：T+1 开盘买、持有 1/2/3 个交易日后「开盘卖」（A股 T+1 制度下真正能做的三种）。
输出 openw.json：全市场基准 + 四个超跌反弹档的事件级胜率/净期望。
"""
import glob, json, os, time, datetime as dt
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
BARS = os.path.join(HERE, "cache", "bars_nfq")
COST = 0.15

CELLS = {
    "A": dict(r=(6, 1e9), v=(3.5, 99), b=(-99, -8), q=(0.8, 1.5)),
    "B": dict(r=(3, 6), v=(3.5, 99), b=(-99, -8), q=(0.8, 1.5)),
    "C": dict(r=(-99, -3), v=(0, 1.5), b=(-99, -8), q=(0.8, 1.5)),
    "D": dict(r=(6, 1e9), v=(2.5, 3.5), b=(-99, -8), q=(0.8, 1.5)),
}


def load(fp):
    rows = json.load(open(fp))
    rows.sort(key=lambda r: r[0])
    if len(rows) < 40:
        return None
    d = [r[0] for r in rows]
    a = np.array([[float(x) for x in r[1:6]] for r in rows])
    return d, a[:, 0], a[:, 1], a[:, 2], a[:, 3], a[:, 4]


base = {1: [], 2: [], 3: []}
ev = {k: {1: [], 2: [], 3: []} for k in CELLS}
t0 = time.time()
for fp in sorted(glob.glob(os.path.join(BARS, "*.json"))):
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
    adj = 100.0 * np.cumprod(1 + chg / 100.0)
    sc = adj / np.where(c > 0, c, 1)
    c, o = c * sc, o * sc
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
    mu = (cs2[20:] - cs2[:-20]) / 20.0
    mu2 = (csq[20:] - csq[:-20]) / 20.0
    v20[19:] = np.sqrt(np.maximum(mu2 - mu * mu, 0))
    cv = np.cumsum(np.insert(v, 0, 0.0))
    mv5 = np.full(n, np.nan)
    mv5[5:] = (cv[6:] - cv[:-6]) / 5.0
    ok = np.arange(n) >= 21
    ok &= (np.arange(n) + 4 < n)
    ok &= (np.arange(n) - last >= 21)
    ok &= np.isfinite(m20) & np.isfinite(v20) & np.isfinite(mv5) & (mv5 > 0)
    idx = np.flatnonzero(ok)
    if len(idx) == 0:
        continue
    # 基准（样本级）：T+1 开盘买，持有 h 日后开盘卖
    for hh in (1, 2, 3):
        base[hh].append((o[idx + 1 + hh] / o[idx + 1] - 1) * 100)
    bias = (c[idx] / m20[idx] - 1) * 100
    vol = v20[idx]
    vr = v[idx] / mv5[idx]
    r1 = chg[idx]
    for name, cd in CELLS.items():
        m = ((r1 > cd["r"][0]) & (r1 <= cd["r"][1]) & (vol > cd["v"][0]) & (vol <= cd["v"][1])
             & (bias > cd["b"][0]) & (bias <= cd["b"][1]) & (vr > cd["q"][0]) & (vr <= cd["q"][1]))
        if not m.any():
            continue
        sel = idx[m]
        keep, lastt = [], -999
        for t in sel:
            if t - lastt >= 40:
                keep.append(t)
                lastt = t
        for t in keep:
            for hh in (1, 2, 3):
                ev[name][hh].append((o[t + 1 + hh] / o[t + 1] - 1) * 100)

out = {"cost": COST, "base": {}, "cells": {}}
print("扫描 %.0fs" % (time.time() - t0))
for hh in (1, 2, 3):
    b = np.concatenate(base[hh])
    out["base"][hh] = dict(n=int(b.size), wr=round(float((b > 0).mean() * 100), 2),
                           net=round(float(b.mean() - COST), 3))
    print("基准 持有%d日开盘卖：n=%d 胜率 %.2f%% 净 %+.2f%%" % (hh, b.size, (b > 0).mean() * 100, b.mean() - COST))
for name in CELLS:
    out["cells"][name] = {}
    line = name
    for hh in (1, 2, 3):
        y = np.array(ev[name][hh])
        out["cells"][name][hh] = dict(n=int(y.size), wr=round(float((y > 0).mean() * 100), 2),
                                      net=round(float(y.mean() - COST), 3), med=round(float(np.median(y)), 2))
        line += "  持%d日 %.1f%%/%+.2f%%" % (hh, (y > 0).mean() * 100, y.mean() - COST)
    print(line)
json.dump(out, open(os.path.join(HERE, "openw.json"), "w"), ensure_ascii=False, indent=1)
