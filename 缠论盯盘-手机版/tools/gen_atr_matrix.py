# -*- coding: utf-8 -*-
"""把入场前 ATR20% 打成本地矩阵，供排序键回测用。

来源 cache/bars_nfq/{code}.json（后复权，[date, open, high, low, close, vol]），
与样本的 d（=day 数组下标）逐行对齐。ATR 只用当日及之前数据，无前视。
输出 cache/atr_pct.npz：codes(5189) × 1431 的 float32，缺数据填 nan。
"""
import numpy as np, json, os, io, sys

T = os.path.dirname(os.path.abspath(__file__))
C = os.path.join(T, 'cache')
Z = np.load(os.path.join(T, 'nfq_samples.npz'), allow_pickle=True)
codes = [str(x) for x in Z['codes']]
nd = len(Z['day'])
print('codes %d / 日数 %d' % (len(codes), nd))

out = np.full((len(codes), nd), np.nan, dtype=np.float32)
miss = 0
for i, code in enumerate(codes):
    p = os.path.join(C, 'bars_nfq', code + '.json')
    if not os.path.exists(p):
        miss += 1
        continue
    try:
        rows = json.load(io.open(p, encoding='utf-8'))
    except Exception:
        miss += 1
        continue
    n = min(len(rows), nd)
    h = np.array([r[2] for r in rows[:n]], dtype=np.float64)
    lo = np.array([r[3] for r in rows[:n]], dtype=np.float64)
    cl = np.array([r[4] for r in rows[:n]], dtype=np.float64)
    pc = np.concatenate([[cl[0]], cl[:-1]])
    tr = np.maximum(h - lo, np.maximum(np.abs(h - pc), np.abs(lo - pc)))
    # 20 日均值：用累积和，前 19 天置 nan
    cs = np.cumsum(np.concatenate([[0.0], tr]))
    atr = np.full(n, np.nan)
    if n >= 20:
        atr[19:] = (cs[20:] - cs[:-20]) / 20.0
    with np.errstate(invalid='ignore', divide='ignore'):
        out[i, :n] = (atr / cl * 100).astype(np.float32)
    if (i + 1) % 1000 == 0:
        print('  %d/%d' % (i + 1, len(codes)), flush=True)

np.savez_compressed(os.path.join(C, 'atr_pct.npz'), codes=np.array(codes), atr=out)
ok = np.isfinite(out)
print('完成：缺失代码 %d 只；有效格 %d（%.1f%%），中位 %.2f%%'
      % (miss, int(ok.sum()), ok.mean() * 100, float(np.nanmedian(out))))
