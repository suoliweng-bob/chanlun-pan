# -*- coding: utf-8 -*-
"""成妖标签 · 个股因子分层 edge 校验（研究留档）。

背景：强势观察两榜已按「形态分组」上线（断板承接/高标回踩/首阴回调，T+1 短差方向有 edge）。
本脚本回答另一个问题：**在这些候选池内，现有因子能否把后续更容易走妖的票分层出来？**
标签与口径（全部离线，复用 nfq_samples.npz + 本地 bars_nfq 缓存，不在线取数）：
  · 标签 y：T+4 收盘相对样本日收盘收益 f[3]；主切点 ≥15%（走强），辅助看 ≥10% / ≥20%。
  · 候选池：与 strong_scan.py 口径一致——回踩承接 pb、首阴回调 shou、断板整体 brk。
  · 分层因子：prev_lu（昨连板高度）、ch（今日涨跌%）、vr（量比）、f5v（5日净额档）、
    ma5d（距 MA5 偏离%）、faild（失败日数）。

达标判据（对齐 strong_backtest.py，保守）：
  · 样本 n<40 不参评；
  · 高档「成妖率」相对低档基线有正向差值，且日级 t 显著（t≥1.5）；
  · 分年 2024/2025/2026 方向基本一致，单年拉高不算数；
  · 分层大体单调。
未达标因子只留档，不进入端上排序；本脚本不产出任何买卖建议。

用法：
  python3 strong_demon_backtest.py            # 落盘 strong_demon.json / .md
  python3 strong_demon_backtest.py --json -   # 摘要打到 stdout
"""
import argparse
import json
import os
import sys
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
CACHE = os.path.join(HERE, "cache")
COST = 0.15

z = np.load(os.path.join(HERE, "nfq_samples.npz"), allow_pickle=True)
d = z["d"].astype(np.int64); sk = z["sk"].astype(np.int64)
f = z["f"].astype(np.float64); oo = z["oo"].astype(np.float64)
vr = z["vr"].astype(np.float64); ch = z["ch"].astype(np.float64)
ma5d = z["ma5d"].astype(np.float64); f5v = z["f5v"].astype(np.float64)
faild = z["faild"].astype(np.float64); day = z["day"].astype(np.int64)
codes = z["codes"]; ok = z["ok"].astype(np.int8)
DIX = {int(x): i for i, x in enumerate(day)}

# 复算连板高度 LU（与 strong_backtest.py 同口径）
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
    thr = 29.5 if c.startswith(("8", "4", "92")) else (19.5 if c.startswith(("30", "688", "689")) else 9.5)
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
pb = brk & (((prev_lu >= 3) & (ch >= -6) & (ch <= 6)) | ((prev_lu == 1) & (ch >= -2) & (ch <= 3)))

POOLS = {"回踩承接": pb, "首阴回调": shou, "断板整体": brk}
THRESH = (10, 15, 20)


