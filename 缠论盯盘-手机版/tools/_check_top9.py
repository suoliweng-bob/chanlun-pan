# -*- coding: utf-8 -*-
"""尾盘口径下新出现的 9 条日级显著格：分年、近 250 日、滚动窗口稳健性复核。

不写线上文件，只打印。用来决定页面话术能否从「默认空仓」改成「部分格可做」。
"""
import numpy as np, os, json
import s4lib as S4

T = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
z = np.load(os.path.join(T, 'nfq_samples.npz'), allow_pickle=True)
d = z['d'].astype(np.int64); b = z['b']; f = z['f'].astype(np.float64)
day = z['day'].astype(np.int64); ND = len(day)
net = np.stack([f[:, k] - COST for k in range(4)], 1)
ok = np.isfinite(net[:, 3])
yr = day // 10000

js = json.load(open(os.path.join(T, 'cache', 'hs300.json')))
mm = {int(x['day'].replace('-', '')): float(x['close']) for x in js}
c = np.array([mm.get(int(x), np.nan) for x in day])
m20 = np.full(ND, np.nan)
for i in range(20, ND):
    if np.isfinite(c[i]) and np.isfinite(c[i - 20]) and c[i - 20] > 0:
        m20[i] = c[i] / c[i - 20] - 1
ms = np.where(m20 < -0.02, 0, np.where(m20 > 0.02, 2, 1))
msa = ms[d]

CASES = [('涨>+2%｜加分2｜持T+4', 2, 2, 2, 3), ('涨>+2%｜加分2｜持T+3', 2, 2, 2, 2),
         ('涨>+2%｜加分1｜持T+4', 2, 1, 1, 3), ('涨>+2%｜加分0-1｜持T+4', 2, 0, 1, 3),
         ('涨>+2%｜加分3｜持T+3', 2, 3, 3, 2), ('跌<-2%｜加分2｜持T+4', 0, 2, 2, 3)]

print('%-26s %7s %6s %5s  %s' % ('格', '日均%', 't', '日数', '分年（日级均值）'))
summ = []
for nm, mi, lo, hi, k in CASES:
    m = (msa == mi) & (b >= lo) & (b <= hi) & ok
    u, dp, _ = S4.panel_flat(d[m], net[m, k])
    mu, t = S4.mean_t(dp)
    byy = []
    for y in (2023, 2024, 2025, 2026):
        sel = np.array([int(str(day[x])[:4]) == y for x in u])
        byy.append('%+.2f(%d)' % (dp[sel].mean(), sel.sum()) if sel.sum() >= 5 else '—')
    last = dp[u > u.max() - 250]
    # 滚动 250 日窗口
    wins = []
    for st in range(0, ND - 250, 250):
        sel = (u >= st) & (u < st + 250)
        if sel.sum() < 20:
            continue
        wins.append('%.2f' % dp[sel].mean())
    print('%-26s %+7.2f %+6.2f %5d  %s | 近250 %+.2f | 滚动 %s' % (
        nm, mu, t, int(u.size), ' '.join(byy), last.mean(), '/'.join(wins)))
    summ.append(dict(name=nm, dmean=round(mu, 3), t=round(t, 2), nd=int(u.size),
                     r250=round(float(last.mean()), 3), by_year=byy, roll=wins))

json.dump(summ, open(os.path.join(T, 'top9_check.json'), 'w'), ensure_ascii=False, indent=1)
print('\n→ tools/top9_check.json')
