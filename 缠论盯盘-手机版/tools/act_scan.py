# -*- coding: utf-8 -*-
"""ACT_ON 门槛分设：walk-forward 扫描（训练=当季之前全部季度，测试=当季）

每个门槛 θ：
- 训练段每格(t,b)均值 - 成本 = 该格预测净期望（训练样本 <200 的格不参评）
- 测试段里 pred>=θ 的事件实际净期望（事件加权 + 季度等权两种）
- 与台账（pick_hist）交叉：≤0.78 是实际可用的上限（超过就全空仓），据此判可行性
"""
import json
import os
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
THS = [0.1, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8]
JOBS = [("nfq_samples.npz", "pick_hist.jsonl", "6% 阈值口径"),
        ("nfq_samples_strict.npz", "pick_hist_strict.jsonl", "严格笔口径")]
GS = "ABC"
MIN_TR = 200


def yq_of(d):
    return (d // 10000) * 10 + ((d // 100) % 100 - 1) // 3


def ledger_ceiling(fn):
    mx = 0.0
    for ln in open(os.path.join(HERE, fn), encoding="utf-8"):
        ln = ln.strip()
        if not ln:
            continue
        for r in json.loads(ln).get("rows", []):
            mx = max(mx, float(r.get("net") or 0))
    return mx


def run(npz, name):
    z = np.load(os.path.join(HERE, npz))
    F = z["f"][:, 3].astype(np.float64)
    t = z["t"].astype(np.int16)
    b = z["b"].astype(np.int16)
    d = z["d"].astype(np.int64)
    day = z["day"].astype(np.int64)
    ok = np.isfinite(F) & (d >= 0) & (d < len(day))
    F, t, b, d = F[ok], t[ok], b[ok], d[ok]
    gb = t * 5 + b
    YQ = yq_of(day[d])
    segs = np.unique(YQ)

    # 每段每格的实际均值（供训练用）
    S = np.zeros((15, len(segs)))
    C = np.zeros((15, len(segs)))
    for si, s in enumerate(segs):
        m = YQ == s
        for g in range(15):
            mm = m & (gb == g)
            C[g, si] = mm.sum()
            S[g, si] = F[mm].sum()

    res = {th: [] for th in THS}   # 每段 (n, sum) 列表
    for si in range(2, len(segs)):
        te = YQ == segs[si]
        if te.sum() < 1000:
            continue
        trS = S[:, :si].sum(1)
        trC = C[:, :si].sum(1)
        pred = np.where(trC >= MIN_TR, trS / np.maximum(trC, 1) - COST, -9.0)
        pv = pred[gb]
        for th in THS:
            m = te & (pv >= th)
            res[th].append((int(m.sum()), float(F[m].sum()) if m.sum() else 0.0))

    L = ["### %s" % name, "",
         "| 门槛 | 测试段可做事件 | 事件加权净期望 | 季度等权净期望 | 正季度占比 |",
         "|---|---|---|---|---|"]
    for th in THS:
        rows = [r for r in res[th] if r[0] > 0]
        if not rows:
            L.append("| >%.1f%% | 0 | — | — | — |" % th)
            continue
        n = sum(r[0] for r in rows)
        s = sum(r[1] for r in rows)
        ew = np.array([r[1] / r[0] - COST for r in rows])
        L.append("| >%.1f%% | %s | %+.3f%% | %+.3f%% | %.0f%% |"
                 % (th, format(n, ","), s / n - COST, ew.mean(),
                    100.0 * (ew > 0).mean()))
    L.append("")
    return L


def main():
    out = ["# ACT_ON 门槛分设：walk-forward 客观扫描", "",
           "成本 %.2f%%｜收益 T+4 收盘买收盘卖｜训练=当季之前全部季度，测试=当季" % COST, ""]

    sizes = {}
    out.append("## 台账上限（决定门槛可行区间）")
    out.append("")
    out.append("| 口径 | 12 只名单里 net 最大值 | 含义 |")
    out.append("|---|---|---|")
    for _, fn, nm in JOBS:
        mx = ledger_ceiling(fn)
        sizes[nm] = mx
        out.append("| %s | %+.2f%% | 门槛一旦超过这个值，当天名单必然为空 |" % (nm, mx))
    out.append("")
    for npz, fn, nm in JOBS:
        out += run(npz, nm)

    out.append("## 判据")
    out.append("")
    out.append("- 可行区间：θ ≤ 台账 net 最大值（否则名单 100% 为空，实测已确认 0.8/1.0 档全空）")
    out.append("- R1 季度等权净期望 ≥ 2×成本 = +0.30%")
    out.append("- R2 测试段正季度占比 ≥ 60%")
    out.append("- R3 该门槛下日均可选只数 ≥ 3 只（台账口径）")
    out.append("- 决策：可行区间内满足 R1/R2/R3 的最小 θ；无满足者取「季均净期望最高且 R3 成立」的 θ")
    out.append("")
    p = os.path.join(HERE, "..", "ACT门槛扫描.md")
    open(p, "w", encoding="utf-8").write("\n".join(out) + "\n")
    print("\n".join(out))


if __name__ == "__main__":
    main()
