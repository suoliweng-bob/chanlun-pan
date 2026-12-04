# -*- coding: utf-8 -*-
"""V1b 窗口长度对照：全期 / 250日 / 120日 / 60日 + 典型日名单差异"""
import numpy as np, json, io
from scipy.stats import spearmanr
COST, ACT_ON, MINHIST, MINN = 0.15, 0.30, 250, 100
HOLD = {1: 0, 2: 1, 3: 3, 4: 0}
z = np.load('nfq_samples.npz')
t, b, f, d = z['t'], z['b'], z['f'].astype(np.float64), z['d']
u = np.unique(d); D = len(u); idx = np.searchsorted(u, d)
WINS = {'全期': None, '近250': 250, '近120': 120, '近60': 60}

store = {}
for bi, h in HOLD.items():
    m = b == bi
    kk = idx[m] * 15 + t[m] * 5 + bi
    s = np.bincount(kk, weights=f[m, h], minlength=D * 15).reshape(D, 3, 5)
    c = np.bincount(kk, minlength=D * 15).reshape(D, 3, 5).astype(float)
    lag = h + 1; s2 = np.zeros_like(s); c2 = np.zeros_like(c)
    if lag < D: s2[lag:] = s[:-lag]; c2[lag:] = c[:-lag]
    cs = np.cumsum(s2, 0); cc = np.cumsum(c2, 0)
    for wn, W in WINS.items():
        if W is None: ws, wc = cs, cc
        else:
            ws, wc = cs.copy(), cc.copy()
            ws[W:] = cs[W:] - cs[:-W]; wc[W:] = cc[W:] - cc[:-W]
        for k in range(D):
            tc = cc[k].sum(); m_all = cs[k].sum() / tc if tc > 0 else 0.0
            for g in range(3):
                n = wc[k, g, bi]
                store[(wn, bi, k, g)] = (m_all, ws[k, g, bi] / n if n >= MINN else None)

rec = []
for i in range(len(d)):
    bi = b[i]
    if bi == 0: continue
    k = idx[i]
    if k < MINHIST: continue
    h = HOLD[bi]; row = {'bi': bi, 'k': k, 'g': int(t[i]), 'y': f[i, h] - COST}
    for wn in WINS:
        m_all, v = store.get((wn, bi, k, int(t[i])), (0, None))
        row[wn] = v if v is not None else m_all
    rec.append(row)

ys = np.array([r['y'] for r in rec])
print('评估 %d 事件 / %s~%s' % (len(rec), u[MINHIST], u[-1]))
print('\n窗口      预测均   实际均   偏差    MAE     IC      Q5-Q1   可做占比')
res = {}
for wn in WINS:
    p = np.array([r[wn] for r in rec])
    q = np.quantile(p, [.2, .4, .6, .8]); grp = np.searchsorted(q, p, side='right')
    ms = [ys[grp == i].mean() for i in range(5)]
    ic = spearmanr(p, ys).statistic
    print('%-8s %+6.3f %+6.3f %+6.3f %6.3f %+.4f %+6.3f  %5.1f%%' % (
        wn, p.mean(), ys.mean(), (p - ys).mean(), np.abs(p - ys).mean(), ic, ms[4] - ms[0],
        100 * (p >= ACT_ON).mean()))
    res[wn] = dict(bias=float((p - ys).mean()), ic=float(ic), act=float((p >= ACT_ON).mean()), q=ms)

# 典型日名单差异：最后一个交易日
klast = D - 1
print('\n典型日 %d 名单差异（判定：净>=0.30 可做 / 0~0.30 观察 / <0 不做）' % u[klast])
day = [r for r in rec if r['k'] == klast]
print('当日事件 %d 笔' % len(day))
def cls(v): return '可做' if v >= ACT_ON else ('观察' if v >= 0 else '不做')
from collections import Counter
for wn in WINS:
    print('  %-6s 可做%4d 观察%4d 不做%4d' % (wn, *[Counter([cls(r[wn]) for r in day])[x] for x in ('可做', '观察', '不做')]))
base = [cls(r['全期']) for r in day]
for wn in ('近250', '近120', '近60'):
    cur = [cls(r[wn]) for r in day]
    ch = sum(1 for x, y in zip(base, cur) if x != y)
    print('  %s vs 全期：改判 %d 笔（%.1f%%），其中升档 %d / 降档 %d' % (
        wn, ch, 100 * ch / max(len(day), 1),
        sum(1 for x, y in zip(base, cur) if ['不做', '观察', '可做'].index(y) > ['不做', '观察', '可做'].index(x)),
        sum(1 for x, y in zip(base, cur) if ['不做', '观察', '可做'].index(y) < ['不做', '观察', '可做'].index(x))))
json.dump(res, io.open('v1b_windows_8250.json', 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
