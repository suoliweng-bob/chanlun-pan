# -*- coding: utf-8 -*-
"""买点挂单带宽度实测：次日挂 P*(1-d) 能不能接到、接到后赚多少。

样本口径：nfq_samples 全部入场点（当日收盘站上加位那一刻），price=当日收盘。
次日限价单：挂 P*(1-d)。次日最低价 <= 挂单价 即成交，成交价 = min(次日开盘, 挂单价)。
卖出：T+1..T+4 当日收盘。成本 0.15%。
只打印，不改任何线上文件。
"""
import numpy as np
import os
import json

T = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
BARS = os.path.join(T, 'cache', 'bars_nfq')

z = np.load(os.path.join(T, 'nfq_samples.npz'), allow_pickle=True)
d = z['d'].astype(np.int64)
sk = z['sk'].astype(np.int64)
DATECODE = z['day'].astype(np.int64)   # 日期表（索引 = d）
day = DATECODE[d]                      # 每行样本的真实日期
b = z['b'].astype(np.int64)
f = z['f'].astype(np.float64)
oo = z['oo'].astype(np.float64)
codes = [str(c) for c in z['codes']]
N = len(d)

# 排序分组，避免 O(n*stocks)
order = np.argsort(sk, kind='stable')
sk_s = sk[order]
bounds = np.searchsorted(sk_s, np.arange(len(codes) + 1))

lo_pct = np.full(N, np.nan)   # 次日最低价 / 当日收盘 - 1 (%)
op_pct = np.full(N, np.nan)   # 次日开盘价 / 当日收盘 - 1 (%)

miss_file = 0
for si in range(len(codes)):
    lo, hi = bounds[si], bounds[si + 1]
    if hi <= lo:
        continue
    rows = order[lo:hi]
    code = codes[si]
    fp = os.path.join(BARS, code + '.json')
    if not os.path.exists(fp):
        miss_file += 1
        continue
    try:
        bars = json.load(open(fp))
    except Exception:
        miss_file += 1
        continue
    idx = {}
    for k, r in enumerate(bars):
        idx[int(r[0])] = k
    days = day[rows]
    for m in range(len(rows)):
        j = idx.get(int(days[m]))
        if j is None or j + 1 >= len(bars):
            continue
        nx = bars[j + 1]
        cur = bars[j]
        p = float(cur[4])
        if p <= 0:
            continue
        irow = rows[m]
        op_pct[irow] = (float(nx[1]) / p - 1) * 100
        lo_pct[irow] = (float(nx[3]) / p - 1) * 100

ok = np.isfinite(lo_pct) & np.isfinite(op_pct) & np.isfinite(f[:, 3])
print('样本 %d，有次日K线 %d（%.1f%%），缺文件 %d 只' % (N, ok.sum(), ok.sum() / N * 100, miss_file))

DS = [0.0, 0.5, 1.0, 1.5, 2.0, 3.0, 5.0]
KS = [0, 1, 2, 3]  # f 列 → T+1..T+4


def run(mask, label):
    print('\n== %s（n=%d）==' % (label, int(mask.sum())))
    base = mask & ok
    n0 = base.sum()
    if n0 < 300:
        print('  样本不足')
        return []
    out = []
    print('%-9s %7s %7s %7s %7s %7s %7s' % ('挂单', '成交率', 'T+1', 'T+2', 'T+3', 'T+4', 'T+2日均'))
    for dd in DS:
        fill = base & (lo_pct <= -dd)
        rate = fill.sum() / n0 * 100
        if fill.sum() < 50:
            print('%-9s %6.1f%%  —' % ('%+.1f%%' % -dd, rate))
            continue
        entry = np.minimum(op_pct[fill], -dd)          # 成交价相对 P
        vals = []
        for k in KS:
            sell = f[fill, k]                            # 卖出价相对 P (%)
            net = ((1 + sell / 100) / (1 + entry / 100) - 1) * 100 - COST
            vals.append(float(net.mean()))
        perday = vals[1] / 2
        print('%-9s %6.1f%% %+7.2f %+7.2f %+7.2f %+7.2f %+7.3f' %
              ('%+.1f%%' % -dd, rate, vals[0], vals[1], vals[2], vals[3], perday))
        out.append(dict(hang=-dd, rate=round(float(rate), 1), n=int(fill.sum()),
                        t1=round(vals[0], 2), t2=round(vals[1], 2),
                        t3=round(vals[2], 2), t4=round(vals[3], 2),
                        perday_t2=round(perday, 3)))
    # 无脑次日开盘买（基准）
    vals = []
    for k in KS:
        net = ((1 + f[base, k] / 100) / (1 + op_pct[base] / 100) - 1) * 100 - COST
        vals.append(float(net.mean()))
    print('%-9s %6.1f%% %+7.2f %+7.2f %+7.2f %+7.2f %+7.3f' %
          ('开盘就买', 100.0, vals[0], vals[1], vals[2], vals[3], vals[1] / 2))
    out.append(dict(hang='open', rate=100.0, n=int(n0),
                    t1=round(vals[0], 2), t2=round(vals[1], 2),
                    t3=round(vals[2], 2), t4=round(vals[3], 2),
                    perday_t2=round(vals[1] / 2, 3)))
    return out


res = {}
res['all'] = run(np.ones(N, bool), '全部入场点')
for bi in (3, 4):
    res['b%d' % bi] = run(b >= bi, '加分 >= %d 的入场点' % bi)

# 次日开盘缺口分布（解释为什么贴前收的带很窄）
print('\n== 次日开盘相对当日收盘的分布 ==')
for q in (5, 10, 25, 50, 75, 90, 95):
    print('  %2d%% 分位 %+.2f%%' % (q, np.nanpercentile(op_pct[ok], q)))
print('  开盘 <= 0（平开或低开）占比 %.1f%%' % ((op_pct[ok] <= 0).mean() * 100))
print('  开盘 <= -0.5%% 占比 %.1f%%' % ((op_pct[ok] <= -0.5).mean() * 100))
print('  开盘 >= +1%%  占比 %.1f%%（追高区）' % ((op_pct[ok] >= 1).mean() * 100))
for bi in (3, 4):
    s = ok & (b >= bi)
    print('  加分>=%d：开盘<=0 占 %.1f%%，均值 %+.2f%%' %
          (bi, (op_pct[s] <= 0).mean() * 100, np.nanmean(op_pct[s])))

json.dump(res, open(os.path.join(T, '_buyband.json'), 'w'), ensure_ascii=False, indent=1)
print('\n→ tools/_buyband.json')
