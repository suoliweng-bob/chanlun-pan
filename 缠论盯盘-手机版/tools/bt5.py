# -*- coding: utf-8 -*-
"""买点稳健性对照：同一卖点（t+1 起持 N 日收盘卖），三种买价：
  P1 = t+1 开盘买
  P5 = t+1 收盘买（尾盘，无滑点）
  P5s= t+1 收盘买（+0.3% 滑点）
并按 年份 / T+1 当日涨跌 拆分，看高胜率有多少来自单一行情窗口。
输出 bt5.json / bt5.log
"""
import glob, json, os, datetime as dt
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
BARS = os.path.join(HERE, "cache", "bars_nfq")
COST = 0.15
SLIP = 0.003
CELLS = {
    "A": dict(r=(6, 1e9), v=(3.5, 99), b=(-99, -8), q=(0.8, 1.5), hold=3),
    "B": dict(r=(3, 6), v=(3.5, 99), b=(-99, -8), q=(0.8, 1.5), hold=3),
    "C": dict(r=(-99, -3), v=(0, 1.5), b=(-99, -8), q=(0.8, 1.5), hold=3),
    "D": dict(r=(6, 1e9), v=(2.5, 3.5), b=(-99, -8), q=(0.8, 1.5), hold=2),
}
G = [("跌", -1e9, 0), ("涨0~2", 0, 2), ("涨2~5", 2, 5), ("涨≥5", 5, 1e9)]
recs = []


def load(fp):
    rows = json.load(open(fp))
    rows.sort(key=lambda r: r[0])
    if len(rows) < 40:
        return None
    d = [r[0] for r in rows]
    a = np.array([[float(x) for x in r[1:6]] for r in rows])
    return d, a[:, 0], a[:, 1], a[:, 2], a[:, 3], a[:, 4]


for fp in sorted(glob.glob(os.path.join(BARS, "*.json"))):
    code = os.path.basename(fp).replace(".json", "")
    s = load(fp)
    if s is None:
        continue
    d, o, h, l, c, v = s
    n = len(c)
    chg = np.zeros(n)
    chg[1:] = np.where(c[:-1] > 0, c[1:] / np.where(c[:-1] > 0, c[:-1], 1) - 1, 0) * 100
    ex = np.abs(chg) > 21
    chg[ex] = 0
    adj = 100 * np.cumprod(1 + chg / 100)
    sc = adj / np.where(c > 0, c, 1)
    o, h, l, c = o * sc, h * sc, l * sc, c * sc
    days = np.array([dt.date(int(x[:4]), int(x[4:6]), int(x[6:8])).toordinal() for x in d])
    brk = np.zeros(n, bool)
    brk[1:] = np.diff(days) > 20
    brk |= ex
    last = np.maximum.accumulate(np.where(brk, np.arange(n), 0))
    cs = np.cumsum(np.insert(c, 0, 0.0))
    m20 = np.full(n, np.nan)
    m20[19:] = (cs[20:] - cs[:-20]) / 20
    cs2 = np.cumsum(np.insert(chg, 0, 0.0))
    csq = np.cumsum(np.insert(chg * chg, 0, 0.0))
    v20 = np.full(n, np.nan)
    mu = (cs2[20:] - cs2[:-20]) / 20
    mu2 = (csq[20:] - csq[:-20]) / 20
    v20[19:] = np.sqrt(np.maximum(mu2 - mu * mu, 0))
    cv = np.cumsum(np.insert(v, 0, 0.0))
    mv5 = np.full(n, np.nan)
    mv5[5:] = (cv[6:] - cv[:-6]) / 5
    ok = (np.arange(n) >= 21) & (np.arange(n) + 5 < n) & (np.arange(n) - last >= 21)
    ok &= np.isfinite(m20) & np.isfinite(v20) & np.isfinite(mv5) & (mv5 > 0)
    idx = np.flatnonzero(ok)
    if idx.size == 0:
        continue
    bias = (c[idx] / m20[idx] - 1) * 100
    vol = v20[idx]
    vr = v[idx] / mv5[idx]
    r1 = chg[idx]
    lu = 0.195 if code[:2] in ("30", "68") else 0.098
    raw = np.zeros(n)
    raw[1:] = c[1:] / np.where(c[:-1] > 0, c[:-1], 1) - 1
    for name, cd in CELLS.items():
        m = ((r1 > cd["r"][0]) & (r1 <= cd["r"][1]) & (vol > cd["v"][0]) & (vol <= cd["v"][1])
             & (bias > cd["b"][0]) & (bias <= cd["b"][1]) & (vr > cd["q"][0]) & (vr <= cd["q"][1])
             & (raw[idx] < lu))
        if not m.any():
            continue
        sel = idx[m]
        keep, lt = [], -999
        for t in sel:
            if t - lt >= 40:
                keep.append(t)
                lt = t
        hh = cd["hold"]
        for t in keep:
            e = t + 1
            x = e + hh
            g = (c[e] / c[t] - 1) * 100
            recs.append(dict(cell=name, yr=d[e][:4], g=g, hold=hh,
                             p1=(c[x] / o[e] - 1) * 100,
                             p5=(c[x] / c[e] - 1) * 100,
                             p5s=(c[x] / (c[e] * (1 + SLIP)) - 1) * 100))


