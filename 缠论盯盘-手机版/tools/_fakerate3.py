# -*- coding: utf-8 -*-
"""假摔率实测 v2 —— 站在「买入当天」往后看
入场：第 i 天收盘价 >= ZG（站上加位，我们真正会买的位置）
止损：用第 i 天已知的 ZD（买入时看到的那个结构低点），持有 i+1 ~ i+4
  · 盘中触发 = 某天 low < 止损位
  · 假摔     = 有盘中触发，但整个窗口没有任何一天 close < ZD
  · 真破     = 窗口内至少一天 close < ZD
这测的是「按这个止损位，我这一年会被打出去几次、其中几次是冤枉的」。
"""
import json
import os

HERE = os.path.dirname(os.path.abspath(__file__))
BARS = os.path.join(HERE, "cache", "bars_nfq")
PCT = 0.06
STEP = 4
HOLD = 4

files = sorted(os.listdir(BARS))[::STEP]
KS = (0.0, 0.3, 0.5)
stat = {k: dict(ent=0, trig=0, fake=0, real=0, miss=0) for k in KS}
# 模拟 30 分 ZD：止损位放到现价下方 r*(现价-ZD) 处（r<1 表示比日线 ZD 更近）
RS = (0.63, 0.80)
stat2 = {}
for r in RS:
    for k in (0.0, 0.3):
        stat2[(r, k)] = dict(ent=0, trig=0, fake=0, real=0, miss=0)
n_entry = 0
n_stock = 0

for fp in files:
    code = fp[:-5]
    if code.startswith(("4", "8", "9")) or code[:2] in ("43", "83", "87", "92", "688", "689"):
        continue
    try:
        rows = json.load(open(os.path.join(BARS, fp)))
    except Exception:
        continue
    rows.sort(key=lambda r: r[0])
    n = len(rows)
    if n < 200:
        continue
    c = [float(r[4]) for r in rows]
    h = [float(r[2]) for r in rows]
    l = [float(r[3]) for r in rows]

    chg = [0.0] * n
    for i in range(1, n):
        if c[i] > 0 and c[i - 1] > 0:
            chg[i] = (c[i] / c[i - 1] - 1) * 100
    ch2 = [0.0 if abs(x) > 21 else x for x in chg]
    adj = [100.0]
    for i in range(1, n):
        adj.append(adj[-1] * (1 + ch2[i] / 100.0))
    sc = [adj[i] / (c[i] if c[i] > 0 else 1.0) for i in range(n)]
    hh = [h[i] * sc[i] for i in range(n)]
    ll = [l[i] * sc[i] for i in range(n)]
    cc = [c[i] * sc[i] for i in range(n)]

    atr = [0.0] * n
    for i in range(1, n):
        tr = max(hh[i] - ll[i], abs(hh[i] - cc[i - 1]), abs(ll[i] - cc[i - 1]))
        atr[i] = tr if i < 20 else (atr[i - 1] * 19 + tr) / 20.0

    zs = []
    trend = 0
    ei, ep, et = 0, hh[0], "H"
    got = False
    for i in range(1, n):
        hi, lo = hh[i], ll[i]
        if trend >= 0:
            if hi > ep:
                ei, ep, et = i, hi, "H"
            elif lo < ep * (1 - PCT):
                zs.append((ei, ep, et))
                trend, ei, ep, et = -1, i, lo, "L"
        if trend <= 0:
            if lo < ep:
                ei, ep, et = i, lo, "L"
            elif hi > ep * (1 + PCT):
                zs.append((ei, ep, et))
                trend, ei, ep, et = 1, i, hi, "H"
        if i < 70 or len(zs) < 3 or i + HOLD >= n:
            continue
        last = zs[-3:] + [(ei, ep, et)]
        segs = [(min(last[j][1], last[j + 1][1]), max(last[j][1], last[j + 1][1])) for j in range(3)]
        zd = max(x[0] for x in segs)
        zg = min(x[1] for x in segs)
        if zg <= zd:
            continue
        got = True
        if cc[i] < zg:
            continue          # 没站上加位，不是我们的买点
        n_entry += 1
        a0 = atr[i]
        for r in RS:
            for k in (0.0, 0.3):
                stop = cc[i] - r * (cc[i] - zd) - (k * a0 if a0 > 0 else 0.0)
                st2 = stat2[(r, k)]
                st2["ent"] += 1
                trig = False; real = False
                for j in range(i + 1, min(i + 1 + HOLD, n)):
                    if ll[j] < stop:
                        trig = True
                    if cc[j] < zd:
                        real = True
                if real:
                    st2["real"] += 1
                    if not trig:
                        st2["miss"] += 1
                elif trig:
                    st2["fake"] += 1
                if trig:
                    st2["trig"] += 1
        for k in KS:
            stop = zd - k * a0 if a0 > 0 else zd
            st = stat[k]
            st["ent"] += 1
            trig = False
            real = False
            for j in range(i + 1, min(i + 1 + HOLD, n)):
                if ll[j] < stop:
                    trig = True
                if cc[j] < zd:
                    real = True
            if real:
                st["real"] += 1
                if not trig:
                    st["miss"] += 1
            elif trig:
                st["fake"] += 1
            if trig:
                st["trig"] += 1
    if got:
        n_stock += 1

print("样本 %d 只票 / 入场样本（收盘站上 ZG）%d 个 / 持有窗口 %d 天" % (n_stock, n_entry, HOLD))
print()
print("  %-5s %-14s %-14s %-14s %-12s %-10s" % ("k", "被打出比例", "其中假摔", "真破(收盘)", "漏判", "假摔占触发"))
for k in KS:
    st = stat[k]
    e = st["ent"] or 1
    print("  %-5.1f %-14s %-14s %-14s %-12s %-10s" % (
        k,
        "%.1f%%" % (100.0 * st["trig"] / e),
        "%.1f%%" % (100.0 * st["fake"] / e),
        "%.1f%%" % (100.0 * st["real"] / e),
        "%.1f%%" % (100.0 * st["miss"] / e),
        ("%.1f%%" % (100.0 * st["fake"] / st["trig"])) if st["trig"] else "--"))
print()
print()
print("== 模拟 30 分 ZD（止损位比日线 ZD 更近，r=距离保留比例）==")
print("  %-8s %-6s %-14s %-14s %-12s %-12s" % ("r", "k", "被打出比例", "其中假摔", "真破(收盘)", "假摔占触发"))
for r in RS:
    for k in (0.0, 0.3):
        st = stat2[(r, k)]
        e = st["ent"] or 1
        print("  %-8.2f %-6.1f %-14s %-14s %-12s %-12s" % (
            r, k,
            "%.1f%%" % (100.0 * st["trig"] / e),
            "%.1f%%" % (100.0 * st["fake"] / e),
            "%.1f%%" % (100.0 * st["real"] / e),
            ("%.1f%%" % (100.0 * st["fake"] / st["trig"])) if st["trig"] else "--"))
print("读法：k=0 是「盘中破 ZD 就走」；k 越大止损越深，假摔越少但真破会走得更晚（漏判↑）")
