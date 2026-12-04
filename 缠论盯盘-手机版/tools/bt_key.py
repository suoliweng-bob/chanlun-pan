# -*- coding: utf-8 -*-
"""排序键裁决：服务端「同池超额 alp」 vs 手机端「net / ATR% + 扣分」，谁是更优解。

背景：8.44.0 手机端把排序键换成 net/ATR%，服务端 pick.py 仍是 8.31.0 的同池超额 alp，
同一个晚上两边名次不一致。要统一，先把两个键放在同一份样本、同一套组合口径上比。

口径与 bt_score.py 一致：每交易日按键取前 N（N 由环境分收缩），结算 f[hold-1]-0.15。

三个键：
  K1 net        ：只有净期望
  K2 net/atr    ：手机端 8.44.0 口径（样本无 ATR%，用 mae 最大不利偏移代理，单位同为 %）
  K3 alp        ：服务端口径，alp = net − 同日同格均值（格 = d×t×b，即「同池超额」的定义）

都叠加同一份扣分（0.10×GateB），这样比的是「排序键」而不是「有没有扣分」。

用法：python3 bt_key.py [zigzag|strict]
"""
import numpy as np, json, os, re, io, sys
import tol  # 笔均差异的判定尺：差异 ≤1 个标准误视为持平，见 tol.py

T = os.path.dirname(os.path.abspath(__file__))
CAL = (sys.argv[1] if len(sys.argv) > 1 else 'zigzag').strip().lower()
SRC = 'nfq_samples.npz' if CAL == 'zigzag' else 'nfq_samples_strict.npz'
Z = np.load(os.path.join(T, SRC), allow_pickle=True)
d = Z['d'].astype(np.int64)
t = Z['t'].astype(np.int64)
b = Z['b'].astype(np.int64)
f = Z['f'].astype(np.float64)
sk = Z['sk'].astype(np.int64)
ATRM = np.load(os.path.join(T, 'cache', 'atr_pct.npz'))['atr']   # codes × 日 的入场前 ATR20%
vp = Z['vp'].astype(np.int64)
day = Z['day'].astype(np.int64)
ok = Z['ok'].astype(bool) if 'ok' in Z.files else (np.isfinite(f) & (f != 0))

CH = os.path.join(T, '..', 'src', 'com', 'doubao', 'chanlun')
src = io.open(os.path.join(CH, 'Data.java'), encoding='utf-8').read()
rows = re.findall(r'\{(-?\d+),\s*(-?\d+),\s*(-?\d+),\s*(-?\d+)\}', re.search(
    r'R250EXP\s*=\s*\{(.*?)\n    \};', src, re.S).group(1))
R250 = np.array([[int(x) for x in r] for r in rows], dtype=np.int64).reshape(3, 5, 4)

g = io.open(os.path.join(CH, 'GateB.java'), encoding='utf-8').read()
grows = re.findall(r'\{(-?\d+),\s*(-?\d+),\s*(-?\d+),\s*(-?\d+)\}', re.search(
    r'int\[\]\[\] R = \{(.*?)\n    \};', g, re.S).group(1))
GB = np.array([[int(x) for x in r] for r in grows], dtype=np.int64)
assert GB.shape == (24, 4), GB.shape
COST_ADJ = 0.18 - 0.15

hs = json.load(io.open(os.path.join(T, 'cache', 'hs300.json'), encoding='utf-8'))
hday = [x['day'] for x in hs]
hcl = np.array([x['close'] for x in hs], dtype=np.float64)
hmap = {}
for i, ds in enumerate(hday):
    if i < 60:
        continue
    hmap[int(ds.replace('-', ''))] = ((hcl[i] / hcl[i - 20] - 1) * 100, (hcl[i] / hcl[i - 60] - 1) * 100)
_key = np.array(sorted(hmap))
_m20 = np.array([hmap[int(k)][0] for k in _key])
_m60 = np.array([hmap[int(k)][1] for k in _key])


def best_hold(gi, bi):
    e = R250[gi, bi]
    return 2 if e[1] >= e[0] + 15 else 1


def env_and_st(days, vps):
    idx = np.searchsorted(_key, days)
    idx = np.clip(idx, 0, len(_key) - 1)
    m20, m60 = _m20[idx], _m60[idx]
    mk = np.where(m20 < -2.0, 1, np.where(m20 > 2.0, 2, -1))
    st = np.where((m20 > 3) & (m60 > 5), 0,
                  np.where((m20 < -3) & (m60 < -5), 1,
                           np.where(vps > 50, 3, 2)))
    stv = np.where(st == 0, 1, np.where(st == 3, 0, -2))
    return mk + stv, st


def gb_score(st, bi):
    out = np.zeros(len(st), dtype=np.float64)
    for s in range(4):
        for k in range(5):
            r = GB[s * 6 + k]
            tt = r[1] / 10.0
            sc = -2 if tt <= -1.5 else (-1 if tt < 0 else 0)
            out[(st == s) & (bi == k)] = sc
    return out


