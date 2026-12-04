# -*- coding: utf-8 -*-
"""买卖点回测：3 种买法 × 3 种卖法 × 持 1/2/3 日，四个超跌档分开算。
买点在 T+1（信号次日），最早只能在 T+2 卖（A股 T+1 制度）。
输出 bt2.json / bt2.log
"""
import glob, json, os, time, datetime as dt
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
BARS = os.path.join(HERE, "cache", "bars_nfq")
COST = 0.15
TGT, STP = 0.04, -0.03          # 止盈 +4% / 止损 −3%
CHASE = 0.01                     # 高开超过昨收 +1% 就不追

CELLS = {
    "A": dict(r=(6, 1e9), v=(3.5, 99), b=(-99, -8), q=(0.8, 1.5)),
    "B": dict(r=(3, 6), v=(3.5, 99), b=(-99, -8), q=(0.8, 1.5)),
    "C": dict(r=(-99, -3), v=(0, 1.5), b=(-99, -8), q=(0.8, 1.5)),
    "D": dict(r=(6, 1e9), v=(2.5, 3.5), b=(-99, -8), q=(0.8, 1.5)),
}
BUYS = ["P1", "P1B", "P2", "P3"]
SELLS = ["S1", "S2", "S3"]
HS = [1, 2, 3]
acc = {c: {(b, s, h): [] for b in BUYS for s in SELLS for h in HS} for c in CELLS}
base = {(b, s, h): [] for b in BUYS for s in SELLS for h in HS}


def load(fp):
    rows = json.load(open(fp))
    rows.sort(key=lambda r: r[0])
    if len(rows) < 40:
        return None
    d = [r[0] for r in rows]
    a = np.array([[float(x) for x in r[1:6]] for r in rows])
    return d, a[:, 0], a[:, 1], a[:, 2], a[:, 3], a[:, 4]


def deals(o, h, l, c, t, hh):
    """t=信号日。返回 {买法: 入场价} 与 各卖法收益。"""
    e = t + 1                      # 买入日
    x = e + hh                     # 卖出日
    oc, oh, ol, oo = c[t], h[e], l[e], o[e]
    fills = {}
    fills["P1"] = oo
    # P1B：开盘一字/接近涨停（开盘涨幅≥9.8%）买不到，直接放弃
    if oo / oc - 1 < 0.098:
        fills["P1B"] = oo
    lim2 = oc * (1 + CHASE)
    if oo <= lim2:
        fills["P2"] = oo
    elif ol <= lim2:
        fills["P2"] = lim2
    lim3 = oc * (1 - 0.005)
    if oo <= lim3:
        fills["P3"] = oo
    elif ol <= lim3:
        fills["P3"] = lim3
    out = {}
    for bn, px in fills.items():
        if not (px > 0):
            continue
        r = {}
        r["S1"] = c[x] / px - 1
        r["S2"] = o[x] / px - 1
        # S3：从 T+2 起逐日检查，止盈/止损同触按止损算（保守）
        tg = px * (1 + TGT)
        sp = px * (1 + STP)
        hit = None
        for dd in range(e + 1, x + 1):
            if l[dd] <= sp:
                hit = sp
                break
            if h[dd] >= tg:
                hit = tg
                break
        r["S3"] = (hit / px - 1) if hit else (c[x] / px - 1)
        out[bn] = r
    return out


t0 = time.time()
for fp in sorted(glob.glob(os.path.join(BARS, "*.json"))):
    s = load(fp)
    if s is None:
        continue
    d, o, h, l, c, v = s
    n = len(c)
    chg = np.zeros(n)
    prev = np.where(c[:-1] > 0, c[:-1], 1.0)
    chg[1:] = (c[1:] / prev - 1) * 100
    exdiv = np.abs(chg) > 21
    chg[exdiv] = 0.0
    adj = 100.0 * np.cumprod(1 + chg / 100.0)
    sc = adj / np.where(c > 0, c, 1)
    o, h, l, c = o * sc, h * sc, l * sc, c * sc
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
    # 基准（每只票每天一个，用于对照，不做事前去重）
    sub = idx[::20]
    for t in sub:
        for hh in HS:
            dz = deals(o, h, l, c, t, hh)
            for bn, rr in dz.items():
                for sn, val in rr.items():
                    base[(bn, sn, hh)].append(val)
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
            for hh in HS:
                dz = deals(o, h, l, c, t, hh)
                for bn, rr in dz.items():
                    for sn, val in rr.items():
                        acc[name][(bn, sn, hh)].append(val)

res = {"cost": COST, "tgt": TGT, "stp": STP, "chase": CHASE, "base": {}, "cells": {}}
print("扫描 %.0fs" % (time.time() - t0))
for key, vals in base.items():
    y = np.array(vals)
    res["base"]["%s_%s_%d" % (key[0], key[1], key[2])] = dict(
        n=int(y.size), wr=round(float((y > 0).mean() * 100), 2), net=round(float(y.mean() * 100 - COST), 3))
for name in CELLS:
    res["cells"][name] = {}
    for key, vals in acc[name].items():
        y = np.array(vals)
        if y.size == 0:
            continue
        res["cells"][name]["%s_%s_%d" % (key[0], key[1], key[2])] = dict(
            n=int(y.size), wr=round(float((y > 0).mean() * 100), 2), net=round(float(y.mean() * 100 - COST), 3))
json.dump(res, open(os.path.join(HERE, "bt2.json"), "w"), ensure_ascii=False, indent=1)

print("\n%-6s %5s %-3s %-3s %6s %7s %8s  %8s" % ("档", "持有", "买", "卖", "样本", "成交率", "胜率", "净期望"))
for name in CELLS:
    tot = sum(1 for _ in acc[name][("P1", "S1", 1)])
    for hh in HS:
        for bn in BUYS:
            for sn in SELLS:
                k = "%s_%s_%d" % (bn, sn, hh)
                if k not in res["cells"][name]:
                    continue
                r = res["cells"][name][k]
                fill = r["n"] * 100.0 / max(1, res["cells"][name]["P1_S1_%d" % hh]["n"])
                b = res["base"].get(k, {})
                print("%-6s %5d %-3s %-3s %6d %6.1f%% %6.1f%% %+7.2f%%   (基准 %.1f%%/%+.2f%%)"
                      % (name, hh, bn, sn, r["n"], fill, r["wr"], r["net"],
                         b.get("wr", 0), b.get("net", 0)))
