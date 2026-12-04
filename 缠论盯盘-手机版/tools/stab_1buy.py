# -*- coding: utf-8 -*-
"""第 71 轮遗留复核：一买·超跌首阳放量 × 主升 的滚动 250 日稳定性。

问题：全样本日级 +0.73%/日、t 1.9、69 个观测日，但 2024 单年贡献 ≥70%，
      近 250 日只有 +0.36。要判断它是「稳定的小优势」还是「2024 一年的尾巴」。
做法：按交易日聚合成等权组合日收益后，取 250 日滚动窗口（步长 50），
      逐窗算日均与 t，看正窗口占比与最差窗口；再按年度、按季度切。
"""
import os, json, numpy as np
import s4lib as S4

T = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
z = np.load(os.path.join(T, 'nfq_samples.npz'), allow_pickle=True)
day = z['day'].astype(np.int64); codes = [str(x) for x in z['codes']]
DIX = {int(x): i for i, x in enumerate(day)}
NS, ND = len(codes), len(day)
NA = np.float32(np.nan)
O = np.full((NS, ND), NA); H = O.copy(); L = O.copy(); C = O.copy(); V = O.copy()
for si, code in enumerate(codes):
    p = os.path.join(T, 'cache', 'bars_nfq', code + '.json')
    if not os.path.exists(p):
        continue
    try:
        arr = json.load(open(p))
    except Exception:
        continue
    for it in arr:
        try:
            di = DIX.get(int(it[0]))
            if di is None:
                continue
            O[si, di] = float(it[1]); H[si, di] = float(it[2])
            L[si, di] = float(it[3]); C[si, di] = float(it[4]); V[si, di] = float(it[5])
        except Exception:
            continue

Cp = np.full((NS, ND), NA); Cp[:, 1:] = C[:, :-1]
with np.errstate(invalid='ignore'):
    CH = (C / Cp - 1) * 100

def roll(a, k, fn):
    out = np.full((NS, ND), NA, dtype=np.float32)
    for i in range(k - 1, ND):
        out[:, i] = fn(a[:, i - k + 1:i + 1], axis=1)
    return out

V5 = roll(V, 5, np.nanmean)
with np.errstate(invalid='ignore'):
    VR = V / V5

CH20 = np.full((NS, ND), NA, dtype=np.float32)
for i in range(20, ND):
    CH20[:, i] = (C[:, i] / C[:, i - 20] - 1) * 100

# 尾盘买、次日收盘卖（与线上口径一致）
F1 = np.full((NS, ND), NA, dtype=np.float32)
for t in range(ND - 2):
    with np.errstate(invalid='ignore'):
        F1[:, t] = (C[:, t + 1] / C[:, t] - 1) * 100 - COST

OK = np.isfinite(C) & np.isfinite(Cp) & (Cp > 0) & (np.abs(CH) <= 21)
SIG = (CH20 <= -15) & (C > O) & (VR >= 1.2) & OK

js = json.load(open(os.path.join(T, 'cache', 'hs300.json')))
mm = {int(x['day'].replace('-', '')): float(x['close']) for x in js}
cc = np.array([mm.get(int(x), np.nan) for x in day])
m20 = np.full(ND, np.nan); m60 = np.full(ND, np.nan)
for i in range(20, ND):
    if np.isfinite(cc[i]) and np.isfinite(cc[i - 20]) and cc[i - 20] > 0:
        m20[i] = cc[i] / cc[i - 20] - 1
for i in range(60, ND):
    if np.isfinite(cc[i]) and np.isfinite(cc[i - 60]) and cc[i - 60] > 0:
        m60[i] = cc[i] / cc[i - 60] - 1
VOL = np.full(ND, np.nan); _v = np.full(ND, np.nan)
_v[1:] = np.abs(np.diff(np.log(np.where(cc > 0, cc, np.nan))))
for i in range(20, ND):
    w = _v[i - 19:i + 1]
    if np.isfinite(w).sum() >= 15:
        VOL[i] = np.nanstd(w) * np.sqrt(250)
