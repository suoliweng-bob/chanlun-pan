# -*- coding: utf-8 -*-
"""情绪宽度/牛熊 择时检验：档2 每日等权组合（次日开盘买，T+4 收盘卖，扣 0.15%）"""
import numpy as np, os

T = os.path.dirname(os.path.abspath(__file__))
z = np.load(os.path.join(T, 'nfq_samples.npz'), allow_pickle=True)
d = z['d'].astype(np.int64); b = z['b']; f = z['f'].astype(np.float64); oo = z['oo'].astype(np.float64)
day = z['day'].astype(np.int64); ND = len(day)
q = np.load(os.path.join(T, 'sent_feat.npz'))
breadth = q['breadth']
net = f[:, 3] - oo - 0.15
ok = np.isfinite(net)

def daily(mask):
    m = mask & ok
    S = np.bincount(d[m], weights=net[m], minlength=ND)
    C = np.bincount(d[m], minlength=ND).astype(float)
    return np.where(C >= 20, S / np.maximum(C, 1), np.nan), C

r2, _ = daily(b == 2)
r1, _ = daily(b == 1)
r3, _ = daily(b == 3)
rALL, _ = daily(np.ones(len(b), bool))

# 宽度的滚动分位（日级，无未来函数）
def pctr(x, win=250):
    o = np.full(len(x), np.nan)
    for i in range(len(x)):
        if not np.isfinite(x[i]):
            continue
        seg = x[max(0, i - win):i]; seg = seg[np.isfinite(seg)]
        if len(seg) < 60:
            continue
        o[i] = (seg < x[i]).mean()
    return o
pB = pctr(breadth)
mom = np.full(ND, np.nan)
for i in range(20, ND):
    seg = rALL[i - 20:i]
    if np.isfinite(seg).sum() >= 15:
        mom[i] = np.nansum(seg)
pM = pctr(mom)

def stat(name, x):
    x = x[np.isfinite(x)]
    if len(x) < 20:
        print('%-30s 天数不足' % name); return
    eq = np.cumprod(1 + x / 100); dd = 1 - eq / np.maximum.accumulate(eq)
    t = x.mean() / (x.std(ddof=1) / np.sqrt(len(x))) if x.std() > 0 else 0
    print('%-30s 天数%4d 日均%+7.3f%% 胜日%5.1f%% t%6.2f 累乘%6.2f 回撤%5.1f%%'
          % (name, len(x), x.mean(), (x > 0).mean() * 100, t, eq[-1], dd.max() * 100))

print('== 档2 组合按当日宽度分组（宽度在收盘已知，次日开盘买）==')
for lo, hi, lab in ((0, 0.35, '宽度<35%(弱)'), (0.35, 0.55, '35~55%(中性)'), (0.55, 1.01, '>55%(普涨)')):
    s = (breadth >= lo) & (breadth < hi)
    x = r2[s]; x = x[np.isfinite(x)]
    print('%-14s 天数%3d 日均%+7.3f%% 胜日%5.1f%%' % (lab, len(x), x.mean(), (x > 0).mean() * 100))

print('\n== 组合曲线 ==')
stat('档2 天天买', r2)
stat('档2 仅宽度>=55%', np.where(breadth >= 0.55, r2, np.nan))
stat('档2 仅宽度分位>=2/3', np.where(pB >= 2/3, r2, np.nan))
stat('档2 仅宽度分位<1/3', np.where(pB < 1/3, r2, np.nan))
stat('档2 仅市场20日动量分位>=2/3', np.where(pM >= 2/3, r2, np.nan))
stat('档2 仅市场20日动量分位<1/3', np.where(pM < 1/3, r2, np.nan))
stat('档1 天天买', r1)
stat('档3 天天买', r3)
stat('全市场等权 天天买', rALL)

print('\n== 近 120 日（2026 下半年）==')
cut = ND - 120
def sub(x):
    y = x.copy(); y[:cut] = np.nan; return y
stat('档2 近120日', sub(r2))
stat('档2 仅宽度>=55% 近120日', sub(np.where(breadth >= 0.55, r2, np.nan)))
stat('档2 仅宽度分位>=2/3 近120日', sub(np.where(pB >= 2/3, r2, np.nan)))
stat('档2 仅宽度分位<1/3 近120日', sub(np.where(pB < 1/3, r2, np.nan)))
stat('全市场等权 近120日', sub(rALL))

s = np.isfinite(r2) & np.isfinite(breadth)
print('\ncorr(宽度_t, 档2收益_t) = %.3f' % np.corrcoef(breadth[s], r2[s])[0, 1])
print('corr(市场20日动量_t, 档2收益_t) = %.3f' % np.corrcoef(mom[s], r2[s])[0, 1])
print('宽度均值 %.3f 中位 %.3f' % (np.nanmean(breadth), np.nanmedian(breadth)))
