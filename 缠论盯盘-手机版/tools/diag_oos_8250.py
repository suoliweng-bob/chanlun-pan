# -*- coding: utf-8 -*-
"""8.25.0 准确性审查：样本外稳定性（时间切分）
前 70% 交易日（≈1000 天）估参 → 后 30%（≈430 天）检验。
回答：这些"正期望"是结构稳定，还是在同一批样本上挑出来的。
"""
import numpy as np, json, io
COST = 0.15
z = np.load('nfq_samples.npz')
t, b, f, d = z['t'], z['b'], z['f'].astype(np.float64), z['d']
days = np.unique(d)
cut = np.quantile(days, 0.70)
inm = d <= cut
outm = d > cut
print('切分日 %d；样本内 %d 天 %d 条；样本外 %d 天 %d 条' % (
    cut, days[days <= cut].size, inm.sum(), days[days > cut].size, outm.sum()))
GN = ['A', 'B', 'C']
rows = []
for gi in range(3):
    for bn in range(5):
        m = (t == gi) & (b == bn)
        for h in range(4):
            a = f[m, h][inm[m]]
            c = f[m, h][outm[m]]
            if a.size < 200 or c.size < 100: continue
            mi, mo = a.mean(), c.mean()
            si = a.std(ddof=1) / np.sqrt(a.size)
            so = c.std(ddof=1) / np.sqrt(c.size)
            rows.append(dict(g=GN[gi], b=bn, h=h + 1, ni=int(a.size), no=int(c.size),
                             mi=round(mi, 3), mo=round(mo, 3),
                             shrink=round(mo - mi, 3),
                             sig_i=bool(mi - 1.96 * si - COST > 0),
                             sig_o=bool(mo - 1.96 * so - COST > 0),
                             same_sign=bool(np.sign(mi) == np.sign(mo))))
json.dump(rows, io.open('diag_oos_8250.json', 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
n = len(rows)
si = [r for r in rows if r['sig_i']]
so = [r for r in rows if r['sig_o']]
print('可切分格 %d；样本内显著为正 %d；样本外仍显著为正 %d（留存 %.0f%%）' % (
    n, len(si), len(so), 100.0 * len(so) / max(1, len(si))))
print('符号一致的格 %d/%d' % (sum(1 for r in rows if r['same_sign']), n))
print('平均衰减 %.3f pp' % np.mean([r['shrink'] for r in rows]))
print()
print('T+4 明细  g  b   n_in    n_out   in_mean  out_mean  衰减  内显著 外显著')
for r in rows:
    if r['h'] == 4:
        print('  %-2s %-2d %7d %8d %8.3f %8.3f %7.3f   %-4s %-4s' % (
            r['g'], r['b'], r['ni'], r['no'], r['mi'], r['mo'], r['shrink'],
            'Y' if r['sig_i'] else '.', 'Y' if r['sig_o'] else '.'))
