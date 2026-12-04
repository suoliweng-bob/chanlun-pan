# -*- coding: utf-8 -*-
"""四态 × 加分档：按日聚合的日级体检（s4_b.json）
口径：当日收盘买、次日收盘卖、扣 0.15%；一天一个等权组合观测。
"""
import os, json, numpy as np
import s4lib as S4
T = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
z = np.load(os.path.join(T, 'nfq_samples.npz'), allow_pickle=True)
d = z['d'].astype(np.int64)
b = z['b'].astype(np.int64)
f = z['f'].astype(np.float64)
day = z['day'].astype(np.int64)
NS, ND = len([str(x) for x in z['codes']]), len(day)

def _wilson(k, n, zz=1.96):
    if n <= 0: return 0.0
    p = float(k) / n
    den = 1 + zz * zz / n
    mid = p + zz * zz / (2 * n)
    rad = zz * np.sqrt(p * (1 - p) / n + zz * zz / (4 * n * n))
    return max(0.0, (mid - rad) / den * 100)

def s4(m):
    """一天一个等权组合观测（实现在 s4lib）"""
    u, dp, cnts = S4.panel_flat(d[m], NET[m])
    return S4.stats(u, dp)


js = json.load(open(os.path.join(T, 'cache', 'hs300.json')))
mm = {int(x['day'].replace('-', '')): float(x['close']) for x in js}
cc = np.array([mm.get(int(x), np.nan) for x in day])
m20 = np.full(ND, np.nan)
for i in range(20, ND):
    if np.isfinite(cc[i]) and np.isfinite(cc[i - 20]) and cc[i - 20] > 0:
        m20[i] = cc[i] / cc[i - 20] - 1
m60 = np.full(ND, np.nan)
for i in range(60, ND):
    if np.isfinite(cc[i]) and np.isfinite(cc[i - 60]) and cc[i - 60] > 0:
        m60[i] = cc[i] / cc[i - 60] - 1
VOL = np.full(ND, np.nan)
_v = np.full(ND, np.nan)
_v[1:] = np.abs(np.diff(np.log(np.where(cc > 0, cc, np.nan))))
for i in range(20, ND):
    w = _v[i - 19:i + 1]
    if np.isfinite(w).sum() >= 15:
        VOL[i] = np.nanstd(w) * np.sqrt(250)
VOLR = np.full(ND, np.nan)
for i in range(250, ND):
    w = VOL[i - 249:i + 1]
    w = w[np.isfinite(w)]
    if w.size >= 100 and np.isfinite(VOL[i]):
        VOLR[i] = (w < VOL[i]).mean()
ST = np.where((m20 > 0.03) & (m60 > 0.05), 0,
     np.where((m20 < -0.03) & (m60 < -0.05), 1,
     np.where(VOLR > 0.5, 3, 2)))
mkt = ST[d]
yr = np.array([int(str(x)[:4]) for x in day])[d]


NET = f[:, 0] - COST
yr = np.array([int(str(x)[:4]) for x in day])[d]

out = {}
for h in (0,):
    for stt in range(4):
        for bb in range(6):
            m = (mkt == stt) & (b == bb)
            v = s4(m)
            if not v:
                continue
            v['n'] = int(m.sum())
            tot = float(NET[m].sum())
            sh = {}
            for y in (2024, 2025, 2026):
                m2 = m & (yr == y)
                if m2.sum() > 0 and tot != 0:
                    sh[str(y)] = round(float(NET[m2].sum()) / tot, 2)
            v['share'] = sh
            v['dom'] = 1 if (sh and max(sh.values()) >= 0.7) else 0
            out['%d-%d' % (stt, bb)] = v

json.dump({'cost': COST, 'lb': ['主升', '主跌', '震低', '震高'], 'rows': out},
          open(os.path.join(T, 's4_b.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)

print('%-10s %s' % ('态-加分', '日级%/t/日数/日胜率/Wilson/近250/笔数/单年'))
for k in sorted(out, key=lambda x: -(out[x]['dmean'])):
    v = out[k]
    print('%-10s %+.2f t%-5.1f %4d日 %4.0f%% wl%2.0f 250:%s n=%d %s' % (
        k, v['dmean'], v['t'], v['nd'], v['dwr'], v['wl'],
        'NA' if v['r250'] is None else '%+.2f' % v['r250'], v['n'],
        '单年主导' if v['dom'] else ''))
print('→ tools/s4_b.json')
