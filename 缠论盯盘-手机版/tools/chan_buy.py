# -*- coding: utf-8 -*-
"""缠论买点能不能执行：四类买点按「尾盘买」和「次日开盘买」两种口径回测。

信号只用 T 日及之前数据（箱体用前 20 日高低，均线用 T 日收盘）。
两种买入口径都扣 0.15%，持有到 T+1~T+4 收盘。
不复权数据，|日涨跌|>21% 视为除权/异常，该行剔除。
"""
import os, json, numpy as np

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

MA10 = roll(C, 10, np.nanmean); MA20 = roll(C, 20, np.nanmean)
V5 = roll(V, 5, np.nanmean)
with np.errstate(invalid='ignore'):
    VR = V / V5
# 前 20 日箱体（不含当日）
ZG = np.full((NS, ND), NA, dtype=np.float32); ZD = ZG.copy()
for i in range(20, ND):
    ZG[:, i] = np.nanmax(H[:, i - 20:i], axis=1)
    ZD[:, i] = np.nanmin(L[:, i - 20:i], axis=1)

CH20 = np.full((NS, ND), NA, dtype=np.float32)
for i in range(20, ND):
    CH20[:, i] = (C[:, i] / C[:, i - 20] - 1) * 100

# 未来收益
def fut(buy, k):
    """buy: 'close' 尾盘买 C[t]；'open' 次日开盘买 O[t+1]。持有到 t+k 收盘"""
    out = np.full((NS, ND), NA, dtype=np.float32)
    for t in range(ND - k - 1):
        if buy == 'close':
            b = C[:, t]
        else:
            b = O[:, t + 1]
        s = C[:, t + k]
        with np.errstate(invalid='ignore'):
            out[:, t] = (s / b - 1) * 100 - COST
    return out

R = {k: {'close': fut('close', k), 'open': fut('open', k)} for k in (1, 2, 3, 4)}

OK = np.isfinite(C) & np.isfinite(Cp) & (Cp > 0) & (np.abs(CH) <= 21)

# ---- 四类买点 ----
BRK = np.zeros((NS, ND), bool)
BRK[:, 1:] = (C[:, 1:] > ZG[:, 1:]) & (C[:, :-1] <= ZG[:, :-1])   # 首次站上箱体上沿
BRK5 = np.zeros((NS, ND), bool)                                    # 近 5 日突破过
for i in range(1, ND):
    BRK5[:, i] = BRK[:, max(0, i - 5):i + 1].any(axis=1)

S = {}
S['三买·突破箱体当日'] = BRK & (C > MA20) & OK
S['三买·突破后回踩不破'] = BRK5 & (L <= ZG) & (C >= ZG) & (C > MA20) & OK
S['二买·多头回踩MA10不破'] = (MA10 > MA20) & (C > MA20) & (L <= MA10) & (C >= MA10) & OK
S['一买·超跌首阳放量'] = (CH20 <= -15) & (C > O) & (VR >= 1.2) & OK

GAPUP = (L > Cp * 1.001) & (C > O) & (CH >= 1) & (CH <= 9) & OK
S['三买+跳空缺口（交集）'] = BRK & GAPUP & (C > MA20)
S['三买+放量1.5'] = BRK & (C > MA20) & (VR >= 1.5) & OK
S['缺口+放量1.5'] = GAPUP & (VR >= 1.5)
S['三买+缺口+放量'] = BRK & GAPUP & (C > MA20) & (VR >= 1.5)
S['对照·站上MA20'] = (C > MA20) & (Cp <= MA20) & OK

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
IS_CY = np.array([c.startswith(('300', '301', '688', '689')) for c in codes])

import s4lib as S4


def _wilson(k, n, z=1.96):
    """胜率 Wilson 下界（实现在 s4lib，此处仅保留旧调用名）"""
    return S4.wilson(k, n, z)


def s4(mask):
    """按日聚合成等权组合：一天一个观测（实现在 s4lib，禁止另写一份）"""
    return S4.s4(mask, R[1]['close'], YR)


