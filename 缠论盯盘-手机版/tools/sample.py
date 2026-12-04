#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""样本层：候选样本体检 + 样本内/样本外对照。

和 gen_winrate_bi.py 的分工：
  gen 负责「建线上表」，口径一旦定死就不该乱动；
  sample 负责「体检」，回答三个问题：
    1. 这批样本够不够、覆盖多少天、T+4 有价的占多少（缺价会系统性低估）
    2. 样本内（IS）和样本外（OOS，默认最近 120 个交易日）的期望差多少——差得太多说明参数在拟合历史
    3. 每个结构档的表现是否还在同一个方向——某档由正转负，就该单独看，而不是整池一刀切

它不改任何线上文件，只输出一份检查报告，供改参数前后对比。

用法：
  python3 sample.py strict                    # 默认 OOS=120 天
  python3 sample.py zigzag --oos 250 -o x.json
  python3 sample.py strict --file _cand_strict.jsonl   # 指定样本文件

注意：回放正在写 _cand2_*.jsonl 时读到的只是已落盘的部分，脚本会比对文件末尾日期给出提示。
"""
import argparse
import json
import os
import sys
import time

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
COST = 0.15


def load_mm():
    arr = np.load(os.path.join(HERE, "_bars_mm.npy"), mmap_mode="r")
    meta = json.load(open(os.path.join(HERE, "_bars_mm.json"), encoding="utf-8"))
    return arr, {c: i for i, c in enumerate(meta["codes"])}, meta["offsets"]


def load_cand(path):
    day, codei, t1, bb = [], [], [], []
    codes, cidx = [], {}
    n_bad = 0
    with open(path, encoding="utf-8") as f:
        for ln in f:
            p = ln.rstrip("\n").split("\t")
            if len(p) < 4:
                n_bad += 1
                continue
            try:
                d, c, g, b = int(p[0]), p[1], int(p[2]), int(p[3])
            except ValueError:
                n_bad += 1
                continue
            ci = cidx.get(c)
            if ci is None:
                ci = len(codes)
                cidx[c] = ci
                codes.append(c)
            day.append(d)
            codei.append(ci)
            t1.append(g)
            bb.append(b)
    return (np.array(day, np.int64), np.array(codei, np.int32),
            np.array(t1, np.int8), np.array(bb, np.int8), codes, n_bad)


def fwd_returns(day, codei, codes):
    """T+1..T+4 收盘收益（%），已扣成本；T+4 无价的记为 NaN。"""
    arr, midx, moff = load_mm()
    N = len(day)
    F = np.full((N, 4), np.nan, np.float32)
    order = np.argsort(codei, kind="stable")
    pos = 0
    while pos < N:
        ci = int(codei[order[pos]])
        j = pos
        while j < N and int(codei[order[j]]) == ci:
            j += 1
        rows = order[pos:j]
        pos = j
        mi = midx.get(codes[ci])
        if mi is None:
            continue
        blk = arr[moff[mi]:moff[mi + 1]]
        if blk.shape[0] < 2:
            continue
        dts = blk[:, 0].astype(np.int64)
        cls = blk[:, 4].astype(np.float64)
        dd = day[rows]
        i = np.searchsorted(dts, dd, side="right") - 1
        i = np.clip(i, 0, len(dts) - 1)
        good = dts[i] == dd
        base = np.where(good, cls[i], np.nan)
        for k in range(1, 5):
            jj = i + k
            ok = good & (jj < len(dts))
            val = np.where(ok, (cls[np.clip(jj, 0, len(dts) - 1)] / base - 1) * 100 - COST, np.nan)
            F[rows, k - 1] = val
    return F


def stats(F, mask):
    m = mask & np.isfinite(F[:, 3])
    n = int(m.sum())
    if n == 0:
        return None
    e = F[m].astype(np.float64)
    mu = np.nanmean(e, axis=0)
    sd = np.nanstd(e, axis=0, ddof=1)
    se = np.where(sd > 0, sd / np.sqrt(max(n, 2)), np.nan)
    t = np.where(np.isfinite(se) & (se > 0), mu / se, np.nan)
    return dict(n=n,
                exp=[round(float(x), 3) for x in mu],
                wr=[round(float(x), 1) for x in (e > 0).mean(0) * 100],
                t=[round(float(x), 2) if np.isfinite(x) else None for x in t])


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("bi")
    ap.add_argument("--file", default="")
    ap.add_argument("--oos", type=int, default=120, help="样本外取最近多少个交易日")
    ap.add_argument("--min-n", type=int, default=30)
    ap.add_argument("-o", "--out", default="")
    a = ap.parse_args()

    path = a.file or os.path.join(HERE, "_cand2_%s.jsonl" % a.bi)
    if not os.path.exists(path):
        path = os.path.join(HERE, "_cand_%s.jsonl" % a.bi)
    if not os.path.exists(path):
        print("找不到样本文件：_cand2_%s.jsonl / _cand_%s.jsonl" % (a.bi, a.bi))
        return 1

    t0 = time.time()
    day, codei, t1, bb, codes, n_bad = load_cand(path)
    if len(day) == 0:
        print("样本为空")
        return 1
    days = np.array(sorted(set(day.tolist())), np.int64)
    age_min = (time.time() - os.path.getmtime(path)) / 60.0
    print("文件 %s" % os.path.basename(path))
    print("记录 %d 行 / %d 只 / %d 个交易日（%d~%d）/ 解析失败 %d 行"
          % (len(day), len(codes), len(days), days[0], days[-1], n_bad))
    if age_min < 30:
        print("[提示] 文件 %.0f 分钟前还在写，样本可能不完整；回放跑完再体检更准" % age_min)

    F = fwd_returns(day, codei, codes)
    ok = np.isfinite(F[:, 3])
    print("T+4 有价 %d 行（%.1f%%），缺价 %d 行；耗时 %.1fs"
          % (int(ok.sum()), ok.sum() * 100.0 / len(day), int((~ok).sum()), time.time() - t0))
    if (~ok).mean() > 0.2:
        print("[警告] 缺价超过 20%%，样本可能被停牌/退市/尾部截断拉偏")

    oos_days = set(days[-a.oos:].tolist()) if a.oos > 0 else set()
    is_mask = ~np.isin(day, list(oos_days)) if oos_days else np.ones(len(day), bool)
    oos_mask = np.isin(day, list(oos_days)) if oos_days else np.zeros(len(day), bool)

    out = {"bi": a.bi, "file": os.path.basename(path),
           "days": [int(days[0]), int(days[-1])], "n_days": int(len(days)),
           "n_rows": int(len(day)), "n_valid": int(ok.sum()),
           "oos_days": int(len(oos_days)), "cost": COST,
           "all": stats(F, np.ones(len(day), bool)),
           "is": stats(F, is_mask), "oos": stats(F, oos_mask),
           "by_grade": {}, "verdict": []}

    print("\n窗口          全样本 exp        IS exp         OOS exp      OOS t")
    for k in range(4):
        row = []
        for part in ("all", "is", "oos"):
            s = out[part]
            row.append(s["exp"][k] if s else float("nan"))
        ot = out["oos"]["t"][k] if out["oos"] else None
        print("T+%-2d   %10.3f  %12.3f  %12.3f  %8s" % (k + 1, row[0], row[1], row[2], ot))

    for g, gl in enumerate("ABC"):
        s_all = stats(F, t1 == g)
        s_oos = stats(F, (t1 == g) & oos_mask)
        if not s_all or s_all["n"] < a.min_n:
            out["by_grade"][gl] = {"skip": "n<%d" % a.min_n}
            continue
        rec = {"n": s_all["n"], "exp": s_all["exp"], "t": s_all["t"]}
        if s_oos and s_oos["n"] >= a.min_n:
            rec["oos"] = s_oos
        out["by_grade"][gl] = rec

    # 结论只写客观判据，不代替人做决定
    s_all, s_oos = out["all"], out["oos"]
    if s_all and s_oos:
        for k in range(4):
            d = s_oos["exp"][k] - s_all["exp"][k]
            if abs(d) >= 0.3:
                out["verdict"].append(
                    "T+%d 样本外比全样本差 %.2f 个百分点，参数可能偏拟合历史" % (k + 1, -d)
                    if d < 0 else
                    "T+%d 样本外比全样本好 %.2f 个百分点，近期环境更配合" % (k + 1, d))
    if s_oos and all(x is not None and x < 1.5 for x in s_oos["t"]):
        out["verdict"].append("样本外四个窗口都不显著（t<1.5），判定表不宜给强结论")

    print("\n结构档（全样本 n / T+4 exp / T+4 t）：")
    for gl in "ABC":
        r = out["by_grade"].get(gl, {})
        if "skip" in r:
            print("  %s  %s" % (gl, r["skip"]))
        else:
            print("  %s  n=%-7d T+4 %+.3f%%  t=%s" % (gl, r["n"], r["exp"][3], r["t"][3]))
    for v in out["verdict"]:
        print("[结论] %s" % v)

    outp = a.out or os.path.join(HERE, "sample_check_%s.json" % a.bi)
    json.dump(out, open(outp, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    print("\n已写 %s" % os.path.basename(outp))
    return 0


if __name__ == "__main__":
    sys.exit(main())
