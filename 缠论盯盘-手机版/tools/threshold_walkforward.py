# -*- coding: utf-8 -*-
"""闸门阈值 walk-forward 研究（只研究、不写生产）。

选阈值规则（事先锁定）：在目标年之前的历史日数据上，对每个候选阈值计算放行组 T+2 平均净期望，
选满足「净期望 ≥ 0」的最低（最宽松）阈值；若无一满足，选最严阈值（近乎全拦）。
把该阈值应用到目标年，记录实际放行日 T+1~T+4 净期望、胜率、放行天数。

对照：固定 0.40（现状）、walk-forward、事后最优（全样本 T+2 最高，仅作上界，量化数据窥探偏差）。
预热：2021-2022 为初始历史，目标年 2023~2026。

产物：tools/threshold_walkforward.json
"""
import os
import glob
import json

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
BARS = os.path.join(HERE, "cache", "bars_nfq")
COST = 0.0015
CANDS = [0.35, 0.40, 0.45, 0.50, 0.55, 0.60, 0.65]
WARM_YEARS = {2021, 2022}


def daily_means():
    breadth = json.load(open(os.path.join(HERE, "breadth.json"), encoding="utf-8"))
    cal = sorted(breadth)
    didx = {d: i for i, d in enumerate(cal)}
    nd = len(cal)
    br = np.array([breadth[d] for d in cal])
    sums = np.zeros((4, nd))
    cnt = np.zeros((4, nd), np.int64)
    for fp in glob.glob(os.path.join(BARS, "*.json")):
        try:
            rows = json.load(open(fp))
        except Exception:
            continue
        keep = np.array([r[0] in didx for r in rows])
        if keep.sum() < 5:
            continue
        rr = [rows[i] for i in range(len(rows)) if keep[i]]
        cl = np.array([float(x[4]) for x in rr])
        gi = np.array([didx[x[0]] for x in rr])
        for k in range(1, 5):
            ret = cl[k:] / cl[:-k] - 1 - COST
            np.add.at(sums[k - 1], gi[:-k], ret)
            np.add.at(cnt[k - 1], gi[:-k], 1)
    dm = np.full((4, nd), np.nan)
    for k in range(4):
        m = cnt[k] > 0
        dm[k][m] = sums[k][m] / cnt[k][m]
    return cal, np.array([int(d[:4]) for d in cal]), br, dm


def pick_threshold(hist_sel, br, dm_t2):
    """历史日集合 hist_sel 上，选放行组 T+2 均值 ≥0 的最低阈值；无则最严。"""
    chosen = None
    for th in CANDS:
        rel = hist_sel & (br >= th)
        v = dm_t2[rel]
        v = v[~np.isnan(v)]
        if v.size and v.mean() >= 0:
            chosen = th
            break
    return chosen if chosen is not None else CANDS[-1]


def block_stats(sel, br, dm):
    rel_days = int(sel.sum())
    rec = {"days": rel_days, "coverage": round(float(rel_days) / max(1, len(br)), 3)}
    for k in range(4):
        v = dm[k][sel]
        v = v[~np.isnan(v)]
        rec["t%d" % (k + 1)] = round(float(v.mean()) * 100, 3) if v.size else None
        rec["win%d" % (k + 1)] = round(float((v > 0).mean()) * 100, 1) if v.size else None
    return rec


def main():
    cal, yrs, br, dm = daily_means()
    dm_t2 = dm[1]
    target_years = sorted(set(yrs) - WARM_YEARS)

    wf_picks = {}
    wf_day_sel = np.zeros(len(br), bool)
    for y in target_years:
        hist = np.isin(yrs, [x for x in set(yrs) if x < y])
        th = pick_threshold(hist, br, dm_t2)
        wf_picks[y] = th
        wf_day_sel |= ((yrs == y) & (br >= th))

    # 固定 0.40
    fixed_sel = br >= 0.40
    # 事后最优（全样本 T+2 均值最高）
    post = []
    for th in CANDS:
        v = dm_t2[br >= th]
        v = v[~np.isnan(v)]
        post.append((v.mean() if v.size else -9, th))
    post_th = max(post)[1]
    post_sel = br >= post_th

    # 只在目标年区间内比较（公平）
    tmask = np.isin(yrs, target_years)
    out = {
        "candidates": CANDS,
        "warm_years": sorted(WARM_YEARS),
        "target_years": target_years,
        "wf_threshold_by_year": {str(y): wf_picks[y] for y in target_years},
        "fixed_040": block_stats(fixed_sel & tmask, br, dm),
        "walkforward": block_stats(wf_day_sel & tmask, br, dm),
        "post_hoc": {"threshold": post_th, **block_stats(post_sel & tmask, br, dm)},
    }
    json.dump(out, open(os.path.join(HERE, "threshold_walkforward.json"), "w", encoding="utf-8"),
              ensure_ascii=False, indent=1,
              default=lambda o: o.item() if hasattr(o, "item") else str(o))

    print("walk-forward 各年选出阈值：", wf_picks)
    for name, key in (("固定40%", "fixed_040"), ("walk-forward", "walkforward")):
        r = out[key]
        print("\n%s（目标年合计，放行 %d 天）：" % (name, r["days"]))
        for k in range(1, 5):
            print("  T+%d 净期望 %+.2f%% 胜率 %.1f%%" % (k, r["t%d" % k], r["win%d" % k]))
    r = out["post_hoc"]
    print("\n事后最优（阈值 %.2f，仅上界参考）放行 %d 天，T+2 %+.2f%%" % (
        r["threshold"], r["days"], r["t2"]))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