print('样本 %s：%d 笔' % (CAL, len(d)))

for gi_try in (0, 1):
    net = np.zeros(len(d))
    hold = np.zeros(len(d), dtype=np.int64)
    for bi in range(5):
        h = best_hold(gi_try, bi)
        msk = b == bi
        net[msk] = R250[gi_try, bi, h - 1] / 100.0 - COST_ADJ
        hold[msk] = h
    valid = ok[:, 3] & (net > 0)
    idx = np.where(valid)[0]
    ds = day[d[idx]]
    envv, stv = env_and_st(ds, vp[idx])
    gbs = gb_score(stv, b[idx])
    lim = np.where(envv >= 0, 8, np.where(envv >= -2, 6, np.where(envv >= -4, 4, 3)))

    # 同池超额：格 = d×t×b，当日同格均值
    cell = np.stack([d[idx], t[idx], b[idx]], axis=1)
    cf = cell[:, 0] * 100000 + cell[:, 1] * 1000 + cell[:, 2]
    order_c = np.argsort(cf)
    cf_s = cf[order_c]
    nv_s = net[idx][order_c]
    firstc = np.ones(len(cf_s), dtype=bool)
    firstc[1:] = cf_s[1:] != cf_s[:-1]
    sid = np.cumsum(firstc) - 1
    csum = np.bincount(sid, weights=nv_s)
    ccnt = np.bincount(sid)
    cmean = (csum / ccnt)[sid]
    alp = np.empty(len(idx))
    alp[order_c] = nv_s - cmean

    atrp = np.maximum(0.3, ATRM[sk[idx], d[idx]])
    has_atr = np.isfinite(atrp)
    print('  有 ATR 的样本 %d / %d' % (int(has_atr.sum()), len(idx)))
    K1 = net[idx] + 0.10 * gbs
    K2 = net[idx] / atrp + 0.10 * gbs
    K3 = alp + 0.10 * gbs
    keep = has_atr
    idx = idx[keep]; ds = ds[keep]; gbs = gbs[keep]; lim = lim[keep]
    K1, K2, K3 = K1[keep], K2[keep], K3[keep]

    print('\n=== 假设全部落在 %s 档（%d 笔有效）===' % ('AB'[gi_try], len(idx)))
    print('%-26s %7s %7s %11s %9s' % ('排序键', '总笔', '日均笔', '笔均%±SE', '命中>0占比%'))
    res = {}
    for name, sc in (('K1 net', K1), ('K2 net/ATR（手机端）', K2), ('K3 alp（服务端）', K3)):
        order = np.lexsort((-sc, ds))
        ks = ds[order]
        first = np.ones(len(order), dtype=bool)
        first[1:] = ks[1:] != ks[:-1]
        start = np.where(first)[0]
        start_rep = np.repeat(start, np.diff(np.append(start, len(order))))
        rank = np.arange(len(order)) - start_rep
        sel = order[rank < lim[order]]
        r = f[idx[sel], hold[idx[sel]] - 1] - 0.15
        nd = len(np.unique(ds))
        win = float((r > 0).mean() * 100)
        # SE 是判定「改造有没有把效果变差」的尺子：不看绝对 pp，看差了几个标准误
        se = float(r.std(ddof=1)) / max(1, len(r)) ** 0.5
        res[name] = (r.mean(), len(sel) / max(1, nd), se)
        print('%-26s %7d %7.2f %+9.3f±%.3f %9.1f'
              % (name, len(sel), len(sel) / max(1, nd), r.mean(), se, win))

    # 两键的重合度：同一交易日选出的票有多少是同一批
    def sel_set(sc):
        order = np.lexsort((-sc, ds))
        ks = ds[order]
        first = np.ones(len(order), dtype=bool)
        first[1:] = ks[1:] != ks[:-1]
        start = np.where(first)[0]
        start_rep = np.repeat(start, np.diff(np.append(start, len(order))))
        rank = np.arange(len(order)) - start_rep
        return set(order[rank < lim[order]].tolist())

    a2, a3 = sel_set(K2), sel_set(K3)
    ov = len(a2 & a3) / max(1, len(a2))
    print('两端口径同挑：K2∩K3 = %.1f%%（今天手机端选的 %d 只里，服务端也选 %d 只）'
          % (ov * 100, len(a2), len(a2 & a3)))
    # 结论用标准误判，不用固定 pp 红线：0.05pp 这种绝对阈值会随样本量失效
    base = 'K2 net/ATR（手机端）'
    m0, _, s0 = res[base]
    for k in ('K3 alp（服务端）', 'K1 net'):
        m1, _, s1 = res[k]
        print(tol.line(base, k, m0, s0, m1, s1))
