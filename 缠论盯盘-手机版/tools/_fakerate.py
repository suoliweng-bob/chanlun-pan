# -*- coding: utf-8 -*-
"""假摔率实测（日线近似）
口径与 pick.py 一致：不复权+除权连续化、6% zigzag、末4端点3段求中枢。
对每根历史 K 线：
  zd = 该时点中枢低点
  盘中破 = low < zd；收盘确认破 = close < zd；假摔 = low < zd <= close
再测 ATR 缓冲带：low < zd - k*ATR20 才算触发，看假摔率与漏判率怎么变。
注意：这是日线 ZD 的近似（真实止损用 30 分 ZD，距离通常更近，假摔会更少）。
"""
import json
import os

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, "cache")
BARS = os.path.join(CACHE, "bars_nfq")
PCT = 0.06
STEP = 8          # 抽样：每 8 只取 1 只

files = sorted(os.listdir(BARS))[::STEP]

n_bar = 0          # 有中枢的 bar 数
n_touch = 0        # 盘中破 zd 的 bar 数
n_fake = 0         # 其中收盘收回
n_conf = 0         # 其中收盘确认破
by_k = {0.0: [0, 0, 0], 0.3: [0, 0, 0], 0.5: [0, 0, 0], 0.8: [0, 0, 0], 1.0: [0, 0, 0]}
# by_k: [触发数, 触发中的假摔, 未触发但收盘已破(漏判)]
n_stock = 0
# 入场态子样本：收盘价已站上加位（price >= ZG），才是我们真正会买的位置
s_bar = 0
s_touch = 0
s_fake = 0
s_conf = 0
s_by_k = {0.0: [0, 0, 0], 0.3: [0, 0, 0], 0.5: [0, 0, 0], 0.8: [0, 0, 0], 1.0: [0, 0, 0]}

for fp in files:
    code = fp[:-5]
    if code.startswith(("4", "8", "9")) or code[:2] in ("43", "83", "87", "92"):
        continue
    if code.startswith(("688", "689")):
        continue
    try:
        rows = json.load(open(os.path.join(BARS, fp)))
    except Exception:
        continue
    rows.sort(key=lambda r: r[0])
    if len(rows) < 200:
        continue

    o = [float(r[1]) for r in rows]
    h = [float(r[2]) for r in rows]
    l = [float(r[3]) for r in rows]
    c = [float(r[4]) for r in rows]
    n = len(c)

    # 除权连续化（与 pick.py 同算法）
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

    # ATR20（真实波幅均值，用连续化价格）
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
        if i < 70 or len(zs) < 3:
            continue
        last = zs[-3:] + [(ei, ep, et)]
        segs = [(min(last[j][1], last[j + 1][1]), max(last[j][1], last[j + 1][1])) for j in range(3)]
        zd = max(x[0] for x in segs)
        zg = min(x[1] for x in segs)
        if zg <= zd:
            continue
        got = True
        n_bar += 1
        if ll[i] < zd:
            n_touch += 1
            if cc[i] >= zd:
                n_fake += 1
            else:
                n_conf += 1
        for k, box in by_k.items():
            trg = zd - k * atr[i] if atr[i] > 0 else zd
            hit = ll[i] < trg
            broken = cc[i] < zd
            if hit:
                box[0] += 1
                if cc[i] >= zd:
                    box[1] += 1
            elif broken:
                box[2] += 1
        # 入场态：收盘已站上加位（我们真正会买的位置）
        if cc[i] >= zg:
            s_bar += 1
            if ll[i] < zd:
                s_touch += 1
                if cc[i] >= zd:
                    s_fake += 1
                else:
                    s_conf += 1
            for k, box in s_by_k.items():
                trg = zd - k * atr[i] if atr[i] > 0 else zd
                hit = ll[i] < trg
                broken = cc[i] < zd
                if hit:
                    box[0] += 1
                    if cc[i] >= zd:
                        box[1] += 1
                elif broken:
                    box[2] += 1
    if got:
        n_stock += 1

print("样本 %d 只票 / 有中枢的 bar %d 根" % (n_stock, n_bar))
print("盘中破 ZD 的 bar：%d 根（占 %.1f%%）" % (n_touch, 100.0 * n_touch / max(1, n_bar)))
if n_touch:
    print("  假摔（收盘收回）：%d 根  = %.1f%%" % (n_fake, 100.0 * n_fake / n_touch))
    print("  收盘确认破：      %d 根  = %.1f%%" % (n_conf, 100.0 * n_conf / n_touch))
print()
print("ATR 缓冲带敏感性（k=缓冲倍数）：")
print("  %-5s %-12s %-12s %-14s" % ("k", "触发根数", "触发内假摔率", "漏判(未触发却收破)"))
for k in (0.0, 0.3, 0.5, 0.8, 1.0):
    t, f, miss = by_k[k]
    print("  %-5.1f %-12d %-12s %-14d" % (
        k, t, ("%.1f%%" % (100.0 * f / t)) if t else "--", miss))

print()
print("== 入场态子样本（收盘已站上加位 price>=ZG，才是真正会买的位置）==")
print("样本 bar：%d 根" % s_bar)
print("盘中破 ZD：%d 根（占 %.1f%%）" % (s_touch, 100.0 * s_touch / max(1, s_bar)))
if s_touch:
    print("  假摔（收盘收回）：%d 根  = %.1f%%" % (s_fake, 100.0 * s_fake / s_touch))
    print("  收盘确认破：      %d 根  = %.1f%%" % (s_conf, 100.0 * s_conf / s_touch))
print()
print("  %-5s %-12s %-14s %-12s" % ("k", "触发根数", "占入场bar", "触发内假摔率"))
for k in (0.0, 0.3, 0.5, 0.8, 1.0):
    t, f, miss = s_by_k[k]
    print("  %-5.1f %-12d %-14s %-12s" % (
        k, t, "%.1f%%" % (100.0 * t / max(1, s_bar)),
        ("%.1f%%" % (100.0 * f / t)) if t else "--"))
