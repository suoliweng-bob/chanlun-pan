# -*- coding: utf-8 -*-
"""对高胜格做事件级复核：同一只票 40 个交易日内只算一次，输出真实事件数、胜率、净期望、年月分布。"""
import glob, json, os, time, datetime as dt, collections
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
BARS = os.path.join(HERE, "cache", "bars_nfq")

CELLS = {
    "A_大涨超跌": dict(r=(6, 100.1), v=(3.5, 100), b=(-100, -8), q=(0.8, 1.5)),
    "B_小涨超跌": dict(r=(3, 6), v=(3.5, 100), b=(-100, -8), q=(0.8, 1.5)),
    "C_缩量阴跌": dict(r=(-100, -3), v=(0, 1.5), b=(-100, -8), q=(0.8, 1.5)),
    "D_中波超跌": dict(r=(6, 100.1), v=(2.5, 3.5), b=(-100, -8), q=(0.8, 1.5)),
}


def load(fp):
    rows = json.load(open(fp))
    rows.sort(key=lambda r: r[0])
    if len(rows) < 40:
        return None
    d = [r[0] for r in rows]
    a = np.array([[float(x) for x in r[1:6]] for r in rows])
    return d, a[:, 0], a[:, 1], a[:, 2], a[:, 3], a[:, 4]


res = {k: [] for k in CELLS}
t0 = time.time()
for fp in sorted(glob.glob(os.path.join(BARS, "*.json"))):
    code = os.path.basename(fp)[:-5]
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
        # 事件去重：距上次入选 <40 个交易日则跳过
        keep = []
        lastt = -999
        for t in sel:
            if t - lastt >= 40:
                keep.append(t)
                lastt = t
        for t in keep:
            ys = [(c[t + k] / o[t + 1] - 1) * 100 for k in (1, 2, 3, 4)]
            res[name].append((code, d[t], ys))

print("扫描 %.0fs" % (time.time() - t0))
for name, rows in res.items():
    if not rows:
        continue
    print("\n### %s  事件数 %d（已按 40 交易日去重）" % (name, len(rows)))
    for k in range(4):
        yv = np.array([r[2][k] for r in rows])
        print("  T+%d 胜率 %.1f%%  净 %+.2f%%  中位 %+.2f%%  均值 %+.2f%%"
              % (k + 1, (yv > 0).mean() * 100, yv.mean() - 0.15, np.median(yv), yv.mean()))
    mo = collections.Counter(r[1][:6] for r in rows)
    top = mo.most_common(6)
    print("  最集中月份:", ", ".join("%s %d" % (m, c2) for m, c2 in top))
    print("  单月最高占比 %.0f%%" % (top[0][1] * 100.0 / len(rows)))
    yr = collections.Counter(r[1][:4] for r in rows)
    print("  年度事件:", dict(sorted(yr.items())))
    # 去掉最集中的一个月后再看 T+1
    if top:
        bad = top[0][0]
        rest = [r for r in rows if r[1][:6] != bad]
        yv = np.array([r[2][0] for r in rest])
        print("  去掉 %s 后 T+1 胜率 %.1f%%（n=%d）" % (bad, (yv > 0).mean() * 100, len(rest)))
        yv4 = np.array([r[2][3] for r in rest])
        print("  去掉 %s 后 T+4 胜率 %.1f%% 净 %+.2f%%" % (bad, (yv4 > 0).mean() * 100, yv4.mean() - 0.15))
json.dump({k: [[r[0], r[1], r[2]] for r in v] for k, v in res.items()}, open(os.path.join(HERE, "events_nfq.json"), "w"))
