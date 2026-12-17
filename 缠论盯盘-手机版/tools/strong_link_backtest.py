# -*- coding: utf-8 -*-
"""
跨批关联 edge · walk-forward 复核（研究留档，不进端上选型）。

承接 strong_link_plan.md 的 P2 阶段，在历史候选池上复算两条关联线索：

  A. 承接档延续矩阵：昨档 strong/hold/flat/down/weak/broken → 后续 D+2 / D+4 方向与幅度。
     样本未留存 D+2 的 MA5 与最低价，无法重算 D+2 六档；"今方向"用 D+2 涨跌代理，
     weak/broken 间沿用 overlay 近似错分，两档从严解读。
  B. 板块接力 edge：事件日 D 的前一交易日候选池里，同板块是否已有票在榜；
     接力组(relay) vs 新面孔组(fresh) 的 D+1 / D+2 / D+4 对照。

口径（与 strong_overlay_backtest / strong_scan 对齐）：
  · 样本 nfq_samples.npz；候选池 pb 回踩 + shou 首阴，另给 union。
  · 前瞻：T+1=f0、T+2=f1、T+4=f3（相对 D 日收盘 %）；成妖 T+4 ≥10/15/20%。
  · 分档：chgp=f0；破 MA5 由 ma5d+f0 相对入榜日 MA5 近似；阈值 strong≥3、hold[0,3)、
    flat(-3,0)、down≤-3(未破MA5)；破 MA5：broken≤-7，weak 其余。
  · 接力：board=cache/board.json（板块缺失归"未分类"）；前一交易日候选同板记 relay，否则 fresh。

判据（保守）：
  · n<40 标 small 不参评；t 为交易日等权聚合，|t|≥1.5 记显著；
  · IS=2024+2025，OOS=2026；IS 与 OOS 方向一致才算稳；分年 24/25/26 列均值对照。
  · 只出数与方向，不产出买卖建议；历史表现非预测。

用法：python3 strong_link_backtest.py            # 落盘 json + md
      python3 strong_link_backtest.py --json -  # 摘要打到 stdout
"""
import argparse
import json
import os
import collections

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, "cache")
ROOT = os.path.dirname(HERE)

THRESH = (10, 15, 20)
SMALL_N = 40
BANDS = ["strong", "hold", "flat", "down", "weak", "broken"]
T_STRONG, T_FLAT, T_BROKEN = 3.0, -3.0, -7.0
IS_YEARS = (2024, 2025)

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

BOARD = json.load(open(os.path.join(CACHE, "board.json"), encoding="utf-8"))

# ---------- 连板高度 LU（与扫描器同口径） ----------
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

# ---------- 板块接力标记 ----------
board_of = np.array([BOARD.get(str(c), "未分类") for c in codes], dtype=object)
ev_board = board_of[sk]
ev_year = day[d] // 10000

# 每个 day 索引下，候选池各板块集合（先在 union 上算，接力口径以 union 为准）
union_mask = pb | shou
daily_boards = collections.defaultdict(set)
for i in np.where(union_mask)[0]:
    daily_boards[int(d[i])].add(ev_board[i])

relay = np.zeros(len(d), dtype=bool)
for i in np.where(union_mask)[0]:
    di = int(d[i])
    if di > 0 and ev_board[i] in daily_boards[di - 1]:
        relay[i] = True


def _t(x, dy):
    if len(x) < 3:
        return 0.0
    _, inv = np.unique(dy, return_inverse=True)
    dm = np.bincount(inv, weights=x) / np.bincount(inv)
    if len(dm) < 3:
        return 0.0
    return float(dm.mean() / (dm.std(ddof=1) / np.sqrt(len(dm))))


def cell(mask, k):
    """前瞻第 k 根（0=D+1…3=D+4）统计，含 IS/OOS 与分年。"""
    m = mask & (ok[:, k] == 1) & np.isfinite(f[:, k])
    if m.sum() < SMALL_N:
        return None
    x = f[m, k]
    dy = day[d[m]]
    yy = dy // 10000
    out = {"n": int(m.sum()), "avg": round(float(x.mean()), 2),
           "wr": round(float((x > 0).mean() * 100), 1),
           "t": round(_t(x, dy), 2)}
    # 分年均值
    years = {}
    for yk in (2024, 2025, 2026):
        sub = x[yy == yk]
        years[str(yk)] = round(float(sub.mean()), 2) if len(sub) >= 30 else None
    out["years"] = years
    # IS / OOS 均值与方向
    for tag, yrs in (("IS", IS_YEARS), ("OOS", (2026,))):
        sub = x[np.isin(yy, yrs)]
        out[tag] = {"n": int(len(sub)),
                    "avg": round(float(sub.mean()), 2) if len(sub) >= 30 else None}
    return out


