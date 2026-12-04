# -*- coding: utf-8 -*-
"""尾盘买（信号当日收盘价买入）方案回测：T 日尾盘买 → T+1 开盘/收盘、T+2/T+3/T+4 收盘卖。
A股 T+1 制度下这是合规的：T 日买、T+1 起可卖。
对照组：P1（T+1 开盘买）。
输出 bt3.json / bt3.log
"""
import glob, json, os, time, datetime as dt
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
BARS = os.path.join(HERE, "cache", "bars_nfq")
COST = 0.15
SLIP = 0.003          # 尾盘买价保守上浮 0.3%（14:50 到收盘的价差 + 冲击）

CELLS = {
    "A": dict(r=(6, 1e9), v=(3.5, 99), b=(-99, -8), q=(0.8, 1.5)),
    "B": dict(r=(3, 6), v=(3.5, 99), b=(-99, -8), q=(0.8, 1.5)),
    "C": dict(r=(-99, -3), v=(0, 1.5), b=(-99, -8), q=(0.8, 1.5)),
    "D": dict(r=(6, 1e9), v=(2.5, 3.5), b=(-99, -8), q=(0.8, 1.5)),
}
# 尾盘买后各卖点：E0=隔夜(T+1开盘) E1~E4=T+1..T+4 收盘
EXITS = {"E0": 0, "E1": 1, "E2": 2, "E3": 3, "E4": 4}
acc = {c: {k: [] for k in list(EXITS) + ["E0H", "E0L"]} for c in CELLS}
acc_p1 = {c: {1: [], 2: [], 3: []} for c in CELLS}
base = {k: [] for k in EXITS}
base_p1 = {1: [], 2: [], 3: []}


def load(fp):
    rows = json.load(open(fp))
    rows.sort(key=lambda r: r[0])
    if len(rows) < 40:
        return None
    d = [r[0] for r in rows]
    a = np.array([[float(x) for x in r[1:6]] for r in rows])
    return d, a[:, 0], a[:, 1], a[:, 2], a[:, 3], a[:, 4]


def lim_up(code):
    c2 = code[:2]
    return 0.195 if c2 in ("30", "68") else 0.098


t0 = time.time()
tot_ev = 0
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
    ok &= (np.arange(n) + 4 < n)
    ok &= (np.arange(n) - last >= 21)
    ok &= np.isfinite(m20) & np.isfinite(v20) & np.isfinite(mv5) & (mv5 > 0)
    idx = np.flatnonzero(ok)
    if len(idx) == 0:
        continue

    # 基准（全量，不抽样）
    for k, hh in EXITS.items():
        if k == "E0":
            base[k].append(o[idx + 1] / c[idx] - 1)
        else:
            base[k].append(c[idx + hh] / c[idx] - 1)
    for hh in (1, 2, 3):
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
        # 尾盘买得到：当日不能是涨停封板
        m &= raw[idx] < lu
        if not m.any():
            continue
        sel = idx[m]
        keep, lastt = [], -999
        for t in sel:
            if t - lastt >= 40:
                keep.append(t)
                lastt = t
        tot_ev += len(keep)
        for t in keep:
            px = c[t] * (1 + SLIP)
            acc[name]["E0"].append(o[t + 1] / px - 1)
            acc[name]["E0H"].append(h[t + 1] / px - 1)   # 次日最高价卖（理论天花板，不可确保成交）
            acc[name]["E0L"].append(l[t + 1] / px - 1)
            for k, hh in EXITS.items():
                if k == "E0":
                    continue
                acc[name][k].append(c[t + hh] / px - 1)
            for hh in (1, 2, 3):
                acc_p1[name][hh].append(c[t + 1 + hh] / o[t + 1] - 1)

res = {"cost": COST, "slip": SLIP, "base": {}, "base_p1": {}, "cells": {}, "cells_p1": {}}


