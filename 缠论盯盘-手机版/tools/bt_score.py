# -*- coding: utf-8 -*-
"""8.45.0 扣分制验收：态×档从「拦」改成「扣分」后，每日组合笔均是升是降。

对比两组（都是 8.44.0 之后的口径，即 net>0 全放开、环境分只收缩名额）：

  A 8.44.0：risk = net，态档命中仍按「降观察」处理（等于该票不进名单）
  B 8.45.0：risk = net + 0.10 × gbScore（0/-1/-2），态档不再剔票，只压名次

组合口径与 bt_envtop.py 一致：每交易日取前 N（N 由环境分收缩），结算 f[hold-1]-0.15。

局限同 bt_envtop：无 ATR%，用 net 代替 net/ATR%；环境分只复刻市场档+状态两维；gi 仍只能假设。

用法：python3 bt_score.py [zigzag|strict]
"""
import numpy as np, json, os, re, io, sys

T = os.path.dirname(os.path.abspath(__file__))
ACT_ON = {'zigzag': 0.30, 'strict': 0.50}
CAL = (sys.argv[1] if len(sys.argv) > 1 else 'zigzag').strip().lower()
W_GB = float(sys.argv[2]) if len(sys.argv) > 2 else 0.10
SRC = 'nfq_samples.npz' if CAL == 'zigzag' else 'nfq_samples_strict.npz'
Z = np.load(os.path.join(T, SRC), allow_pickle=True)
d = Z['d'].astype(np.int64)
b = Z['b'].astype(np.int64)
f = Z['f'].astype(np.float64)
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
GB = np.array([[int(x) for x in r] for r in grows], dtype=np.int64)      # [st*6+b][4]
assert GB.shape == (24, 4), GB.shape
COST_ADJ = 0.18 - 0.15


def best_hold(gi, bi):
    e = R250[gi, bi]
    return 2 if e[1] >= e[0] + 15 else 1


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


def env_and_st(days, vps):
    """返回 (环境分, 状态码 0主升/1主跌/2低波/3高波)"""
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
            t = r[1] / 10.0
            sc = -2 if t <= -1.5 else (-1 if t < 0 else 0)
            msk = (st == s) & (bi == k)
            out[msk] = sc
    return out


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
    print('\n=== 假设全部落在 %s 档 ===' % 'AB'[gi_try])
    print('%-22s %7s %7s %9s %8s' % ('方案', '总笔', '日均笔', '笔均%', '扣分命中'))
    for name, score, drop in (('A 8.44.0（态档剔票）', net[idx].copy(), True),
                              ('B 8.45.0（态档扣分 w=%.2f）' % W_GB, net[idx] + W_GB * gbs, False)):
        sel_mask = np.ones(len(idx), dtype=bool)
        if drop:
            sel_mask = gbs == 0
        key = ds
        sc = score
        pos = np.where(sel_mask)[0]
        order = pos[np.lexsort((-sc[pos], key[pos]))]
        ks = key[order]
        first = np.ones(len(order), dtype=bool)
        first[1:] = ks[1:] != ks[:-1]
        start = np.where(first)[0]
        start_rep = np.repeat(start, np.diff(np.append(start, len(order))))
        rank = np.arange(len(order)) - start_rep
        sel = order[rank < lim[order]]
        r = f[idx[sel], hold[idx[sel]] - 1] - 0.15
        nd = len(np.unique(key[order]))
        print('%-22s %7d %7.2f %+9.2f %8d' % (name, len(sel), len(sel) / max(1, nd), r.mean(), int((gbs < 0).sum())))