def stat(mask):
    n = int(mask.sum())
    if n < 200:
        return None
    o = {'n': n}
    for k in (1, 2, 3, 4):
        for side in ('close', 'open'):
            x = R[k][side][mask]
            o['%s%d' % (side, k)] = round(float(np.nanmean(x)), 3)
    x1 = R[1]['close'][mask]
    x1 = x1[np.isfinite(x1)]
    if x1.size:
        pos = x1[x1 > 0]; neg = x1[x1 <= 0]
        o['wr'] = round(float((x1 > 0).mean() * 100), 1)
        o['pay'] = round(float(abs(pos.mean() / neg.mean())), 2) if len(neg) and len(pos) else 0
    o['y'] = {}
    for y in (2024, 2025, 2026):
        m2 = mask & (YR == y)[None, :]
        if m2.sum() >= 100:
            o['y'][str(y)] = round(float(np.nanmean(R[1]['close'][m2])), 3)
    o['mk'] = {}
    for k in range(5):
        m2 = mask & (MKT == k)[None, :]
        if m2.sum() >= 100:
            o['mk'][str(k)] = round(float(np.nanmean(R[1]['close'][m2])), 3)
    o['cy'] = round(float(np.nanmean(R[1]['close'][mask & IS_CY[:, None]])), 3) if (mask & IS_CY[:, None]).sum() >= 100 else None
    o['main'] = round(float(np.nanmean(R[1]['close'][mask & (~IS_CY)[:, None]])), 3) if (mask & (~IS_CY)[:, None]).sum() >= 100 else None
    o['s4'] = [s4(mask & (MKT == k)[None, :]) for k in range(4)]
    return o

res = {}
for name, M in S.items():
    r = stat(M)
    if r:
        res[name] = r

print('%-24s %6s %7s %7s %7s %7s %6s %5s  %s' % ('买点', 'n', '尾T1', '尾T2', '开T1', '开T2', '胜', '赔', '年24/25/26'))
print('-' * 108)
for k, v in sorted(res.items(), key=lambda kv: -kv[1]['close1']):
    ys = '/'.join(str(v['y'].get(str(y), '-')) for y in (2024, 2025, 2026))
    print('%-24s %6d %7.3f %7.3f %7.3f %7.3f %6.1f %5.2f  %s' % (k, v['n'], v['close1'], v['close2'], v['open1'], v['open2'], v.get('wr', 0), v.get('pay', 0), ys))

print('\n分档（尾盘买 T+1 收盘卖，%）：')
print('%-24s %s' % ('买点', ' '.join('%7s' % x for x in MKT_LB)))
for k, v in sorted(res.items(), key=lambda kv: -kv[1]['close1']):
    print('%-24s %s' % (k, ' '.join('%7s' % (('%.2f' % v['mk'][str(i)]) if str(i) in v['mk'] else '—') for i in range(5))))

print('\n双创 / 主板（尾盘买 T+1）：')
for k, v in res.items():
    print('  %-24s 双创 %s  主板 %s' % (k, v['cy'], v['main']))

print('\n日级体检（按日聚合：日均/t/日数/日胜率/Wilson/近250/单年）：')
for k, v in sorted(res.items(), key=lambda kv: -((kv[1]['s4'][0] or {}).get('dmean') or -9)):
    cs = []
    for i in range(4):
        q = v['s4'][i]
        cs.append('—' if not q else '%+.2f/t%.1f/%d日/%.0f%%/wl%.0f/%s%s' % (
            q['dmean'], q['t'], q['nd'], q['dwr'], q['wl'],
            'NA' if q['r250'] is None else '%+.2f' % q['r250'],
            '/单年' if q['dom'] else ''))
    print('%-22s %s' % (k, ' | '.join(cs)))

json.dump({'res': res, 'mkt_lb': MKT_LB}, open(os.path.join(T, 'chan_buy.json'), 'w'), ensure_ascii=False, indent=1)
print('\n→ tools/chan_buy.json')
