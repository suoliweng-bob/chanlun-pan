# -*- coding: utf-8 -*-
"""战法库「每格怎么定」五方案对照回测（8.43.0 评估用，不改产线）。

问题：3 个市场档 × 5 个加分档 = 15 个格，每格「跟哪条战法、持几天、做不做」。

  A   现状：每格取 0.5×全历史笔均 + 0.5×近一年笔均 最高（同分取 n 大），15 格全填满
  B   收缩：同上，但两端先按样本量向全局均值收缩 (n*x+K*prior)/(n+K)，15 格全填满
  P1  A 的选条 + 该格（精确加分档）笔均过 0.30% 才做
  P2  15 格全填满，但持有期换成该格 4 个持有期里笔均最高的那个
  C   P1 的阈值 + P2 的持有期（完全不看战法条）

方法：严格 walk-forward。前 70% 交易日里只做「选择」（选条 / 定持有期 / 定阈值），
后 30% 交易日里只做「结算」，评估段的数据一次都不许参与决策。
口径与 tactic.py 一致：收盘买、扣 0.15% 双边、市场档用沪深300 20 日动量 ±2%。

用法：python3 bt_tacpick.py
"""
import numpy as np, json, os, sys

T = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
GROUPS = [(0, 0), (1, 1), (2, 2), (3, 3), (4, 4), (2, 3), (3, 4), (0, 1)]
ACT = 0.30          # 与 PickLocal.actOn 同值（%）
K_SHRINK = 150.0

# 口径：zigzag（主笔，默认）| strict（严格笔）。两套样本分开跑，不许互相填充。
CAL = (sys.argv[1] if len(sys.argv) > 1 else 'zigzag').strip().lower()
SRC = 'nfq_samples.npz' if CAL == 'zigzag' else 'nfq_samples_strict.npz'
z = np.load(os.path.join(T, SRC), allow_pickle=True)
d = z['d'].astype(np.int64)
b = z['b'].astype(np.int64)
f = z['f'].astype(np.float64)
# ok：主口径样本自带 (N,4) 有效标记；严格笔样本没有该字段，用「f 非零且有限」等价判定
# （strict 的 f 里无效位写 0，共 34 万个，占比 1.7%；不能拿 r 当有效标记，r 是涨跌标记）
ok = (z['ok'].astype(bool) if 'ok' in z.files
      else (np.isfinite(f) & (f != 0)))
day = z['day'].astype(np.int64)
ND = len(day)
N = len(d)
net = f - COST
fin = np.isfinite(net)
yr = day // 10000

js = json.load(open(os.path.join(T, 'cache', 'hs300.json')))
mm = {int(x['day'].replace('-', '')): float(x['close']) for x in js}
c = np.array([mm.get(int(x), np.nan) for x in day])
m20 = np.full(ND, np.nan)
for i in range(20, ND):
    if np.isfinite(c[i]) and np.isfinite(c[i - 20]) and c[i - 20] > 0:
        m20[i] = c[i] / c[i - 20] - 1
ms = np.where(m20 < -0.02, 0, np.where(m20 > 0.02, 2, 1))
msa = ms[d]

di = np.unique(d[fin[:, 3]])
CUT = int(np.quantile(di, 0.70))
CUT_D = int(day[CUT])
print('样本 %d 条 / %d 交易日 / 切分点 day=%d（训练 %d 天，评估 %d 天）'
      % (N, ND, CUT_D, int((di < CUT).sum()), int((di >= CUT).sum())))

_CACHE = {}


def mask_cell(mi, lo, hi, k, seg):
    m = (msa == mi) & (b >= lo) & (b <= hi) & ok[:, k - 1] & fin[:, k - 1]
    if seg == 'tr':
        m &= (d < CUT)
    elif seg == 'te':
        m &= (d >= CUT)
    return m


def stats(mi, lo, hi, k, seg):
    key = (mi, lo, hi, k, seg)
    if key in _CACHE:
        return _CACHE[key]
    m = mask_cell(mi, lo, hi, k, seg)
    n = int(m.sum())
    if n == 0:
        _CACHE[key] = (0, 0.0, 0.0, 0)
        return _CACHE[key]
    x = net[m, k - 1]
    avg = float(x.mean())
    lim = (CUT if seg == 'tr' else (di[-1] + 1)) - 250
    m1 = m & (d >= lim)
    n1 = int(m1.sum())
    a1 = float(net[m1, k - 1].mean()) if n1 > 0 else 0.0
    _CACHE[key] = (n, avg, a1, n1)
    return _CACHE[key]


def prior(seg):
    if seg == 'tr':
        m = (d < CUT) & fin[:, 0]
    elif seg == 'te':
        m = (d >= CUT) & fin[:, 0]
    else:
        m = fin[:, 0].copy()
    return float(net[m, 0].mean())


def cands(mi, v, seg):
    out = []
    for lo, hi in GROUPS:
        if not (lo <= v <= hi):
            continue
        for k in range(1, 5):
            n, avg, a1, n1 = stats(mi, lo, hi, k, seg)
            if n < 200:
                continue
            out.append(dict(lo=lo, hi=hi, k=k, n=n, avg=avg, a1=a1, n1=n1))
    return out


