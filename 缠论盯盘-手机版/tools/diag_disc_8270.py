# -*- coding: utf-8 -*-
"""第二步：同格内区分度诊断
在 b3（加分=3）格内，逐一检验候选特征能否把 T+4 实际收益拉开。

判据（专业口径，避免踩三个坑）：
1) 剥市况：所有收益先减「当日 b3 全样本均值」，否则牛市里任何高波动特征都像有效；
2) 按日聚类算显著性：同日样本高度相关，直接用笔数算 t 会把显著性放大 5~20 倍；
3) 样本外：前 60% 交易日定分层切点，后 40% 只做验证，不用后 40% 挑参数。

用法：python3 diag_disc_8270.py [npz] [--hold 4] [--bonus 3]
"""
import io, json, sys, time
import numpy as np

HERE = '/home/user/Doubao/chats/38454381042666754/缠论盯盘-手机版/tools'
NPZ = sys.argv[1] if len(sys.argv) > 1 and not sys.argv[1].startswith('--') else HERE + '/nfq_samples2.npz'
HOLD = 4
BONUS = 3
COST = 0.15

FEATS = [
    ('vr', '量比（当日量/前5日均量）', 'high'),
    ('ch', '当日涨幅 %', 'high'),
    ('faild', '距结构失效位 %', 'high'),
    ('ma5d', '收盘距 MA5 %', 'high'),
    ('f5v', '5日主力净流入 亿', 'high'),
    ('ind', '板块内其他票平均涨幅 %', 'high'),
    ('nprev', '涨停家数（情绪）', 'high'),
    ('oo_prev', '（禁用）次日开盘溢价', 'high'),
]

t0 = time.time()
z = np.load(NPZ, mmap_mode='r')
keys = list(z.keys())
print('字段：', keys)

b = np.asarray(z['b'])
m = (b == BONUS)
d = np.asarray(z['d'])[m].astype(np.int64)
codes = np.asarray(z['codes'])
sk = np.asarray(z['sk'])[m].astype(np.int64)
f = np.asarray(z['f'])[m, HOLD - 1].astype(np.float64)
r = np.asarray(z['r'])[m, HOLD - 1].astype(np.float64)
t = np.asarray(z['t'])[m].astype(np.int8)
day = np.asarray(z['day'])
n = int(m.sum())
print('b%d 样本 %d 笔，%d 个交易日，%.1fs' % (BONUS, n, len(np.unique(d)), time.time() - t0))

# 创业板标记
cd = codes[sk]
is_cy = np.array([str(c).startswith(('300', '301')) for c in cd])

# 当日 b3 基线（毛收益均值）
uniq, inv = np.unique(d, return_inverse=True)
base = np.bincount(inv, weights=f) / np.bincount(inv)
ex = f - base[inv]          # 超额（剥市况）
exr = r - (np.bincount(inv, weights=r) / np.bincount(inv))[inv]

uniq_sorted = uniq
cut = uniq_sorted[int(len(uniq_sorted) * 0.6)]      # 前 60% 定切点
tr = d < cut
print('切点 day=%d：样本内 %d 笔 / 样本外 %d 笔' % (cut, tr.sum(), (~tr).sum()))


def day_t(vals, dvals, uniq_d, min_n=1):
    """按日聚类的 t 值：先算每日均值，再对日均值做单样本 t"""
    sums = np.bincount(np.searchsorted(uniq_d, dvals), weights=vals, minlength=len(uniq_d))
    cnts = np.bincount(np.searchsorted(uniq_d, dvals), minlength=len(uniq_d))
    ok = cnts >= min_n
    if ok.sum() < 10:
        return float('nan'), 0
    dm = sums[ok] / cnts[ok]
    sd = dm.std(ddof=1)
    if sd <= 1e-12:
        return float('nan'), int(ok.sum())
    return float(dm.mean() / (sd / np.sqrt(len(dm)))), int(ok.sum())


def qcut(x, cuts):
    return np.searchsorted(cuts, x, side='right')


