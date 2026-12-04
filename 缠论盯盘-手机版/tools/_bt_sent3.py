# -*- coding: utf-8 -*-
"""v3：情绪宽度 / 板块动量 的 walk-forward（相对当日全市场基准的超额口径，无未来函数）"""
import os, numpy as np, json

T = os.path.dirname(os.path.abspath(__file__))
z = np.load(os.path.join(T, 'nfq_samples.npz'), allow_pickle=True)
d = z['d'].astype(np.int64); b = z['b'].astype(np.int64); f = z['f'].astype(np.float64)
ND = len(z['day']); K = 3  # T+4 下标
q = np.load(os.path.join(T, 'sent_feat.npz'))
tB, tM, tU = q['tB'], q['tM'], q['tU']

fs = f[:, K]
ok = np.isfinite(fs)
dd = d[ok]; bb = b[ok]; ff = fs[ok]

def cellarr(dim):
    """返回 (day x cell) 的和与计数，cell = b*3+分位 或 b*1"""
    if dim is None:
        cid = bb; NC = 5
    else:
        qq = dim[ok]
        m = qq >= 0
        return dict(dd=dd[m], cid=(bb[m] * 3 + qq[m]).astype(np.int64), val=ff[m], NC=15,
                    valid=m)
    return dict(dd=dd, cid=cid.astype(np.int64), val=ff, NC=NC, valid=np.ones(len(dd), bool))

def walk(dim, name, last=250, minn=300, mincell=20):
    a = cellarr(dim)
    NC = a['NC']
    S = np.bincount(a['dd'] * NC + a['cid'], weights=a['val'], minlength=ND * NC).reshape(ND, NC)
    C = np.bincount(a['dd'] * NC + a['cid'], minlength=ND * NC).reshape(ND, NC).astype(float)
    dayS = S.sum(1); dayC = C.sum(1)
    # 累计（截至前一日）
    cumS = np.vstack([np.zeros((1, NC)), np.cumsum(S, 0)[:-1]])
    cumC = np.vstack([np.zeros((1, NC)), np.cumsum(C, 0)[:-1]])
    dcS = np.concatenate([[0.0], np.cumsum(dayS)[:-1]]); dcC = np.concatenate([[0.0], np.cumsum(dayC)[:-1]])
    err = 0.0; wsum = 0.0; ndays = 0
    for ti in range(ND - last, ND):
        if dayC[ti] < 200:
            continue
        ov_hist = dcS[ti] / max(dcC[ti], 1e-9)
        ov_cur = dayS[ti] / max(dayC[ti], 1e-9)
        for ci in range(NC):
            if cumC[ti, ci] < minn or C[ti, ci] < mincell:
                continue
            pred_ex = cumS[ti, ci] / cumC[ti, ci] - ov_hist
            act_ex = S[ti, ci] / C[ti, ci] - ov_cur
            err += abs(pred_ex - act_ex) * C[ti, ci]; wsum += C[ti, ci]
        ndays += 1
    print('%-16s MAE(超额) = %.2fpp   天数 %d  样本 %d' % (name, err / wsum, ndays, int(wsum)))
    return err / wsum

print('== walk-forward 最近 250 日（逐日只用当日之前历史，超额口径）==')
b0 = walk(None, '纯加分档')
b1 = walk(tB, '加分×情绪宽度')
b2 = walk(tM, '加分×板块动量')
b3 = walk(tU, '加分×板块广度')
print('\n增量: 情绪 %+.2fpp | 板块动量 %+.2fpp | 板块广度 %+.2fpp  (负=有增量)' % (b1 - b0, b2 - b0, b3 - b0))

# 方向一致性（近250日超额 vs 全样本超额）
print('\n== 方向一致性 T+4 格内超额 ==')
recent = d >= (ND - 250)
def cons(dim, name):
    same = tot = 0; rows = []
    for bi in range(5):
        for qq in range(3):
            sel = (b == bi) & (dim == qq) & ok
            if sel.sum() < 500:
                continue
            a = fs[sel].mean() - fs[(b == bi) & ok].mean()
            r = fs[sel & recent].mean() - fs[(b == bi) & recent & ok].mean()
            same += 1 if (a > 0) == (r > 0) else 0; tot += 1
            rows.append((bi, qq, a, r))
    print('%s: 符号一致 %d/%d' % (name, same, tot))
    for bi, qq, a, r in rows:
        print('   档%d 分位%d  全样本%+5.2f%%  近250日%+5.2f%%  %s' % (bi, qq, a, r, '同向' if (a > 0) == (r > 0) else '反向'))
    return same, tot
c1 = cons(tB, '情绪宽度')
c2 = cons(tM, '板块动量')
