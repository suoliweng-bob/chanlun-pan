# -*- coding: utf-8 -*-
"""V1 滚动前向回放（准确性口径·成熟期）
L0 合并·全期 ／ L1 分档·全期 ／ L2 分档·近250日
只评估 k>=MINHIST 的天（表已有 250 天历史）；每格最小样本门限 MINN，不足则回退上层
"""
import numpy as np, json, io
from scipy.stats import spearmanr

COST, ACT_ON = 0.15, 0.30
MINHIST, MINN = 250, 100
HOLD = {1: 0, 2: 1, 3: 3, 4: 0}
z = np.load('nfq_samples.npz')
t, b, f, d = z['t'], z['b'], z['f'].astype(np.float64), z['d']
u = np.unique(d); D = len(u); idx = np.searchsorted(u, d)

tab = {}
for bi, h in HOLD.items():
    m = b == bi
    kk = idx[m] * 15 + t[m] * 5 + bi
    s = np.bincount(kk, weights=f[m, h], minlength=D * 15).reshape(D, 3, 5)
    c = np.bincount(kk, minlength=D * 15).reshape(D, 3, 5).astype(float)
    lag = h + 1; s2 = np.zeros_like(s); c2 = np.zeros_like(c)
    if lag < D: s2[lag:] = s[:-lag]; c2[lag:] = c[:-lag]
    cs = np.cumsum(s2, 0); cc = np.cumsum(c2, 0)
    W = 250; ws = cs.copy(); wc = cc.copy()
    ws[W:] = cs[W:] - cs[:-W]; wc[W:] = cc[W:] - cc[:-W]
    for k in range(D):
        tc = cc[k].sum(); m_all = cs[k].sum() / tc if tc > 0 else 0.0
        for g in range(3):
            n1 = cc[k, g, bi]
            v1 = cs[k, g, bi] / n1 if n1 >= MINN else m_all
            n2 = wc[k, g, bi]
            v2 = ws[k, g, bi] / n2 if n2 >= MINN else v1
            tab[(bi, k, g)] = (m_all, v1, v2)

rec = []
for i in range(len(d)):
    bi = b[i]
    if bi == 0: continue
    k = idx[i]
    if k < MINHIST: continue
    h = HOLD[bi]; v = tab.get((bi, k, t[i]))
    if v is None: continue
    rec.append((bi, v[0], v[1], v[2], f[i, h] - COST, k))
a = np.array(rec)
print('评估期 k>=%d：%s~%s，有效事件 %d 天均 %.0f 笔' % (
    MINHIST, u[MINHIST], u[-1], len(a), len(a) / (D - MINHIST)))

names = ['L0合并全期', 'L1分档全期', 'L2分档近250']
out = {'n': len(a), 'span': [int(u[MINHIST]), int(u[-1])]}
print('\n口径            预测均  实际均   偏差    MAE    IC     净>0命中  可做占比')
for j, nm in enumerate(names, 1):
    p = a[:, j]; y = a[:, 4]
    ic = spearmanr(p, y).statistic
    hit = (y[p > 0] > 0).mean() * 100
    act = (p >= ACT_ON).mean() * 100
    print('%-14s %+6.3f %+6.3f %+6.3f %6.3f %+.4f %6.1f%% %6.1f%%' % (
        nm, p.mean(), y.mean(), (p - y).mean(), np.abs(p - y).mean(), ic, hit, act))
    out[nm] = dict(pm=p.mean(), ym=y.mean(), bias=(p - y).mean(), mae=np.abs(p - y).mean(),
                   ic=ic, hit=hit, act=act)

print('\n预测五分组 → 实际净收益（pp）')
print('口径            Q1      Q2      Q3      Q4      Q5     Q5-Q1')
for j, nm in enumerate(names, 1):
    p = a[:, j]; y = a[:, 4]
    q = np.quantile(p, [.2, .4, .6, .8]); grp = np.searchsorted(q, p, side='right')
    ms = [y[grp == i].mean() for i in range(5)]
    print('%-14s %+6.3f %+6.3f %+6.3f %+6.3f %+6.3f %+6.3f' % (nm, *ms, ms[4] - ms[0]))
    out[nm]['q'] = ms

print('\n逐档：预测 vs 实际净（pp）')
for bi in (1, 2, 3, 4):
    mm = a[:, 0] == bi
    s = 'b%d n=%6d 实际%+.3f |' % (bi, mm.sum(), a[mm, 4].mean())
    for j, nm in enumerate(names, 1):
        s += ' %s 预测%+.3f' % (nm[:2], a[mm, j].mean())
    print(s)

# 判定一致性：三套口径「可做/观察/不做」分类对打
print('\n判定分类一致性（对全部评估事件）')
cls = [(a[:, j] >= ACT_ON).astype(int) * 2 + (a[:, j] >= 0).astype(int) for j in (1, 2, 3)]
for i in range(3):
    for j in range(i + 1, 3):
        print('  %s vs %s 一致率 %.2f%%' % (names[i], names[j], 100 * (cls[i] == cls[j]).mean()))
json.dump(out, io.open('v1_rollout_8250.json', 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
