#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""跟踪规则历史样本校准（只读离线分析，不进交付链路、不产生线上表）。

口径对齐 strong_window_stats.py：在 nfq_samples.npz 历史样本（2021-2026，5191 票）
上复算强榜家族掩码，用入选日截面（ch/ma5d/vr）与 T+1~T+4 收益/回撤，评估：
  · 回落归档阈值（DROP_FROM_HIGH）在走妖/掉队子集的回撤分界；
  · 入选日距 MA5 位置与后续 T+4 表现；
  · 入选日量比 vr 高低对走妖/掉队的区分度（量能辅助是否值得做硬条件）；
  · 走妖子集逐日节奏（顶点/上涨率），支撑跟踪窗口。

注意样本结构限制：npz 只存入选日截面 + T+1~T+4 收益/回撤，没有逐日档位与逐日量能；
“连续两日 bad”“放量跌破”这类逐日规则需回 bars_nfq 逐票回放，本脚本不覆盖。
样本 n<40 只陈列不下结论；历史表现非预测，不构成买卖建议。
"""
import json
import os
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, "cache", "bars_nfq")
z = np.load(os.path.join(HERE, "nfq_samples.npz"), allow_pickle=True)
d = z["d"].astype(np.int64); sk = z["sk"].astype(np.int64)
f = z["f"].astype(np.float64); mae = z["mae"].astype(np.float64)
ch = z["ch"].astype(np.float64); ma5d = z["ma5d"].astype(np.float64)
vr = z["vr"].astype(np.float64); day = z["day"].astype(np.int64)
codes = z["codes"]; ok = z["ok"].astype(np.int8)
DIX = {int(x): i for i, x in enumerate(day)}

# 复算连板高度（对齐窗口统计脚本阈值）
LU = np.zeros((len(codes), len(day)), np.int16)
for si, code in enumerate(codes):
    p = os.path.join(CACHE, str(code) + ".json")
    if not os.path.exists(p):
        continue
    try:
        arr = json.load(open(p, encoding="utf-8"))
    except Exception:
        continue
    thr = 29.5 if str(code).startswith(("8", "4", "92")) else (
        19.5 if str(code).startswith(("30", "688", "689")) else 9.5)
    prev, streak = 0.0, 0
    for it in arr:
        try:
            dt = int(it[0]); cl = float(it[4])
        except Exception:
            continue
        di = DIX.get(dt)
        if di is None or prev <= 0:
            prev = cl; continue
        g = (cl / prev - 1) * 100
        streak = streak + 1 if g >= thr else 0
        LU[si, di] = min(streak, 200)
        prev = cl

lu = LU[sk, d]
prev_lu = np.where(d > 0, LU[sk, np.maximum(d - 1, 0)], 0)
brk = (prev_lu >= 1) & (lu == 0)
shou = (prev_lu >= 2) & (lu == 0) & (ch <= -4)
pb = brk & (((prev_lu >= 3) & (ch >= -6) & (ch <= 6))
            | ((prev_lu == 1) & (ch >= -2) & (ch <= 3)))
POOLS = {"回踩承接": pb, "首阴回调": shou, "断板整体": brk}

GOOD_MIN, BAD_MAX = 15.0, -4.0  # 走妖 T+4≥15%，掉队 T+4≤-4%（对齐台账成妖/掉队口径）


def pct(x, p):
    x = np.sort(x)
    return x[int(p * (len(x) - 1))] if len(x) else float("nan")


def report(mask, name):
    m = mask & ok[:, 3].astype(bool)
    n = int(m.sum())
    if n == 0:
        print("\n## %s  n=0" % name); return
    F, M, VR, M5 = f[m], mae[m], vr[m], ma5d[m]
    good = F[:, 3] >= GOOD_MIN
    bad = F[:, 3] <= BAD_MAX
    print("\n## %s  n=%d  走妖 %.1f%%  掉队 %.1f%%" % (
        name, n, good.mean() * 100, bad.mean() * 100))

    print("  [T+4 最大回撤分位]")
    for lab, g in [("走妖", good), ("掉队", bad), ("其余", ~good & ~bad)]:
        if g.sum() == 0: continue
        x = M[g, 3]
        print("    %-4s n=%5d 中位 %.1f%% 25%%=%.1f%% 75%%=%.1f%% 最差 %.1f%%"
              % (lab, g.sum(), np.median(x), pct(x, .25), pct(x, .75), x.min()))

    print("  [入选日距 MA5]")
    for lo, hi, lab in [(-99, -5, "MA5下>5%"), (-5, 0, "MA5下0-5%"),
                        (0, 5, "MA5上0-5%"), (5, 99, "MA5上>5%")]:
        g = (M5 >= lo) & (M5 < hi)
        if g.sum() == 0: continue
        print("    %-10s n=%5d T+4均收 %6.2f%% 走妖 %.1f%% 掉队 %.1f%%"
              % (lab, g.sum(), F[g, 3].mean(), good[g].mean() * 100, bad[g].mean() * 100))

    print("  [入选日量比 vr]")
    for lo, hi, lab in [(0, .8, "缩量<0.8"), (.8, 1.2, "平量0.8-1.2"),
                        (1.2, 1.6, "放量1.2-1.6"), (1.6, 99, "巨量≥1.6")]:
        g = (VR >= lo) & (VR < hi)
        if g.sum() == 0: continue
        print("    %-12s n=%5d T+4均收 %6.2f%% 走妖 %.1f%% 掉队 %.1f%% 回撤 %.2f%%"
              % (lab, g.sum(), F[g, 3].mean(), good[g].mean() * 100,
                 bad[g].mean() * 100, M[g, 3].mean()))

    print("  [走妖子集逐日节奏]")
    for i in range(4):
        gi = good
        print("    T+%d 均收 %6.2f%% 上涨率 %.1f%%"
              % (i + 1, F[gi, i].mean(), (F[gi, i] > 0).mean() * 100))


for k, m in POOLS.items():
    report(m, k)

print("""
== 校准结论（断板整体历史样本，口径见上）==
1. 回落归档线：走妖子集 T+4 回撤中位约 -2.4%（25% 分位 -4.9%），掉队中位约 -11.8%
   （75% 分位 -8.7%）；分界大致在 -5%~-8%。现网 DROP_FROM_HIGH=10% 偏宽，可向 8% 收；
   注意 mae 为 T+4 区间最大回撤，与“从跟踪期最高收盘回落”口径略有差，需逐票回放复核。
2. MA5 位置：入选日在 MA5 上 0-5% 掉队率最低；破 MA5 与走弱相关但非强线性，不作硬破位线。
3. 量能：入选日缩量(<0.8)掉队率最高、均收最差；平量走妖率最高；分组区分度有限，
   量能宜作软标记，不建议作为硬归档条件；“放量跌破”属逐日规则，待逐票回放。
4. 走妖节奏：T+1 即显强（均收约 +5%、约 78% 上涨），T+2 起连续走高，顶点多落在 T+4；
   支撑“T+1 承接强的留跟踪、至少跟到 T+4”。
5. 样本结构限制：npz 无逐日档位/逐日量能，“连续两日 bad”“放量跌破”需回 bars_nfq 逐票回放，
   不在本脚本结论内。
""")
