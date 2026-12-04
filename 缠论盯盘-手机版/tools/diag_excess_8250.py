# -*- coding: utf-8 -*-
"""准确性审查二：把 beta 剥掉，看选股本身（超额）是否稳定
超额 = 该格 T+h 收益 − 同日全样本 T+h 均值（横截面去均值）
"""
import numpy as np, json, io
COST = 0.15
z = np.load('nfq_samples.npz')
t, b, f, d = z['t'], z['b'], z['f'].astype(np.float64), z['d']
day = z['day']
print('样本真实覆盖：%d ~ %d，%d 个交易日' % (day[d.min()], day[d.max()], np.unique(d).size))

# 同日全样本均值
uniq = np.unique(d)
base = np.zeros((uniq.size, 4))
pos = {v: i for i, v in enumerate(uniq)}
idx = np.searchsorted(uniq, d)
for h in range(4):
    s = np.bincount(idx, weights=f[:, h], minlength=uniq.size)
    c = np.bincount(idx, minlength=uniq.size)
    base[:, h] = s / np.maximum(c, 1)
exc = f - base[idx]

cut = np.quantile(uniq, 0.70)
inm = d <= cut
outm = ~inm
print('切分：内 %d~%d / 外 %d~%d' % (day[d[inm].min()], day[d[inm].max()], day[d[outm].min()], day[d[outm].max()]))

GN = ['A', 'B', 'C']
rows = []
for gi in range(3):
    for bn in range(5):
        m = (t == gi) & (b == bn)
        for h in range(4):
            a = exc[m, h][inm[m]]; c = exc[m, h][outm[m]]
            if a.size < 200 or c.size < 100: continue
            rows.append(dict(g=GN[gi], b=bn, h=h + 1, ni=int(a.size), no=int(c.size),
                             xi=round(a.mean(), 3), xo=round(c.mean(), 3),
                             si=round(a.std(ddof=1) / np.sqrt(a.size), 3),
                             so=round(c.std(ddof=1) / np.sqrt(c.size), 3)))
json.dump(rows, io.open('diag_excess_8250.json', 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
same = sum(1 for r in rows if np.sign(r['xi']) == np.sign(r['xo']))
print('超额符号一致 %d/%d；全期超额均值 %.3f；内 %.3f 外 %.3f' % (
    same, len(rows), np.mean([r['xi'] for r in rows]), np.mean([r['xi'] for r in rows]),
    np.mean([r['xo'] for r in rows])))
print('\nT+4 超额   g  b      n_in   n_out   ex_in   ex_out  (内/外 95%%区间)')
for r in rows:
    if r['h'] == 4:
        print('  %-2s %-2d %8d %7d %7.3f %7.3f   [%6.3f,%6.3f] [%6.3f,%6.3f]' % (
            r['g'], r['b'], r['ni'], r['no'], r['xi'], r['xo'],
            r['xi'] - 1.96 * r['si'], r['xi'] + 1.96 * r['si'],
            r['xo'] - 1.96 * r['so'], r['xo'] + 1.96 * r['so']))
