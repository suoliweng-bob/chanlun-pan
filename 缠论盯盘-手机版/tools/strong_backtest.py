# -*- coding: utf-8 -*-
"""强势双榜因子 walk-forward 回测校验。

口径与 dragon_v2.py 完全一致：D 日收盘判定 → D+1 开盘买 → T+1 收盘卖，扣 0.15% 成本。
样本来自 nfq_samples.npz（L2 重建事件表），不在线取数。

目的：验证动量/连板各分组在历史样本上的 T+1 方向与稳定性，决定哪些因子可上线。
判据：
  · 样本 n<40 → 不参评（样本不足，不据此上线）；
  · 笔均净为正且日级 t 显著 → 有 edge；净为负 → 该形态不上线；
  · 分年（2024/2025/2026）查看稳定性，单年拉高不算数。

用法：python3 strong_backtest.py [--md out.md]
"""
import os, sys, json
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, "cache")
COST = 0.15

z = np.load(os.path.join(HERE, "nfq_samples.npz"), allow_pickle=True)
d = z["d"].astype(np.int64); sk = z["sk"].astype(np.int64)
f = z["f"].astype(np.float64); oo = z["oo"].astype(np.float64)
vr = z["vr"].astype(np.float64); ch = z["ch"].astype(np.float64)
ma5d = z["ma5d"].astype(np.float64); f5v = z["f5v"].astype(np.float64)
dirup = z["dirup"].astype(np.int8); faild = z["faild"].astype(np.float64)
day = z["day"].astype(np.int64); codes = z["codes"]
NS, ND = len(codes), len(day)
DIX = {int(x): i for i, x in enumerate(day)}

# ---------- 连板高度（与 dragon_v2 同口径：涨幅 ≥ 9.5/19.5/29.5 连续计数） ----------
LU = np.zeros((NS, ND), np.int16)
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
net = f[:, 0] - oo - COST


def cell(m):
    m = m & np.isfinite(net)
    if m.sum() < 40:
        return None
    x = net[m]
    dy = day[d[m]]
    uq, inv = np.unique(dy, return_inverse=True)
    dm = np.bincount(inv, weights=x) / np.bincount(inv)
    t = float(dm.mean() / (dm.std(ddof=1) / np.sqrt(len(dm)))) if len(dm) > 2 else 0.0
    ys = [round(float(x[(dy // 10000) == y].mean()), 2) if ((dy // 10000) == y).sum() >= 30 else None
          for y in (2024, 2025, 2026)]
    return dict(n=int(m.sum()), avg=round(float(x.mean()), 2),
                wr=round(float((x > 0).mean() * 100), 1), t=round(t, 2), years=ys)


quiet = (prev_lu == 0) & (lu == 0)  # 昨、今都未涨停（动量候选池）
brk = (prev_lu >= 1) & (lu == 0)    # 断板：昨涨停、今日未封板
shou = (prev_lu >= 2) & (lu == 0) & (ch <= -4)  # 首阴：连板≥2 后首根跌 ≤-4%

GROUPS = [
    # ---- 断板承接族（昨涨停今未封，温和整理不破位） ----
    ("断板承接", "1板 涨0~3%", brk & (prev_lu == 1) & (ch >= 0) & (ch <= 3)),
    ("断板承接", "1板 涨3~6%", brk & (prev_lu == 1) & (ch > 3) & (ch <= 6)),
    ("断板承接", "1板 跌-2~0%", brk & (prev_lu == 1) & (ch >= -2) & (ch < 0)),
    ("断板承接", "1板 跌≤-4%（弱）", brk & (prev_lu == 1) & (ch <= -4)),
    ("断板承接", "2板 跌-2~+3%", brk & (prev_lu == 2) & (ch >= -2) & (ch < 3)),
    ("断板承接", "2板 涨3~6%", brk & (prev_lu == 2) & (ch >= 3) & (ch <= 6)),
    ("断板承接", "2板 跌≤-4%", brk & (prev_lu == 2) & (ch <= -4)),
    ("断板承接", "3板 跌-2~+6%", brk & (prev_lu == 3) & (ch >= -2) & (ch <= 6)),
    ("断板承接", "3板 跌≤-4%", brk & (prev_lu == 3) & (ch <= -4)),
    ("断板承接", "≥4板 跌-2~+6%", brk & (prev_lu >= 4) & (ch >= -2) & (ch <= 6)),
    ("断板承接", "≥4板 跌≤-4%", brk & (prev_lu >= 4) & (ch <= -4)),
    # ---- 首阴回调族（连板≥2 后首根大跌） ----
    ("首阴回调", "2板 首阴", shou & (prev_lu == 2)),
    ("首阴回调", "3板 首阴", shou & (prev_lu == 3)),
    ("首阴回调", "≥4板 首阴", shou & (prev_lu >= 4)),
    ("首阴回调", "跌 -4~-6%", shou & (ch > -6) & (ch <= -4)),
    ("首阴回调", "跌 -6~-9%", shou & (ch > -9) & (ch <= -6)),
    ("首阴回调", "跌 ≤-9%", shou & (ch <= -9)),
    # ---- 高标回踩族（≥3 板后未封板、回调可控） ----
    ("高标回踩", "≥3板 回踩0~-3%", brk & (prev_lu >= 3) & (ch >= -3) & (ch <= 0)),
    ("高标回踩", "≥3板 回踩-3~-6%", brk & (prev_lu >= 3) & (ch >= -6) & (ch < -3)),
    ("高标回踩", "≥4板 回踩0~-6%", brk & (prev_lu >= 4) & (ch >= -6) & (ch <= 0)),
    # ---- 对照：追涨停 / 弱动量（历史为负，留档） ----
    ("对照·追涨停", "全体当日涨停", lu >= 1),
    ("对照·动量", "放量站MA5·涨0~3%", quiet & (ma5d > 0) & (vr > 1.5) & (ch >= 0) & (ch <= 3)),
]


def main():
    rows = []
    head = ["# 强势双榜因子回测（%d 事件 / %d 只）" % (d.size, NS), "",
            "成本 0.15%；T+1 开盘买收盘卖；样本<40 不参评。", "",
            "| 族 | 分组 | n | 笔均净% | 胜率% | 日级t | 24/25/26 | 判定 |",
            "|---|---|---|---|---|---|---|---|"]
    for fam, label, m in GROUPS:
        s = cell(m)
        if not s:
            head.append("| %s | %s | — | — | — | — | — | 样本不足，不参评 |" % (fam, label))
            rows.append(dict(fam=fam, label=label, verdict="样本不足"))
            continue
        edge = s["avg"] > 0 and s["t"] >= 1.5
        verdict = "有 edge（可进入观察口径）" if edge else ("方向为负，不上线" if s["avg"] < 0 else "偏弱/不显著，不上线")
        head.append("| %s | %s | %d | %+.2f | %.1f | %.2f | %s | %s |"
                    % (fam, label, s["n"], s["avg"], s["wr"], s["t"], s["years"], verdict))
        rows.append(dict(fam=fam, label=label, **s, verdict=verdict))

    md = "\n".join(head) + "\n"
    print(md)
    if "--md" in sys.argv:
        i = sys.argv.index("--md")
        if i + 1 < len(sys.argv):
            json.dump(rows, open(sys.argv[i + 1].replace(".md", ".json"), "w", encoding="utf-8"),
                      ensure_ascii=False, indent=1)


if __name__ == "__main__":
    main()
