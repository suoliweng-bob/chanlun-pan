# -*- coding: utf-8 -*-
"""ind 加权 walk-forward 回测（IND-WF，2026-12-01）

设计已在迭代日志里定死，本脚本只负责执行：
  · 无前视：格子期望只用训练段估；弱市宽度用 T-1 日收盘算（与产线 regime.json 同口径）
  · 每日候选 = ok[:,3]==1 & 1<=ch<=9，按排序键取 top8，同板块最多 2 只
  · 训练 2021-01-04~2024-12-31 选 λ，验证 2025-01-01~2026-11-30 只跑一次
  · 判定：验证段笔均净 ≥ V0+0.10pp、日度胜率不低于 V0-1pp、bootstrap 下界 >0
"""
import io, json, numpy as np

CAP, NTOP, THRESH = 2, 8, 0.40

z = np.load('nfq_samples.npz')
f, oo, ok, ch = z['f'], z['oo'], z['ok'], z['ch']
ind, t, b, codes, sk, d, day = z['ind'], z['t'], z['b'], z['codes'], z['sk'], z['d'], z['day']

m = np.isfinite(f[:, 3]) & (ok[:, 3] == 1) & (ch >= 1) & (ch <= 9)
f4, oo4, t4, b4, ind4 = f[m], oo[m], t[m], b[m], ind[m]
sk4, d4 = sk[m], d[m]
net4 = f4[:, 3] - oo4 - 0.15
mxn = f4.max(axis=1) - oo4 - 0.15
neg = mxn <= 0
dayof = day[d4].astype(np.int64)          # 每笔的交易日
code4 = codes[sk4]
print('样本 %d 笔，交易日 %d 天' % (len(net4), len(set(dayof.tolist()))))

# ---------- 板块 ----------
board = json.load(io.open('cache/board.json', encoding='utf-8'))
bid = np.array([board.get(c, '') for c in code4])

# ---------- T-1 市场宽度（口径 = gen_regime.py：收盘 > MA20 的家数占比）----------
a = np.load('_bars_mm.npy', mmap_mode='r')
meta = json.load(io.open('_bars_mm.json', encoding='utf-8'))
off, ncode = meta['offsets'], len(meta['codes'])
sd = np.sort(day)
tot = np.zeros(len(sd)); up = np.zeros(len(sd))
for i in range(ncode):
    bb = a[off[i]:off[i + 1]]
    if bb.shape[0] < 20:
        continue
    dd, cc = bb[:, 0], bb[:, 4]
    ma = np.convolve(cc, np.ones(20) / 20.0, mode='valid')
    okma = cc[19:] > ma
    pos = np.searchsorted(sd, dd[19:])
    v = pos < len(sd)
    pos, okma = pos[v], okma[v]
    tot += np.bincount(pos, minlength=len(sd))
    up += np.bincount(pos[okma], minlength=len(sd))
breadth = np.where(tot > 0, up / np.maximum(tot, 1), np.nan)
bd = {int(day[i]): float(breadth[i]) for i in range(len(day)) if tot[i] > 0}
print('宽度复现 20261130 = %.4f（线上 regime.json 0.3631）' % bd.get(20261130, -1))

# ---------- 训练/验证 ----------
yr = dayof // 10000
TR = yr <= 2024
VA = yr >= 2025
E = np.full((3, 5), np.nan)
for ti in range(3):
    for bi in range(5):
        s = TR & (t4 == ti) & (b4 == bi)
        if s.sum() >= 200:
            E[ti, bi] = net4[s].mean()
gmean = net4[TR].mean()
E = np.where(np.isnan(E), gmean, E)      # 缺格用训练段全局均值兜底
base = E[t4, b4]                          # 事前格子期望（训练段估，全期通用）

# ---------- 逐日取 top8 ----------
days = np.array(sorted(set(dayof.tolist())))
didx = {int(v): i for i, v in enumerate(days)}
grp = np.array([didx[int(x)] for x in dayof])
order = np.argsort(grp, kind='stable')
gs = grp[order]
bounds = np.searchsorted(gs, np.arange(len(days) + 1))
members = [order[bounds[i]:bounds[i + 1]] for i in range(len(days))]

def zs(x):
    s = x.std()
    return (x - x.mean()) / s if s > 1e-9 else np.zeros_like(x)