def run_feature(name, label, arr, mask_tr, mask_va, res, nq=5):
    """在 mask_tr 上定等频切点，两个子集都按同一套切点分层"""
    ok = np.isfinite(arr)
    if (ok & mask_tr).sum() < 5000:
        return None
    qs = np.linspace(0, 100, nq + 1)[1:-1]
    cuts = np.percentile(arr[ok & mask_tr], qs)
    cuts = np.unique(cuts)
    if len(cuts) < nq - 1:
        return None
    lv = qcut(arr, cuts)
    rows = []
    for L in range(len(cuts) + 1):
        sel_tr = ok & mask_tr & (lv == L)
        sel_va = ok & mask_va & (lv == L)
        sel = sel_va if sel_va.sum() > 200 else sel_tr
        tag = 'va' if sel_va.sum() > 200 else 'tr'
        if sel.sum() < 200:
            continue
        tv, nd = day_t(ex[sel], d[sel], uniq_sorted)
        rows.append(dict(L=L, n=int(sel.sum()), src=tag,
                         gross=round(float(f[sel].mean()), 3),
                         med=round(float(np.median(f[sel])), 3),
                         net=round(float(f[sel].mean()) - COST, 3),
                         ex=round(float(ex[sel].mean()), 3),
                         wr=round(float(r[sel].mean()) * 100, 1),
                         t=round(tv, 2) if tv == tv else None,
                         days=nd))
    if not rows:
        return None
    q5 = rows[-1]['ex']; q1 = rows[0]['ex']
    xs = np.array([x['L'] for x in rows]); ys = np.array([x['ex'] for x in rows])
    rho = float(np.corrcoef(xs, ys)[0, 1]) if len(rows) >= 3 and ys.std() > 0 else 0.0
    res.append(dict(key=name, label=label, rows=rows,
                    q5q1=round(q5 - q1, 3), rho=round(rho, 3),
                    best_n=int(rows[-1]['n']), worst_n=int(rows[0]['n'])))
    return rows


def report(res, title, extra=''):
    print('\n' + '=' * 76)
    print(title, extra)
    print('=' * 76)
    res.sort(key=lambda x: -abs(x['q5q1']))
    for x in res:
        print('\n【%s】 %s   Q5−Q1 %+.3fpp   单调性 rho %+.2f' % (x['key'], x['label'], x['q5q1'], x['rho']))
        print('  %-4s %8s %7s %7s %8s %7s %7s %6s' % ('层', 'n', '毛%', '中位%', '净%', '超额pp', '胜率%', 't'))
        for q in x['rows']:
            print('  L%-3d %8d %7.2f %7.2f %8.2f %7.3f %7.1f %6s%s'
                  % (q['L'], q['n'], q['gross'], q['med'], q['net'], q['ex'], q['wr'],
                     ('%+.1f' % q['t']) if q['t'] is not None else '  -', '  (样本外)' if q['src'] == 'va' else ''))


# ---------------- 单因子 ----------------
res_all = []
for key, label, _ in FEATS:
    if key == 'oo_prev':
        continue
    if key not in z:
        print('缺字段', key); continue
    a = np.asarray(z[key])[m].astype(np.float64)
    run_feature(key, label, a, tr, ~tr, res_all)

report(res_all, '单因子区分度（b%d / T+%d / 全市场）' % (BONUS, HOLD),
       '\n超额 = 每笔毛收益 − 当日 b3 全样本均值；t 为按日聚类；优先用样本外层')

# ---------------- 创业板子集 ----------------
res_cy = []
for key, label, _ in FEATS:
    if key == 'oo_prev' or key not in z:
        continue
    a = np.asarray(z[key])[m].astype(np.float64)
    run_feature(key, label, a, tr & is_cy, (~tr) & is_cy, res_cy)

report(res_cy, '单因子区分度（b%d / T+%d / 仅创业板）' % (BONUS, HOLD))

# ---------------- 双因子交叉 ----------------
top = [x['key'] for x in res_all[:3]]
res2 = []
for i in range(len(top)):
    for j in range(i + 1, len(top)):
        k1, k2 = top[i], top[j]
        a1 = np.asarray(z[k1])[m].astype(np.float64)
        a2 = np.asarray(z[k2])[m].astype(np.float64)
        c1 = np.percentile(a1[tr & np.isfinite(a1)], [33.3, 66.7])
        c2 = np.percentile(a2[tr & np.isfinite(a2)], [33.3, 66.7])
        g1 = qcut(a1, c1); g2 = qcut(a2, c2)
        print('\n【交叉】%s × %s' % (k1, k2))
        print('  %-8s %8s %7s %7s %8s %7s' % ('格', 'n', '毛%', '中位%', '净%', '超额pp'))
        for x in range(3):
            for y in range(3):
                sel = (g1 == x) & (g2 == y) & np.isfinite(a1) & np.isfinite(a2)
                if sel.sum() < 500:
                    continue
                print('  %s-%s     %8d %7.2f %7.2f %8.2f %7.3f'
                      % (x, y, sel.sum(), f[sel].mean(), np.median(f[sel]),
                         f[sel].mean() - COST, ex[sel].mean()))
                res2.append(dict(a=k1, b=k2, ga=x, gb=y, n=int(sel.sum()),
                                 gross=round(float(f[sel].mean()), 3),
                                 ex=round(float(ex[sel].mean()), 3)))

out = dict(gen=time.strftime('%Y-%m-%d %H:%M'), npz=NPZ.split('/')[-1], bonus=BONUS, hold=HOLD,
           n=n, days=int(len(uniq_sorted)), cut=int(cut),
           single_all=res_all, single_cy=res_cy, cross=res2)
io.open(HERE + '/diag_disc_8270.json', 'w', encoding='utf-8').write(
    json.dumps(out, ensure_ascii=False, indent=1))
print('\n已写 diag_disc_8270.json  用时 %.0fs' % (time.time() - t0))