def agg(rows, key):
    y = np.array([r[key] for r in rows])
    if y.size == 0:
        return None
    return dict(n=int(y.size), wr=round(float((y > 0).mean() * 100), 1),
                net=round(float(y.mean() - COST), 2))


out = []
res = {}
for name in CELLS:
    rs = [r for r in recs if r["cell"] == name]
    hh = CELLS[name]["hold"]
    res[name] = {"all": {k: agg(rs, k) for k in ("p1", "p5", "p5s")},
                 "ex2024": {k: agg([r for r in rs if r["yr"] != "2024"], k) for k in ("p1", "p5", "p5s")},
                 "byyear": {}, "byg": {}}
    for y in sorted({r["yr"] for r in rs}):
        res[name]["byyear"][y] = {k: agg([r for r in rs if r["yr"] == y], k) for k in ("p1", "p5")}
    for bn, lo, hi in G:
        res[name]["byg"][bn] = {k: agg([r for r in rs if lo < r["g"] <= hi], k) for k in ("p1", "p5", "p5s")}
        res[name]["byg"][bn]["ex2024"] = agg([r for r in rs if lo < r["g"] <= hi and r["yr"] != "2024"], "p5s")

    out.append("== %s 档（持 %d 日，卖点相同：t+1 起第 %d 日收盘）==" % (name, hh, hh))
    for lab, key in (("全样本", "all"), ("剔除2024", "ex2024")):
        a = res[name][key]
        out.append("  %-8s 开盘买 %5.1f%%/%+5.2f%%  尾盘买 %5.1f%%/%+5.2f%%  尾盘买+0.3%%滑点 %5.1f%%/%+5.2f%%  n=%d" % (
            lab, a["p1"]["wr"], a["p1"]["net"], a["p5"]["wr"], a["p5"]["net"],
            a["p5s"]["wr"], a["p5s"]["net"], a["p1"]["n"]))
    out.append("  分年：")
    for y, v in res[name]["byyear"].items():
        if v["p1"] is None:
            continue
        out.append("    %s n=%-5d 开盘 %5.1f%%/%+5.2f%%   尾盘 %5.1f%%/%+5.2f%%" % (
            y, v["p1"]["n"], v["p1"]["wr"], v["p1"]["net"], v["p5"]["wr"], v["p5"]["net"]))
    out.append("  按 T+1 当日涨跌（尾盘买+滑点，全样本 / 剔2024）：")
    for bn, _, _ in G:
        v = res[name]["byg"][bn]
        if v["p5s"] is None:
            continue
        e = v["ex2024"]
        es = "" if e is None else "  剔2024 %5.1f%%/%+5.2f%% (n=%d)" % (e["wr"], e["net"], e["n"])
        out.append("    %-6s n=%-5d 尾盘 %5.1f%%/%+5.2f%%   开盘 %5.1f%%/%+5.2f%%%s" % (
            bn, v["p5s"]["n"], v["p5s"]["wr"], v["p5s"]["net"], v["p1"]["wr"], v["p1"]["net"], es))
    out.append("")
txt = "\n".join(out)
print(txt)
open(os.path.join(HERE, "bt5.log"), "w").write(txt + "\n")
json.dump(res, open(os.path.join(HERE, "bt5.json"), "w"), ensure_ascii=False, indent=1)
