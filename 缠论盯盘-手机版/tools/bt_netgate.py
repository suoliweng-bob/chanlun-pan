# -*- coding: utf-8 -*-
"""净期望「闸 → 排序主键」的影响评估（8.44.0 前置，不改产线）。

问题：PickLocal 现在的入选条件是 net >= actOn()（严格笔 0.50 / 6% 口径 0.30）。
把这条闸拆掉、只留 net > 0 的底线，会让更多票进名单——必须确认组合笔均不退。

做法：不做仿真，直接对着真实样本算。
每条样本按产线同一套规则映射出 net：
    gi = 结构档 A/B/C（样本里用 b5/ind 无法复刻，这里用「全 A 档」与「全 B 档」两遍做敏感性）
    bi = 加分档 b
    net = R250EXP[gi][bi][bhold-1] / 100 - (costPct - 0.15)
    bhold = bestHold(gi,bi)（8.40.15 口径：T+2 优出 0.15pp 才延）
然后对三个方案分别筛选并结算真实 f-Cost：

  A 现状：net >= 0.30 且 net > 0（后者恒真）
  B 拆闸：net > 0
  C 底线 0.05：net > 0.05

结算用样本自带的 f（T+1..T+4 实际涨幅，已扣 0.15%），按 bhold 取窗口。

用法：python3 bt_netgate.py [zigzag|strict]
"""
import numpy as np, json, os, re, io, sys

T = os.path.dirname(os.path.abspath(__file__))
ACT_ON = {'zigzag': 0.30, 'strict': 0.50}
CAL = (sys.argv[1] if len(sys.argv) > 1 else 'zigzag').strip().lower()
SRC = 'nfq_samples.npz' if CAL == 'zigzag' else 'nfq_samples_strict.npz'
Z = np.load(os.path.join(T, SRC), allow_pickle=True)
d = Z['d'].astype(np.int64)
b = Z['b'].astype(np.int64)
f = Z['f'].astype(np.float64)
day = Z['day'].astype(np.int64)
ND = len(day)
if 'ok' in Z.files:
    ok = Z['ok'].astype(bool)
else:
    ok = np.isfinite(f) & (f != 0)

# ---------- 从 Data.java 抠出 R250EXP ----------
src = io.open(os.path.join(T, '..', 'src', 'com', 'doubao', 'chanlun', 'Data.java'), encoding='utf-8').read()
m = re.search(r'R250EXP\s*=\s*\{(.*?)\n    \};', src, re.S)
if not m:
    raise SystemExit('没找到 R250EXP 常量')
body = m.group(1)
# 每个 // A 档 段落是一个 gi，每段 5 行 × 4 个整数
rows = re.findall(r'\{(-?\d+),\s*(-?\d+),\s*(-?\d+),\s*(-?\d+)\}', body)
tbl = np.array([[int(x) for x in r] for r in rows], dtype=np.int64)
assert tbl.shape == (15, 4), tbl.shape
R250 = tbl.reshape(3, 5, 4)          # [结构档][加分档][窗口]
print('R250EXP 解析', R250.shape, '| 口径', CAL, '| actOn', ACT_ON[CAL])


def best_hold(gi, bi):
    if bi >= 4:
        return 1
    e = R250[gi, bi]
    return 2 if e[1] >= e[0] + 15 else 1


# 成本档：样本里没有成交额，用中位档 0.18（2~5 亿）做保守假设，对三方案一致，不影响相对比较
COST_ADJ = 0.18 - 0.15

def net_of(gi, bi):
    h = best_hold(gi, bi)
    return R250[gi, bi, h - 1] / 100.0 - COST_ADJ, h


for gi_try in (0, 1):
    net = np.zeros(len(d))
    hold = np.zeros(len(d), dtype=np.int64)
    for bi in range(5):
        v, h = net_of(gi_try, bi)
        msk = b == bi
        net[msk] = v
        hold[msk] = h
    print('\n=== 假设全部落在 %s 档（敏感性检查）===' % 'AB'[gi_try])
    print('%-14s %8s %8s %9s %9s' % ('方案', '笔数', '笔均%', '胜率%', '占全样本'))
    tot = int(ok[:, 3].sum())
    for name, mask in (('A 现状 >=%.2f' % ACT_ON[CAL], net >= ACT_ON[CAL]),
                       ('B 拆闸 >0', net > 0),
                       ('C 底线 >0.05', net > 0.05)):
        m = mask & ok[:, 3]
        idx = np.where(m)[0]
        if len(idx) == 0:
            print('%-14s %8d' % (name, 0)); continue
        r = f[idx, hold[idx] - 1] - 0.15
        print('%-14s %8d %+8.2f %8.1f %8.1f%%' % (name, len(idx), r.mean(), (r > 0).mean() * 100, len(idx) * 100.0 / tot))
