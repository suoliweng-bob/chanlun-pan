# -*- coding: utf-8 -*-
"""止损到底赚不赚：同一批入场，比「带收盘止损」与「不带止损」的窗口收益均值
入场 = 收盘站上 ZG 的那天收盘价买；出口 = T+N 收盘（N=2 与 N=4 各测一遍）
止损 = 收盘价 < 止损位 → 当天收盘出（保守：不给次日反弹机会）
"""
import json, os
HERE = os.path.dirname(os.path.abspath(__file__)); BARS = os.path.join(HERE, "cache", "bars_nfq")
PCT, STEP = 0.06, 4
files = sorted(os.listdir(BARS))[::STEP]
RC = (0.63, 0.80, 1.00); KB = (0.0, 0.3)

def run(HOLD):
    res = {(r, k): [] for r in RC for k in KB}
    base = []
    n_entry = 0
    for fp in files:
        code = fp[:-5]
        if code.startswith(("4","8","9")) or code[:2] in ("43","83","87","92","688","689"): continue
        try: rows = json.load(open(os.path.join(BARS, fp)))
        except Exception: continue
        rows.sort(key=lambda r: r[0]); n = len(rows)
        if n < 200: continue
        c = [float(r[4]) for r in rows]; h = [float(r[2]) for r in rows]; l = [float(r[3]) for r in rows]
        chg = [0.0]*n
        for i in range(1, n):
            if c[i] > 0 and c[i-1] > 0: chg[i] = (c[i]/c[i-1]-1)*100
        ch2 = [0.0 if abs(x) > 21 else x for x in chg]
        adj = [100.0]
        for i in range(1, n): adj.append(adj[-1]*(1+ch2[i]/100.0))
        sc = [adj[i]/(c[i] if c[i] > 0 else 1.0) for i in range(n)]
        hh = [h[i]*sc[i] for i in range(n)]; ll = [l[i]*sc[i] for i in range(n)]; cc = [c[i]*sc[i] for i in range(n)]
        atr = [0.0]*n
        for i in range(1, n):
            tr = max(hh[i]-ll[i], abs(hh[i]-cc[i-1]), abs(ll[i]-cc[i-1]))
            atr[i] = tr if i < 20 else (atr[i-1]*19+tr)/20.0
        zs = []; trend = 0; ei, ep, et = 0, hh[0], "H"
        for i in range(1, n):
            hi, lo = hh[i], ll[i]
            if trend >= 0:
                if hi > ep: ei, ep, et = i, hi, "H"
                elif lo < ep*(1-PCT): zs.append((ei,ep,et)); trend, ei, ep, et = -1, i, lo, "L"
            if trend <= 0:
                if lo < ep: ei, ep, et = i, lo, "L"
                elif hi > ep*(1+PCT): zs.append((ei,ep,et)); trend, ei, ep, et = 1, i, hi, "H"
            if i < 70 or len(zs) < 3 or i + HOLD >= n: continue
            last = zs[-3:] + [(ei,ep,et)]
            segs = [(min(last[j][1], last[j+1][1]), max(last[j][1], last[j+1][1])) for j in range(3)]
            zd = max(x[0] for x in segs); zg = min(x[1] for x in segs)
            if zg <= zd or cc[i] < zg: continue
            n_entry += 1
            a0 = atr[i]
            base.append((cc[i+HOLD]/cc[i]-1)*100)
            for r in RC:
                for k in KB:
                    stop = cc[i] - r*(cc[i]-zd) - (k*a0 if a0 > 0 else 0.0)
                    ex = i + HOLD
                    for j in range(i+1, i+HOLD+1):
                        if cc[j] < stop: ex = j; break
                    res[(r,k)].append((cc[ex]/cc[i]-1)*100)
    return n_entry, base, res

for HOLD in (2, 4):
    n_entry, base, res = run(HOLD)
    mb = sum(base)/len(base)
    print("== T+%d 出口（入场样本 %d）==" % (HOLD, n_entry))
    print("  不设止损：均值 %+.3f%%  胜率 %.1f%%" % (mb, 100.0*sum(1 for x in base if x > 0)/len(base)))
    print("  %-6s %-5s %-12s %-10s %-10s" % ("r", "k", "均值", "胜率", "相对不带"))
    for r in RC:
        for k in KB:
            v = res[(r,k)]; m = sum(v)/len(v)
            print("  %-6.2f %-5.1f %-12s %-10s %-10s" % (
                r, k, "%+.3f%%" % m, "%.1f%%" % (100.0*sum(1 for x in v if x > 0)/len(v)),
                "%+.3fpp" % (m-mb)))
    print()
