#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""笔中枢 vs 段中枢：能不能拿来当「结构支撑位」。

背景：页面上的「日线 ZG/ZD」现在是取最后 3 笔重叠——那是**次级别**中枢。
补了线段之后才有本级别中枢（3 段重叠）。止损位该挂哪个，得先看两组数：
  1. 中枢离现价多远（太远挂不上，太近一碰就穿）
  2. 中枢有多宽（太窄等于没有）
  3. 现价在不在中枢里

注意：两者时间跨度差一个量级（3 笔 vs 3 段 ≈ 快 10 倍），所以「位置差」本身不算错，
只说明它们不是同一个东西、不能互相替代。这里不做「谁更准」的结论——那要有到期收益才谈得上。

用法：
  python3 audit_zs.py            # 抽 200 只
  python3 audit_zs.py 000001     # 指定
  python3 audit_zs.py --n=500
"""
import os
import random
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from seg import seg, clean  # noqa: E402
from audit_seg import load_mm, zigzag  # noqa: E402


def zs_pts(p):
    """端点价格序列 → 最后三段重叠 (zg, zd)。与 Data.java 笔中枢同一套写法。"""
    if len(p) < 4:
        return None
    q = p[-4:]
    lo = [min(q[i], q[i + 1]) for i in range(3)]
    hi = [max(q[i], q[i + 1]) for i in range(3)]
    zd, zg = max(lo), min(hi)
    return (zg, zd) if zg > zd else None


def pct(v, ref):
    return 100.0 * v / ref if ref > 0 else 0.0


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    n, pctbi = 200, 0.06
    for a in sys.argv[1:]:
        if a.startswith("--n="):
            n = int(a.split("=")[1])
        if a.startswith("--pct="):
            pctbi = float(a.split("=")[1])
    arr, idx, off = load_mm()
    codes = args if args else random.Random(950).sample(sorted(idx), min(n, len(idx)))

    rows, skip = [], 0
    for code in codes:
        if code not in idx:
            skip += 1
            continue
        i = idx[code]
        a = off[i]
        b = off[i + 1] if i + 1 < len(off) else len(arr)
        blk = arr[a:b]
        if len(blk) < 120:
            skip += 1
            continue
        px = float(blk[-1, 4])
        if px <= 0:
            skip += 1
            continue
        bi = clean(zigzag(blk[:, 2].astype(float), blk[:, 3].astype(float), pctbi))
        if len(bi) < 8:
            skip += 1
            continue
        segs = seg(bi)
        bp = [x[2] for x in bi]
        sp = [segs[0][3]] + [x[4] for x in segs]
        bb = zs_pts(bp[:-1])      # 笔中枢（确认档，与页面同口径）
        ss = zs_pts(sp[:-1])      # 段中枢（确认档，去掉末段终点）
        if ss and (ss[0] - ss[1]) / px < 0.012:
            ss = None             # 与日线中枢同一道 1.2% 宽度门限
        if bb is None:
            skip += 1
            continue
        rows.append((code, px, bb, ss, len(segs)))

    def st(v):
        if not v:
            return "—"
        a = np.array(v, dtype=float)
        return "中位 %.2f%%  P25 %.2f%%  P75 %.2f%%" % (
            np.median(a), np.percentile(a, 25), np.percentile(a, 75))

    print("样本 %d 只（跳过 %d：笔或中枢不足）" % (len(rows), skip))
    if not rows:
        return 0

    have = [r for r in rows if r[3]]
    print("段中枢算得出：%d 只（%.1f%%）；算不出 = 三段不重叠或宽度 <1.2%%"
          % (len(have), 100.0 * len(have) / len(rows)))

    # 1) 中枢宽度
    bw = [pct(b[0] - b[1], px) for _c, px, b, _s, _k in rows]
    sw = [pct(s[0] - s[1], px) for _c, px, _b, s, _k in have]
    print("\n【中枢宽度（占现价 %）】")
    print("  笔中枢（3 笔）：%s" % st(bw))
    print("  段中枢（3 段）：%s" % st(sw))

    # 2) 离现价的距离：中枢上沿距现价、下沿距现价
    def dist(h, px, up):
        return pct(h - px, px) if up else pct(px - h, px)

    b_up = [dist(b[0], px, True) for _c, px, b, _s, _k in rows]
    b_dn = [dist(b[1], px, False) for _c, px, b, _s, _k in rows]
    s_up = [dist(s[0], px, True) for _c, px, _b, s, _k in have]
    s_dn = [dist(s[1], px, False) for _c, px, _b, s, _k in have]
    print("\n【中枢上沿在现价上方多少（正=在上方，负=已被突破）】")
    print("  笔中枢 ZG：%s" % st(b_up))
    print("  段中枢 ZG：%s" % st(s_up))
    print("\n【中枢下沿在现价下方多少（正=在下方，负=已跌破）】")
    print("  笔中枢 ZD：%s" % st(b_dn))
    print("  段中枢 ZD：%s" % st(s_dn))

    # 3) 现价是否落在中枢里
    binb = sum(1 for _c, px, b, _s, _k in rows if b[1] <= px <= b[0])
    sinb = sum(1 for _c, px, _b, s, _k in have if s[1] <= px <= s[0])
    print("\n【现价在中枢内】")
    print("  笔中枢内：%d 只（%.1f%%）" % (binb, 100.0 * binb / len(rows)))
    print("  段中枢内：%d 只（%.1f%%）" % (sinb, 100.0 * sinb / max(1, len(have))))

    # 4) 下沿差距：拿 ZD 当止损，两者差多少
    gap = [abs(s[1] - b[1]) / px * 100 for _c, px, b, s, _k in have]
    print("\n【ZD 差距（段 vs 笔，占现价 %）——这就是「止损挂哪个」的差】")
    print("  %s" % st(gap))
    k = sum(1 for g in gap if g >= 3)
    print("  差 ≥3%%：%d 只（%.1f%%）；≥5%%：%d 只（%.1f%%）"
          % (k, 100.0 * k / len(gap), sum(1 for g in gap if g >= 5),
             100.0 * sum(1 for g in gap if g >= 5) / len(gap)))

    print("\n【明细（前 12，px 排序）】")
    for code, px, b, s, k in sorted(rows, key=lambda r: r[1])[:12]:
        sa = ("段[%7.2f %7.2f]" % (s[1], s[0])) if s else "段[    —      —  ]"
        print("  %s px %8.2f  笔[%7.2f %7.2f] %5.2f%%  %s 段数 %d"
              % (code, px, b[1], b[0], pct(b[0] - b[1], px), sa, k))
    return 0


if __name__ == "__main__":
    sys.exit(main())
