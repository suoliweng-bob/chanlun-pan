# -*- coding: utf-8 -*-
"""κ 连续化回测研究（只研究、不写生产逻辑）。

问题：弱市闸门当前是 breadth<0.40 的二元硬切换（全放行/全抑制）。
本脚本把历史每个交易日按市场宽度分档，统计各档全市场等权 T+1~T+4 净期望（收盘买、扣双边 0.15%），
看净期望与 breadth 是平滑渐变还是在 40% 处真有跳变，判断连续化是否有客观收益。

产物：tools/kappa_continuity.json
"""
import os
import glob
import json
import time

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
BARS = os.path.join(HERE, "cache", "bars_nfq")
COST_PCT = 0.15
COST = COST_PCT / 100.0

# 分档边界（含 40% 附近的细档，专门看跳变）
EDGES = [0.0, 0.20, 0.30, 0.35, 0.40, 0.45, 0.50, 0.60, 1.01]


def say(m):
    print("[%s] %s" % (time.strftime("%H:%M:%S"), m), flush=True)


def main():
    breadth = json.load(open(os.path.join(HERE, "breadth.json"), encoding="utf-8"))
    cal = sorted(breadth.keys())
    didx = {d: i for i, d in enumerate(cal)}
    nd = len(cal)
    br = np.array([breadth[d] for d in cal], dtype=np.float64)

    sums = np.zeros((4, nd))
    cnt = np.zeros((4, nd), dtype=np.int64)

    files = glob.glob(os.path.join(BARS, "*.json"))
    say("遍历 %d 只票、%d 个交易日" % (len(files), nd))
    for n, fp in enumerate(files):
        try:
            rows = json.load(open(fp))
        except Exception:
            continue
        dates = [r[0] for r in rows]
        closes = np.array([float(r[4]) for r in rows], dtype=np.float64)
        if closes.size < 2 or np.any(closes <= 0):
            continue
        gidx = np.array([didx[d] for d in dates if d in didx], dtype=np.int64)
        if gidx.size < 2:
            continue
        # 仅保留在全局日历里的位置（对齐）
        keep = np.array([d in didx for d in dates], dtype=bool)
        cl = closes[keep]
        for k in range(1, 5):
            if cl.size <= k:
                break
            ret = cl[k:] / cl[:-k] - 1.0 - COST          # 起始日收盘买、T+k 收盘卖，扣成本
            gi = gidx[:-k]
            np.add.at(sums[k - 1], gi, ret)
            np.add.at(cnt[k - 1], gi, 1)
        if (n + 1) % 1000 == 0:
            say("  已处理 %d/%d" % (n + 1, len(files)))

    day_mean = np.full((4, nd), np.nan)
    for k in range(4):
        m = cnt[k] > 0
        day_mean[k][m] = sums[k][m] / cnt[k][m]

    # 按 breadth 分档统计
    bins = []
    for b in range(len(EDGES) - 1):
        lo, hi = EDGES[b], EDGES[b + 1]
        sel = (br >= lo) & (br < hi)
        rec = {"lo": lo, "hi": hi, "days": int(sel.sum())}
        for k in range(4):
            v = day_mean[k][sel]
            v = v[~np.isnan(v)]
            rec["t%d_mean" % (k + 1)] = round(float(v.mean()) * 100, 3) if v.size else None
            rec["t%d_pos" % (k + 1)] = round(float((v > 0).mean()) * 100, 1) if v.size else None
        bins.append(rec)

    # 二元口径对照（<40 vs >=40），与连续化候选对比
    summary = {}
    for name, sel in (("weak_lt40", br < 0.40), ("strong_ge40", br >= 0.40)):
        summary[name] = {"days": int(sel.sum())}
        for k in range(4):
            v = day_mean[k][sel]
            v = v[~np.isnan(v)]
            summary[name]["t%d" % (k + 1)] = round(float(v.mean()) * 100, 3) if v.size else None

    out = {"n_days": nd, "edges": EDGES, "bins": bins, "binary": summary,
           "cost_pct": COST_PCT}
    json.dump(out, open(os.path.join(HERE, "kappa_continuity.json"), "w", encoding="utf-8"),
              ensure_ascii=False, indent=1)

    say("\n按 breadth 分档（净期望%，T+1/T+2/T+3/T+4）：")
    for r in bins:
        vals = [r["t%d_mean" % k] for k in range(1, 5)]
        print("  %4.2f-%4.2f 天%4d | %s" % (
            r["lo"], r["hi"], r["days"],
            " ".join("%+6.2f" % v if v is not None else "  n/a " for v in vals)))
    say("\n二元对照：" + json.dumps(summary, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
