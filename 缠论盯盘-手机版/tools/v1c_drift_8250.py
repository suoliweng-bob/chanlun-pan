# -*- coding: utf-8 -*-
"""L5 市况漂移项：预测 = 近250格均值 + λ×(近20日全样本均值 − 近250日全样本均值)
全样本 = 同一持有期 h 下所有结构档、所有加分档的事件（行情基线）
防前视：第 k 天只用 k−h−1 及以前已实现收益
"""
import numpy as np, json, io
from scipy.stats import spearmanr

COST, ACT_ON, MINHIST, MINN = 0.15, 0.30, 250, 100
LAMS = [0.0, 0.3, 0.5, 0.7, 1.0]
HOLD = {1: 0, 2: 1, 3: 3, 4: 0}
z = np.load('nfq_samples.npz')
t, b, f, d = z['t'], z['b'], z['f'].astype(np.float64), z['d']
u = np.unique(d); D = len(u); idx = np.searchsorted(u, d)
print('样本 %d 条 / %d 天' % (len(d), D))

def shift_lag(s, c, h):
    lag = h + 1
    s2 = np.zeros_like(s); c2 = np.zeros_like(c)
    if lag < D: s2[lag:] = s[:-lag]; c2[lag:] = c[:-lag]
    return np.cumsum(s2, 0), np.cumsum(c2, 0)

def win(cs, cc, W):
    ws, wc = cs.copy(), cc.copy()
    ws[W:] = cs[W:] - cs[:-W]; wc[W:] = cc[W:] - cc[:-W]
    return ws, wc

# 每个 h 的行情基线：全样本（所有 g、对应 bi 集合）
drift = {}
for h in (0, 1, 3):
    m = (b > 0) & np.isin(b, [k for k, v in HOLD.items() if v == h])
    s = np.bincount(idx[m], weights=f[m, h], minlength=D)
    c = np.bincount(idx[m], minlength=D).astype(float)
    cs, cc = shift_lag(s, c, h)
    ws20, wc20 = win(cs, cc, 20)
    ws250, wc250 = win(cs, cc, 250)
    m20 = np.where(wc20 > 0, ws20 / np.maximum(wc20, 1), np.nan)
    m250 = np.where(wc250 > 0, ws250 / np.maximum(wc250, 1), np.nan)
    drift[h] = np.nan_to_num(m20 - m250, nan=0.0)
    print('h=%d 漂移项：均 %+.3f / 标准 %0.3f / min %+.2f / max %+.2f' % (
        h, np.nanmean(drift[h][MINHIST:]), np.nanstd(drift[h][MINHIST:]),
        np.nanmin(drift[h][MINHIST:]), np.nanmax(drift[h][MINHIST:])))

# 近250格均值
cell = {}
for bi, h in HOLD.items():
    m = b == bi
    kk = idx[m] * 15 + t[m] * 5 + bi
    s = np.bincount(kk, weights=f[m, h], minlength=D * 15).reshape(D, 3, 5)
    c = np.bincount(kk, minlength=D * 15).reshape(D, 3, 5).astype(float)
    cs = np.zeros_like(s); cc = np.zeros_like(c)
    lag = h + 1
    if lag < D: cs[lag:] = s[:-lag]; cc[lag:] = c[:-lag]
    cs = np.cumsum(cs, 0); cc = np.cumsum(cc, 0)
    ws, wc = win(cs, cc, 250)
    for k in range(D):
        tc = cc[k].sum(); m_all = cs[k].sum() / tc if tc > 0 else 0.0
        for g in range(3):
            n = wc[k, g, bi]
            cell[(bi, k, g)] = ws[k, g, bi] / n if n >= MINN else m_all

rec = []
for i in range(len(d)):
    bi = b[i]
    if bi == 0: continue
    k = idx[i]
    if k < MINHIST: continue
    h = HOLD[bi]; base = cell.get((bi, k, t[i]))
    if base is None: continue
    rec.append((bi, base, drift[h][k], f[i, h] - COST))

a = np.array(rec)
print('评估 %d 笔 / %s~%s' % (len(a), u[MINHIST], u[-1]))
y = a[:, 3]

print('\nλ     预测均   偏差     MAE     IC       Q5-Q1   可做占比')
res = {}
for lam in LAMS:
    p = a[:, 1] + lam * a[:, 2]
    q = np.quantile(p, [.2, .4, .6, .8]); grp = np.searchsorted(q, p, side='right')
    ms = [y[grp == i].mean() for i in range(5)]
    ic = spearmanr(p, y).statistic
    print('%.1f  %+6.3f  %+6.3f  %6.3f  %+.4f  %+6.3f   %5.1f%%' % (
        lam, p.mean(), (p - y).mean(), np.abs(p - y).mean(), ic, ms[4] - ms[0],
        100 * (p >= ACT_ON).mean()))
    res['lam%.1f' % lam] = dict(bias=float((p - y).mean()), mae=float(np.abs(p - y).mean()),
                                ic=float(ic), q=[float(x) for x in ms],
                                act=float((p >= ACT_ON).mean()))

print('\n逐档（λ=1.0）：预测 vs 实际净')
p1 = a[:, 1] + a[:, 2]
for bi in (1, 2, 3, 4):
    mm = a[:, 0] == bi
    if not mm.sum(): continue
    print('b%d n=%6d 实际%+.3f  预测%+.3f  偏差%+.3f' % (
        bi, mm.sum(), y[mm].mean(), p1[mm].mean(), (p1[mm] - y[mm]).mean()))

print('\n逐档（λ=0.5）')
p5 = a[:, 1] + 0.5 * a[:, 2]
for bi in (1, 2, 3, 4):
    mm = a[:, 0] == bi
    if not mm.sum(): continue
    print('b%d 预测%+.3f  偏差%+.3f' % (bi, p5[mm].mean(), (p5[mm] - y[mm]).mean()))

# 分期稳定性：按季度看偏差
print('\n分期偏差（λ=1.0）')
kk = a[:, 0] * 0 + np.array([0] * len(a))
for lam in (0.0, 1.0):
    p = a[:, 1] + lam * a[:, 2]
    seg = (np.arange(len(a)) * 0)  # placeholder
json.dump(res, io.open('v1c_drift_8250.json', 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
