#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把内嵌常量表按「当日收盘买」口径重算（f 就是相对今日收盘的未来涨幅，天然是收盘口径）。

重算三张：
  1. PAYOFF / CONDM / AVGW / AVGL —— 涨跌幅分布（3 结构档 × 4 持有期）
  2. RG / RGW / RGN —— 近一年窗口体检（最近 250 交易日，按加分档 × 持有期）
  3. MKT2 / MKT2N / MKT2F —— 市场档 × 加分档（沪深300 20 日 ±2% 分三档，T+4）

输出 tools/close_tables.json，并打印可直接粘进 Data.java 的常量块。
"""
import io, json, os, time
import numpy as np

P = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
D = np.load(os.path.join(P, 'nfq_samples.npz'), allow_pickle=True)
t, b, f, d, day = D['t'], D['b'], D['f'], D['d'], D['day']  # day 是 8 位整数日期
ND = len(day)
print('样本 %d 条 / %d 个交易日 %s~%s' % (len(t), ND, day[0], day[-1]))

out = {}

# ---------------- 1. 涨跌幅分布（毛收益，收盘口径） ----------------
PAYOFF, AVGW, AVGL = [], [], []
for gi in range(3):
    for k in range(4):
        m = (t == gi)
        r = f[m, k] * 100                      # 0.01%
        w, l = r[r > 0], r[r < 0]
        PAYOFF.append([int(round(w.mean())), int(round(l.mean())),
                       int(round(np.percentile(r, 10))), int(round(np.percentile(r, 90)))])
for k in range(4):
    r = f[:, k] * 100
    AVGW.append(int(round(r[r > 0].mean())))
    AVGL.append(int(round(r[r < 0].mean())))
CONDM = []
for k in range(4):
    r = f[:, k] * 100
    w, l = r[r > 0], r[r < 0]
    CONDM.append([int(round(np.percentile(w, 25))), int(round(np.median(w))), int(round(np.percentile(w, 75))),
                  int(round(np.percentile(l, 25))), int(round(np.median(l))), int(round(np.percentile(l, 75)))])
out['PAYOFF'], out['CONDM'], out['AVGW'], out['AVGL'] = PAYOFF, CONDM, AVGW, AVGL

# ---------------- 2. 近一年窗口（最后 250 个交易日） ----------------
RG = [[0] * 4 for _ in range(5)]
RGW = [[0] * 4 for _ in range(5)]
RGN = [0] * 5
lo = ND - 250
last = d >= lo
for bi in range(5):
    m = last & (b == bi)
    RGN[bi] = int(m.sum())
    for k in range(4):
        r = f[m, k]          # 毛收益，与 recentNet 里再减 COST 配套
        RG[bi][k] = int(round(r.mean() * 100)) if m.sum() else 0
        RGW[bi][k] = int(round((r > 0).mean() * 1000)) if m.sum() else 0
out['RG'], out['RGW'], out['RGN'] = RG, RGW, RGN
out['RGD'], out['RGCUT'] = 250, str(day[lo])

# ---------------- 3. 市场档 × 加分档（沪深300 20 日涨幅） ----------------
hs = json.load(io.open(os.path.join(P, 'cache', 'hs300.json'), encoding='utf-8'))
hmap = {x['day'].replace('-', ''): float(x['close']) for x in hs}
keys = [str(x) for x in day]
hc = np.array([hmap.get(k, np.nan) for k in keys])
m20 = np.full(ND, np.nan)
for i in range(20, ND):
    if not np.isnan(hc[i]) and not np.isnan(hc[i - 20]) and hc[i - 20] > 0:
        m20[i] = hc[i] / hc[i - 20] - 1
mkt = np.full(ND, -1, dtype=int)
mkt[~np.isnan(m20) & (m20 < -0.02)] = 0
mkt[~np.isnan(m20) & (m20 >= -0.02) & (m20 <= 0.02)] = 1
mkt[~np.isnan(m20) & (m20 > 0.02)] = 2
dm = mkt[d]
MKT2 = [[0] * 5 for _ in range(3)]
MKT2N = [[0] * 5 for _ in range(3)]
MKT2F = [[False] * 5 for _ in range(3)]
for k3 in range(3):
    for bi in range(5):
        m = (dm == k3) & (b == bi)
        n = int(m.sum())
        MKT2N[k3][bi] = n
        if n < 30:
            MKT2[k3][bi] = 0
            continue
        r = f[m, 3] - COST
        MKT2[k3][bi] = int(round(r.mean() * 100))
        days = np.unique(d[m])
        half = days[len(days) // 2]
        e1 = r[d[m] <= half].mean()
        e2 = r[d[m] > half].mean()
        MKT2F[k3][bi] = bool((e1 > 0) == (e2 > 0))
out['MKT2'], out['MKT2N'], out['MKT2F'] = MKT2, MKT2N, MKT2F
out['meta'] = dict(caliber='close', cost=COST, n=int(len(t)), days=ND,
                   span=[str(day[0]), str(day[-1])], ts=time.strftime('%Y-%m-%d %H:%M'))

io.open(os.path.join(P, 'close_tables.json'), 'w', encoding='utf-8').write(
    json.dumps(out, ensure_ascii=False, indent=1))

def jarr2(a):
    return ',\n'.join('            {' + ', '.join(str(x) for x in row) + '}' for row in a)
print('\n// PAYOFF\n' + jarr2(PAYOFF))
print('\n// CONDM\n' + jarr2(CONDM))
print('\n// AVGW ' + str(AVGW) + '\n// AVGL ' + str(AVGL))
print('\n// RG\n' + jarr2(RG))
print('\n// RGW\n' + jarr2(RGW))
print('\n// RGN ' + str(RGN) + '  RGD ' + str(out['RGD']) + '  RGCUT "' + out['RGCUT'] + '"')
print('\n// MKT2\n' + jarr2(MKT2))
print('\n// MKT2N\n' + jarr2(MKT2N))
print('\n// MKT2F\n' + jarr2([[str(x).lower() for x in row] for row in MKT2F]))
print('\n对照：旧 RG[4]=' + str([50, 54, 83, 107]) + ' 新 RG[4]=' + str(RG[4]))
print('旧 MKT2[2]=' + str([68, 70, 75, -50, -482]) + ' 新 MKT2[2]=' + str(MKT2[2]))
