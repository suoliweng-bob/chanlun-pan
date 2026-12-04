# -*- coding: utf-8 -*-
"""战法库体检（新口径）：当日收盘买 → 次日/第N日卖。

出场：
  T1C 次日收盘卖   net = f[:,0] - COST
  T1O 次日开盘卖   net = oo     - COST
  T2C/T3C/T4C      net = f[:,1..3] - COST
板块：双创（300/301/688/689）走盘后定价通道，主板走盘中通道，分开评。
信号只用 D 日及之前数据。
"""
import os, json, numpy as np

T = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
z = np.load(os.path.join(T, 'nfq_samples.npz'), allow_pickle=True)
d = z['d'].astype(np.int64); sk = z['sk'].astype(np.int64)
f = z['f'].astype(np.float64); oo = z['oo'].astype(np.float64)
day = z['day'].astype(np.int64); codes = [str(x) for x in z['codes']]
NS, ND = len(codes), len(day)
DIX = {int(x): i for i, x in enumerate(day)}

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
            L[si, di] = float(it[3]); C[si, di] = float(it[4])
            V[si, di] = float(it[5])
        except Exception:
            continue

Cp = np.full((NS, ND), NA); Cp[:, 1:] = C[:, :-1]
with np.errstate(invalid='ignore'):
    CH = (C / Cp - 1) * 100

LU = np.zeros((NS, ND), np.int8)
for si, code in enumerate(codes):
    lim = 0.20 if code.startswith(('30', '688', '689')) else (0.30 if code.startswith(('8', '4', '92')) else 0.10)
    st = 0
    for di in range(ND):
        c, p = C[si, di], Cp[si, di]
        if not (np.isfinite(c) and np.isfinite(p)) or p <= 0:
            st = 0; continue
        if abs(c / p - 1) <= 0.21 and c >= round(p * (1 + lim), 2) - 0.005:
            st += 1; LU[si, di] = min(st, 120)
        else:
            st = 0

def roll(a, k, fn):
    out = np.full((NS, ND), NA, dtype=np.float32)
    for i in range(k - 1, ND):
        out[:, i] = fn(a[:, i - k + 1:i + 1], axis=1)
    return out

MA5 = roll(C, 5, np.nanmean); MA10 = roll(C, 10, np.nanmean)
MA20 = roll(C, 20, np.nanmean); MA60 = roll(C, 60, np.nanmean)
V5 = roll(V, 5, np.nanmean)
with np.errstate(invalid='ignore'):
    VR = V / V5
H20 = np.full((NS, ND), NA, dtype=np.float32); L20 = H20.copy()
for i in range(20, ND):
    H20[:, i] = np.nanmax(H[:, i - 20:i], axis=1)
    L20[:, i] = np.nanmin(L[:, i - 20:i], axis=1)
with np.errstate(invalid='ignore'):
    AMP20 = (H20 / L20 - 1) * 100
    POS = (C - L) / np.where(H - L > 0, H - L, np.nan)
    BODY = (C - O) / Cp * 100
    LOWSH = (np.minimum(O, C) - L) / Cp * 100
LU_p = np.zeros((NS, ND), np.int8); LU_p[:, 1:] = LU[:, :-1]
B1 = np.zeros((NS, ND), bool); B2 = np.zeros((NS, ND), bool)
B1[:, 1:] = BODY[:, :-1] > 0
B2[:, 2:] = BODY[:, :-2] > 0
LIMR = np.ones((NS, ND), np.float32) * 0.10
for si, code in enumerate(codes):
    LIMR[si, :] = 0.20 if code.startswith(('30', '688', '689')) else (0.30 if code.startswith(('8', '4', '92')) else 0.10)
LIMP = Cp * (1 + LIMR)
with np.errstate(invalid='ignore'):
    FENG = (C >= LIMP - 0.005) & (C >= H - 0.005)          # 收盘封死，尾盘买不到
CH3 = np.full((NS, ND), NA, dtype=np.float32)
for i in range(3, ND):
    CH3[:, i] = (C[:, i] / C[:, i - 3] - 1) * 100