VOLR = np.full(ND, np.nan)
for i in range(250, ND):
    w = VOL[i - 249:i + 1]; w = w[np.isfinite(w)]
    if w.size >= 100 and np.isfinite(VOL[i]):
        VOLR[i] = (w < VOL[i]).mean()
MKT = np.where((m20 > 0.03) & (m60 > 0.05), 0,
      np.where((m20 < -0.03) & (m60 < -0.05), 1,
      np.where(VOLR > 0.5, 3, 2)))
MKT_LB = ['主升', '主跌', '震低', '震高']
YR = np.array([int(str(x)[:4]) for x in day])

def daily_series(mask):
    """一天一个等权组合观测（实现在 s4lib）"""
    u, dp = S4.panel(mask, F1)
    return dict(zip(u.tolist(), dp.tolist())), u, dp

def tt(a):
    a = np.asarray(a, float)
    a = a[np.isfinite(a)]
    if a.size < 3:
        return (None, None, a.size)
    mu, t = S4.mean_t(a)
    return (None if mu is None else round(mu, 3), None if t is None else round(t, 2), int(a.size))


out = {'sig': '一买·超跌首阳放量', 'state': '主升'}
m = SIG & (MKT == 0)[None, :]
ds, u, dp = daily_series(m)
mu, tv, n = tt(dp)
out['all'] = {'dmean': mu, 't': tv, 'nd': n}
out['day_range'] = [int(day[u[0]]), int(day[u[-1]])] if u.size else None

# 分年度
byy = {}
for y in (2021, 2022, 2023, 2024, 2025, 2026):
    sel = np.array([int(str(day[d])[:4]) == y for d in u]) if u.size else np.array([], bool)
    if sel.sum() == 0:
        byy[str(y)] = None
        continue
    a = dp[sel]
    byy[str(y)] = {'dmean': round(float(a.mean()), 3),
                   'dwr': round(float((a > 0).mean() * 100), 1), 'nd': int(a.size)}
out['by_year'] = byy

# 滚动 250 日窗口（按日索引，步长 50）
wins = []
for st in range(0, ND - 250, 50):
    sel = (u >= st) & (u < st + 250)
    if sel.sum() < 8:
        continue
    a = dp[sel]
    mu2, tv2, n2 = tt(a)
    wins.append({'from': int(day[st]), 'to': int(day[min(st + 249, ND - 1)]),
                 'dmean': mu2, 't': tv2, 'nd': n2,
                 'dwr': round(float((a > 0).mean() * 100), 1)})
out['roll250'] = wins
pos = [w for w in wins if w['dmean'] is not None and w['dmean'] > 0]
out['roll_summary'] = {
    'windows': len(wins),
    'pos': len(pos),
    'pos_pct': round(len(pos) * 100.0 / len(wins), 1) if wins else 0,
    'worst': min(wins, key=lambda x: (x['dmean'] if x['dmean'] is not None else 99))['dmean'] if wins else None,
    'best': max(wins, key=lambda x: (x['dmean'] if x['dmean'] is not None else -99))['dmean'] if wins else None,
}
json.dump(out, open(os.path.join(T, 'stab_1buy.json'), 'w'), ensure_ascii=False, indent=1)

print('信号=' + out['sig'] + ' × ' + out['state'])
print('全样本：日均 %s%%   t %s   观测日 %s   区间 %s' % (mu, tv, n, out['day_range']))
print('\n分年度：')
for y, v in byy.items():
    print('  %s  %s' % (y, v))
print('\n滚动 250 日窗口（步长 50）：')
for w in wins:
    print('  %s~%s  日均 %+.3f%%  t %+.2f  %d 日  日胜率 %s%%'
          % (w['from'], w['to'], w['dmean'], w['t'], w['nd'], w['dwr']))
print('\n窗口合计 %d 个，为正 %d 个（%s%%），最差 %s，最好 %s'
      % (out['roll_summary']['windows'], out['roll_summary']['pos'],
         out['roll_summary']['pos_pct'], out['roll_summary']['worst'], out['roll_summary']['best']))
