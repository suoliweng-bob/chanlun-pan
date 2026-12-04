#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 cache/flow 的 5188 个「每日主力净额」JSON 打成一个 memmap 矩阵。

为什么：pick.py 每次启动要解析 5188 个小 JSON，实测占 10 秒以上；
回放 561 天 × 2 套 = 1122 次启动，光这一项就是 3 小时。

输出：
  tools/_flow_mm.npy   形状 (ncode, ndate)，单位元，缺数=0（与原 fl.get(date,0) 语义一致）
  tools/_flow_mm.json  {"codes": [...], "dates": ["20240805", ...], "src_mtime": ...}

用法：python3 mkflow.py
"""
import json
import os
import time
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
FDIR = os.path.join(HERE, "cache", "flow")
OUT_NPY = os.path.join(HERE, "_flow_mm.npy")
OUT_META = os.path.join(HERE, "_flow_mm.json")


def main():
    t0 = time.time()
    fns = sorted(f for f in os.listdir(FDIR) if f.endswith(".json"))
    alld = {}
    dates = set()
    for fn in fns:
        try:
            dd = json.load(open(os.path.join(FDIR, fn), encoding="utf-8"))
        except Exception:
            continue
        if not dd:
            continue
        alld[fn[:-5]] = dd
        dates |= set(dd.keys())
    dates = sorted(dates)
    di = {d: i for i, d in enumerate(dates)}
    codes = sorted(alld.keys())
    print("  %d 只 / %d 个交易日 / 解析 %.1fs" % (len(codes), len(dates), time.time() - t0), flush=True)

    M = np.zeros((len(codes), len(dates)), dtype=np.float64)
    for i, c in enumerate(codes):
        for k, v in alld[c].items():
            j = di.get(k)
            if j is not None:
                try:
                    M[i, j] = float(v)
                except Exception:
                    pass
    np.save(OUT_NPY, M)
    meta = {
        "codes": codes,
        "dates": dates,
        "src_mtime": os.path.getmtime(FDIR),
        "built": time.strftime("%Y-%m-%d %H:%M:%S"),
    }
    with open(OUT_META, "w", encoding="utf-8") as f:
        json.dump(meta, f, ensure_ascii=False)
    print("完成：%.1fs / %.1fMB" % (time.time() - t0, M.nbytes / 1e6), flush=True)


if __name__ == "__main__":
    main()
