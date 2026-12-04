#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""下界（mean − 1SE）到底有没有预测力：walk-forward 分层检验。

判定「可做」用的是该票历史净期望的点估计。P0-4 指出样本按日高度重叠，SE 被低估，
于是需要回答一个可验证的问题：**用下界（按日聚类的 mean − 1SE）给票分层，能否比点估计
更好地预测未来一天的实际 T+4 收益？**

做法（逐票、严格不含当日）：
  1. 每票每日先平均成一个观测（一票一天一笔），得到日序列；
  2. 对第 i 天，用 [i-250, i-1] 的日序列算 m 与 se（至少 30 天）；
  3. 记 lb = m − se；
  4. 全样本按 m、lb 各自分 10 档，统计各档「当日样本」的真实 T+4 均值与胜率。

若 lb 分档的单调性优于 m，则下界是可用的判定量；否则说明噪声主要来自别处。

用法：python3 audit_net_lb.py zigzag|strict
"""
import json
import os
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
COST = 0.15


def load_mm():
    npy, mp = "_bars_mm_qfq.npy", "_bars_mm_qfq.json"
    if not os.path.exists(os.path.join(HERE, npy)):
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
        print("缺少候选流水")
        return 1

    day, code = [], []
    for ln in open(cand_p, encoding="utf-8"):
        p = ln.rstrip("\n").split("\t")
        if len(p) < 6:
            continue
        day.append(int(p[0]))
        code.append(p[1])
    day = np.array(day, dtype=np.int64)
    codes = sorted(set(code))
    ci = {c: i for i, c in enumerate(codes)}
    codei = np.array([ci[c] for c in code], dtype=np.int32)

    arr, midx, moff = load_mm()
    N = len(day)
    ret = np.full(N, np.nan)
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
        jj = i + 4
        ok = good & (jj < len(dts))
        base = np.where(good, cls[np.clip(i, 0, len(dts) - 1)], np.nan)
        ret[rows] = np.where(ok, (cls[np.clip(jj, 0, len(dts) - 1)] / base - 1) * 100 - COST, np.nan)

    # 逐票滚动 m / se / lb
    m_arr = np.full(N, np.nan)
    lb_arr = np.full(N, np.nan)
    pos = 0
    while pos < N:
        c = int(codei[order[pos]])
        j = pos
        while j < N and int(codei[order[j]]) == c:
            j += 1
        rows = order[pos:j]
        pos = j
        r = ret[rows]
        ok = np.isfinite(r)
        if ok.sum() < 40:
            continue
        d = day[rows]
        # 按日聚合成一个观测（同日多笔取均值）
        uniq, inv = np.unique(d[ok], return_inverse=True)
        dv = np.bincount(inv, weights=r[ok]) / np.bincount(inv)
        # 把日观测映射回笔的位置：先算每日累计，再对齐
        cum = np.concatenate(([0.0], np.cumsum(dv)))
        cum2 = np.concatenate(([0.0], np.cumsum(dv * dv)))
        day_idx = np.searchsorted(uniq, d)
        for k, t in enumerate(d):
            if not ok[k]:
                continue
            di = day_idx[k]           # 该日之前的观测数 = di（不含当日）
            lo = max(0, di - 250)
            n = di - lo
            if n < 30:
                continue
            s = cum[di] - cum[lo]
            s2 = cum2[di] - cum2[lo]
            mean = s / n
            var = max(0.0, (s2 - n * mean * mean) / (n - 1))
            se = (var ** 0.5) / (n ** 0.5)
            m_arr[rows[k]] = mean
            lb_arr[rows[k]] = mean - se

    good = np.isfinite(ret) & np.isfinite(m_arr)
    print("可用样本 %d / %d" % (good.sum(), N))
    if good.sum() < 10000:
        print("样本不足，跳过")
        return 0

    def table(v, label):
        x = v[good]
        y = ret[good]
        qs = np.quantile(x, np.linspace(0, 1, 11))
        print("\n按 %s 分 10 档（单位 %%，已扣成本）" % label)
        print("  档  区间(%%)              笔数     到期均值%%   胜率%%")
        mono = []
        for b in range(10):
            lo, hi = qs[b], qs[b + 1]
            m = (x >= lo) & (x <= hi) if b == 9 else (x >= lo) & (x < hi)
            if m.sum() == 0:
                continue
            print("  %2d  [%7.3f, %7.3f]  %8d   %+7.3f   %5.1f" % (
                b + 1, lo, hi, m.sum(), y[m].mean(), 100 * (y[m] > 0).mean()))
            mono.append(y[m].mean())
        if len(mono) > 2:
            print("  档间相关系数（与档序）%.2f" % np.corrcoef(np.arange(len(mono)), mono)[0, 1])

    table(m_arr, "点估计 m")
    table(lb_arr, "下界 m-1SE")

    # 时间切分：前半/后半各自分 5 档，检查「m 高 → 到期高」是否稳定
    dmid = int(np.median(day[good]))
    for tag, msk in (("前半段", day[good] <= dmid), ("后半段", day[good] > dmid)):
        x = m_arr[good][msk]
        y = ret[good][msk]
        qs = np.quantile(x, np.linspace(0, 1, 6))
        print("\n%s 按点估计 m 分 5 档" % tag)
        for b in range(5):
            lo, hi = qs[b], qs[b + 1]
            m = (x >= lo) & (x <= hi) if b == 4 else (x >= lo) & (x < hi)
            if m.sum() == 0:
                continue
            print("  档%d [%6.2f,%6.2f] 笔数 %7d 到期 %+6.3f%% 胜率 %.1f%%" % (
                b + 1, lo, hi, m.sum(), y[m].mean(), 100 * (y[m] > 0).mean()))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
