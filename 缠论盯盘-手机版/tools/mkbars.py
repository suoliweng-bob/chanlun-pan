#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 cache/bars_nfq 的 5223 个 JSON 打成一个 memmap 索引，供 pick.py / track.py 免解析直读。

为什么：回放 561 天 × 2 套，每天都要重新解析 349MB JSON（约 18 秒/天），
纯 pickle 缓存整个 list 又会在 4GB 机器上 OOM（实测 rc=137）。
memmap 方案把数据落成一个连续的 float64 数组，读的时候只做切片，不占常驻内存。

输出：
  tools/_bars_mm.npy   形状 (N, 6)，列 = date, open, high, low, close, vol
  tools/_bars_mm.json  {"codes": [...], "offsets": [...], "src_mtime": ..., "n": N}

用法：python3 mkbars.py
"""
import json
import os
import time
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, "cache", "bars_nfq")
OUT_NPY = os.path.join(HERE, "_bars_mm.npy")
OUT_META = os.path.join(HERE, "_bars_mm.json")


def main():
    t0 = time.time()
    files = sorted(f for f in os.listdir(CACHE) if f.endswith(".json"))
    codes = []
    blocks = []
    bad = 0
    nrow = 0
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
        codes.append(code)
        blocks.append(a)
        nrow += a.shape[0]
        if (i + 1) % 1000 == 0:
            print("  %d/%d  %.1fs" % (i + 1, len(files), time.time() - t0), flush=True)

    big = np.empty((nrow, 6), dtype=np.float64)
    offsets = [0]
    p = 0
    for a in blocks:
        n = a.shape[0]
        big[p:p + n] = a
        p += n
        offsets.append(p)

    np.save(OUT_NPY, big)
    meta = {
        "codes": codes,
        "offsets": offsets,
        "n": int(nrow),
        "src_mtime": os.path.getmtime(CACHE),
        "built": time.strftime("%Y-%m-%d %H:%M:%S"),
    }
    with open(OUT_META, "w", encoding="utf-8") as f:
        json.dump(meta, f, ensure_ascii=False)
    print("完成：%d 只 / %d 行 / %.1fs / %.0fMB / 坏文件 %d"
          % (len(codes), nrow, time.time() - t0, big.nbytes / 1e6, bad), flush=True)


if __name__ == "__main__":
    main()
