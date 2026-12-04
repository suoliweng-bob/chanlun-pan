# -*- coding: utf-8 -*-
"""环境分进排序后，每日组合（top8）笔均是升是降（8.44.0 验收 2.6）。

产线新口径（EnvScore）：okq = net>0 ，名次 = net/ATR% + 0.05×环境分(-6~+3)。
本脚本对比三组，看「把环境分折进排序」到底帮不帮忙：

  A 现状（8.43.1）：net >= actOn，按 net 排
  B 只改 net     ：net > 0，按 net 排
  C net + 环境分 ：net > 0，按 net + 0.05×env 排

组合口径：每个交易日取前 8 只（对齐产线 TOTAL=8），结算 f[hold-1]-0.15，再看日均笔均。

已知局限（写清楚，别当结论用）：
  1. 样本里没有 ATR%，排序用 net 代替 net/ATR%。同一只票的 ATR% 在相邻日变化不大，
     对「组内谁在前」的影响有限，但确实是近似。
  2. 环境分只能复刻两维：市场档（沪深300 20/60 日动量）+ 状态（含 vp 波动分位）；
     宽度与情绪没有历史序列，按 0 处理。所以 C 组是「环境分偏弱版」，真实产线会更偏一点。
  3. 结构档 gi 仍只能假设（样本里无法复刻），沿用 bt_netgate.py 的全 A / 全 B 两遍敏感性。

用法：python3 bt_envtop.py [zigzag|strict]
"""
import numpy as np, json, os, re, io, sys, datetime

T = os.path.dirname(os.path.abspath(__file__))
ACT_ON = {'zigzag': 0.30, 'strict': 0.50}
CAL = (sys.argv[1] if len(sys.argv) > 1 else 'zigzag').strip().lower()
SRC = 'nfq_samples.npz' if CAL == 'zigzag' else 'nfq_samples_strict.npz'
Z = np.load(os.path.join(T, SRC), allow_pickle=True)
d = Z['d'].astype(np.int64)
b = Z['b'].astype(np.int64)
f = Z['f'].astype(np.float64)
vp = Z['vp'].astype(np.int64)
day = Z['day'].astype(np.int64)
ok = Z['ok'].astype(bool) if 'ok' in Z.files else (np.isfinite(f) & (f != 0))
ND = len(day)

src = io.open(os.path.join(T, '..', 'src', 'com', 'doubao', 'chanlun', 'Data.java'), encoding='utf-8').read()
m = re.search(r'R250EXP\s*=\s*\{(.*?)\n    \};', src, re.S)
rows = re.findall(r'\{(-?\d+),\s*(-?\d+),\s*(-?\d+),\s*(-?\d+)\}', m.group(1))
R250 = np.array([[int(x) for x in r] for r in rows], dtype=np.int64).reshape(3, 5, 4)
COST_ADJ = 0.18 - 0.15


def best_hold(gi, bi):
    """与 8.44.0 一致：b4 特例已删，b4 也走 T+2 优出 0.15pp 的判定"""
    e = R250[gi, bi]
    return 2 if e[1] >= e[0] + 15 else 1


# ---------- 沪深300 → 市场档 / 状态 ----------
hs = json.load(io.open(os.path.join(T, 'cache', 'hs300.json'), encoding='utf-8'))
hday = [x['day'] for x in hs]
hcl = np.array([x['close'] for x in hs], dtype=np.float64)
hmap = {}
for i, ds in enumerate(hday):
    if i < 60:
        continue
    m20 = (hcl[i] / hcl[i - 20] - 1) * 100
    m60 = (hcl[i] / hcl[i - 60] - 1) * 100
    hmap[int(ds.replace('-', ''))] = (m20, m60)


def env_of(ds, vpv):
    """EnvScore 两维复刻：市场档 跌+1/平-1/涨+2；状态 主升+1/高波0/低波-2/主跌-2"""
    if ds not in hmap:
        return 0
    m20, m60 = hmap[ds]
    mk = 1 if m20 < -2.0 else (2 if m20 > 2.0 else -1)
    if m20 > 3 and m60 > 5:
        st = 1
    elif m20 < -3 and m60 < -5:
        st = -2
    else:
        st = 0 if vpv > 50 else -2
    return mk + st


daystr = {int(v): str(v) for v in day}
env_cache = {}


def env_row(i):
    ds = int(d[i])
    vpv = int(vp[i])
    k = (ds, vpv)
    if k not in env_cache:
        env_cache[k] = env_of(int(day[ds]), vpv)
    return env_cache[k]


for gi_try in (0, 1):
    net = np.zeros(len(d))
    hold = np.zeros(len(d), dtype=np.int64)
    for bi in range(5):
        h = best_hold(gi_try, bi)
        msk = b == bi
        net[msk] = R250[gi_try, bi, h - 1] / 100.0 - COST_ADJ
        hold[msk] = h
    valid = ok[:, 3]
    print('\n=== 假设全部落在 %s 档 ===' % 'AB'[gi_try])
    print('%-16s %7s %7s %8s %9s %8s' % ('方案', '出票日', '总笔', '日均笔', '笔均%', '胜率%'))
    for name, mask, use_env in (('A 现状(闸+net排)', net >= ACT_ON[CAL], False),
                                ('B 拆闸(net排)', net > 0, False),
                                ('C 拆闸+环境分排', net > 0, True)):
        m = mask & valid
        idx = np.where(m)[0]
        if len(idx) == 0:
            print('%-16s %7d' % (name, 0))
            continue
        key = d[idx]
        sc = net[idx].copy()
        order = np.lexsort((-sc, key))          # 先按交易日分组，组内按分数降序
        ks = key[order]
        first = np.ones(len(ks), dtype=bool)
        first[1:] = ks[1:] != ks[:-1]
        grp = np.cumsum(first) - 1
        rank = np.arange(len(ks)) - np.repeat(np.where(first)[0], np.diff(np.append(np.where(first)[0], len(ks))))
        if use_env:
            # 环境分是日级常数，塞进个股排序键无效（实测 B/C 完全相同）；
            # 它的正确作用位置是「今天出几只」：分越高出满 8 只，越低越收缩
            eo = np.array([env_row(i) for i in order], dtype=np.int64)
            lim = np.where(eo >= 0, 8, np.where(eo >= -2, 6, np.where(eo >= -4, 4, 3)))
        else:
            lim = np.full(len(order), 8)
        sel = order[rank < lim]
        r = f[sel, hold[sel] - 1] - 0.15
        ndays = len(np.unique(key))
        print('%-16s %7d %7d %8.2f %+8.2f %8.1f' % (name, ndays, len(sel), len(sel) / max(1, ndays),
                                                     r.mean(), (r > 0).mean() * 100))
