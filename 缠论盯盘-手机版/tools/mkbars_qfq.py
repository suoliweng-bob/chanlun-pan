#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""用前复权日线打 memmap（对应 _bars_mm.npy 的复权版）。

为什么要有它：`_bars_mm.npy` 来自 cache/bars_nfq（**不复权**）。用它算 T+N 收益，
送转/分红当天价格机械下跳（10 送 10 就是 -50%），这笔样本会被记成巨亏，直接拉低
该票净期望；而净期望是「可做」判定的输入。除权密集的票（高送转、次新）因此被系统性低估。

cache/bars 是同一批票的前复权序列（000001：20210104 收盘 15.74 vs 不复权 18.60），
两天之间的比值已扣掉除权影响，正是净期望需要的口径。

输出：
  tools/_bars_mm_qfq.npy   形状 (N, 6)，列 = date, open, high, low, close, vol
  tools/_bars_mm_qfq.json  {"codes": [...], "offsets": [...], "n": N}

用法：python3 mkbars_qfq.py
"""
import json
import os
import time

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, "cache", "bars")
OUT_NPY = os.path.join(HERE, "_bars_mm_qfq.npy")
OUT_META = os.path.join(HERE, "_bars_mm_qfq.json")


def main():
    t0 = time.time()
    if not os.path.isdir(CACHE):
        print("缺少 %s" % CACHE)
        return 1
    files = sorted(f for f in os.listdir(CACHE) if f.endswith(".json"))
    codes, blocks, bad, nrow = [], [], 0, 0
    for i, fp in enumerate(files):
        code = fp[:-5]
        try:
            rows = json.load(open(os.path.join(CACHE, fp), encoding="utf-8"))
        except Exception:
            bad += 1
            continue
        if not rows:
            bad += 1
            continue
        rows.sort(key=lambda r: r[0])
        try:
            a = np.array([[float(r[0]), float(r[1]), float(r[2]), float(r[3]),
                           float(r[4]), float(r[5])] for r in rows], dtype=np.float64)
        except Exception:
            bad += 1
            continue
        # 价格必须是正数，复权序列偶发 0 价直接丢该票，避免污染比值
        if (a[:, 4] <= 0).any():
            bad += 1
            continue
        codes.append(code)
        blocks.append(a)
        nrow += a.shape[0]
        if (i + 1) % 1000 == 0:
            print("  %d/%d  %.1fs" % (i + 1, len(files), time.time() - t0), flush=True)

    # 9.5.3：统一截止日。cache/bars 里各票最后一天不一样（补拉的到 20261202、没补的停在 20261126），
    # 不截齐会让「asof」语义分裂：同一张净期望表里一部分票多算 4 天。
    # 取「出现最多的最大日期」当 asof（不用 min，避免个别退市票把整张表拉回几年前）。
    last = np.array([int(a[-1, 0]) for a in blocks], dtype=np.int64)
    vals, cnts = np.unique(last, return_counts=True)
    asof = int(vals[np.argmax(cnts)])
    for i2, a in enumerate(blocks):
        if int(a[-1, 0]) > asof:
            blocks[i2] = a[a[:, 0] <= asof]
    nrow = int(sum(a.shape[0] for a in blocks))
    print("asof %d（按最后一天众数截齐，各票差异已抹平）" % asof, flush=True)

    big = np.empty((nrow, 6), dtype=np.float64)
    offsets = [0]
    p = 0
    for a in blocks:
        n = a.shape[0]
        big[p:p + n] = a
        p += n
        offsets.append(p)
    np.save(OUT_NPY, big)
    meta = {"codes": codes, "offsets": offsets, "n": int(nrow), "asof": asof,
            "src": "cache/bars(qfq)", "built": time.strftime("%Y-%m-%d %H:%M:%S")}
    with open(OUT_META, "w", encoding="utf-8") as f:
        json.dump(meta, f, ensure_ascii=False)
    print("完成：%d 只 / %d 行 / %.1fs / %.0fMB / 坏文件 %d"
          % (len(codes), nrow, time.time() - t0, big.nbytes / 1e6, bad), flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