def pack(vals):
    if len(vals) and isinstance(vals[0], np.ndarray):
        y = np.concatenate(vals)
    else:
        y = np.array(vals)
    return dict(n=int(y.size), wr=round(float((y > 0).mean() * 100), 2),
                net=round(float(y.mean() * 100 - COST), 3))


for k, vals in base.items():
    res["base"][k] = pack(vals)
for hh, vals in base_p1.items():
    res["base_p1"]["P1_S1_%d" % hh] = pack(vals)
for name in CELLS:
    res["cells"][name] = {k: pack(v) for k, v in acc[name].items() if len(v)}
    res["cells_p1"][name] = {"P1_S1_%d" % hh: pack(v) for hh, v in acc_p1[name].items() if len(v)}
json.dump(res, open(os.path.join(HERE, "bt3.json"), "w"), ensure_ascii=False, indent=1)

out = []
out.append("扫描 %.0fs  事件 %d" % (time.time() - t0, tot_ev))
out.append("")
out.append("== 基准（全量 %.1f 万）==" % (res["base"]["E1"]["n"] / 1e4))
for k in EXITS:
    b = res["base"][k]
    lab = "T+1 开盘卖" if k == "E0" else ("T+%s 收盘卖" % k[1])
    out.append("  尾盘买 %-12s 胜率 %5.2f%% 净 %+.3f%%" % (lab, b["wr"], b["net"]))
for hh in (1, 2, 3):
    b = res["base_p1"]["P1_S1_%d" % hh]
    out.append("  次日开盘买 持%d日收盘卖 胜率 %5.2f%% 净 %+.3f%%" % (hh, b["wr"], b["net"]))
out.append("")
out.append("== 四档 · 尾盘买（含 0.3%% 买价上浮）==")
out.append("%-3s %6s %7s %7s %7s %7s %7s" % ("档", "事件", "隔夜", "T+1收", "T+2收", "T+3收", "T+4收"))
for name in CELLS:
    r = res["cells"][name]
    out.append("%-3s %6d %+7.2f %+7.2f %+7.2f %+7.2f %+7.2f  (净%%)" % (
        name, r["E1"]["n"], r["E0"]["net"], r["E1"]["net"], r["E2"]["net"], r["E3"]["net"], r["E4"]["net"]))
out.append("%-3s %6s %7.1f %7.1f %7.1f %7.1f %7.1f  (胜率%%)" % (
    "档", "", 0, 0, 0, 0, 0))
for name in CELLS:
    r = res["cells"][name]
    out.append("%-3s %6s %7.1f %7.1f %7.1f %7.1f %7.1f" % (
        name, "", r["E0"]["wr"], r["E1"]["wr"], r["E2"]["wr"], r["E3"]["wr"], r["E4"]["wr"]))
out.append("")
out.append("== 尾盘买后次日：理论天花板 vs 最坏 ==")
for name in CELLS:
    r = res["cells"][name]
    out.append("%-3s 次日最高 %+6.2f%%（胜率 %4.1f%%）  次日最低 %+6.2f%%  开盘 %+6.2f%%" % (
        name, r["E0H"]["net"], r["E0H"]["wr"], r["E0L"]["net"], r["E0"]["net"]))
out.append("")
out.append("== 对照：次日开盘买（P1）持1/2/3日收盘卖 ==")
for name in CELLS:
    r = res["cells_p1"][name]
    out.append("%-3s 持1 %5.1f%%/%+.2f%%  持2 %5.1f%%/%+.2f%%  持3 %5.1f%%/%+.2f%%" % (
        name, r["P1_S1_1"]["wr"], r["P1_S1_1"]["net"], r["P1_S1_2"]["wr"], r["P1_S1_2"]["net"],
        r["P1_S1_3"]["wr"], r["P1_S1_3"]["net"]))
txt = "\n".join(out)
print(txt)
open(os.path.join(HERE, "bt3.log"), "w").write(txt + "\n")