S = {}
S['全市场基准'] = np.ones((NS, ND), bool)
S['首板-封死（买不到·仅观察）'] = (LU == 1) & (LU_p == 0) & FENG
S['首板-尾盘开板（可买）'] = (LU == 1) & (LU_p == 0) & (~FENG)
S['断板（昨涨停 今未封 -2~+6%）'] = (LU_p >= 1) & (LU == 0) & (CH >= -2) & (CH <= 6) & (~FENG)
S['首阴（昨连板≥2 今跌≥4%）'] = (LU_p >= 2) & (LU == 0) & (CH <= -4) & (~FENG)
S['首板后回踩（昨首板 今跌2~6%）'] = (LU_p == 1) & (LU == 0) & (CH >= -6) & (CH <= -2)
S['20日新高+放量'] = (C > H20) & (VR >= 1.5) & (CH >= 2) & (CH <= 9) & (~FENG)
S['平台突破（20日振幅<15% 新高 放量）'] = (C > H20) & (AMP20 < 15) & (VR >= 1.5) & (CH >= 2) & (~FENG)
S['缺口未补（今开>昨高 收红）'] = (L > Cp) & (C > O) & (CH >= 1) & (CH <= 9) & (~FENG)
S['缩量回踩5日线（趋势上 站上MA5）'] = (MA20 > MA60) & (L <= MA5) & (C >= MA5) & (VR < 0.9) & (CH > -3)
S['多头排列回踩10日线'] = (MA5 > MA10) & (MA10 > MA20) & (MA20 > MA60) & (L <= MA10) & (C >= MA10) & (CH > -3) & (CH < 2)
S['超跌反弹（3日跌8% 收阳放量）'] = (CH3 <= -8) & (C > O) & (VR >= 1.2)
S['低开高走大阳（低开2% 收涨3%）'] = (O < Cp * 0.98) & (C > O * 1.03) & (C > Cp) & (CH <= 9)
S['长下影（下影≥4% 收红）'] = (LOWSH >= 4) & (C >= O)
S['尾盘强收（收盘在振幅上10% 涨2~7% 放量）'] = (POS >= 0.9) & (CH >= 2) & (CH <= 7) & (VR >= 1.2)
S['连阳3日（红三兵 量增）'] = (BODY > 0) & B1 & B2 & (VR >= 1.1) & (CH <= 9)
S['MA5上穿MA20（金叉+放量）'] = (MA5 > MA20) & (np.roll(MA5, 1, 1) <= np.roll(MA20, 1, 1)) & (VR >= 1.2) & (~FENG)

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

IS_CY = np.array([c.startswith(('300', '301', '688', '689')) for c in codes])
IS_BJ = np.array([c.startswith(('8', '4', '92')) for c in codes])
grp = np.where(IS_BJ[sk], 2, np.where(IS_CY[sk], 0, 1))   # 0双创 1主板 2北交所

NET = {
    'T1C': f[:, 0] - COST,
    'T1O': oo - COST,
    'T2C': f[:, 1] - COST,
    'T3C': f[:, 2] - COST,
    'T4C': f[:, 3] - COST,
}
MKT_LB = ['主升', '主跌', '震低', '震高']

import s4lib as S4


def _wilson(k, n, z=1.96):
    return S4.wilson(k, n, z)


def _daily(m):
    """一天一个等权组合观测（实现在 s4lib）"""
    return S4.panel_flat(d[m], NET['T1C'][m])


def _s4(m):
    u, dp, cnts = _daily(m)
    r = S4.stats(u, dp)
    if r is None:
        return None
    tot = float(NET['T1C'][m].sum())
    share = {}
    for y in (2024, 2025, 2026):
        m2 = m & (yr == y)
        if m2.sum() > 0 and tot != 0:
            share[str(y)] = round(float(NET['T1C'][m2].sum()) / tot, 2)
    top = max(share.values()) if share else 0
    r['share'] = share
    r['domin'] = 1 if top >= 0.7 else 0
    return r


def stat(m):
    n = int(m.sum())
    if n < 60:
        return None
    out = {'n': n, 'per_day': round(n / max(1, len(set(day[d[m]].tolist()))), 2)}
    for k, v in NET.items():
        x = v[m]
        pos = x[x > 0]; neg = x[x <= 0]
        out[k] = round(float(x.mean()), 3)
        if k == 'T1C':
            out['wr'] = round(float((x > 0).mean() * 100), 1)
            out['pay'] = round(float(abs(pos.mean() / neg.mean())), 2) if len(neg) and len(pos) else 0
            out['win'] = round(float(pos.mean()), 2) if len(pos) else 0
            out['loss'] = round(float(neg.mean()), 2) if len(neg) else 0
    out['y'] = {}
    for y in (2024, 2025, 2026):
        m2 = m & (yr == y)
        if m2.sum() >= 40:
            out['y'][str(y)] = round(float(NET['T1C'][m2].mean()), 3)
    out['mk'] = []; out['mkn'] = []; out['mkv'] = []; out['mkp'] = []; out['mky'] = []; out['s4'] = []
    for k in range(5):
        m2 = m & (mkt == k); n2 = int(m2.sum())
        out['mkn'].append(n2)
        if n2 >= 40:
            x = NET['T1C'][m2]
            out['mk'].append(round(float(x.mean()), 3))
            out['mkv'].append(round(float((x > 0).mean() * 100), 1))
            pos = x[x > 0]; neg = x[x <= 0]
            out['mkp'].append(round(float(abs(pos.mean() / neg.mean())), 2) if len(neg) and len(pos) else 0)
            ys2 = []
            for y in (2024, 2025, 2026):
                m3 = m2 & (yr == y)
                ys2.append(round(float(NET['T1C'][m3].mean()), 2) if m3.sum() >= 100 else None)
            out.setdefault('mky', []).append(ys2)
            out['s4'].append(_s4(m2))
        else:
            out['mk'].append(None); out['mkv'].append(None); out['mkp'].append(None)
            out.setdefault('mky', []).append([None]*3); out['s4'].append(None)
    return out

