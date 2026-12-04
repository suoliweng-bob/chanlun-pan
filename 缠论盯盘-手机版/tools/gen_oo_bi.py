#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""隔夜口径统计：当日收盘买 → 次日开盘卖（Overnight, 简称 OO）。

为什么要这张表：
  实盘是「尾盘照价买」，卖出纪律是「次日冲高才卖」。但面板一直只给「T+N 收盘卖」，
  没人量化过「开盘就走」到底亏多少。抽样 20 万条实测：隔夜毛 −0.056%（扣成本 −0.206%，
  胜率 37.5%），而 T+1 全天毛 +0.075%——正收益全在盘中，隔夜是拖累项。
  旧表里的 OEXP/OWR 是「次日开盘买」，方向与实盘相反，参考价值为零，本次用这张表替换。

口径定义（与 gen_winrate_bi.py 完全同构，只换买卖价）：
  买 = 当日 close（第 i 根），卖 = 次日 open（第 i+1 根），扣 COST=0.15%。
  只用 T+1：用户的纪律里没有「隔夜到 T+2」，多算窗口只会制造噪声。

输出 tools/oo_<bi>.json：
  cells  {"A|0": {"n":总样本, "wr":胜率%, "exp":净期望%}, ...}（3 档 × 5 加分档）
  byb    {"0": {...}}（加分档整体，用于补缺格基准）
  overall 全池
  span    ["20240805","20261127"]

