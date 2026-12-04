# -*- coding: utf-8 -*-
"""龙头族细分：三个有 edge 的族再切一刀，定阈值；并看分市场档表现。

族：龙头首阴 / 断板次日 / 二板+次日低开，全部只测 T+1（次日开盘买、当日收盘卖、扣 0.15%）。
"""
import os, json, numpy as np

T = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
z = np.load(os.path.join(T, 'nfq_samples.npz'), allow_pickle=True)
d = z['d'].astype(np.int64); sk = z['sk'].astype(np.int64)
f = z['f'].astype(np.float64); oo = z['oo'].astype(np.float64)
day = z['day'].astype(np.int64); codes = z['codes']
NS, ND = len(codes), len(day)
DIX = {int(x): i for i, x in enumerate(day)}
N = d.size

def limit_of(c):
    c = str(c)
    if c.startswith(('30', '688', '689')):
        return 0.20
    if c.startswith(('8', '4', '92')):
        return 0.30
    return 0.10

LU = np.zeros((NS, ND), np.int8); CH = np.zeros((NS, ND), np.float32)
for si, code in enumerate(codes):
    p = os.path.join(T, 'cache', 'bars_nfq', str(code) + '.json')
    if not os.path.exists(p):
        continue
    try:
        arr = json.load(open(p))
    except Exception:
        continue
    lim = limit_of(code); prev = 0.0; st = 0
    for it in arr:
        try:
            dt = int(it[0]); cl = float(it[4])
        except Exception:
            continue
        di = DIX.get(dt)
        if di is None or prev <= 0:
            prev = cl; continue
        ch = cl / prev - 1
        CH[si, di] = ch * 100
        if abs(ch) <= 0.21:
            if cl >= round(prev * (1 + lim), 2) - 0.005:
                st += 1; LU[si, di] = min(st, 120)
            else:
                st = 0
        prev = cl

lu = LU[sk, d]
prev_lu = np.where(d > 0, LU[sk, np.maximum(d - 1, 0)], 0)
chg = CH[sk, d]
net1 = f[:, 0] - oo - COST

# 市场档（沪深300 20 日）
js = json.load(open(os.path.join(T, 'cache', 'hs300.json')))
mm = {int(x['day'].replace('-', '')): float(x['close']) for x in js}
c = np.array([mm.get(int(x), np.nan) for x in day])
m20 = np.full(ND, np.nan)
for i in range(20, ND):
    if np.isfinite(c[i]) and np.isfinite(c[i - 20]) and c[i - 20] > 0:
        m20[i] = c[i] / c[i - 20] - 1
ms = np.where(m20 < -0.02, 0, np.where(m20 > 0.02, 2, 1))[d]
mt = np.where(m20 < -0.03, 0, np.where(m20 < -0.01, 1, np.where(m20 <= 0.01, 2, np.where(m20 <= 0.03, 3, 4))))[d]


def show(label, m):
    if m.sum() < 40:
        print('%-30s n=%d 样本不足' % (label, m.sum()))
        return
    x = net1[m]
    wr = (x > 0).mean() * 100
    win = x[x > 0].mean() if (x > 0).any() else 0
    loss = x[x <= 0].mean() if (x <= 0).any() else 0
    pay = abs(win / loss) if loss else 0
    dd = day[d[m]]
    ys = []
    for y in (2024, 2025, 2026):
        q = x[(dd // 10000) == y]
        ys.append(round(float(q.mean()), 2) if len(q) >= 40 else None)
    print('%-30s n=%6d 净%+6.2f%% 胜%5.1f%% 赔%5.2f 年份%s' % (label, m.sum(), x.mean(), wr, pay, ys))


shou = (prev_lu >= 2) & (lu == 0) & (chg < 0)
brk = (prev_lu > 0) & (lu == 0)
lu2p = lu >= 2

print('\n【一】龙头首阴（连板≥2 后首根跌）× 当日跌幅')
show('首阴 全部', shou)
for lo, hi, nm in [(-30, -7, '跌>7%'), (-7, -4, '跌4~7%'), (-4, -2, '跌2~4%'), (-2, 0, '跌0~2%')]:
    show('  首阴 %s' % nm, shou & (chg > lo) & (chg <= hi))

print('\n【二】断板次日 × 当日涨幅（昨涨停今未封）')
show('断板 全部', brk)
for lo, hi, nm in [(-30, -5, '跌>5%'), (-5, -2, '跌2~5%'), (-2, 2, '平-2~+2%'), (2, 6, '涨2~6%'), (6, 20, '涨>6%')]:
    show('  断板 %s' % nm, brk & (chg > lo) & (chg <= hi))

print('\n【三】二板+ 次日低开 × 跳空幅度')
show('二板+ 全部', lu2p)
for lo, hi, nm in [(-30, -3, '低开>3%'), (-3, -1, '低开1~3%'), (-1, 0, '低开0~1%'), (0, 0.001, '平开'), (0.001, 3, '高开0~3%'), (3, 30, '高开>3%')]:
    show('  二板+ %s' % nm, lu2p & (oo > lo) & (oo <= hi))

print('\n【四】候选族 × 市场档（沪深300 20 日）')
names = ['深跌<-3%', '跌-3~-1%', '平-1~+1%', '涨+1~+3%', '强涨>+3%']
for nm, m in [('首阴', shou), ('断板', brk), ('二板+', lu2p)]:
    show('%s 合计' % nm, m)
    for i, lab in enumerate(names):
        show('  %s @ %s' % (nm, lab), m & (mt == i))

print('\n【五】交易频率（每年可交易笔数，按日去重取只数上限前的原始事件数）')
for nm, m in [('首阴', shou), ('断板', brk), ('二板+', lu2p)]:
    dd = day[d[m]]
    out = []
    for y in (2024, 2025, 2026):
        out.append('%d:%d笔' % (y, int(((dd // 10000) == y).sum())))
    ndays = len(np.unique(dd[dd // 10000 >= 2024]))
    print('  %-6s %s  可用交易日 %d，日均 %.2f 笔' % (nm, ' '.join(out), ndays, m.sum() / max(ndays, 1)))
