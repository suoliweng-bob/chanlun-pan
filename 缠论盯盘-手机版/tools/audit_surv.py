#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""幸存者偏差体检：有多少样本因为「T+4 无价」被丢掉。

清单 P1-9：`gen_stock_net.py` 用 `ok = np.isfinite(F[:,3])` 定义有效样本，
T+4 那天没有价格的样本（退市、长期停牌）被整体剔除，而它们恰恰是亏得最重的一批。
这里先把「丢了多少、丢了哪些」数出来，再决定惩罚值。

用法：python3 audit_surv.py [zigzag|strict]
"""
import json
import os
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from gen_stock_net import load_mm, ymd2ord  # noqa: E402


def main():
    bi = (sys.argv[1] if len(sys.argv) > 1 else "zigzag").strip().lower()
    cand_p = os.path.join(HERE, "_cand2_%s.jsonl" % bi)
    if not os.path.exists(cand_p):
        cand_p = os.path.join(HERE, "_cand_%s.jsonl" % bi)
    day, codei = [], []
    codes, cidx = [], {}
    for ln in open(cand_p, encoding="utf-8"):
        p = ln.rstrip("\n").split("\t")
        if len(p) < 6:
            continue
        c = p[1]
        ci = cidx.get(c)
        if ci is None:
            ci = len(codes)
            cidx[c] = ci
            codes.append(c)
        day.append(int(p[0]))
        codei.append(ci)
    day = np.array(day, dtype=np.int64)
    codei = np.array(codei, dtype=np.int32)
    N = len(day)

    arr, midx, moff, src = load_mm()
    print("候选 %d 行 / %d 只 / 价格源 %s" % (N, len(codes), src), flush=True)

    n_nobar = n_end = n_gap = n_ok = 0
    gap_days = []
    end_codes = {}
    order = np.argsort(codei, kind="stable")
    pos = 0
    while pos < N:
        ci = int(codei[order[pos]])
        j = pos
        while j < N and int(codei[order[j]]) == ci:
            j += 1
        rows_idx = order[pos:j]
        pos = j
        ci2 = midx.get(codes[ci])
        if ci2 is None:
            n_nobar += len(rows_idx)
            continue
        blk = arr[moff[ci2]:moff[ci2 + 1]]
        if blk.shape[0] < 2:
            n_nobar += len(rows_idx)
            continue
        dts = blk[:, 0].astype(np.int64)
        dd = day[rows_idx]
        i = np.searchsorted(dts, dd, side="right") - 1
        good = (i >= 0) & (dts[np.clip(i, 0, len(dts) - 1)] == dd)
        n_nobar += int((~good).sum())
        jj = i + 4
        e = good & (jj >= len(dts))
        n_end += int(e.sum())
        if e.any():
            end_codes[codes[ci]] = end_codes.get(codes[ci], 0) + int(e.sum())
        g = good & (jj < len(dts))
        if g.any():
            gap = ymd2ord(dts[np.clip(jj, 0, len(dts) - 1)])[g] - ymd2ord(dd)[g]
            gap_days.append(gap)
            n_gap += int((gap > 30).sum())
        n_ok += int(g.sum())

    tot = n_ok + n_end + n_gap
    print("\n【T+4 样本构成】")
    print("  当日无价（T 日停牌，买不进，剔除合理）%8d  %.2f%%" % (n_nobar, 100.0 * n_nobar / N))
    print("  T+4 超出数据末尾（退市/停牌到底）  %8d  %.3f%%" % (n_end, 100.0 * n_end / max(1, tot)))
    print("  T+4 间隔 >30 自然日（长期停牌后复牌）%7d  %.3f%%" % (n_gap, 100.0 * n_gap / max(1, tot)))
    print("  正常可用                          %8d  %.3f%%" % (n_ok, 100.0 * n_ok / max(1, tot)))
    if gap_days:
        g = np.concatenate(gap_days)
        print("  复牌间隔 中位 %d 天 / P90 %d 天 / 最大 %d 天"
              % (np.median(g), np.percentile(g, 90), g.max()))

    print("\n【丢样本最多的票（前 10）】")
    for c, v in sorted(end_codes.items(), key=lambda x: -x[1])[:10]:
        print("  %s  丢 %d 笔" % (c, v))
    print("  涉及 %d 只票" % len(end_codes))
    return 0


if __name__ == "__main__":
    sys.exit(main())
