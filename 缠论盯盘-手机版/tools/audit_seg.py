#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""线段抽检：把笔合并成段，打印段端点，供人工核对。

用途：P0-2 路线 B 的验收工具。段算法对不对，不能只看「跑通了」，
必须看端点在 K 线上是否落在该落的地方（尤其缺口段、一笔成段两种边界）。

输入：tools/_bars_mm_qfq.npy（前复权日线，列 = date, open, high, low, close, vol）
用法：
  python3 audit_seg.py                  # 默认抽 20 只
  python3 audit_seg.py 000001 600519     # 指定票
  python3 audit_seg.py --pct 0.09        # 换笔阈值
"""
import json
import os
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from seg import seg, check, clean  # noqa: E402


def load_mm():
    arr = np.load(os.path.join(HERE, "_bars_mm_qfq.npy"), mmap_mode="r")
    meta = json.load(open(os.path.join(HERE, "_bars_mm_qfq.json"), encoding="utf-8"))
    return arr, {c: i for i, c in enumerate(meta["codes"])}, meta["offsets"]


def zigzag(h, l, pct):
    """与 Tech.zigzag 同一套逻辑（6% 阈值笔）。"""
    out = []
    n = len(h)
    if n < 10:
        return out
    mode, hi, lo = 0, 0, 0
    for i in range(n):
        if mode >= 0:
            if h[i] >= h[hi]:
                hi = i
            if h[hi] > 0 and (h[hi] - l[i]) / h[hi] >= pct:
                out.append((hi, 1, float(h[hi])))
                mode, lo = -1, i
            else:
                mode = 1
        if mode < 0:
            if l[i] <= l[lo]:
                lo = i
            if l[lo] > 0 and (h[i] - l[lo]) / l[lo] >= pct:
                out.append((lo, 0, float(l[lo])))
                mode, hi = 1, i
    if mode > 0 and out and out[-1][1] == 0:
        out.append((n - 1, 1, float(h[n - 1])))
    elif mode < 0 and out and out[-1][1] == 1:
        out.append((n - 1, 0, float(l[n - 1])))
    return out


def ymd(v):
    try:
        s = str(int(v))
        return "%s-%s-%s" % (s[:4], s[4:6], s[6:8])
    except Exception:
        return str(v)


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    pct = 0.06
    for a in sys.argv[1:]:
        if a.startswith("--pct"):
            pct = float(a.split("=")[1]) if "=" in a else pct
    arr, idx, off = load_mm()
    codes = args if args else list(idx)[:20]
    tot_bi = tot_seg = bad = 0
    for code in codes:
        if code not in idx:
            print("%s 不在 memmap 里" % code)
            continue
        i = idx[code]
        a = off[i]
        b = off[i + 1] if i + 1 < len(off) else len(arr)
        blk = arr[a:b]
        if len(blk) < 60:
            print("%s 日线不足 60 根，跳过" % code)
            continue
        h = blk[:, 2].astype(float)
        l = blk[:, 3].astype(float)
        d = blk[:, 0]
        bi = clean(zigzag(h, l, pct))
        segs = seg(bi)
        errs = check(bi, segs)
        tot_bi += len(bi)
        tot_seg += len(segs)
        if errs:
            bad += 1
        print("\n%s  笔 %d 段 %d%s" % (code, len(bi), len(segs),
                                       "  ‼ " + "; ".join(errs) if errs else "  ✓"))
        for k, (s, e, dr, p0, p1) in enumerate(segs):
            tail = ""
            if k == len(segs) - 1 and (p1 - p0) * dr < 0:
                tail = "  （末段进行中，方向待段确认）"
            print("  段%d %s→%s %s %8.2f→%8.2f  %d笔%s" % (
                k + 1, ymd(d[int(bi[s][0])]), ymd(d[int(bi[e][0])]),
                "向上" if dr > 0 else "向下", p0, p1, e - s, tail))
    if codes:
        print("\n合计：%d 只，笔均 %.1f，段均 %.1f，结构自检失败 %d 只"
              % (len(codes), tot_bi / max(1, len(codes)), tot_seg / max(1, len(codes)), bad))
    return 0


if __name__ == "__main__":
    sys.exit(main())
