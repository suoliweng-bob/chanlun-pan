# -*- coding: utf-8 -*-
"""次日承接六档分层 · walk-forward 复核（研究留档，不进端上选型）。

背景：PC 后端 StrongOverlay.classify 在对照日（D+1）收盘把入榜票分成六档
strong/hold/flat/down/weak/broken。本脚本回答：**这套次日承接分层在历史样本上，
对 D+2 / D+4 走势有没有前瞻区分度？** 验证通过前，对照陈列只做观察，不上线正式选型。

口径（与后端 classify 单点对齐，差异处显式标注为近似）：
  · 样本：nfq_samples.npz（L2 重建事件表），事件日 D；候选池与 strong_scan 一致：
    pb 回踩承接、shou 首阴回调；另给 union 合计。离线复用本地缓存，不在线取数。
  · 分档依据：chgp = f[:,0]（D+1 收盘 / D 日收盘，%），与台账 nx1 同口径。
  · 破 MA5（brkMa5）：后端第一版为「相对入榜日 MA5」近似。样本侧复算：
      MA5_0/p0 = 1/(1+ma5d/100)，p1/p0 = 1+f0/100；
      brkMa5 = (1+f0/100) < 1/(1+ma5d/100)。
  · 收最低（lowClose）：需 D+1 当日最低价，样本未留存该字段，**近似忽略**：
      破 MA5 且 chgp≤-7 → broken；破 MA5 且 chgp>-7 → weak。
      偏差：真机判「破 MA5 收最低但跌幅不到 -7」为 broken，复算归入 weak，
      weak/broken 两档之间存在少量错分，结论对这两档从严解读。
  · 前瞻：T+2=f[:,1]、T+4=f[:,3]（相对 D 日收盘 %）；成妖率 T+4 ≥10/15/20%。
  · 有效性：按 ok[:,k] 过滤第 k+1 根不存在的事件；取不到留空，不补 0。

判据（沿用 strong_backtest / strong_demon，保守）：
  · n<40 不参评；
  · 高档(strong/hold) 相对低档(down/weak/broken) 的前瞻方向差；
  · 日级 t（按交易日等权聚合）≥1.5 记为显著；分年 24/25/26 方向基本一致才算稳。
  · 本脚本只出数与方向，不产出买卖建议；历史表现非预测。

用法：python3 strong_overlay_backtest.py            # 落盘 json + md
      python3 strong_overlay_backtest.py --json -  # 摘要打到 stdout
"""
import argparse
import json
import os
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, "cache")
ROOT = os.path.dirname(HERE)

THRESH = (10, 15, 20)
SMALL_N = 40
BANDS = ["strong", "hold", "flat", "down", "weak", "broken"]
# 后端阈值（StrongOverlay.java 52~54）
T_STRONG, T_FLAT, T_BROKEN = 3.0, -3.0, -7.0

z = np.load(os.path.join(HERE, "nfq_samples.npz"), allow_pickle=True)
d = z["d"].astype(np.int64)
sk = z["sk"].astype(np.int64)
f = z["f"].astype(np.float64)
ch = z["ch"].astype(np.float64)
ma5d = z["ma5d"].astype(np.float64)
ok = z["ok"].astype(np.int8)
day = z["day"].astype(np.int64)
codes = z["codes"]
DIX = {int(x): i for i, x in enumerate(day)}

# ---------- 连板高度 LU（与 strong_backtest 同口径） ----------
LU = np.zeros((len(codes), len(day)), np.int16)
for si, code in enumerate(codes):
    p = os.path.join(CACHE, "bars_nfq", str(code) + ".json")
    if not os.path.exists(p):
        continue
    try:
        arr = json.load(open(p))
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
            prev = cl
            continue
        g = (cl / prev - 1) * 100
        if g >= thr:
            streak += 1
            LU[si, di] = min(streak, 200)
        else:
            streak = 0
        prev = cl

lu = LU[sk, d]
prev_lu = np.where(d > 0, LU[sk, np.maximum(d - 1, 0)], 0)
brk = (prev_lu >= 1) & (lu == 0)
shou = (prev_lu >= 2) & (lu == 0) & (ch <= -4)
pb = brk & (((prev_lu >= 3) & (ch >= -6) & (ch <= 6)) |
            ((prev_lu == 1) & (ch >= -2) & (ch <= 3)))

POOLS = {"回踩承接 pb": pb, "首阴回调 shou": shou, "合计 union": pb | shou}

# ---------- 六档复算 ----------
chgp = f[:, 0]
brk_m5 = (1 + chgp / 100.0) < 1.0 / (1 + ma5d / 100.0)
BAND = np.where(
    brk_m5,
    np.where(chgp <= T_BROKEN, "broken", "weak"),
    np.where(chgp >= T_STRONG, "strong",
             np.where(chgp >= 0, "hold",
                      np.where(chgp > T_FLAT, "flat", "down"))))