用法：python3 gen_oo_bi.py zigzag [strict]
"""
import json
import os
import sys
import time

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
GLB = "ABC"


def load_mm():
    arr = np.load(os.path.join(HERE, "_bars_mm.npy"), mmap_mode="r")
    meta = json.load(open(os.path.join(HERE, "_bars_mm.json"), encoding="utf-8"))
    return arr, {c: i for i, c in enumerate(meta["codes"])}, meta["offsets"]


def main():
    bi = (sys.argv[1] if len(sys.argv) > 1 else "zigzag").strip().lower()
    cand_p = os.path.join(HERE, "_cand2_%s.jsonl" % bi)
    if not os.path.exists(cand_p):
        cand_p = os.path.join(HERE, "_cand_%s.jsonl" % bi)
    if not os.path.exists(cand_p):
        print("缺少 %s，先跑 pick.py --bi %s --dump-cand" % (cand_p, bi))
        return 1
    out_p = os.path.join(HERE, "oo_%s.json" % bi)

    t0 = time.time()
    day, codei, t1, bb = [], [], [], []
    codes, cidx = [], {}
    for ln in open(cand_p, encoding="utf-8"):
        p = ln.rstrip("\n").split("\t")
        if len(p) < 4:
            continue
        c = p[1]
        ci = cidx.get(c)
        if ci is None:
            ci = len(codes)
            cidx[c] = ci
            codes.append(c)
        day.append(int(p[0]))
        codei.append(ci)
        t1.append(int(p[2]))
        bb.append(int(p[3]))
    day = np.array(day, dtype=np.int64)
    codei = np.array(codei, dtype=np.int32)
    t1 = np.array(t1, dtype=np.int8)
    bb = np.array(bb, dtype=np.int8)
    N = len(day)
    print("候选 %d 行 / %d 只 / 解析 %.1fs" % (N, len(codes), time.time() - t0), flush=True)

    arr, midx, moff = load_mm()
    F = np.full(N, np.nan, dtype=np.float32)      # 隔夜：close[i] → open[i+1]
    G = np.full((N, 4), np.nan, dtype=np.float32)  # 次日追：open[i+1] → close[i+k], k=1..4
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
            continue
        blk = arr[moff[ci2]:moff[ci2 + 1]]
        if blk.shape[0] < 2:
            continue
        dts = blk[:, 0].astype(np.int64)
        cls = blk[:, 4]
        opn = blk[:, 1]
        dd = day[rows_idx]
        i = np.searchsorted(dts, dd, side="right") - 1
        good = (i >= 0) & (dts[np.clip(i, 0, len(dts) - 1)] == dd)
        jj = i + 1
        ok = good & (jj < len(dts))
        cl = np.clip(i, 0, len(dts) - 1)
        base = np.where(good, cls[cl], np.nan)
        val = np.where(ok, (opn[np.clip(jj, 0, len(dts) - 1)] / base - 1) * 100 - COST, np.nan)
        F[rows_idx] = val
        obase = np.where(ok, opn[np.clip(jj, 0, len(dts) - 1)], np.nan)
        for k in range(1, 5):
            jk = i + k
            okk = good & (jk < len(dts))
            G[rows_idx, k - 1] = np.where(
                okk, (cls[np.clip(jk, 0, len(dts) - 1)] / obase - 1) * 100 - COST, np.nan)
    okm = np.isfinite(F)
    okg = np.isfinite(G[:, 3])
    print("隔夜 %d 条 / 次日追 %d 条，%.1fs" % (int(okm.sum()), int(okg.sum()), time.time() - t0), flush=True)

    days_sorted = np.array(sorted(set(day.tolist())), dtype=np.int64)

    def one(mask):
        m = mask & okm
        n = int(m.sum())
        if n == 0:
            return None
        e = F[m]
        return dict(n=n,
                    wr=round(float((e > 0).mean() * 100), 1),
                    exp=round(float(e.mean()), 2),
                    med=round(float(np.median(e)), 2))

    def one4(mask):
        """次日开盘追：四窗口胜率/期望，供表里的 OWR/OEXP 用（替换旧内置常量）"""
        m = mask & okg
        n = int(m.sum())
        if n == 0:
            return None
        e = G[m]
        return dict(n=n,
                    wr=[round(float(x), 1) for x in (e > 0).mean(0) * 100],
                    exp=[round(float(x), 2) for x in e.mean(0)])

    bcomp = np.where(bb >= 5, 3, np.minimum(bb, 4)).astype(np.int8)
    cells, byb, byg = {}, {}, {}
    cells4, byb4 = {}, {}
    for g in range(3):
        for bv in range(5):
            m = (t1 == g) & (bcomp == bv)
            c = one(m)
            if c:
                cells["%s|%d" % (GLB[g], bv)] = c
            c4 = one4(m)
            if c4:
                cells4["%s|%d" % (GLB[g], bv)] = c4
        c = one(t1 == g)
        if c:
            byg[GLB[g]] = c
    for bv in range(5):
        m = bcomp == bv
        c = one(m)
        if c:
            byb[str(bv)] = c
        c4 = one4(m)
        if c4:
            byb4[str(bv)] = c4
    ov = one(np.ones(N, dtype=bool))
    ov4 = one4(np.ones(N, dtype=bool))

    out = dict(schema=1, bi=bi, caliber="overnight+openchase", buy="close", sell="next_open", cost=COST,
               cells=cells, byb=byb, byg=byg, overall=ov,
               cells4=cells4, byb4=byb4, overall4=ov4,
               span=[str(int(days_sorted[0])), str(int(days_sorted[-1]))],
               days=int(len(days_sorted)),
               source=os.path.basename(cand_p) + " + bars_nfq(open)",
               built=time.strftime("%Y-%m-%d %H:%M:%S"))
    json.dump(out, open(out_p, "w", encoding="utf-8"), ensure_ascii=False, indent=1)

    print("\n== %s 隔夜口径（收盘买→次日开盘卖，扣 %.2f%%）==" % (bi, COST))
    print("%-6s %8s %8s %9s %8s" % ("格子", "n", "胜率%", "净期望%", "中位%"))
    for k in sorted(cells):
        c = cells[k]
        print("%-6s %8d %8.1f %+9.2f %+8.2f" % (k, c["n"], c["wr"], c["exp"], c["med"]))
    print("%-6s %8d %8.1f %+9.2f %+8.2f" % ("全池", ov["n"], ov["wr"], ov["exp"], ov["med"]))
    print("\n== %s 次日开盘追（open 买→T+N 收盘卖）==" % bi)
    print("%-6s %8s %6s %26s" % ("格子", "n", "T1胜率", "净期望 T1..T4"))
    for k in sorted(cells4):
        c = cells4[k]
        print("%-6s %8d %6.1f %26s" % (k, c["n"], c["wr"][0], " ".join("%+.2f" % x for x in c["exp"])))
    print("%-6s %8d %6.1f %26s" % ("全池", ov4["n"], ov4["wr"][0], " ".join("%+.2f" % x for x in ov4["exp"])))
    print("→ %s" % out_p)
    return 0


if __name__ == "__main__":
    sys.exit(main())
