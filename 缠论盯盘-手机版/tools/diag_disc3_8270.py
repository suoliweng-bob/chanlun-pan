# -*- coding: utf-8 -*-
"""第二步主检验：按日截面秩相关（IC），这是判断「同一天里能不能区分」的标准做法。
分层均值的差会被「某天样本多」放大，IC 每天等权，不受该影响。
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
va = uniq >= cut
print('b%d 样本 %d 笔 / %d 天，样本外 %d 天（day≥%d）' % (BONUS, m.sum(), len(uniq), va.sum(), cut))

FEATS = [('vr', '量比'), ('ch', '当日涨幅'), ('ind', '板块内其他票涨幅'),
         ('ma5d', '距MA5'), ('faild', '距失效位'), ('f5v', '5日主力净流入')]


def rank(a):
    o = np.argsort(a, kind='stable')
    rk = np.empty(len(a), dtype=np.float64)
    rk[o] = np.arange(len(a), dtype=np.float64)
    return rk


def daily_ic(x, y, mask, min_n=30):
    """每日截面 Spearman；只用当天样本数 ≥min_n 的交易日"""
    ics = []
    for g in range(len(uniq)):
        if not va[g]:
            continue
        sel = (inv == g) & mask & np.isfinite(x)
        if sel.sum() < min_n:
            continue
        xx = x[sel]; yy = y[sel]
        rx = rank(xx); ry = rank(yy)
        sx = rx.std(); sy = ry.std()
        if sx <= 1e-12 or sy <= 1e-12:
            continue
        ics.append(float(((rx - rx.mean()) * (ry - ry.mean())).mean() / (sx * sy)))
    if len(ics) < 20:
        return None
    a = np.array(ics)
    t = a.mean() / (a.std(ddof=1) / np.sqrt(len(a))) if a.std(ddof=1) > 0 else float('nan')
    return dict(n_days=len(a), ic=round(float(a.mean()), 4), t=round(float(t), 2),
                pos=round(float((a > 0).mean()) * 100, 1),
                icir=round(float(a.mean() / a.std(ddof=1)), 3) if a.std(ddof=1) > 0 else None)


print('\n' + '=' * 82)
print('按日截面 IC（Spearman，样本外，目标 = 当日超额收益）')
print('=' * 82)
print('%-14s %7s %9s %7s %8s %8s %s' % ('特征', '范围', 'IC均值', 't', 'IC>0天%', 'ICIR', '判读'))
out = []
allm = np.ones(len(f), bool)
for key, lab in FEATS:
    x = np.asarray(z[key])[m].astype(np.float64)
    for scope, msk in (('全市场', allm), ('创业板', is_cy)):
        q = daily_ic(x, ex, msk)
        if not q:
            print('%-14s %7s  样本不足' % (lab, scope)); continue
        verdict = '有效' if abs(q['t']) >= 2.5 and q['pos'] in (0.0, 100.0) or (abs(q['t']) >= 2.5) else \
                  ('边缘' if abs(q['t']) >= 1.5 else '无效')
        print('%-14s %7s %9.4f %7.2f %8.1f %8s %s' % (lab, scope, q['ic'], q['t'], q['pos'],
                                                      q['icir'], verdict))
        q['key'] = key; q['scope'] = scope; out.append(q)

# ---------- 三分位、日等权配对 ----------
print('\n' + '=' * 82)
print('三分位日等权对比（样本外；每天都算，不用极端层）')
print('=' * 82)
tr = (uniq < cut)[inv]          # 逐笔的「样本内」掩码
print('%-14s %7s %9s %7s %8s %9s' % ('特征', '范围', '高−低pp', 't', '胜日%', '日数'))
lay = []
for key, lab in FEATS:
    x = np.asarray(z[key])[m].astype(np.float64)
    for scope, msk in (('全市场', allm), ('创业板', is_cy)):
        ok = tr & msk & np.isfinite(x)
        c = np.unique(np.percentile(x[ok], [33.3, 66.7]))
        if len(c) < 2:
            continue
        lv = np.searchsorted(c, x, side='right')
        hi = msk & (lv == 2); lo = msk & (lv == 0)
        dhi = np.full(len(uniq), np.nan); dlo = np.full(len(uniq), np.nan)
        for g in range(len(uniq)):
            if not va[g]:
                continue
            a = (inv == g) & hi; bb = (inv == g) & lo
            if a.sum() >= 5 and bb.sum() >= 5:
                dhi[g] = ex[a].mean(); dlo[g] = ex[bb].mean()
        okd = np.isfinite(dhi) & np.isfinite(dlo)
        dd = dhi[okd] - dlo[okd]
        if len(dd) < 20:
            continue
        t = dd.mean() / (dd.std(ddof=1) / np.sqrt(len(dd)))
        print('%-14s %7s %9.3f %7.2f %8.1f %9d' % (lab, scope, dd.mean(), t, (dd > 0).mean() * 100, len(dd)))
        lay.append(dict(key=key, scope=scope, diff=round(float(dd.mean()), 3), t=round(float(t), 2),
                        pos=round(float((dd > 0).mean()) * 100, 1), days=int(len(dd))))

# ---------- 每日前 k（正/反各测一次） ----------
print('\n' + '=' * 82)
print('每日前 k 只（样本外，创业板）：正向 vs 反向')
print('=' * 82)

def rank01(a):
    ref = np.sort(a[tr & is_cy & np.isfinite(a)])
    return np.searchsorted(ref, a) / max(len(ref), 1)

ind = np.asarray(z['ind'])[m].astype(np.float64)
vr = np.asarray(z['vr'])[m].astype(np.float64)
m5 = np.asarray(z['ma5d'])[m].astype(np.float64)
score = rank01(ind) + (1 - rank01(vr)) + (1 - rank01(m5))

def topk(k, reverse=False):
    sel = np.zeros(len(f), bool)
    for g in range(len(uniq)):
        if not va[g]:
            continue
        idx = np.where((inv == g) & is_cy & np.isfinite(score))[0]
        if len(idx) == 0:
            continue
        order = np.argsort(score[idx])
        take = order[-k:] if not reverse else order[:k]
        sel[idx[take]] = True
    return sel

rows = []
for k in (1, 2, 3, 5, 8):
    for rev in (False, True):
        sel = topk(k, rev)
        if sel.sum() < 50:
            continue
        tag = '反向' if rev else '正向'
        print('%-4s前%d：n=%5d 毛%+6.2f%% 中位%+6.2f%% 净%+6.2f%% 胜率%5.1f%% 超额%+6.3fpp'
              % (tag, k, sel.sum(), f[sel].mean(), np.median(f[sel]), f[sel].mean() - COST,
                 r[sel].mean() * 100, ex[sel].mean()))
        rows.append(dict(k=k, rev=rev, n=int(sel.sum()),
                         gross=round(float(f[sel].mean()), 3), med=round(float(np.median(f[sel])), 3),
                         net=round(float(f[sel].mean()) - COST, 3), wr=round(float(r[sel].mean()) * 100, 1),
                         ex=round(float(ex[sel].mean()), 3)))

# 基线
bs = is_cy & va[inv]
print('\n创业板 b3 基线（样本外）：n=%d 毛%+.2f%% 中位%+.2f%% 净%+.2f%% 胜率%.1f%%'
      % (bs.sum(), f[bs].mean(), np.median(f[bs]), f[bs].mean() - COST, r[bs].mean() * 100))

io.open(HERE + '/diag_disc3_8270.json', 'w', encoding='utf-8').write(json.dumps(
    dict(gen=time.strftime('%Y-%m-%d %H:%M'), ic=out, layers3=lay, topk=rows,
         base_cy_oos=dict(n=int(bs.sum()), gross=round(float(f[bs].mean()), 3),
                          med=round(float(np.median(f[bs])), 3),
                          net=round(float(f[bs].mean()) - COST, 3),
                          wr=round(float(r[bs].mean()) * 100, 1))),
    ensure_ascii=False, indent=1))
print('\n已写 diag_disc3_8270.json')
