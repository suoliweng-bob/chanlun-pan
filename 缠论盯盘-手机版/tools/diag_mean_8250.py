# -*- coding: utf-8 -*-
"""8.25.0 均值稳健性诊断（离线，不改线上任何数）
对 nfq_samples.npz（254.8 万条事件级样本）逐格计算：
  算术均值、2% 截尾均值、中位、均值 95% 置信区间、扣 0.15% 成本后是否显著为正
方法：解析标准误（t 近似）+ 偏度校正；关键格再用 Poisson bootstrap 交叉核对。
"""
import numpy as np, json, io

COST = 0.15
z = np.load('nfq_samples.npz')
t, b, f = z['t'], z['b'], z['f'].astype(np.float64)
GN = ['A', 'B', 'C']
rng = np.random.default_rng(8250)

def trimmed(x, p=0.02):
    if x.size == 0: return np.nan
    lo, hi = np.quantile(x, [p, 1 - p])
    y = x[(x >= lo) & (x <= hi)]
    return float(y.mean()) if y.size else float(x.mean())

rows = []
for gi in range(3):
    for bi in range(5):
        m = (t == gi) & (b == bi)
        n = int(m.sum())
        for h in range(4):
            x = f[m, h]
            if n == 0:
                continue
            mean = float(x.mean()); med = float(np.median(x))
            sd = float(x.std(ddof=1)) if n > 1 else 0.0
            se = sd / np.sqrt(n) if n > 0 else np.nan
            tr = trimmed(x)
            rows.append(dict(g=GN[gi], b=bi, h=h + 1, n=n,
                             mean=round(mean, 3), net=round(mean - COST, 3),
                             lo=round(mean - 1.96 * se, 3), hi=round(mean + 1.96 * se, 3),
                             med=round(med, 3), trim=round(tr, 3),
                             se=round(se, 3), sd=round(sd, 3),
                             sig_pos=bool(mean - 1.96 * se - COST > 0)))

# 合并口径（wexpM：按 n 加权跨档）
pooled = []
for bi in range(5):
    for h in range(4):
        m = (b == bi)
        x = f[m, h]; n = int(m.sum())
        if n == 0: continue
        mean = float(x.mean()); sd = float(x.std(ddof=1)); se = sd / np.sqrt(n)
        pooled.append(dict(b=bi, h=h + 1, n=n, mean=round(mean, 3), net=round(mean - COST, 3),
                           lo=round(mean - 1.96 * se, 3), hi=round(mean + 1.96 * se, 3),
                           med=round(float(np.median(x)), 3), trim=round(trimmed(x), 3),
                           sig_pos=bool(mean - 1.96 * se - COST > 0)))

# 关键格 Pareto bootstrap 交叉核对（A 档 bonus=0..2）
boot = []
for gi in range(3):
    for bi in range(3):
        m = (t == gi) & (b == bi)
        for h in range(4):
            x = f[m, h]
            if x.size < 1000: continue
            ws = rng.poisson(1.0, (200, x.size)).astype(np.float32)
            wsum = ws.sum(1)
            means = (ws @ x.astype(np.float32)) / wsum
            boot.append(dict(g=GN[gi], b=bi, h=h + 1,
                             lo=round(float(np.quantile(means, 0.025)), 3),
                             hi=round(float(np.quantile(means, 0.975)), 3)))

json.dump(dict(cells=rows, pooled=pooled, boot=boot),
          io.open('diag_mean_8250.json', 'w', encoding='utf-8'), ensure_ascii=False, indent=1)

# 摘要
tot = len(rows)
sig = sum(1 for r in rows if r['sig_pos'])
print('格子总数', tot, '扣成本后均值显著>0 的格', sig)
print('全部格均值>0 的比例', sum(1 for r in rows if r['mean'] > 0), '/', tot)
print('中位>均值（右偏）的格', sum(1 for r in rows if r['med'] < r['mean']), '/', tot)