def decide(mode, seg, act=ACT):
    pr = prior(seg)
    table = {}
    for mi in range(3):
        for v in range(5):
            cs = cands(mi, v, seg)
            if not cs:
                table[(mi, v)] = None
                continue
            if mode in ('P2', 'C'):
                k = max(cs, key=lambda r: (r['avg'], r['n']))['k']
            elif mode == 'B':
                def sc(r):
                    sa = (r['n'] * r['avg'] + K_SHRINK * pr) / (r['n'] + K_SHRINK)
                    s1 = (r['n1'] * r['a1'] + K_SHRINK * pr) / (r['n1'] + K_SHRINK)
                    return (0.5 * sa + 0.5 * s1, r['n'])
                k = max(cs, key=sc)['k']
            else:
                k = max(cs, key=lambda r: (0.5 * r['avg'] + 0.5 * r['a1'], r['n']))['k']
            if mode in ('P1', 'C'):
                _, a2, _, _ = stats(mi, v, v, k, seg)
                if a2 < act:
                    k = None
            table[(mi, v)] = k
    return table


def settle(table, seg):
    sel = np.zeros(N, bool)
    hv = np.zeros(N, np.int64)
    for (mi, v), k in table.items():
        if k is None:
            continue
        m = (msa == mi) & (b == v)
        if seg == 'tr':
            m &= (d < CUT)
        elif seg == 'te':
            m &= (d >= CUT)
        m &= ok[:, k - 1] & fin[:, k - 1]
        sel |= m
        hv[m] = k
    if not sel.any():
        return dict(n=0, avg=0, t=0, a1=0, py=0, slots=0)
    dd = d[sel]
    rr = net[np.where(sel)[0], hv[sel] - 1]
    u = np.unique(dd)
    dm = np.array([rr[dd == x].mean() for x in u])
    t = float(dm.mean() / (dm.std(ddof=1) / np.sqrt(len(dm)))) if len(dm) > 2 else 0.0
    lim = (CUT if seg == 'tr' else (di[-1] + 1)) - 250
    s1 = sel & (d >= lim)
    a1 = float(net[s1, hv[s1] - 1].mean()) if s1.any() else 0.0
    yy = yr[d[sel]]
    py = float(len(rr) / len(np.unique(yy))) if len(np.unique(yy)) else 0
    return dict(n=int(sel.sum()), avg=float(rr.mean()), t=t, a1=a1, py=py,
                slots=sum(1 for x in table.values() if x is not None))


MODES = [('A', 'A  全填满 + 条持有期（现状）'),
         ('B', 'B  全填满 + 收缩评分'),
         ('P1', 'P1 加阈值 + 条持有期'),
         ('P2', 'P2 全填满 + 格最优持有期'),
         ('C', 'C  加阈值 + 格最优持有期')]


def line(name, r):
    print('%-30s n=%-7d 笔均=%+.2f%% 日级t=%+.2f 近一年=%+.2f%% 信号/年=%.0f 有主格=%d'
          % (name, r['n'], r['avg'], r['t'], r['a1'], r['py'], r['slots']))


print('\n=== 一、全样本（选择也用全样本，只能看形状）===')
for mode, name in MODES:
    line(name, settle(decide(mode, 'all'), 'all'))

print('\n=== 二、训练段：只用前 70% 交易日选择并结算（选择器的自评）===')
for mode, name in MODES:
    line(name, settle(decide(mode, 'tr'), 'tr'))

print('\n=== 三、评估段：训练段决定、后 30% 结算（唯一能比优劣的一段）===')
for mode, name in MODES:
    line(name, settle(decide(mode, 'tr'), 'te'))

print('\n=== 四、两因素分解（训练段决定，评估段结算）===')
print('  ① 15 格是否必须填满 → 加「该格笔均 >= %.2f%%」阈值' % ACT)
print('  ② 持有期跟战法条 → 换成该格最优持有期')
for mode, name in [('A', '全填满 + 条持有期'), ('P1', '加阈值 + 条持有期'),
                   ('P2', '全填满 + 格最优'), ('C', '加阈值 + 格最优')]:
    line(name, settle(decide(mode, 'tr'), 'te'))

print('\n=== 五、训练段做出的格子选择（评估段照此执行）===')
for mode, name in MODES:
    tb = decide(mode, 'tr')
    s = ' '.join('%s%d:%s' % (['跌', '平', '涨'][mi], v, ('T%d' % tb[(mi, v)]) if tb[(mi, v)] else '不做')
                 for mi in range(3) for v in range(5))
    print('%-4s %s' % (mode, s))

print('\n=== 六、证据线敏感性（P1 机制，训练段定、评估段结算）===')
for act in (0.10, 0.20, 0.30, 0.40, 0.50, 0.60):
    line('阈值 %.2f%%' % act, settle(decide('P1', 'tr', act), 'te'))