def rate_t(m, y):
    """返回 n、成妖率%、日级 t（按日等权聚合）。m 样本掩码，y 标签 0/1。"""
    m = m & np.isfinite(y)
    if m.sum() < 40:
        return None
    x = y[m]
    dy = day[d[m]]
    uq, inv = np.unique(dy, return_inverse=True)
    dm = np.bincount(inv, weights=x) / np.bincount(inv)
    t = float(dm.mean() / (dm.std(ddof=1) / np.sqrt(len(dm)))) if len(dm) > 2 else 0.0
    ys = [round(float(x[(dy // 10000) == yk].mean() * 100), 1) if ((dy // 10000) == yk).sum() >= 30 else None
          for yk in (2024, 2025, 2026)]
    return dict(n=int(m.sum()), rate=round(float(x.mean() * 100), 1),
                t=round(t, 2), years=ys)


# 因子分档：名称 -> (因子数组, 档位标签列表, 档位边界/判定函数)
def factor_bands():
    return [
        ("昨连板高度", "prev_lu", [("1板", prev_lu == 1), ("2板", prev_lu == 2),
                                  ("3板", prev_lu == 3), ("≥4板", prev_lu >= 4)]),
        ("今日涨跌%", "ch", [("≤-2%", ch <= -2), ("-2~0%", (ch > -2) & (ch <= 0)),
                            ("0~3%", (ch > 0) & (ch <= 3)), ("3~6%", (ch > 3) & (ch <= 6))]),
        ("量比", "vr", [("<1", vr < 1), ("1~2", (vr >= 1) & (vr < 2)),
                       ("2~3", (vr >= 2) & (vr < 3)), ("≥3", vr >= 3)]),
        ("距MA5偏离%", "ma5d", [("<0", ma5d < 0), ("0~5", (ma5d >= 0) & (ma5d < 5)),
                              ("5~10", (ma5d >= 5) & (ma5d < 10)), ("≥10", ma5d >= 10)]),
        ("失败日数", "faild", [("0~3", faild < 3), ("3~7", (faild >= 3) & (faild < 7)),
                             ("≥7", faild >= 7)]),
    ]


def f5v_bands(mask):
    # f5v 按池内四分位切四档，避免量纲假设
    vals = f5v[mask]
    qs = np.percentile(vals, [25, 50, 75])
    return [("Q1 低净额", f5v <= qs[0]), ("Q2 中低", (f5v > qs[0]) & (f5v <= qs[1])),
            ("Q3 中高", (f5v > qs[1]) & (f5v <= qs[2])), ("Q4 高净额", f5v > qs[2])]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--json", default="")
    ap.add_argument("--md", default="")
    a = ap.parse_args()

    out = {"meta": {"label": "T+4 收盘相对样本日涨幅 f[3]", "cost": COST,
                    "pools": list(POOLS.keys()), "thresh": list(THRESH)}, "pools": {}}
    md_lines = ["# 成妖标签 · 个股因子分层 edge 校验（研究留档）",
                "", "标签：T+4 收盘相对样本日涨幅；主切点 ≥15%，辅助 ≥10% / ≥20%。",
                "样本不足 40 不参评；t 为日级等权聚合；分年 24/25/26 方向一致才算稳。", ""]

    for pname, pmask in POOLS.items():
        out["pools"][pname] = {"base": {}, "factors": {}}
        md_lines.append(f"## {pname}（n={int(pmask.sum())}）")
        for th in THRESH:
            y = (f[:, 3] >= th).astype(float)
            base = rate_t(pmask, y)
            out["pools"][pname]["base"][f"≥{th}%"] = base
        fb = factor_bands()
        # f5v 四分位档
        fb.append(("5日净额档", "f5v", f5v_bands(pmask)))
        for fname, _, bands in fb:
            rows = []
            for bname, bmask in bands:
                m = pmask & bmask
                cells = {}
                for th in THRESH:
                    y = (f[:, 3] >= th).astype(float)
                    cells[f"≥{th}%"] = rate_t(m, y)
                rows.append({"band": bname, **cells})
            out["pools"][pname]["factors"][fname] = rows
            # md 表（主切点 15%）
            md_lines.append(f"\n### {fname}")
            md_lines.append("| 档 | n | 成妖率≥15% | t | 分年24/25/26 |")
            md_lines.append("|---|---|---|---|---|")
            for r in rows:
                c = r["≥15%"]
                if c is None:
                    md_lines.append(f"| {r['band']} | <40 | — | — | — |")
                else:
                    md_lines.append(f"| {r['band']} | {c['n']} | {c['rate']}% | {c['t']} | {c['years']} |")
        md_lines.append("")

    js = os.path.join(ROOT, "tools", "strong_demon.json")
    md = os.path.join(ROOT, "tools", "strong_demon.md")
    json.dump(out, open(js, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    open(md, "w", encoding="utf-8").write("\n".join(md_lines))
    print("written:", js, md)
    # 摘要
    for pname, p in out["pools"].items():
        b = p["base"]["≥15%"]
        print(f"{pname} n={b['n']} ≥15%={b['rate']}% t={b['t']} 分年={b['years']}")


if __name__ == "__main__":
    main()
