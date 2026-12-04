# -*- coding: utf-8 -*-
"""第二步补测：Q5−Q1 的按日配对检验 + 组合过滤的净效果
单层均值的 t 值只能说明「这层不等于 0」，不能说明「两层不一样」。
这里做配对：每天算 Q5 均值 − Q1 均值，得到日序列再检验，等价于控制掉市况后的层间差。
"""
import io, json, time
import numpy as np

HERE = '/home/user/Doubao/chats/38454381042666754/缠论盯盘-手机版/tools'
z = np.load(HERE + '/nfq_samples2.npz', mmap_mode='r')
BONUS, HOLD, COST = 3, 4, 0.15

b = np.asarray(z['b']); m = (b == BONUS)
d = np.asarray(z['d'])[m].astype(np.int64)
sk = np.asarray(z['sk'])[m].astype(np.int64)
codes = np.asarray(z['codes'])
f = np.asarray(z['f'])[m, HOLD - 1].astype(np.float64)
r = np.asarray(z['r'])[m, HOLD - 1].astype(np.float64)
is_cy = np.array([str(c).startswith(('300', '301')) for c in codes[sk]])
uniq, inv = np.unique(d, return_inverse=True)
base = np.bincount(inv, weights=f) / np.bincount(inv)
ex = f - base[inv]
cut = uniq[int(len(uniq) * 0.6)]
tr = d < cut


def daily_mean(vals, sel, min_n=5):
    s = np.bincount(inv[sel], weights=vals[sel], minlength=len(uniq))
    c = np.bincount(inv[sel], minlength=len(uniq))
    out = np.full(len(uniq), np.nan)
    ok = c >= min_n
    out[ok] = s[ok] / c[ok]
    return out


def paired(selA, selB, label):
    """每日 mean(A) − mean(B)，只用两天都有样本的交易日；样本外用"""
    a = daily_mean(ex, selA); bb = daily_mean(ex, selB)
    ok = np.isfinite(a) & np.isfinite(bb) & (uniq >= cut)
    dd = a[ok] - bb[ok]
    if len(dd) < 20:
        return None
    t = dd.mean() / (dd.std(ddof=1) / np.sqrt(len(dd)))
    return dict(label=label, diff=round(float(dd.mean()), 3),
                t=round(float(t), 2), days=int(len(dd)),
                winrate=round(float((dd > 0).mean()) * 100, 1))


def layers(arr, nq=5):
    ok = np.isfinite(arr) & tr
    cuts = np.unique(np.percentile(arr[ok], np.linspace(0, 100, nq + 1)[1:-1]))
    lv = np.searchsorted(cuts, arr, side='right')
    return cuts, lv


FEATS = [('vr', '量比'), ('ch', '当日涨幅'), ('ind', '板块内其他票涨幅'),
         ('ma5d', '距MA5'), ('faild', '距失效位'), ('f5v', '5日主力净流入')]

print('=' * 78)
print('Q5−Q1 按日配对检验（b3 / T+4 / 样本外，超额口径）')
print('=' * 78)
print('%-10s %9s %8s %8s %8s %10s' % ('特征', '层间差pp', 't', '胜日%', '日数', '备注'))
rows = []
for key, lab in FEATS:
    a = np.asarray(z[key])[m].astype(np.float64)
    for scope, msk in (('全市场', np.ones(len(a), bool)), ('创业板', is_cy)):
        cuts, lv = layers(a)
        A = msk & (lv == len(cuts)); B = msk & (lv == 0)
        q = paired(A, B, '%s·%s' % (key, scope))
        if q:
            q['scope'] = scope; q['key'] = key
            rows.append(q)
            print('%-10s %9.3f %8.2f %8.1f %8d %10s' % (
                '%s·%s' % (lab, scope), q['diff'], q['t'], q['winrate'], q['days'],
                '显著' if abs(q['t']) >= 2 else '不显著'))

# ---------- 组合过滤 ----------
print('\n' + '=' * 78)
print('组合过滤（切点用样本内，效果看样本外；只做创业板）')
print('=' * 78)

vr = np.asarray(z['vr'])[m].astype(np.float64)
ind = np.asarray(z['ind'])[m].astype(np.float64)
m5 = np.asarray(z['ma5d'])[m].astype(np.float64)
ch = np.asarray(z['ch'])[m].astype(np.float64)

def pc(a, q):
    return np.percentile(a[tr & is_cy & np.isfinite(a)], q)

c_vr_lo, c_vr_hi = pc(vr, 33.3), pc(vr, 66.7)
c_ind_lo, c_ind_hi = pc(ind, 33.3), pc(ind, 66.7)
c_m5_lo, c_m5_hi = pc(m5, 33.3), pc(m5, 66.7)
print('切点（创业板，样本内）：量比 %.2f/%.2f  板块 %.2f/%.2f%%  距MA5 %.2f/%.2f%%'
      % (c_vr_lo, c_vr_hi, c_ind_lo, c_ind_hi, c_m5_lo, c_m5_hi))