def _t(x, dy):
    """按交易日等权聚合的日级 t 值。"""
    if len(x) < 3:
        return 0.0
    uq, inv = np.unique(dy, return_inverse=True)
    dm = np.bincount(inv, weights=x) / np.bincount(inv)
    if len(dm) < 3:
        return 0.0
    return float(dm.mean() / (dm.std(ddof=1) / np.sqrt(len(dm))))


def cell(mask, k):
    """前瞻第 k 根（0=D+1…3=D+4）的样本统计。"""
    m = mask & (ok[:, k] == 1) & np.isfinite(f[:, k])
    if m.sum() < SMALL_N:
        return None
    x = f[m, k]
    dy = day[d[m]]
    ys = []
    for yk in (2024, 2025, 2026):
        sub = x[(dy // 10000) == yk]
        ys.append(round(float(sub.mean()), 2) if len(sub) >= 30 else None)
    return {"n": int(m.sum()), "avg": round(float(x.mean()), 2),
            "wr": round(float((x > 0).mean() * 100), 1),
            "t": round(_t(x, dy), 2), "years": ys}


def demon(mask, th):
    """T+4 成妖率（≥th%），按日等权。"""
    m = mask & (ok[:, 3] == 1) & np.isfinite(f[:, 3])
    if m.sum() < SMALL_N:
        return None
    y = (f[m, 3] >= th).astype(float)
    dy = day[d[m]]
    return {"n": int(m.sum()), "rate": round(float(y.mean() * 100), 1),
            "t": round(_t(y, dy), 2)}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--json", default="")
    a = ap.parse_args()

    out = {"meta": {
        "label": "次日承接六档分层 walk-forward 复核（研究留档）",
        "band_def": "strong/hold/flat/down/weak/broken；阈值 strong≥3, hold[0,3), flat(-3,0), down≤-3(未破MA5)；破MA5: broken≤-7或收最低, weak 其余",
        "approx": "brkMa5 由 ma5d+f0 相对入榜日 MA5 近似；lowClose 样本未留存最低价，近似忽略，weak/broken 间存在少量错分",
        "fwd": "T+2=f1, T+4=f3（相对D日收盘%）；成妖 T+4 ≥10/15/20%；n<40 标 small 不参评",
        "pools": list(POOLS.keys()), "thresh": list(THRESH)},
        "pools": {}}

    md = ["# 次日承接六档分层 · walk-forward 复核（研究留档）", "",
          "分档依据 D+1 收盘相对入榜日；前瞻看 D+2 / D+4。样本不足 40 不参评；"
          "t 为日级等权聚合；分年 24/25/26 方向一致才算稳。",
          "**近似**：破 MA5 用 ma5d+f0 相对入榜日 MA5 近似；收最低因样本缺 D+1 最低价而忽略，"
          "weak/broken 间有少量错分，两档从严解读。", ""]

    for pname, pmask in POOLS.items():
        out["pools"][pname] = {"base_n": int(pmask.sum()), "bands": {}}
        md.append(f"## {pname}（候选 n={int(pmask.sum())}）")
        md.append("| 档 | n(T+2) | T+2均值% | T+2胜率% | T+4均值% | T+4胜率% | ≥15% | t(T+4) | 分年24/25/26 |")
        md.append("|---|---|---|---|---|---|---|---|---|")
        for b in BANDS:
            bm = pmask & (BAND == b)
            c2 = cell(bm, 1)
            c4 = cell(bm, 3)
            d15 = demon(bm, 15)
            rec = {"band": b, "t2": c2, "t4": c4, "demon15": d15}
            out["pools"][pname]["bands"][b] = rec
            if c4 is None and c2 is None:
                md.append(f"| {b} | <40 | — | — | — | — | — | — | — |")
                continue
            c2 = c2 or {}
            c4 = c4 or {}
            md.append("| {b} | {n2} | {a2} | {w2} | {a4} | {w4} | {d15} | {t4} | {yr} |".format(
                b=b, n2=c2.get("n", "—"),
                a2=c2.get("avg", "—"), w2=c2.get("wr", "—"),
                a4=c4.get("avg", "—"), w4=c4.get("wr", "—"),
                d15=(d15["rate"] if d15 else "—"),
                t4=c4.get("t", "—"), yr=c4.get("years", "—")))
        md.append("")

    js = os.path.join(ROOT, "tools", "strong_overlay_backtest.json")
    mdp = os.path.join(ROOT, "tools", "strong_overlay_backtest.md")
    json.dump(out, open(js, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    open(mdp, "w", encoding="utf-8").write("\n".join(md))
    print("written:", js, mdp)

    for pname, p in out["pools"].items():
        line = [pname]
        for b in BANDS:
            r = p["bands"][b]["t4"]
            line.append(f"{b}:{('n%d %+.2f%%' % (r['n'], r['avg'])) if r else '—'}")
        print("  ".join(line))


if __name__ == "__main__":
    main()
