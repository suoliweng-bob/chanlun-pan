# -*- coding: utf-8 -*-
"""对照：同一批入场点，当日收盘买 vs 次日挂单买，收益差多少。

用来判断「买点必须尾盘」还是「次日挂单也行」。
"""
import numpy as np
import os
import json

T = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
z = np.load(os.path.join(T, 'nfq_samples.npz'), allow_pickle=True)
d = z['d'].astype(np.int64)
b = z['b'].astype(np.int64)
f = z['f'].astype(np.float64)
oo = z['oo'].astype(np.float64)
DATECODE = z['day'].astype(np.int64)
day = DATECODE[d]
mm = {int(x['day'].replace('-', '')): float(x['close']) for x in json.load(open(os.path.join(T, 'cache', 'hs300.json')))}
c = np.array([mm.get(int(x), np.nan) for x in DATECODE])
m20 = np.full(len(c), np.nan)
for i in range(20, len(c)):
    if np.isfinite(c[i]) and np.isfinite(c[i - 20]) and c[i - 20] > 0:
        m20[i] = c[i] / c[i - 20] - 1
ms = np.where(m20 < -0.02, 0, np.where(m20 > 0.02, 2, 1)).astype(np.int64)
msa = ms[d]
yr = day // 10000
ok = np.isfinite(f[:, 3]) & np.isfinite(oo)
LB = ['跌<-2%', '平-2~+2%', '涨>+2%']

NETC = np.stack([f[:, k] - COST for k in range(4)], 1)                      # 当日收盘买
NETO = np.stack([((1 + f[:, k] / 100) / (1 + oo / 100) - 1) * 100 - COST
                 for k in range(4)], 1)                                     # 次日开盘买


def show(mask, label):
    m = mask & ok
    print('\n%-34s n=%7d' % (label, int(m.sum())))
    if m.sum() < 200:
        return
    print('  %-10s %8s %8s %8s %8s' % ('口径', 'T+1', 'T+2', 'T+3', 'T+4'))
    for nm, net in (('当日收盘买', NETC), ('次日开盘买', NETO)):
        v = [float(net[m, k].mean()) for k in range(4)]
        print('  %-10s %+8.2f %+8.2f %+8.2f %+8.2f' % (nm, *v))


for bi in (0, 2, 3, 4):
    show(b == bi, '加分 = %d（全部市况）' % bi)
print('\n' + '=' * 60)
for bi in (3, 4):
    for mi in range(3):
        show((b >= bi) & (msa == mi), '加分>=%d ｜ %s' % (bi, LB[mi]))

# 加分4 + 大盘平：分年看稳定性
print('\n' + '=' * 60)
m = (b >= 4) & (msa == 1) & ok
print('加分>=4 ｜大盘平  分年（当日收盘买 / 次日开盘买）')
for yy in (2024, 2025, 2026):
    q = m & (yr == yy)
    if q.sum() < 100:
        continue
    print('  %d  n=%5d  收盘买T+2 %+6.2f  次日买T+2 %+6.2f' %
          (yy, int(q.sum()), float(NETC[q, 1].mean()), float(NETO[q, 1].mean())))