def show(name, sel):
    va = sel & (~tr)
    if va.sum() < 100:
        print('%-26s 样本外 %5d 笔，太少' % (name, va.sum())); return None
    nd = len(np.unique(d[va]))
    print('%-26s n=%6d  日均%5.1f  毛%+6.2f%%  中位%+6.2f%%  净%+6.2f%%  胜率%5.1f%%  超额%+6.3fpp'
          % (name, va.sum(), va.sum() / max(nd, 1), f[va].mean(), np.median(f[va]),
             f[va].mean() - COST, r[va].mean() * 100, ex[va].mean()))
    return dict(name=name, n=int(va.sum()), per_day=round(va.sum() / max(nd, 1), 1),
                gross=round(float(f[va].mean()), 3), med=round(float(np.median(f[va])), 3),
                net=round(float(f[va].mean()) - COST, 3), wr=round(float(r[va].mean()) * 100, 1),
                ex=round(float(ex[va].mean()), 3), days=nd)

base_cy = is_cy & True
res = []
res.append(show('创业板 b3 全档（基线）', is_cy))
res.append(show('板块强（ind≥P66.7）', is_cy & (ind >= c_ind_hi)))
res.append(show('板块弱（ind≤P33.3）', is_cy & (ind <= c_ind_lo)))
res.append(show('量比低（vr≤P33.3）', is_cy & (vr <= c_vr_lo)))
res.append(show('量比高（vr≥P66.7）', is_cy & (vr >= c_vr_hi)))
res.append(show('贴 MA5（ma5d≤P33.3）', is_cy & (m5 <= c_m5_lo)))
res.append(show('远离 MA5（ma5d≥P66.7）', is_cy & (m5 >= c_m5_hi)))
res.append(show('三重过滤（板块强+量比低+贴MA5）', is_cy & (ind >= c_ind_hi) & (vr <= c_vr_lo) & (m5 <= c_m5_lo)))
res.append(show('双重（板块强+量比低）', is_cy & (ind >= c_ind_hi) & (vr <= c_vr_lo)))
res.append(show('双重（板块强+贴MA5）', is_cy & (ind >= c_ind_hi) & (m5 <= c_m5_lo)))
res.append(show('反向三重（板块弱+量比高+远离MA5）', is_cy & (ind <= c_ind_lo) & (vr >= c_vr_hi) & (m5 >= c_m5_hi)))

# 当天最差/最好各 20% 的对比（按分数排序，模拟实际用法：只买最好的几只）
print('\n' + '=' * 78)
print('实际用法模拟：每天按综合分排序，只取前 k 只（样本外）')
print('=' * 78)
# 归一化打分：板块强 +、量比低 +、贴 MA5 +
def rank01(a):
    ref = np.sort(a[tr & is_cy & np.isfinite(a)])
    return np.searchsorted(ref, a) / max(len(ref), 1)
score = rank01(ind) + (1 - rank01(vr)) + (1 - rank01(m5))
for k in (1, 2, 3, 5):
    sel = np.zeros(len(f), bool)
    for g in np.unique(d[~tr]):
        idx = np.where((d == g) & (~tr) & is_cy & np.isfinite(score))[0]
        if len(idx) == 0:
            continue
        top = idx[np.argsort(-score[idx])[:k]]
        sel[top] = True
    if sel.sum() < 50:
        continue
    print('每日前%d只：n=%5d 毛%+6.2f%% 中位%+6.2f%% 净%+6.2f%% 胜率%5.1f%% 超额%+6.3fpp'
          % (k, sel.sum(), f[sel].mean(), np.median(f[sel]), f[sel].mean() - COST,
             r[sel].mean() * 100, ex[sel].mean()))
    res.append(dict(name='每日前%d只' % k, n=int(sel.sum()),
                    gross=round(float(f[sel].mean()), 3), med=round(float(np.median(f[sel])), 3),
                    net=round(float(f[sel].mean()) - COST, 3), wr=round(float(r[sel].mean()) * 100, 1),
                    ex=round(float(ex[sel].mean()), 3)))

out = dict(gen=time.strftime('%Y-%m-%d %H:%M'), paired=rows,
           cuts=dict(vr=[c_vr_lo, c_vr_hi], ind=[c_ind_lo, c_ind_hi], ma5d=[c_m5_lo, c_m5_hi]),
           combos=[x for x in res if x])
io.open(HERE + '/diag_disc2_8270.json', 'w', encoding='utf-8').write(json.dumps(out, ensure_ascii=False, indent=1))
print('\n已写 diag_disc2_8270.json')