def demon(mask, th):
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
        "label": "跨批关联 edge walk-forward 复核（研究留档）",
        "approx": "D+2 六档无法重算（缺 MA5/最低价），今方向用 D+2 涨跌代理；weak/broken 间有少量错分，从严解读",
        "fwd": "T+1=f0, T+2=f1, T+4=f3（相对D日收盘%）；成妖 T+4 ≥10/15/20%；n<40 标 small",
        "relay": "前一交易日候选池同板块记 relay，否则 fresh；板块取 board.json，缺失归未分类",
        "split": "IS=2024+2025，OOS=2026；IS/OOS 方向一致才算稳",
        "pools": list(POOLS.keys()), "thresh": list(THRESH)},
        "band": {}, "relay": {}}

    md = ["# 跨批关联 edge · walk-forward 复核（研究留档）", "",
          "样本不足 40 不参评；t 为交易日等权聚合，|t|≥1.5 记显著；IS=2024+2025、OOS=2026，方向一致才算稳。",
          "**近似**：D+2 承接档无法重算，用涨跌方向代理；weak/broken 间少量错分从严解读。", ""]

    # A. 承接档延续矩阵（union 主口径 + 各池）
    for pname, pmask in POOLS.items():
        out["band"][pname] = {}
        md.append(f"## A. 承接档延续 · {pname}（候选 n={int(pmask.sum())}）")
        md.append("| 档 | n(T+2) | T+2均值% | T+2胜率% | T+4均值% | T+4胜率% | ≥15% | t(T+4) | IS | OOS | 24/25/26 |")
        md.append("|---|---|---|---|---|---|---|---|---|---|---|")
        for b in BANDS:
            bm = pmask & (BAND == b)
            c2 = cell(bm, 1)
            c4 = cell(bm, 3)
            d15 = demon(bm, 15)
            out["band"][pname][b] = {"t2": c2, "t4": c4, "demon15": d15}
            if c4 is None and c2 is None:
                md.append(f"| {b} | <40 | — | — | — | — | — | — | — | — | — |")
                continue
            c2 = c2 or {}; c4 = c4 or {}
            md.append("| {b} | {n2} | {a2} | {w2} | {a4} | {w4} | {d15} | {t4} | {isv} | {oos} | {yr} |".format(
                b=b, n2=c2.get("n", "—"), a2=c2.get("avg", "—"), w2=c2.get("wr", "—"),
                a4=c4.get("avg", "—"), w4=c4.get("wr", "—"),
                d15=(d15["rate"] if d15 else "—"), t4=c4.get("t", "—"),
                isv=(c4.get("IS", {}) or {}).get("avg", "—"),
                oos=(c4.get("OOS", {}) or {}).get("avg", "—"),
                yr=c4.get("years", "—")))
        md.append("")

    # B. 板块接力 edge（union 主口径）
    for pname, pmask in POOLS.items():
        out["relay"][pname] = {}
        md.append(f"## B. 板块接力 · {pname}（候选 n={int(pmask.sum())}）")
        md.append("| 分组 | n(T+1) | T+1均值% | T+1胜率% | T+2均值% | T+4均值% | T+4胜率% | ≥15% | t(T+4) | IS | OOS | 24/25/26 |")
        md.append("|---|---|---|---|---|---|---|---|---|---|---|---|")
        for gname, gmask in (("接力 relay", pmask & relay), ("新面孔 fresh", pmask & ~relay)):
            c1 = cell(gmask, 0); c2 = cell(gmask, 1); c4 = cell(gmask, 3)
            d15 = demon(gmask, 15)
            out["relay"][pname][gname] = {"t1": c1, "t2": c2, "t4": c4, "demon15": d15}
            if c4 is None and c1 is None:
                md.append(f"| {gname} | <40 | — | — | — | — | — | — | — | — | — |")
                continue
            c1 = c1 or {}; c4 = c4 or {}
            md.append("| {g} | {n1} | {a1} | {w1} | {a2} | {a4} | {w4} | {d15} | {t4} | {isv} | {oos} | {yr} |".format(
                g=gname, n1=c1.get("n", "—"), a1=c1.get("avg", "—"), w1=c1.get("wr", "—"),
                a2=(c2 or {}).get("avg", "—"), a4=c4.get("avg", "—"), w4=c4.get("wr", "—"),
                d15=(d15["rate"] if d15 else "—"), t4=c4.get("t", "—"),
                isv=(c4.get("IS", {}) or {}).get("avg", "—"),
                oos=(c4.get("OOS", {}) or {}).get("avg", "—"),
                yr=c4.get("years", "—")))
        md.append("")

    js = os.path.join(ROOT, "tools", "strong_link_backtest.json")
    mdp = os.path.join(ROOT, "tools", "strong_link_backtest.md")
    json.dump(out, open(js, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    open(mdp, "w", encoding="utf-8").write("\n".join(md))
    print("written:", js, mdp)

    for pname, p in out["band"].items():
        line = [pname]
        for b in BANDS:
            r = p[b]["t4"]
            line.append(f"{b}:{('n%d %+.2f%%' % (r['n'], r['avg'])) if r else '—'}")
        print("  ".join(line))
    for pname, p in out["relay"].items():
        line = [pname]
        for g in ("接力 relay", "新面孔 fresh"):
            r = p[g]["t4"]
            line.append(f"{g}:{('n%d %+.2f%%' % (r['n'], r['avg'])) if r else '—'}")
        print("  ".join(line))


if __name__ == "__main__":
    main()