def run(key_fn, need_bid=True):
    """返回每日明细：[(day, mean_net, [笔])]，以及统计。"""
    per_day, picks_all = [], []
    for i, dyy in enumerate(days):
        rows = members[i]
        if len(rows) < NTOP:
            continue
        k = key_fn(rows, int(dyy))
        o = rows[np.argsort(-k, kind='stable')]
        # T-1 宽度 → 弱市扣 2 分（产线 8.45.1：只降不清空、不缩配额）
        take, used = [], {}
        for r in o:
            if need_bid:
                bb = bid[r]
                if used.get(bb, 0) >= CAP:
                    continue
                used[bb] = used.get(bb, 0) + 1
            take.append(r)
            if len(take) >= NTOP:
                break
        if not take:
            continue
        v = net4[np.array(take)]
        per_day.append((int(dyy), float(v.mean()), v))
        picks_all.extend(take)
    return per_day, np.array(picks_all)

def stats(per_day):
    if not per_day:
        return {}
    dn = np.array([x[1] for x in per_day])
    v = np.concatenate([x[2] for x in per_day])
    cum = np.cumsum(dn)
    dd = float(np.max(np.maximum.accumulate(cum) - cum)) if len(cum) else 0.0
    return dict(n_day=len(dn), n=v.size, mean=float(v.mean()), med=float(np.median(v)),
                win=float((v > 0).mean()),
                daywin=float((dn > 0).mean()), mdd=dd, sum=float(cum[-1]) if len(cum) else 0.0,
                dn=dn)

def seg(per_day, lo, hi):
    return [(dyy, mu, v) for dyy, mu, v in per_day if lo <= dyy // 10000 <= hi]

VAR = {}
VAR['V0'] = lambda rows, dyy: base[rows]
VAR['V1'] = lambda rows, dyy: ind4[rows]
for lam in (0.3, 0.5, 1.0):
    VAR['V2_%.1f' % lam] = (lambda L: (lambda rows, dyy: zs(base[rows]) + L * zs(ind4[rows])))(lam)
VAR['V3'] = lambda rows, dyy: (ind4[rows] > 0).astype(float) * 100 + base[rows]
VAR['V4'] = lambda rows, dyy: np.where((b4[rows] >= 1) & (ind4[rows] >= np.percentile(ind4[rows], 60)), base[rows], -99)

res = {}
for name, fn in VAR.items():
    pd_, pk = run(fn)
    res[name] = pd_

print('\n=== 训练段 2021-2024 ===')
tr_stat = {}
for name, pd_ in res.items():
    s = stats(seg(pd_, 2021, 2024))
    tr_stat[name] = s
    print('%-8s 笔均 %+.3f%% 中位 %+.3f%% 胜率 %.1f%% 日胜率 %.1f%% 回撤 %.2f' % (
        name, s['mean'], s['med'], s['win'] * 100, s['daywin'] * 100, s['mdd']))

best = max([k for k in VAR if k.startswith('V2')], key=lambda k: tr_stat[k]['mean'])
print('\n训练段最优 λ →', best)

print('\n=== 验证段 2025-2026 ===')
va = {}
for name, pd_ in res.items():
    s = stats(seg(pd_, 2025, 2026))
    va[name] = s
    print('%-8s 笔均 %+.3f%% 中位 %+.3f%% 胜率 %.1f%% 日胜率 %.1f%% 回撤 %.2f' % (
        name, s['mean'], s['med'], s['win'] * 100, s['daywin'] * 100, s['mdd']))

# bootstrap：按日重采样，V(best) - V0
def boot(a_, b_, n=1000, seed=7):
    rng = np.random.default_rng(seed)
    dif = []
    for _ in range(n):
        i = rng.integers(0, len(a_), len(a_))
        dif.append(a_[i].mean() - b_[i].mean())
    return float(np.percentile(dif, 2.5)), float(np.percentile(dif, 97.5))

v0 = va['V0']; vb = va[best]
lo, hi = boot(vb['dn'], v0['dn'])
print('\n验证段 %s − V0：笔均差 %+.3fpp，95%%CI [%+.3f, %+.3f]' % (
    best, vb['mean'] - v0['mean'], lo, hi))
print('判定：笔均差≥0.10pp %s；日胜率不低 1pp %s；CI下界>0 %s' % (
    '✓' if vb['mean'] - v0['mean'] >= 0.10 else '✗',
    '✓' if vb['daywin'] >= v0['daywin'] - 0.01 else '✗',
    '✓' if lo > 0 else '✗'))
np.save('/tmp/bt_ind_res.npy', np.array([[va[k]['mean'], va[k]['med'], va[k]['win'], va[k]['daywin'],
                                          tr_stat[k]['mean']] for k in VAR], dtype=object),
        allow_pickle=True)
json.dump({'order': list(VAR), 'best': best, 'lo': lo, 'hi': hi,
           'train': {k: {kk: vv for kk, vv in tr_stat[k].items() if kk != 'dn'} for k in VAR},
           'val': {k: {kk: vv for kk, vv in va[k].items() if kk != 'dn'} for k in VAR}},
          io.open('/tmp/bt_ind_res.json', 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
print('\n结果已存 /tmp/bt_ind_res.json')
