#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""妖股池「入池分层 + 留剔规则」历史回放标定（只读离线，不进交付链路、不产线上表）。

背景：妖股池要与既有强榜三池物理隔离地独立成池，入池切点与留剔分界必须由历史
样本回放标定，不拍脑袋设线。本脚本在 nfq_samples.npz（2021-2026，5191 票）上做两件事：

Part A 组合因子分层（截面，npz 口径，对齐 strong_demon_backtest.py）：
  · 高度档(1/2/3/≥4板) × 净额档(Q1~Q4 池内四分位) 交叉网格；
  · 每格 n、成妖率(T+4≥15%)、掉队率(T+4≤-4%)、T+4 均收、日级 t、分年 24/25/26；
  · 基线对照；筛出成妖率显著高于基线且分年方向一致的「重点跟踪」组合候选。

Part B 逐日规则回放（bars_nfq 逐票日线，复用 strong_track 档位口径）：
  · B1 连续两日坏档(bad/weak)的误杀率（坏但 T+4 仍 ≥15%）与掉队捕获；
  · B2 坏档后缩量反弹(volR<1 且收涨) vs 缩量续跌 vs 放量反抽的后续 T+4；
  · B3 放量破 MA5(volR≥1.2 且收破) vs 缩量回踩未破位的后续 T+4；
  · B4 见顶回落归档线扫描(-5/-6/-7/-8/-10%)：误归档率与掉队捕获率；
  · B5 跟踪窗口：顶点(区间最高收盘)落在 T+1..T+5 的分布，支撑窗口/延长规则。

纪律：n<40 标 small 不下结论；t 为日级等权聚合；分年单年 <30 标 None；缺数留空不补 0；
历史表现为 T+4 事后回溯，非成妖概率、非预测，不构成买卖建议。

用法：
  python3 calib_demon_pool.py            # 终端摘要
  python3 calib_demon_pool.py --json f  # 落盘只读摘要 json（tools/，不进 CDN 清单）
