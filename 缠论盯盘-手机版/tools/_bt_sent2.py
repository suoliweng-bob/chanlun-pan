# -*- coding: utf-8 -*-
"""v2：情绪宽度 / 板块动量 的 walk-forward 可用性检验（无未来函数）"""
import json, os, numpy as np

T = os.path.dirname(os.path.abspath(__file__))
z = np.load(os.path.join(T, 'nfq_samples.npz'), allow_pickle=True)
d = z['d'].astype(np.int64); b = z['b'].astype(np.int64); f = z['f'].astype(np.float64)
day = z['day'].astype(np.int64); codes = list(z['codes']); sk = z['sk'].astype(np.int64)
ND = len(day)
FE = os.path.join(T, 'sent_feat.npz')

if os.path.exists(FE):
    q = np.load(FE)
    tB, tM, tU = q['tB'], q['tM'], q['tU']
else:
    raise SystemExit('need sent_feat.npz')

S = z['sk']
def walkfwd(dim, name, k=4, last=250, minn=300):
    """对最近 last 个交易日，用当日之前的全部历史预测该日各格均值"""
    fs = f[:, k - 1]
    err = 0.0; wsum = 0.0; ncell = 0; ok = 0
    cells = [(bi, qq) for bi in range(5) for qq in ([-1] if dim is None else [0, 1, 2])]
    for ti in range(ND - last, ND):
        mday = d == ti
        if mday.sum() < 200:
            continue
        for bi, qq in cells:
            sel = (b == bi) if qq < 0 else ((b == bi) & (dim == qq))
            hist = sel & (d < ti) & np.isfinite(fs)
            cur = sel & mday & np.isfinite(fs)
            if hist.sum() < minn or cur.sum() < 20:
                continue
            pred = fs[hist].mean()
            act = fs[cur].mean()
            err += abs(pred - act) * cur.sum(); wsum += cur.sum(); ok += cur.sum()
            ncell += 1
    print('%-14s T+%d walk-forward MAE = %.2fpp  (样本 %d, 格日 %d)' % (name, k, err / max(wsum, 1e-9), ok, ncell))
    return err / max(wsum, 1e-9)

print('== walk-forward（最近 250 日，逐日只用历史）==')
base = walkfwd(None, '纯加分档')
wb = walkfwd(tB, '加分×情绪宽度')
wm = walkfwd(tM, '加分×板块动量')
wu = walkfwd(tU, '加分×板块广度')
print('\n增量（负=更好）: 情绪 %+.2fpp  板块动量 %+.2fpp  板块广度 %+.2fpp' % (wb - base, wm - base, wu - base))

# 方向稳定性：近 250 日 vs 全样本 的格子超额符号一致性
print('\n== 方向一致性（近250日 vs 全样本，T+4 格内超额）==')
def consistent(dim, name, k=4):
    fs = f[:, k - 1]
    recent = d >= (ND - 250)
    same = 0; tot = 0; rows = []
    for bi in range(5):
        for qq in range(3):
            sel = (b == bi) & (dim == qq)
            if sel.sum() < 500:
                continue
            a = fs[sel].mean() - fs[b == bi].mean()
            r = fs[sel & recent].mean() - fs[(b == bi) & recent].mean()
            tot += 1
            same += 1 if (a > 0) == (r > 0) else 0
            rows.append((bi, qq, a, r))
    print('%s: 符号一致 %d/%d' % (name, same, tot))
    for bi, qq, a, r in rows:
        print('  档%d 分位%d  全样本%+5.2f  近250日%+5.2f  %s' % (bi, qq, a, r, '同向' if (a > 0) == (r > 0) else '反向'))
    return same, tot

consistent(tB, '情绪宽度')
consistent(tM, '板块动量')
