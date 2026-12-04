# -*- coding: utf-8 -*-
"""第一层统计卫生：walk-forward 对比旧判定与 LCB / 双确认，并做成本敏感性。

每个测试季，每格用训练段（当季之前）计算：
  mean 日等权均值、SE 日聚类标准误（仅当日该格≥3 只的交易日）、median 事件中位数
判定规则（net = mean - cost）：
  OLD   net >= ACT_ON
  LCB   net - 1.96*SE >= ACT_ON
  LCB2  LCB 且 (median - cost) 与 net 同向（中位数>=0）
再在测试段统计入选事件的实际净收益。成本三档 0.15/0.25/0.40。
"""
import os
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
K = 3                 # T+4
MIN_DAY_CNT = 3
COSTS = [0.15, 0.25, 0.40]
JOBS = [("nfq_samples.npz", 0.30, "6%口径"),
        ("nfq_samples_strict.npz", 0.50, "严格笔")]


def yq_of(x):
    return (x // 10000) * 10 + ((x // 100) % 100 - 1) // 3


def load(npz):
    z = np.load(os.path.join(HERE, npz))
    F = z["f"][:, K].astype(np.float64)
    t, b, d, day = z["t"], z["b"], z["d"], z["day"]
    keep = np.isfinite(F) & (d >= 0) & (d < len(day))
    codes, sk = z["codes"], z["sk"]
    keep &= np.array([str(codes[i]).startswith("30") for i in sk])
    return F[keep], t[keep], b[keep], d[keep], day


def cell_train_stats(F, gb, d, trmask):
    """返回每格 (mean, SE, median, n_event)。"""
    out = {}
    for g in range(15):
        m = trmask & (gb == g)
        n = int(m.sum())
        if n < 200:
            out[g] = (np.nan, np.nan, np.nan, n)
            continue
        dd = d[m]
        fv = F[m]
        # 日等权
        day_sum = np.bincount(dd, weights=fv)
        day_cnt = np.bincount(dd)
        used = day_cnt >= MIN_DAY_CNT
        if used.sum() < 10:
            out[g] = (fv.mean(), np.nan, np.median(fv), n)
            continue
        dm = day_sum[used] / day_cnt[used]
        mean = dm.mean()
        se = dm.std(ddof=1) / np.sqrt(len(dm))
        out[g] = (mean, se, np.median(fv), n)
    return out


def run(npz, act_on, nm):
    F, t, b, d, day = load(npz)
    gb = t * 5 + b
    yq = yq_of(day[d])
    segs = np.unique(yq)
    qidx = np.searchsorted(segs, yq)
    NQ = len(segs)
    print("=" * 70)
    print(nm)
    for cost in COSTS:
        rules = {r: {"n": 0, "sum": 0.0, "q": []} for r in ("OLD", "LCB", "LCB2")}
        for si in range(2, NQ):
            te = qidx == si
            if te.sum() < 1000:
                continue
            trmask = qidx < si
            stats = cell_train_stats(F, gb, d, trmask)
            decisions = {"OLD": set(), "LCB": set(), "LCB2": set()}
            for g, (mean, se, med, ntr) in stats.items():
                if not np.isfinite(mean) or ntr < 200:
                    continue
                net = mean - cost
                med_net = med - cost
                if net >= act_on:
                    decisions["OLD"].add(g)
                if np.isfinite(se) and net - 1.96 * se >= act_on:
                    decisions["LCB"].add(g)
                    if med_net >= 0 and net >= 0:
                        decisions["LCB2"].add(g)
            for r, cells in decisions.items():
                m = te & np.isin(gb, list(cells))
                if m.sum() == 0:
                    continue
                realized = F[m].mean() - cost
                rules[r]["n"] += m.sum()
                rules[r]["sum"] += F[m].sum()
                rules[r]["q"].append((realized, m.sum()))
        line = "成本 %.2f |" % cost
        for r in ("OLD", "LCB", "LCB2"):
            q = np.array([x[0] for x in rules[r]["q"]])
            if len(q):
                line += "  %s 季均 %+.3f 正季 %.0f%% 事件 %d |" % (
                    r, q.mean(), 100 * (q > 0).mean(), rules[r]["n"])
            else:
                line += "  %s 无入选 |" % r
        print(line)


if __name__ == "__main__":
    for npz, act, nm in JOBS:
        run(npz, act, nm)
