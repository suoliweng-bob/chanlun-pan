#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""11.29.0：给「次日候选」补一列「同类历史参考」。
要回答的问题只有一个：像这一行这样的票（同样的连板高度、同样的当日涨幅档、同样的距 20 线位置），
历史上第二天到底涨多少——不是猜，是把全 A 六年日线翻一遍数出来。

口径（与两端显示的 key 完全一致，改这里必须同步改 Tomorrow.java 的 patKey 与 Serve.java 的同名方法）：
  连板 lb:   0 = 没有涨停       1 = 首板        2 = 二板        3 = 三板及以上
  涨幅 cg:   n = 收跌           w = 0~3%        m = 3~7%        h = 7~9.5%      l = ≥9.5%
  位置 dv:   d = 距 20 线 <-5%  o = -5~0        p = 0~10%       q = 10~25%      r = >25%
样本 = 每只票每天一个点，只保留「当天有成交、且第二天也有成交」的点；
次日涨幅 nx = 次日收/当日收 - 1，hig = 次日最高/当日收 - 1，gap = 次日开/当日收 - 1。
"""
import json
import os
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)

LBM = [(0, '0'), (1, '1'), (2, '2'), (3, '3')]
CGB = [(-99, 'n'), (0, 'w'), (3, 'm'), (7, 'h'), (9.5, 'l')]
DVB = [(-99, 'd'), (-5, 'o'), (0, 'p'), (10, 'q'), (25, 'r')]


def bucket(table, v):
    tag = table[0][1]
    for th, t in table:
        if v >= th:
            tag = t
    return tag


def main():
    mf = os.path.join(HERE, '_bars_mm.json')
    nf = os.path.join(HERE, '_bars_mm.npy')
    if not (os.path.exists(mf) and os.path.exists(nf)):
        print('缺 _bars_mm.json / _bars_mm.npy，先跑 tools/build_bars_mm.py', file=sys.stderr)
        return 2
    meta = json.load(open(mf, encoding='utf-8'))
    codes = meta['codes']
    offs = meta['offsets']
    a = np.load(nf, mmap_mode='r')

    acc = {}
    total = 0
    for i, code in enumerate(codes):
        s = int(offs[i])
        e = int(offs[i + 1]) if i + 1 < len(offs) else a.shape[0]
        if e - s < 26:
            continue
        d = a[s:e]
        # 价格异常直接跳过（0 价会让涨幅算成 inf）
        if np.any(d[:, 4] <= 0) or np.any(d[:, 1] <= 0):
            continue
        close, high, op = d[:, 4], d[:, 2], d[:, 1]
        prev = np.empty_like(close)
        prev[1:] = close[:-1]
        prev[0] = close[0]
        chg = (close / prev - 1.0) * 100.0
        ma20 = np.full_like(close, np.nan)
        cs = np.cumsum(close)
        ma20[19:] = (cs[19:] - np.concatenate(([0.0], cs[:-20]))[:len(cs) - 19]) / 20.0
        dev = (close / ma20 - 1.0) * 100.0
        # 连板高度：从当天往回数连续「涨幅 >= 9.5%」的天数
        lb = np.zeros(len(close), dtype=int)
        run = 0
        for j in range(len(close)):
            run = run + 1 if chg[j] >= 9.5 else 0
            lb[j] = min(run, 3)
        for j in range(19, len(close) - 1):
            if not np.isfinite(dev[j]):
                continue
            k = bucket(LBM, float(lb[j])) + bucket(CGB, float(chg[j])) + bucket(DVB, float(dev[j]))
            nx = close[j + 1] / close[j] - 1.0
            hi = high[j + 1] / close[j] - 1.0
            g = op[j + 1] / close[j] - 1.0
            v = acc.get(k)
            if v is None:
                v = acc[k] = [0, 0, 0, 0, 0.0, 0.0, 0.0, [], []]
            v[0] += 1
            v[1] += 1 if nx > 0 else 0
            v[2] += 1 if nx >= 0.05 else 0
            v[3] += 1 if nx >= 0.095 else 0
            v[4] += nx
            v[5] += hi
            v[6] += g
            v[7].append(hi)
            v[8].append(nx)
            total += 1

    out = {}
    for k, v in acc.items():
        if v[0] < 30:      # 少于 30 个样本的格子不放出来，噪声大于信息
            continue
        n = v[0]
        hi = np.array(v[7], dtype=np.float64)
        nx = np.array(v[8], dtype=np.float64)
        p50, p75, p90 = (float(np.percentile(hi, q)) for q in (50, 75, 90))
        n50 = float(np.percentile(nx, 50))
        out[k] = [n, round(v[1] / n * 100, 1), round(v[2] / n * 100, 1),
                  round(v[3] / n * 100, 1), round(v[4] / n * 100, 2),
                  round(v[5] / n * 100, 2), round(v[6] / n * 100, 2),
                  round(p50 * 100, 2), round(p75 * 100, 2), round(p90 * 100, 2),
                  round(n50 * 100, 2)]

    doc = {'ver': 2, 'n': total, 'cells': len(out),
           'note': '全 A 日线逐日统计；nx/hig/gap 以当日收盘为基准；末四项是次日最高涨幅的 50/75/90 分位与次日收盘中位；样本<30 不输出',
           'k': out}
    p = os.path.join(ROOT, 'assets', 'pattern_stats.json')
    json.dump(doc, open(p, 'w', encoding='utf-8'), ensure_ascii=False, separators=(',', ':'))

    # 挂进 lhb.json 的 pat 键：这样不用给指针加新表（PULL_TOTAL 与「只取前 N 张」的约定都不用动），
    # 两端照旧只读 lhb.json。stocks / trk 原样保留，pat 是纯派生段。
    lp = os.path.join(ROOT, 'assets', 'lhb.json')
    if os.path.exists(lp):
        lh = json.load(open(lp, encoding='utf-8'))
        lh['pat'] = {'n': total, 'cells': len(out), 'k': out}
        json.dump(lh, open(lp, 'w', encoding='utf-8'), ensure_ascii=False, separators=(',', ':'))
        print('已挂进 assets/lhb.json 的 pat 段（lhb.json 现 %d B）' % os.path.getsize(lp))
    print('样本 %d 个点，可用格子 %d 个 → assets/pattern_stats.json（%d B）'
          % (total, len(out), os.path.getsize(p)))

    # 抽三个格子人手核对，避免整表算错却看不出来
    for k in ('1lq', '2lq', '3lp'):
        if k in out:
            print('  %s → n=%d 上涨%s%% ≥5%%占%s%% 次日最高 均%s%%/中位%s%%/75分位%s%%'
                  % (k, out[k][0], out[k][1], out[k][2], out[k][5], out[k][7], out[k][8]))
    return 0


if __name__ == '__main__':
    sys.exit(main())
