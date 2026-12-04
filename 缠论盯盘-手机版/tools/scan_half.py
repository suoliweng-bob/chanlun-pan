#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""分批卖网格：次日开盘卖 f 仓、剩下的拿到 T+N 收盘卖，f 取 0/0.25/0.5/0.75/1。

要回答的问题：
  用户可能有「开盘先走一半、剩下等盘中冲高」的习惯。这种分批到底比整笔收盘卖好还是差？
  在 225 万条样本上把 f × N 全扫一遍，用净期望/胜率/中位三列判，不靠猜。

成本口径：双边 0.15% 按仓位加权后仍是一次完整往返（买入 0.075% 对全部仓位，
  卖出 0.075% 对全部仓位，分几笔卖不改变总成本）——所以每种 f 都只扣一次 0.15。

输出：控制台表格（全池 + 三档结构 + 关键格），可选 --json 落盘。
用法：python3 tools/scan_half.py zigzag [--json out.json]
"""
import json
import os
import sys
import time

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
GLB = "ABC"
FS = [0.0, 0.25, 0.5, 0.75, 1.0]


def load_mm():
    arr = np.load(os.path.join(HERE, "_bars_mm.npy"), mmap_mode="r")
    meta = json.load(open(os.path.join(HERE, "_bars_mm.json"), encoding="utf-8"))
    return arr, {c: i for i, c in enumerate(meta["codes"])}, meta["offsets"]


def main():
    bi = (sys.argv[1] if len(sys.argv) > 1 else "zigzag").strip().lower()
    cand_p = os.path.join(HERE, "_cand2_%s.jsonl" % bi)
    if not os.path.exists(cand_p):
        cand_p = os.path.join(HERE, "_cand_%s.jsonl" % bi)
    out_json = ""
    if "--json" in sys.argv:
        out_json = sys.argv[sys.argv.index("--json") + 1]

    t0 = time.time()
    day, codei, t1, bb = [], [], [], []
    codes, cidx = [], {}
    for ln in open(cand_p, encoding="utf-8"):
        p = ln.rstrip("\n").split("\t")
        if len(p) < 4:
            continue
        c = p[1]
        if c not in cidx:
            cidx[c] = len(codes)
            codes.append(c)
        day.append(int(p[0]))
        codei.append(cidx[c])
        t1.append(int(p[2]))
        bb.append(int(p[3]))
    day = np.array(day, dtype=np.int64)
    codei = np.array(codei, dtype=np.int32)
    t1 = np.array(t1, dtype=np.int8)
    bb = np.array(bb, dtype=np.int8)
    N = len(day)

    arr, midx, moff = load_mm()
    OO = np.full(N, np.nan, dtype=np.float32)       # 隔夜毛收益 %
    T = np.full((N, 4), np.nan, dtype=np.float32)   # T+1..T+4 收盘卖毛收益 %
    order = np.argsort(codei, kind="stable")
    pos = 0
    while pos < N:
        ci = int(codei[order[pos]])
        j = pos
        while j < N and int(codei[order[j]]) == ci:
            j += 1
        rows = order[pos:j]
        pos = j
        k = midx.get(codes[ci])
        if k is None:
            continue
        blk = arr[moff[k]:moff[k + 1]]
        if blk.shape[0] < 2:
            continue
        dts = blk[:, 0].astype(np.int64)
        cls = blk[:, 4]
        opn = blk[:, 1]
        dd = day[rows]
        i = np.searchsorted(dts, dd, side="right") - 1
        good = (i >= 0) & (dts[np.clip(i, 0, len(dts) - 1)] == dd)
        base = np.where(good, cls[np.clip(i, 0, len(dts) - 1)], np.nan)
        nxt = i + 1
        ok = good & (nxt < len(dts))
        OO[rows] = np.where(ok, (opn[np.clip(nxt, 0, len(dts) - 1)] / base - 1) * 100, np.nan)
        for h in range(1, 5):
            jh = i + h
            okh = good & (jh < len(dts))
            T[rows, h - 1] = np.where(okh, (cls[np.clip(jh, 0, len(dts) - 1)] / base - 1) * 100, np.nan)
    print("样本 %d 行 / %d 只 / 解析 %.1fs" % (N, len(codes), time.time() - t0), flush=True)

    bcomp = np.where(bb >= 5, 3, np.minimum(bb, 4)).astype(np.int8)

    def stat(mask, f, h):
        ok = mask & np.isfinite(OO) & np.isfinite(T[:, h - 1])
        n = int(ok.sum())
        if n < 30:
            return None
        r = f * OO[ok] + (1 - f) * T[ok, h - 1] - COST
        return dict(n=n, exp=round(float(r.mean()), 3), wr=round(float((r > 0).mean() * 100), 1),
                    med=round(float(np.median(r)), 3))

    allm = np.ones(N, dtype=bool)
    res = {}
    print("\n== %s 全池：分批 f（开盘卖比例）× 持有 N ==" % bi)
    print("%-6s %6s %8s %9s %7s %8s" % ("f", "N", "n", "净期望%", "胜率%", "中位%"))
    best = None
    for f in FS:
        for h in range(1, 5):
            s = stat(allm, f, h)
            if not s:
                continue
            res["%0.2f|%d" % (f, h)] = s
            print("%-6.2f T+%-4d %8d %+9.3f %7.1f %+8.3f" % (f, h, s["n"], s["exp"], s["wr"], s["med"]))
            if best is None or s["exp"] > best[2]["exp"]:
                best = (f, h, s)
    print("\n最优：f=%.2f（开盘卖 %.0f%%）、T+%d，净期望 %+0.3f%%、胜率 %.1f%%"
          % (best[0], best[0] * 100, best[1], best[2]["exp"], best[2]["wr"]))

    for g in range(3):
        print("\n-- 结构 %s 档（每个 f 取 T+1 与最优 N）--" % GLB[g])
        print("%-6s %8s %8s %8s" % ("f", "T+1净", "T+1胜%", "最优N净"))
        for f in FS:
            a = stat(t1 == g, f, 1)
            if not a:
                continue
            bn = max(range(1, 5), key=lambda h: (stat(t1 == g, f, h) or {"exp": -99})["exp"])
            b = stat(t1 == g, f, bn)
            print("%-6.2f %+8.3f %8.1f %+8.3f(T+%d)" % (f, a["exp"], a["wr"], b["exp"], bn))

    if out_json:
        json.dump(res, open(out_json, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
        print("\n→ %s" % out_json)
    return 0


if __name__ == "__main__":
    sys.exit(main())
