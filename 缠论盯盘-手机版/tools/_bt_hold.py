# -*- coding: utf-8 -*-
"""持有期 × 市场档（沪深300 20日涨幅 ±2%）× 加分档：全矩阵（次日开盘买，扣0.15%）"""
import numpy as np, os, json

T = os.path.dirname(os.path.abspath(__file__))
z = np.load(os.path.join(T, 'nfq_samples.npz'), allow_pickle=True)
d = z['d'].astype(np.int64); b = z['b']; f = z['f'].astype(np.float64); oo = z['oo'].astype(np.float64)
day = z['day'].astype(np.int64); ND = len(day)
idx = json.load(open('/tmp/hs300.json'))
D2C = {int(x['day'].replace('-', '')): float(x['close']) for x in idx}
c = np.array([D2C.get(int(x), np.nan) for x in day])
m20 = np.full(ND, np.nan)
for i in range(20, ND):
    if np.isfinite(c[i]) and np.isfinite(c[i - 20]) and c[i - 20] > 0:
        m20[i] = c[i] / c[i - 20] - 1
ms = np.where(m20 < -0.02, 0, np.where(m20 > 0.02, 2, 1))   # 0跌 1平 2涨
msa = ms[d]

net = np.stack([f[:, k] - oo - 0.15 for k in range(4)], 1)   # [n,4]
ok = np.isfinite(net[:, 3])
LB = ['跌<-2%', '平-2~+2%', '涨>+2%']

print('== 市场档 × 加分档 × 持有期（净%%，次日开盘买，T+k 收盘卖）==')
print('%-10s %-5s %8s %8s %8s %8s %8s' % ('市场', '加分', 'T+1', 'T+2', 'T+3', 'T+4', 'n'))
for mi in (0, 1, 2):
    for bi in range(5):
        m = (msa == mi) & (b == bi) & ok
        if m.sum() < 300:
            print('%-10s %-5d 样本不足 n=%d' % (LB[mi], bi, m.sum())); continue
        vals = [net[m, k].mean() for k in range(4)]
        print('%-10s %-5d %+8.2f %+8.2f %+8.2f %+8.2f %8d' % (LB[mi], bi, vals[0], vals[1], vals[2], vals[3], m.sum()))
    print('-' * 60)

print('\n== 档2：市场档 × 持有期，含胜率与逐日组合 t ==')
def series(mask, k):
    m = mask & ok
    S = np.bincount(d[m], weights=net[m, k], minlength=ND)
    C = np.bincount(d[m], minlength=ND).astype(float)
    return np.where(C >= 20, S / np.maximum(C, 1), np.nan)
for mi in (0, 1, 2):
    for k in range(4):
        m = (msa == mi) & (b == 2) & ok
        r = series((msa == mi) & (b == 2), k)
        rr = r[np.isfinite(r)]
        t = rr.mean() / (rr.std(ddof=1) / np.sqrt(len(rr))) if len(rr) > 5 and rr.std() > 0 else 0
        wr = (net[m, k] > 0).mean() * 100
        print('%-10s T+%d  笔均%+7.2f%%  胜率%5.1f%%  组合日t%6.2f  天数%3d' % (LB[mi], k + 1, net[m, k].mean(), wr, t, len(rr)))

print('\n== 稳定性：档2 T+4 各年 × 市场档 ==')
y = day // 10000
for yy in (2024, 2025, 2026):
    row = []
    for mi in (0, 1, 2):
        m = (y[d] == yy) & (msa == mi) & (b == 2) & ok
        row.append('%s:%+.2f(n=%d)' % (LB[mi][:2], net[m, 3].mean() if m.sum() else 0, m.sum()))
    print(' %d  %s' % (yy, '  '.join(row)))

print('\n== 震荡市：档2 各持有期是否越短越好 ==')
for k in range(4):
    m = (msa == 1) & (b == 2) & ok
    print('  T+%d 笔均 %+6.2f%%  胜率 %5.1f%%' % (k + 1, net[m, k].mean(), (net[m, k] > 0).mean() * 100))
print('\n== 上涨市：档2 各持有期 ==')
for k in range(4):
    m = (msa == 2) & (b == 2) & ok
    print('  T+%d 笔均 %+6.2f%%  胜率 %5.1f%%' % (k + 1, net[m, k].mean(), (net[m, k] > 0).mean() * 100))
print('\n== 下跌市：档2 各持有期 ==')
for k in range(4):
    m = (msa == 0) & (b == 2) & ok
    print('  T+%d 笔均 %+6.2f%%  胜率 %5.1f%%' % (k + 1, net[m, k].mean(), (net[m, k] > 0).mean() * 100))
print('\n当前 m20 = %+.2f%%  市场档 = %s' % (m20[ND - 1] * 100, LB[ms[ND - 1]]))
