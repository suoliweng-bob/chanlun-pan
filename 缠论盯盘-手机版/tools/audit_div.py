# -*- coding: utf-8 -*-
"""P1-5 体检：背驰面积比「按跨度归一」会改掉多少只票的判定。

背景：Data.divCalc 现在直接比 a2/a1（最近两个同向段的 MACD 柱面积之和），
两段跨度只要求 ≥3 根，长段面积天然更大 → 系统性低估长段背驰。
清单建议「面积按跨度归一（或改用 DIF 峰值/柱面积均值）」。

这里只回答一个问题：归一之后，多少只票的背驰判定会翻转，翻转方向是「多判」还是「少判」。
不改任何产线代码，只出对照。

用法：
    python3 audit_div.py            # 500 只
    python3 audit_div.py 1500       # 指定只数
"""
import json
import os
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
MM = os.path.join(HERE, "_bars_mm_qfq.npy")
MP = os.path.join(HERE, "_bars_mm_qfq.json")


def zz(o, h, l, pct=0.06):
    """与 check_stock.zigzag 同构，直接吃数组。返回 [(idx, 1=顶/0=底, price)]"""
    n = len(o)
    if n < 10:
        return []
    out, mode, hi, lo = [], 0, 0, 0
    for i in range(n):
        if mode >= 0:
            if h[i] >= h[hi]:
                hi = i
            if h[hi] > 0 and (h[hi] - l[i]) / h[hi] >= pct:
                out.append((hi, 1, h[hi]))
                mode, lo = -1, i
            else:
                mode = 1
        if mode < 0:
            if l[i] <= l[lo]:
                lo = i
            if l[lo] > 0 and (h[i] - l[lo]) / l[lo] >= pct:
                out.append((lo, 0, l[lo]))
                mode, hi = 1, i
    if mode > 0 and out and out[-1][1] == 0:
        out.append((n - 1, 1, h[-1]))
    elif mode < 0 and out and out[-1][1] == 1:
        out.append((n - 1, 0, l[-1]))
    return out


def ema(x, n):
    k = 2.0 / (n + 1)
    out = [x[0]]
    for v in x[1:]:
        out.append(v * k + out[-1] * (1 - k))
    return out


def macd_hist(cl):
    dif = [a - b for a, b in zip(ema(cl, 12), ema(cl, 26))]
    dea = ema(dif, 9)
    return [2 * (a - b) for a, b in zip(dif, dea)]


def judge(pts, hist, norm):
    """复刻 Data.divCalc。norm=True 时用「面积/跨度」。返回 ('底背驰'|'顶背驰'|'弱'|'柱缩'|'无'|'缺')"""
    n = len(pts)
    if n < 5:
        return "缺"
    k2 = -1
    for k in range(n - 2, 0, -1):
        if pts[k + 1][0] - pts[k][0] >= 3:
            k2 = k
            break
    k1 = -1
    for k in range(k2 - 2, 0, -2):
        if pts[k + 1][0] - pts[k][0] >= 3:
            k1 = k
            break
    if k1 < 0 or k2 < 0:
        return "缺"
    down = pts[k2][1] == 1
    a1 = a2 = 0.0
    for i in range(int(pts[k1][0]), min(int(pts[k1 + 1][0]) + 1, len(hist))):
        a1 += -min(hist[i], 0) if down else max(hist[i], 0)
    for i in range(int(pts[k2][0]), min(int(pts[k2 + 1][0]) + 1, len(hist))):
        a2 += -min(hist[i], 0) if down else max(hist[i], 0)
    if a1 <= 0 or a2 <= 0:
        return "缺"
    if norm:
        l1 = max(1, pts[k1 + 1][0] - pts[k1][0] + 1)
        l2 = max(1, pts[k2 + 1][0] - pts[k2][0] + 1)
        ratio = (a2 / l2) / (a1 / l1)
    else:
        ratio = a2 / a1
    new_ext = pts[k2 + 1][2] < pts[k1 + 1][2] if down else pts[k2 + 1][2] > pts[k1 + 1][2]
    if ratio < 0.75 and new_ext:
        return "底背驰" if down else "顶背驰"
    if ratio < 0.9 and new_ext:
        return "弱"
    if ratio < 0.9:
        return "柱缩"
    return "无"


def main():
    lim = int(sys.argv[1]) if len(sys.argv) > 1 else 500
    arr = np.load(MM, mmap_mode="r")
    meta = json.load(open(MP, encoding="utf-8"))
    codes, off = meta["codes"], meta["offsets"]
    idx = list(range(len(codes)))
    rnd = np.random.RandomState(20261202)
    rnd.shuffle(idx)
    idx = idx[:lim]

    stat = {}
    flip = 0
    tot = 0
    samples = []
    for k in idx:
        blk = np.asarray(arr[off[k]:off[k + 1]])
        if blk.shape[0] < 60:
            continue
        o, h, l, c = blk[:, 1], blk[:, 2], blk[:, 3], blk[:, 4]
        pts = zz(o, h, l)
        if len(pts) < 5:
            continue
        hist = macd_hist(list(c))
        j0 = judge(pts, hist, False)
        j1 = judge(pts, hist, True)
        if j0 == "缺" or j1 == "缺":
            continue
        tot += 1
        stat[j0] = stat.get(j0, 0) + 1
        if j0 != j1:
            flip += 1
            if len(samples) < 8:
                samples.append((codes[k], j0, j1))
    print("样本 %d 只（有足够笔与柱）" % tot)
    print("原始口径判定分布：", dict(sorted(stat.items(), key=lambda x: -x[1])))
    print("翻转 %d 只（%.1f%%）" % (flip, 100.0 * flip / max(1, tot)))
    for s in samples:
        print("  %s  原=%s  →  归一=%s" % s)


if __name__ == "__main__":
    main()
