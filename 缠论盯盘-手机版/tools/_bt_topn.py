# -*- coding: utf-8 -*-
"""每日 Top-N 组合模拟：加分档排序 + 牛熊开关，看"筛选后利润"是否真的更高（次日开盘买，T+4 收盘卖，扣 0.15%）"""
import os, numpy as np, json

T = os.path.dirname(os.path.abspath(__file__))
z = np.load(os.path.join(T, 'nfq_samples.npz'), allow_pickle=True)
d = z['d'].astype(np.int64); b = z['b'].astype(np.int64)
f = z['f'].astype(np.float64); oo = z['oo'].astype(np.float64)
day = z['day'].astype(np.int64); ND = len(day)
q = np.load(os.path.join(T, 'sent_feat.npz'))
sB = q['sB']; sM = q['sM']; breadth = q['breadth']

COST = 0.15
net3 = f[:, 3] - oo - COST           # 次日开盘买 -> T+4 收盘卖
net1 = f[:, 0] - oo - COST
ok = np.isfinite(net3) & np.isfinite(net1)
print('可用样本', int(ok.sum()), '/', len(net3))

# ---- 每日市场状态：等权指数 20 日动量 & 20 日波动 ----
ret1 = np.where(np.isfinite(breadth), np.nan_to_num(np.nan), np.nan)  # placeholder
# 用 breadth 的偏离构造不了指数，改用样本自身每日均值做市场日收益
dayS = np.bincount(d[ok], weights=net3[ok], minlength=ND)
dayC = np.bincount(d[ok], minlength=ND).astype(float)
mkt = np.where(dayC > 200, dayS / np.maximum(dayC, 1), np.nan)   # 每日全样本均值(近似市场日收益)
mom20 = np.full(ND, np.nan); vol20 = np.full(ND, np.nan)
for i in range(20, ND):
    seg = mkt[i - 20:i]
    if np.isfinite(seg).sum() >= 15:
        mom20[i] = np.nansum(seg); vol20[i] = np.nanstd(seg)
def pct_rank_series(x, win=250):
    out = np.full(len(x), np.nan)
    for i in range(len(x)):
        if not np.isfinite(x[i]):
            continue
        seg = x[max(0, i - win):i]; seg = seg[np.isfinite(seg)]
        if len(seg) < 60: continue
        out[i] = (seg < x[i]).mean()
    return out
pM = pct_rank_series(mom20); pV = pct_rank_series(vol20)
print('状态可分天数', int(np.isfinite(pM).sum()))

def sim(n=5, minb=0, cond=None, label=''):
    rets = []; days = []
    for ti in range(ND):
        m = (d == ti) & ok & (b >= minb)
        if cond is not None:
            m = m & cond[ti]
        idx = np.where(m)[0]
        if len(idx) < n:
            continue
        # 按加分档降序，同日同档取全部均值（不做个股排序，遵守"加分档=排序"）
        sel = idx[np.argsort(-b[idx], kind='stable')][:n]
        rets.append(net3[sel].mean()); days.append(ti)
    r = np.array(rets)
    if len(r) < 30:
        print('%-34s 天数不足' % label); return None
    eq = np.cumprod(1 + r / 100)
    dd = float(np.max(1 - eq / np.maximum.accumulate(eq)))
    t = r.mean() / (r.std(ddof=1) / np.sqrt(len(r)))
    print('%-34s 天数 %4d  日均 %+6.3f%%  胜率 %5.1f%%  t %5.2f  累乘 %6.2f  最大回撤 %5.1f%%'
          % (label, len(r), r.mean(), (r > 0).mean() * 100, t, eq[-1], dd * 100))
    return dict(n=len(r), mean=float(r.mean()), win=float((r > 0).mean()), t=float(t), eq=float(eq[-1]), dd=dd)

print('\n== 组合层：每日按加分档取 Top-N（次日开盘买，T+4 收盘卖）==')
for n in (1, 3, 5, 10, 20):
    sim(n=n, minb=0, label='Top%d 不限加分' % n)
for n in (3, 5, 10):
    sim(n=n, minb=2, label='Top%d 仅加分≥2' % n)
sim(n=5, minb=3, label='Top5 仅加分≥3')

print('\n== 牛熊/情绪开关（Top5，加分≥2）==')
hi = pM >= 2/3; lo = pM < 1/3; mid = (pM >= 1/3) & (pM < 2/3)
sim(n=5, minb=2, cond=hi, label='仅市场 20 日动量 上三分位')
sim(n=5, minb=2, cond=mid, label='仅中三分位')
sim(n=5, minb=2, cond=lo, label='仅下三分位')
sim(n=5, minb=2, cond=(pV < 2/3), label='仅波动 非高三分位')
sim(n=5, minb=2, cond=(sB >= 2/3), label='仅情绪宽度 高三分位')
sim(n=5, minb=2, cond=(sB < 1/3), label='仅情绪宽度 低三分位')

print('\n== 硬门槛：加分>=3 再用板块动量过滤 ==')
sim(n=5, minb=3, cond=(sM >= 2/3), label='加分≥3 且板块动量高')
sim(n=5, minb=3, cond=(sM < 1/3), label='加分≥3 且板块动量低')
sim(n=5, minb=2, cond=(sM >= 2/3), label='加分≥2 且板块动量高')

print('\n== 对照：全市场每日等权 ==')
sim(n=10**9, minb=0, label='全样本每日等权')
