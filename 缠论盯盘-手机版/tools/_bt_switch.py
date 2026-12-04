# -*- coding: utf-8 -*-
"""市场开关检验：用两端都能算的输入（沪深300 20日涨幅，±2% 分档 + 滚动分位）"""
import numpy as np, os, json

T = os.path.dirname(os.path.abspath(__file__))
z = np.load(os.path.join(T, 'nfq_samples.npz'), allow_pickle=True)
d = z['d'].astype(np.int64); b = z['b']; f = z['f'].astype(np.float64); oo = z['oo'].astype(np.float64)
day = z['day'].astype(np.int64); ND = len(day)
net = f[:, 3] - oo - 0.15
ok = np.isfinite(net)

idx = json.load(open('/tmp/hs300.json'))
D2C = {int(x['day'].replace('-', '')): float(x['close']) for x in idx}
c = np.full(ND, np.nan)
for i, dd_ in enumerate(day):
    if int(dd_) in D2C:
        c[i] = D2C[int(dd_)]
print('HS300 覆盖 %d/%d 天' % (np.isfinite(c).sum(), ND))
m20 = np.full(ND, np.nan)
for i in range(20, ND):
    if np.isfinite(c[i]) and np.isfinite(c[i - 20]) and c[i - 20] > 0:
        m20[i] = c[i] / c[i - 20] - 1

def daily(mask):
    m = mask & ok
    S = np.bincount(d[m], weights=net[m], minlength=ND)
    C = np.bincount(d[m], minlength=ND).astype(float)
    return np.where(C >= 20, S / np.maximum(C, 1), np.nan)
r2 = daily(b == 2); r1 = daily(b == 1); r3 = daily(b == 3); rALL = daily(np.ones(len(b), bool))

def stat(name, x):
    x = x[np.isfinite(x)]
    if len(x) < 15:
        print('%-38s 天数不足(%d)' % (name, len(x))); return
    eq = np.cumprod(1 + x / 100); dd = 1 - eq / np.maximum.accumulate(eq)
    t = x.mean() / (x.std(ddof=1) / np.sqrt(len(x))) if x.std() > 0 else 0
    print('%-38s 天数%4d 日均%+7.3f%% 胜日%5.1f%% t%6.2f 累乘%6.2f 回撤%5.1f%%'
          % (name, len(x), x.mean(), (x > 0).mean() * 100, t, eq[-1], dd.max() * 100))

print('\n== 档2 组合：按沪深300 20日涨幅（app 现有 ±2% 分档口径）==')
for lo, hi, lab in ((-9, -0.02, '跌 <-2%'), (-0.02, 0.02, '平 -2%~+2%'), (0.02, 9, '涨 >+2%')):
    s = (m20 >= lo) & (m20 < hi)
    x = r2[s]; x = x[np.isfinite(x)]
    if len(x) < 5: continue
    print('%-12s 天数%3d 日均%+7.3f%% 胜日%5.1f%%' % (lab, len(x), x.mean(), (x > 0).mean() * 100))

print('\n== 细分档（找更好的切割点）==')
for lo, hi, lab in ((-9, -0.05, '<-5%'), (-0.05, -0.02, '-5~-2%'), (-0.02, 0, '-2~0%'),
                    (0, 0.02, '0~+2%'), (0.02, 0.05, '+2~5%'), (0.05, 9, '>+5%')):
    s = (m20 >= lo) & (m20 < hi)
    x = r2[s]; x = x[np.isfinite(x)]
    if len(x) < 5: continue
    print('%-12s 天数%3d 日均%+7.3f%% 胜日%5.1f%%' % (lab, len(x), x.mean(), (x > 0).mean() * 100))

print('\n== 开关曲线（档2）==')
stat('不择时（天天买）', r2)
stat('跳过 20日跌>2%（m20>=-2%）', np.where(m20 >= -0.02, r2, np.nan))
stat('只在 20日涨>2%', np.where(m20 > 0.02, r2, np.nan))
stat('只在 20日涨>0', np.where(m20 > 0, r2, np.nan))
stat('跳过 m20<-1%', np.where(m20 >= -0.01, r2, np.nan))
stat('跳过 m20<-3%', np.where(m20 >= -0.03, r2, np.nan))
print()
stat('同开关：档1 不择时', r1)
stat('同开关：档1 跳过 m20<-2%', np.where(m20 >= -0.02, r1, np.nan))
stat('同开关：档3 不择时', r3)
stat('全市场 不择时', rALL)
stat('全市场 跳过 m20<-2%', np.where(m20 >= -0.02, rALL, np.nan))

print('\n== 分年验证 m20>=-2% 开关（档2）==')
y = day // 10000
for yy in (2024, 2025, 2026):
    a = (y == yy) & np.isfinite(r2)
    x0 = r2[a]; x1 = np.where(m20 >= -0.02, r2, np.nan)[a]; x1 = x1[np.isfinite(x1)]
    print(' %d 天天买%+7.3f%% (n=%3d) | 开闸%+7.3f%% (n=%3d)' % (yy, x0.mean(), len(x0), x1.mean(), len(x1)))

json.dump({'m20': {str(int(day[i])): (float(m20[i]) if np.isfinite(m20[i]) else None) for i in range(ND)}},
          open(os.path.join(T, 'm20_probe.json'), 'w'))