res = {}
for name, M in S.items():
    for g, glb in ((0, '双创'), (1, '主板')):
        r = stat(M[sk, d] & (grp == g))
        if r:
            res[name + '｜' + glb] = r

hdr = '%-40s %6s %5s %7s %7s %7s %7s %7s %6s %5s  %s'
print(hdr % ('战法｜板块', 'n', '日均', 'T1收', 'T1开', 'T2收', 'T3收', 'T4收', 'T1胜', '赔', '年24/25/26'))
print('-' * 150)
for k, r in sorted(res.items(), key=lambda kv: -kv[1]['T1C']):
    ys = '/'.join(str(r['y'].get(str(y), '-')) for y in (2024, 2025, 2026))
    print(hdr % (k, r['n'], r['per_day'], r['T1C'], r['T1O'], r['T2C'], r['T3C'], r['T4C'], r['wr'], r['pay'], ys))

print('\n分档 T1C（%）：')
print('%-40s %s' % ('战法｜板块', ' '.join('%7s' % x for x in MKT_LB)))
for k, r in sorted(res.items(), key=lambda kv: -kv[1]['T1C']):
    print('%-40s %s' % (k, ' '.join('%7s' % (('%.2f' % x) if x is not None else '—') for x in r['mk'])))
print('%-40s %s' % ('档样本占比', ' '.join('%6.1f%%' % (100.0 * (mkt == k).mean()) for k in range(5))))
print('\n四态统计体检（日均/t/日数/日胜率/Wilson下界/近250日/单年主导）：')
for k, r in sorted(res.items(), key=lambda kv: -((kv[1].get('s4') and (kv[1]['s4'][0] or {}).get('dmean')) or -9)):
    cs = []
    for i in range(4):
        v = (r.get('s4') or [])[i] if r.get('s4') and len(r['s4']) > i else None
        if not v:
            cs.append('—')
        else:
            cs.append('%+.2f/t%.1f/%d日/%.0f%%/wl%.0f/250%s%s' % (
                v['dmean'], v['t'], v['nd'], v['dwr'], v['wl'],
                'NA' if v['r250'] is None else '%+.2f' % v['r250'],
                '/单年' if v['domin'] else ''))
    print('%-30s %s' % (k[:30], ' | '.join(cs)))
print('\n分档 年度稳定性（24/25/26，n>=100 才给）：')
for k, r in sorted(res.items(), key=lambda kv: -(kv[1]['mk'][0] or -9)):
    cs = []
    for i in range(4):
        v = r['mky'][i] if r['mky'][i] else [None]*3
        cs.append('/'.join('—' if x is None else '%+.2f' % x for x in v))
    print('%-30s %s' % (k, ' | '.join(cs)))
print('\n分档 明细（净期望/胜率/样本n/赔率）：')
for k, r in sorted(res.items(), key=lambda kv: -(kv[1]['mk'][0] or -9)):
    cs = []
    for i in range(4):
        if r['mk'][i] is None:
            cs.append('—')
        else:
            cs.append('%+.2f/%.0f%%/%d/%.2f' % (r['mk'][i], r['mkv'][i], r['mkn'][i], r['mkp'][i]))
    print('%-30s %s' % (k, ' | '.join(cs)))

# 过门
print('\n过门判定（T1C ≥ +0.30% 且 三年全正 且 n≥200 且 赔率≥1.1）：')
hard = []
for k, r in res.items():
    ok = r['T1C'] >= 0.30 and r['n'] >= 200 and r['pay'] >= 1.1 and all(v > 0 for v in r['y'].values()) and len(r['y']) == 3
    if ok:
        hard.append(k)
        print('  ✓ %-38s %+.3f%%  n=%d  胜%.1f%%  赔%.2f' % (k, r['T1C'], r['n'], r['wr'], r['pay']))
if not hard:
    print('  （无）')
json.dump({'cost': COST, 'mkt_lb': MKT_LB, 'res': res, 'pass': hard},
          open(os.path.join(T, 'tail_scan.json'), 'w'), ensure_ascii=False, indent=1)
print('\n→ tools/tail_scan.json；%d 条过门' % len(hard))
