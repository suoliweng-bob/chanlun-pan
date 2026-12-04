#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""净期望的噪声体检：按日聚类标准误（对应缺点清单 P0-4）。

问题：按票净期望把「同一只票连续入选」的样本当独立样本平均。T+4 持有时，相邻 4 天的
样本共享 3 天收益；同一天全市场样本同涨同跌。有效独立样本远小于显示笔数，均值的标准误
被严重低估。而判定「可做」用的是点估计对一个固定阈值（actOn 0.30% / 0.50%）。

做法：每票每日先平均（一天只算一个观测），再对「日平均序列」求 SE = sd / sqrt(天数)。
独立样本单位由此从「笔」变成「日」，这是最保守也最容易解释的口径。

输出：tools/net_se_report.json —— 每票：mean(T+4, all)、se、天数、t = mean/se。

用法：python3 audit_net_se.py zigzag|strict
"""
import json
import os
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
COST = 0.15


def load_mm(src="qfq"):
    npy, mp = "_bars_mm_qfq.npy", "_bars_mm_qfq.json"
    if src == "nfq" or not os.path.exists(os.path.join(HERE, npy)):
        npy, mp = "_bars_mm.npy", "_bars_mm.json"
    arr = np.load(os.path.join(HERE, npy), mmap_mode="r")
    meta = json.load(open(os.path.join(HERE, mp), encoding="utf-8"))
    return arr, {c: i for i, c in enumerate(meta["codes"])}, meta["offsets"]


def main():
    bi = (sys.argv[1] if len(sys.argv) > 1 else "zigzag").strip().lower()
    cand_p = os.path.join(HERE, "_cand2_%s.jsonl" % bi)
    if not os.path.exists(cand_p):
        cand_p = os.path.join(HERE, "_cand_%s.jsonl" % bi)
    if not os.path.exists(cand_p):
        print("缺少候选流水 %s" % cand_p)
        return 1

    day, code, t1 = [], [], []
    for ln in open(cand_p, encoding="utf-8"):
        p = ln.rstrip("\n").split("\t")
        if len(p) < 6:
            continue
        day.append(int(p[0]))
        code.append(p[1])
        t1.append(int(p[2]))
    day = np.array(day, dtype=np.int64)
    t1 = np.array(t1, dtype=np.int32)
    codes = sorted(set(code))
    ci = {c: i for i, c in enumerate(codes)}
    codei = np.array([ci[c] for c in code], dtype=np.int32)

    arr, midx, moff = load_mm()
    N = len(day)
    ret = np.full(N, np.nan, dtype=np.float64)
    order = np.argsort(codei, kind="stable")
    pos = 0
    while pos < N:
        c = int(codei[order[pos]])
        j = pos
        while j < N and int(codei[order[j]]) == c:
            j += 1
        rows = order[pos:j]
        pos = j
        m = midx.get(codes[c])
        if m is None:
            continue
        blk = arr[moff[m]:moff[m + 1]]
        if blk.shape[0] < 2:
            continue
        dts = blk[:, 0].astype(np.int64)
        cls = blk[:, 4]
        dd = day[rows]
        i = np.searchsorted(dts, dd, side="right") - 1
        good = (i >= 0) & (dts[np.clip(i, 0, len(dts) - 1)] == dd)
        jj = i + 4                     # T+4 收盘
        ok = good & (jj < len(dts))
        base = np.where(good, cls[np.clip(i, 0, len(dts) - 1)], np.nan)
        val = np.where(ok, (cls[np.clip(jj, 0, len(dts) - 1)] / base - 1) * 100 - COST, np.nan)
        ret[rows] = val

    ok = np.isfinite(ret)
    out = {}
    for c in range(len(codes)):
        m = ok & (codei == c)
        if m.sum() < 5:
            continue
        r = ret[m]
        d = day[m]
        # 一天一个观测：先按日平均，再对日序列求 SE
        uniq, inv = np.unique(d, return_inverse=True)
        daily = np.bincount(inv, weights=r) / np.bincount(inv)
        n_day = len(daily)
        if n_day < 5:
            continue
        mean = float(daily.mean())
        se = float(daily.std(ddof=1) / np.sqrt(n_day))
        out[codes[c]] = {"mean": round(mean * 1000), "se": round(se * 1000),
                         "days": int(n_day), "t": round(mean / se, 2) if se > 0 else 0.0,
                         "n": int(m.sum())}

    j = {"bi": bi, "h": 4, "unit": "0.001pp", "n": len(out), "c": out}
    p = os.path.join(HERE, "net_se_%s.json" % bi)
    open(p, "w", encoding="utf-8").write(json.dumps(j, ensure_ascii=False, separators=(",", ":")))

    means = np.array([v["mean"] for v in out.values()])
    ses = np.array([v["se"] for v in out.values()])
    ts = np.array([v["t"] for v in out.values()])
    print("票数 %d｜均值 SE %.1f（0.001pp）｜SE/|mean| 中位 %.2f" % (
        len(out), np.median(ses), np.median(ses / np.maximum(np.abs(means), 1e-9))))
    for th in (300, 500):
        a = (means >= th)
        b = (means - ses >= th)
        if a.sum():
            print("  阈值 %.2f%%：点估计过 %d 只；下界(mean-1SE)过 %d 只（砍掉 %.0f%%）" % (
                th / 1000.0, a.sum(), b.sum(), 100 * (1 - b.sum() / max(a.sum(), 1))))
    print("  t>2 的票 %d 只（%.1f%%）" % ((ts > 2).sum(), 100 * (ts > 2).mean()))
    print("输出 %s" % p)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