"""
import argparse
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
f5v = z["f5v"].astype(np.float64); faild = z["faild"].astype(np.float64)
codes = z["codes"]; ok = z["ok"].astype(np.int8)
DIX = {int(x): i for i, x in enumerate(day)}

GOOD_MIN, BAD_MAX = 15.0, -4.0
SMALL_N = 40

# 复算连板高度 LU（同 demon 口径）
LU = np.zeros((len(codes), len(day)), np.int16)
for si, code in enumerate(codes):
    p = os.path.join(CACHE, str(code) + ".json")
    if not os.path.exists(p):
        continue
    try:
        arr = json.load(open(p, encoding="utf-8"))
    except Exception:
        continue
    c = str(code)
    thr = 29.5 if c.startswith(("8", "4", "92")) else (
        19.5 if c.startswith(("30", "688", "689")) else 9.5)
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
        if g >= thr:
            streak += 1; LU[si, di] = min(streak, 200)
        else:
            streak = 0
        prev = cl

lu = LU[sk, d]
prev_lu = np.where(d > 0, LU[sk, np.maximum(d - 1, 0)], 0)
brk = (prev_lu >= 1) & (lu == 0)
shou = (prev_lu >= 2) & (lu == 0) & (ch <= -4)
pb = brk & (((prev_lu >= 3) & (ch >= -6) & (ch <= 6))
            | ((prev_lu == 1) & (ch >= -2) & (ch <= 3)))
POOL = pb | shou | brk
ok4 = ok[:, 3].astype(bool)
GOOD = f[:, 3] >= GOOD_MIN
BAD = f[:, 3] <= BAD_MAX

H_BANDS = [("1板", prev_lu == 1), ("2板", prev_lu == 2),
           ("3板", prev_lu == 3), ("≥4板", prev_lu >= 4)]


def f5v_quart(mask):
    vals = f5v[mask]
    qs = np.percentile(vals, [25, 50, 75])
    return [("Q1低", f5v <= qs[0]), ("Q2中低", (f5v > qs[0]) & (f5v <= qs[1])),
            ("Q3中高", (f5v > qs[1]) & (f5v <= qs[2])), ("Q4高", f5v > qs[2])]


def stat(mask, _y=None):
    """n、成妖/掉队/均收、日级 t、分年；n<40 标 small。

    标签(成妖/掉队)与 t/分年均按 0/1 成妖标签日级聚合；avg4 为 T+4 连续收益均值。
    """
    m = mask & ok4
    n = int(m.sum())
    if n == 0:
        return None
    lab = GOOD[m].astype(float)
    dy = day[d[m]]
    if n < SMALL_N:
        return {"n": n, "small": True}
    uq, inv = np.unique(dy, return_inverse=True)
    dm = np.bincount(inv, weights=lab) / np.bincount(inv)
    t = float(dm.mean() / (dm.std(ddof=1) / np.sqrt(len(dm)))) if len(dm) > 2 else 0.0
    ys = [round(float(lab[(dy // 10000) == yk].mean() * 100), 1)
          if ((dy // 10000) == yk).sum() >= 30 else None
          for yk in (2024, 2025, 2026)]
    return {"n": n, "small": False,
            "good": round(float(lab.mean() * 100), 1),
            "bad": round(float(BAD[m].mean() * 100), 1),
            "avg4": round(float(f[m, 3].mean()), 2), "t": round(t, 2), "years": ys}


def part_a():
    base = stat(POOL, f[:, 3])
    print("\n===== Part A 组合因子分层（三池合并）=====")
    print("基线 n=%d 成妖 %.1f%% 掉队 %.1f%% T+4均收 %.2f%%"
          % (base["n"], base["good"], base["bad"], base["avg4"]))
    qs = f5v_quart(POOL)
    grid = {}
    for hn, hm in H_BANDS:
        grid[hn] = {}
        for qn, qm in qs:
            r = stat(POOL & hm & qm, f[:, 3])
            grid[hn][qn] = r
            if r and not r["small"]:
                print("  %-4s × %-5s n=%5d 成妖 %5.1f%% 掉队 %5.1f%% 均收 %6.2f%% t=%5.2f 分年%s"
                      % (hn, qn, r["n"], r["good"], r["bad"], r["avg4"], r["t"], r["years"]))
            elif r:
                print("  %-4s × %-5s n=%5d small" % (hn, qn, r["n"]))
    # 高度单档 / 净额单档
    print("  -- 高度单档 --")
    h_single = {}
    for hn, hm in H_BANDS:
        r = stat(POOL & hm, f[:, 3]); h_single[hn] = r
        if r and not r["small"]:
            print("  %-4s n=%5d 成妖 %5.1f%% 掉队 %5.1f%% 均收 %6.2f%% t=%5.2f"
                  % (hn, r["n"], r["good"], r["bad"], r["avg4"], r["t"]))
    print("  -- 净额单档 --")
    q_single = {}
    for qn, qm in qs:
        r = stat(POOL & qm, f[:, 3]); q_single[qn] = r
        if r and not r["small"]:
            print("  %-5s n=%5d 成妖 %5.1f%% 掉队 %5.1f%% 均收 %6.2f%% t=%5.2f"
                  % (qn, r["n"], r["good"], r["bad"], r["avg4"], r["t"]))
    return {"base": base, "grid": grid, "hSingle": h_single, "qSingle": q_single}


# ---- Part B 逐日回放（bars_nfq），复用 strong_track 档位口径 ----
T_STRONG, T_FLAT, T_BROKEN = 3.0, -3.0, -7.0
BAND_STATUS = {"strong": "strong", "hold": "hold", "flat": "hold",
               "down": "weak", "weak": "bad", "broken": "bad"}


def _ma5(closes, i):
    lo = max(0, i - 4); seg = closes[lo:i + 1]
    return sum(seg) / len(seg) if seg else None


def _volr(bars, i):
    lo = max(0, i - 5); seg = [float(x[5]) for x in bars[lo:i]]
    if not seg:
        return None
    avg = sum(seg) / len(seg)
    v = float(bars[i][5])
    return round(v / avg, 2) if avg > 0 else None


def band_of(chg, close, ma5):
    if ma5 is None:
        return "idle"
    if close < ma5:
        return "broken" if chg <= T_BROKEN else "weak"
    if chg >= T_STRONG:
        return "strong"
    if chg >= 0:
        return "hold"
    if chg > T_FLAT:
        return "flat"
    return "down"


def load_bars():
    cache = {}
    idx = np.where(POOL & ok4)[0]
    for i in idx:
        code = str(codes[sk[i]])
        if code not in cache:
            p = os.path.join(CACHE, code + ".json")
            cache[code] = json.load(open(p, encoding="utf-8")) if os.path.exists(p) else []
    return idx, cache


def part_b():
    idx, bcache = load_bars()
    # 汇总桶：[n, good, bad, avg4]
    def bucket():
        return {"n": 0, "good": 0, "bad": 0, "avg": []}

    res = {"B1_连续两日坏": {"hit": bucket(), "miss": bucket()},
           "B2_坏档后次日": {"缩量反弹": bucket(), "缩量续跌": bucket(), "放量反抽": bucket()},
           "B3_破位": {"放量破MA5": bucket(), "缩量回踩未破": bucket()},
           "B4_回落触发": {str(x): bucket() for x in (5, 6, 7, 8, 10)},
           "B5_顶点日": {str(k): 0 for k in range(1, 6)}, "B5_T5仍新高": 0, "B5_n": 0}

    def fill(b, good, bad, avg4):
        b["n"] += 1
        b["good"] += int(good); b["bad"] += int(bad); b["avg"].append(avg4)

    for i in idx:
        code = str(codes[sk[i]]); bars = bcache.get(code) or []
        if not bars:
            continue
        d0 = str(day[d[i]])
        i0 = None
        for j in range(len(bars) - 1, -1, -1):
            if str(bars[j][0]) == d0:
                i0 = j; break
            if str(bars[j][0]) < d0:
                break
        if i0 is None or i0 + 1 >= len(bars):
            continue
        closes = [float(x[4]) for x in bars]
        c0 = closes[i0]
        traj = []
        hi = c0
        for k in range(1, min(i0 + 5, len(bars) - 1) - i0 + 1):
            bk = bars[i0 + k]; ck = closes[i0 + k]; prev = closes[i0 + k - 1]
            chk = (ck / prev - 1) * 100 if prev > 0 else None
            ma5 = _ma5(closes, i0 + k)
            hi = max(hi, ck)
            vs_ma5 = (ck / ma5 - 1) * 100 if ma5 else None
            vs_high = (ck / hi - 1) * 100 if hi > 0 else None
            volr = _volr(bars, i0 + k)
            band = band_of(chk if chk is not None else 0, ck, ma5)
            traj.append({"k": k, "ch": chk, "close": ck, "ma5": ma5, "vsMa5": vs_ma5,
                         "vsHigh": vs_high, "volR": volr, "band": band,
                         "status": BAND_STATUS.get(band, "idle")})
        if len(traj) < 2:
            continue
        g = bool(GOOD[i]); bd = bool(BAD[i]); avg4 = float(f[i, 3])

        # B1 连续两日坏（bad/weak）
        consec = any(traj[k - 1]["status"] in ("bad", "weak") and
                     traj[k]["status"] in ("bad", "weak")
                     for k in range(1, len(traj)))
        fill(res["B1_连续两日坏"]["hit" if consec else "miss"], g, bd, avg4)

        # B2 坏档后次日形态（样本级：一只票按 缩量反弹 > 放量反抽 > 缩量续跌 优先级归一档）
        flags = set()
        for k in range(1, len(traj)):
            if traj[k - 1]["status"] in ("bad", "weak"):
                nxt = traj[k]
                if nxt["volR"] is not None and nxt["ch"] is not None:
                    if nxt["volR"] < 1.0 and nxt["ch"] > 0:
                        flags.add("缩量反弹")
                    elif nxt["volR"] < 1.0:
                        flags.add("缩量续跌")
                    elif nxt["volR"] >= 1.2:
                        flags.add("放量反抽")
        tier = "缩量反弹" if "缩量反弹" in flags else ("放量反抽" if "放量反抽" in flags else "缩量续跌")
        if flags:
            fill(res["B2_坏档后次日"][tier], g, bd, avg4)

        # B3 破位形态（首日坏档当日）
        for t in traj:
            if t["ma5"] is None or t["volR"] is None:
                continue
            if t["close"] < t["ma5"] and t["volR"] >= 1.2:
                fill(res["B3_破位"]["放量破MA5"], g, bd, avg4); break
            if t["close"] >= t["ma5"] and t["volR"] < 1.2:
                fill(res["B3_破位"]["缩量回踩未破"], g, bd, avg4); break

        # B4 回落阈值扫描：首次触及 -x 的票
        for x in (5, 6, 7, 8, 10):
            if any(t["vsHigh"] is not None and t["vsHigh"] <= -x for t in traj):
                fill(res["B4_回落触发"][str(x)], g, bd, avg4)

        # B5 顶点日分布
        res["B5_n"] += 1
        peak = max(range(len(traj)), key=lambda k: traj[k]["close"])
        res["B5_顶点日"][str(peak + 1)] += 1
        if len(traj) >= 5 and traj[-1]["close"] >= max(t["close"] for t in traj[:-1]):
            res["B5_T5仍新高"] += 1

    def line(name, b):
        if b["n"] == 0:
            print("  %-16s n=0" % name); return
        print("  %-16s n=%5d 成妖 %5.1f%% 掉队 %5.1f%% 均收 %6.2f%%"
              % (name, b["n"], b["good"] / b["n"] * 100, b["bad"] / b["n"] * 100,
                 np.mean(b["avg"])))

    print("\n===== Part B 逐日规则回放（bars_nfq）=====")
    print("B1 连续两日坏档：")
    line("  命中连续坏", res["B1_连续两日坏"]["hit"])
    line("  未命中", res["B1_连续两日坏"]["miss"])
    print("B2 坏档后次日：")
    for k, b in res["B2_坏档后次日"].items():
        line("  " + k, b)
    print("B3 破位形态：")
    for k, b in res["B3_破位"].items():
        line("  " + k, b)
    print("B4 见顶回落触发线：")
    for k, b in res["B4_回落触发"].items():
        line("  -" + k + "%", b)
    print("B5 顶点日分布：", res["B5_顶点日"], " T+5仍新高 %d/%d"
          % (res["B5_T5仍新高"], res["B5_n"]))
    return res


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--json", default="")
    a = ap.parse_args()
    out = {"meta": {"label": "T+4 收盘相对样本日；成妖≥15% / 掉队≤-4%；n<40 small；历史非预测，不构成买卖建议"},
           "partA": part_a(), "partB": part_b()}
    if a.json:
        with open(a.json, "w", encoding="utf-8") as f:
            json.dump(out, f, ensure_ascii=False, indent=1)
        print("\n已写只读摘要：", os.path.relpath(a.json, HERE))
    return out


if __name__ == "__main__":
    main()
