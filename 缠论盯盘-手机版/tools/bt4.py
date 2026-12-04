# -*- coding: utf-8 -*-
"""T+1 尾盘买方案：信号日 T 收盘出信号，T+1 当日先看它怎么走，尾盘（用收盘价 +0.3%）再决定买不买。
买价 = c[t+1]*1.003；卖点 = c[t+2] / c[t+3] / c[t+4]（持 1/2/3 日收盘卖）。
按 T+1 当日涨跌分箱，看哪种走势值得在尾盘上车。
对照：P1 = T+1 开盘买。
输出 bt4.json / bt4.log
"""
import glob, json, os, time, datetime as dt
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
BARS = os.path.join(HERE, "cache", "bars_nfq")
COST = 0.15
SLIP = 0.003

CELLS = {
    "A": dict(r=(6, 1e9), v=(3.5, 99), b=(-99, -8), q=(0.8, 1.5)),
    "B": dict(r=(3, 6), v=(3.5, 99), b=(-99, -8), q=(0.8, 1.5)),
    "C": dict(r=(-99, -3), v=(0, 1.5), b=(-99, -8), q=(0.8, 1.5)),
    "D": dict(r=(6, 1e9), v=(2.5, 3.5), b=(-99, -8), q=(0.8, 1.5)),
}
# T+1 当日涨跌分箱（%）
BINS = [("≤-5", -1e9, -5), ("-5~-2", -5, -2), ("-2~0", -2, 0), ("0~2", 0, 2),
        ("2~5", 2, 5), ("≥5", 5, 1e9)]
HS = [1, 2, 3]
acc = {c: {} for c in CELLS}          # (bin, hold) -> list
p1 = {c: {h: [] for h in HS} for c in CELLS}
base = {}
base_p1 = {h: [] for h in HS}


def load(fp):
    rows = json.load(open(fp))
    rows.sort(key=lambda r: r[0])
    if len(rows) < 40:
        return None
    d = [r[0] for r in rows]
    a = np.array([[float(x) for x in r[1:6]] for r in rows])
    return d, a[:, 0], a[:, 1], a[:, 2], a[:, 3], a[:, 4]


def lim_up(code):
    return 0.195 if code[:2] in ("30", "68") else 0.098


def pack(vals):
    y = np.concatenate(vals) if len(vals) and isinstance(vals[0], np.ndarray) else np.array(vals)
    if y.size == 0:
        return None
    return dict(n=int(y.size), wr=round(float((y > 0).mean() * 100), 2),
                net=round(float(y.mean() * 100 - COST), 3))


t0 = time.time()
ev = {c: 0 for c in CELLS}
for fp in sorted(glob.glob(os.path.join(BARS, "*.json"))):
    code = os.path.basename(fp).replace(".json", "")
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
    ok &= (np.arange(n) + 5 < n)          # 要 t+4 可用（T+1 买价 + 持 3 日）
    ok &= (np.arange(n) - last >= 21)
    ok &= np.isfinite(m20) & np.isfinite(v20) & np.isfinite(mv5) & (mv5 > 0)
    idx = np.flatnonzero(ok)
    if len(idx) == 0:
        continue

    for hh in HS:
        base.setdefault(("T1c", hh), []).append(c[idx + 1 + hh] / (c[idx + 1] * (1 + SLIP)) - 1)
        base_p1[hh].append(c[idx + 1 + hh] / o[idx + 1] - 1)

    bias = (c[idx] / m20[idx] - 1) * 100
    vol = v20[idx]
    vr = v[idx] / mv5[idx]
    r1 = chg[idx]
    lu = lim_up(code)
    raw = np.zeros(n)
    raw[1:] = c[1:] / np.where(c[:-1] > 0, c[:-1], 1) - 1
    for name, cd in CELLS.items():
        m = ((r1 > cd["r"][0]) & (r1 <= cd["r"][1]) & (vol > cd["v"][0]) & (vol <= cd["v"][1])
             & (bias > cd["b"][0]) & (bias <= cd["b"][1]) & (vr > cd["q"][0]) & (vr <= cd["q"][1]))
        m &= raw[idx] < lu                       # 信号日不涨停（这样次日才有得挑）
        if not m.any():
            continue
        sel = idx[m]
        keep, lastt = [], -999
        for t in sel:
            if t - lastt >= 40:
                keep.append(t)
                lastt = t
        ev[name] += len(keep)
        for t in keep:
            g = (c[t + 1] / c[t] - 1) * 100       # T+1 当日涨跌
            px = c[t + 1] * (1 + SLIP)
            for bn, lo, hi in BINS:
                if lo < g <= hi:
                    for hh in HS:
                        acc[name].setdefault((bn, hh), []).append(c[t + 1 + hh] / px - 1)
                    break
            for hh in HS:
                p1[name][hh].append(c[t + 1 + hh] / o[t + 1] - 1)

res = {"cost": COST, "slip": SLIP, "base": {}, "base_p1": {}, "cells": {}, "cells_p1": {}, "ev": ev}
for (k, hh), vv in base.items():
    res["base"]["%s_%d" % (k, hh)] = pack(vv)
for hh, vv in base_p1.items():
    res["base_p1"]["P1_%d" % hh] = pack(vv)
for name in CELLS:
    res["cells"][name] = {"%s_%d" % (k, hh): pack(v) for (k, hh), v in acc[name].items()}
    res["cells_p1"][name] = {"P1_%d" % hh: pack(v) for hh, v in p1[name].items()}
json.dump(res, open(os.path.join(HERE, "bt4.json"), "w"), ensure_ascii=False, indent=1)

out = []
out.append("扫描 %.0fs  事件 A%d B%d C%d D%d" % (time.time() - t0, ev["A"], ev["B"], ev["C"], ev["D"]))
out.append("")
out.append("== 基准 ==")
for hh in HS:
    b = res["base"]["T1c_%d" % hh]
    out.append("  T+1 尾盘买 持%d日 %5.2f%% 净 %+.3f%%" % (hh, b["wr"], b["net"]))
for hh in HS:
    b = res["base_p1"]["P1_%d" % hh]
    out.append("  T+1 开盘买 持%d日 %5.2f%% 净 %+.3f%%" % (hh, b["wr"], b["net"]))
out.append("")
for name in CELLS:
    out.append("== %s 档：T+1 当日涨跌 → 尾盘买、持 1/2/3 日 ==" % name)
    out.append("%-8s %6s %14s %14s %14s" % ("T+1涨跌", "样本", "持1日", "持2日", "持3日"))
    for bn, lo, hi in BINS:
        cells = []
        n0 = 0
        for hh in HS:
            r = res["cells"][name].get("%s_%d" % (bn, hh))
            if r is None:
                cells.append("      --      ")
                continue
            n0 = r["n"]
            cells.append("%5.1f%%/%+5.2f%%" % (r["wr"], r["net"]))
        if n0 == 0:
            continue
        out.append("%-8s %6d %14s %14s %14s" % (bn, n0, cells[0], cells[1], cells[2]))
    r = res["cells_p1"][name]
    out.append("  对照 开盘买：持1 %5.1f%%/%+.2f%%  持2 %5.1f%%/%+.2f%%  持3 %5.1f%%/%+.2f%%" % (
        r["P1_1"]["wr"], r["P1_1"]["net"], r["P1_2"]["wr"], r["P1_2"]["net"],
        r["P1_3"]["wr"], r["P1_3"]["net"]))
    out.append("")
txt = "\n".join(out)
print(txt)
open(os.path.join(HERE, "bt4.log"), "w").write(txt + "\n")
