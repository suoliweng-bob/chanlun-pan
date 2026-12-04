#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""改前/改后笔均的判定尺：差异 ≤ 1 个标准误 = 持平。

为什么废掉「0.05pp 红线」：
  0.05pp 是绝对阈值。它同时错在两个方向——
  (1) 样本小的时候，单笔收益的抽样误差本身就有零点几个 pp，
      0.05pp 的差异纯属噪声，却被判成「改造让效果变差」，逼人回滚好改动；
  (2) 样本大的时候，0.05pp 又可能变成真实但毫无经济意义的变化。
  正确的尺子是标准误：差异要拿「它能被测量的精度」去比，而不是拿一个
  与样本量无关的常数去比。

判据（两组独立样本的均值差，保守口径）：
  se_diff = sqrt(se_a^2 + se_b^2)
  |mean_a - mean_b| <= 1 * se_diff  →  持平（噪声内）
  否则                               →  显著（方向由符号给）

注意「保守」二字的含义：排序键改造的两组票高度重叠，真实的标准误通常比
独立样本口径更小，所以这条判据偏向「更不容易判显著」，即更容易判持平。
对验收来说这是安全方向——宁可放过一次噪声，不要误杀一次改进。

用法：
  python3 tol.py --a-mean 0.94 --a-sd 3.1 --a-n 1200 \\
                 --b-mean 1.00 --b-sd 3.1 --b-n 1200
  python3 tol.py --a-file a.npy --b-file b.npy      # 直接喂两组单笔收益
产物：仅标准输出（给人和脚本读），不写文件。
"""
import argparse
import sys

import numpy as np


def se_of(sd, n):
    """均值标准误。n<=1 时无从估计，返回 inf（= 永远判不出显著）。"""
    n = float(n)
    if n <= 1:
        return float("inf")
    return float(sd) / (n ** 0.5)


def judge(ma, sea, mb, seb, k=1.0):
    """返回 (结论, 均值差, 差值标准误, 倍数)。

    结论取 'flat'（持平）/ 'better' / 'worse'，以 b 为改后、a 为改前。
    'better' 指改后均值更高且超出 k 个标准误。
    """
    d = mb - ma                      # 改后 - 改前
    sed = (sea ** 2 + seb ** 2) ** 0.5
    if not np.isfinite(sed) or sed <= 0:
        return "flat", d, sed, 0.0
    t = abs(d) / sed
    if t <= k:
        return "flat", d, sed, t
    return ("better" if d > 0 else "worse"), d, sed, t


def line(tag_a, tag_b, ma, sea, mb, seb, k=1.0):
    c, d, sed, t = judge(ma, sea, mb, seb, k)
    cn = {"flat": "持平（噪声内）", "better": "变好（显著）", "worse": "变差（显著）"}[c]
    return ("%s → %s：笔均 %+.3f%% → %+.3f%%，差 %+.3fpp，"
            "差值标准误 %.3fpp，%.2f 倍 → %s"
            % (tag_a, tag_b, ma, mb, d, sed, t, cn))


def main():
    ap = argparse.ArgumentParser(add_help=True)
    ap.add_argument("--a-mean", type=float)
    ap.add_argument("--a-sd", type=float)
    ap.add_argument("--a-n", type=float)
    ap.add_argument("--b-mean", type=float)
    ap.add_argument("--b-sd", type=float)
    ap.add_argument("--b-n", type=float)
    ap.add_argument("--a-file")
    ap.add_argument("--b-file")
    ap.add_argument("--a-tag", default="改前")
    ap.add_argument("--b-tag", default="改后")
    ap.add_argument("--k", type=float, default=1.0, help="标准误倍数，默认 1.0")
    a = ap.parse_args()

    if a.a_file and a.b_file:
        xa = np.asarray(np.load(a.a_file), dtype=float)
        xb = np.asarray(np.load(a.b_file), dtype=float)
        ma, sa, na = float(xa.mean()), float(xa.std(ddof=1)), len(xa)
        mb, sb, nb = float(xb.mean()), float(xb.std(ddof=1)), len(xb)
    else:
        if None in (a.a_mean, a.a_sd, a.a_n, a.b_mean, a.b_sd, a.b_n):
            ap.error("要么给两对 --*-file，要么把 --*-mean/--*-sd/--*-n 六个都填上")
        ma, sa, na = a.a_mean, a.a_sd, a.a_n
        mb, sb, nb = a.b_mean, a.b_sd, a.b_n

    print(line(a.a_tag, a.b_tag, ma, se_of(sa, na), mb, se_of(sb, nb), a.k))
    return 0


if __name__ == "__main__":
    sys.exit(main())
