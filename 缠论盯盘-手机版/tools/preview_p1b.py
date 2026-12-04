# -*- coding: utf-8 -*-
"""P1 补算：P1-5 逐年期望贡献 + P1-2 真正的前段选参/后段验证。
输出 P1补算_逐年与选择验证.md
"""
import os

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.abspath(os.path.join(HERE, "..", "..", "P1补算_逐年与选择验证.md"))
JOBS = [("严格笔", "nfq_samples_strict.npz"), ("6%口径", "nfq_samples.npz")]
GS = ("A", "B", "C")
COST = 0.15


def load(npz):
    z = np.load(os.path.join(HERE, npz))
    F = z["f"].astype(np.float64)
    ok = np.isfinite(F[:, 3])
    return F[ok], z["t"][ok], z["b"][ok], z["day"][z["d"]][ok]


def main():
    L = ["# P1 补算：逐年期望 + 选择偏差验证\n",
         "口径：收盘买收盘卖，收益单位为 pct；净 = 毛 − %.2f pct 双边成本。\n" % COST]
    for name, npz in JOBS:
        F, T, B, ymd = load(npz)
        yrs = (ymd // 10000).astype(int)
        uy = [y for y in np.unique(yrs) if (yrs == y).sum() >= 2000]
        L.append("\n## %s\n" % name)
        L.append("样本 %d 事件，%d 个年份：%s\n" % (len(F), len(uy), "、".join(map(str, uy))))

        # ---------- P1-5 逐年 ----------
        L.append("### P1-5 逐年期望（T+4，净 pct）\n")
        L.append("| 年 | n | 占比 | 毛exp | 净exp | 对全样本净exp的贡献 |")
        L.append("|---|---|---|---|---|---|")
        rows = []
        for y in uy:
            m = yrs == y
            e = F[m, 3]
            rows.append((y, int(m.sum()), float(e.mean())))
        tot = sum(r[1] for r in rows)
        allmu = sum(r[1] * r[2] for r in rows) / tot
        for y, n, mu in rows:
            w = n / tot
            L.append("| %d | %d | %.1f%% | %+.2f | %+.2f | %+.3f |"
                     % (y, n, w * 100, mu, mu - COST, w * (mu - COST)))
        L.append("| 全 | %d | 100%% | %+.2f | %+.2f | — |" % (tot, allmu, allmu - COST))
        neg = [r for r in rows if r[2] - COST < 0]
        L.append("")
        L.append("- 净期望为负的年份：%s"
                 % ("、".join("%d(%+.2f%%,占%.0f%%)" % (y, mu - COST, n / tot * 100) for y, n, mu in neg) or "无"))
        # 去掉任一年后全样本净 exp 是否翻负
        L.append("- 逐年剔除检验（去掉该年后剩余样本的净期望）：")
        for y, n, mu in rows:
            rest = tot - n
            if rest <= 0:
                continue
            rmu = (allmu * tot - mu * n) / rest
            L.append("  - 去掉 %d：净 %+.3f%%（%s）" % (y, rmu - COST, "翻负" if rmu - COST < 0 else "仍正"))

        # 分档逐年净 exp（看强弱结构是否同向）
        L.append("\n**分档逐年净期望（T+4）**\n")
        L.append("| 档 | " + " | ".join(str(y) for y in uy) + " |")
        L.append("|---|" + "---|" * len(uy))
        for g in range(3):
            cells = []
            for y in uy:
                m = (T == g) & (yrs == y)
                cells.append("%+.2f" % (F[m, 3].mean() - COST) if m.sum() >= 200 else "—")
            L.append("| %s | %s |" % (GS[g], " | ".join(cells)))

        # ---------- P1-2 选择验证 ----------
        days = np.unique(ymd)
        cut = days[int(len(days) * 0.6)]
        h1 = ymd <= cut
        h2 = ~h1
        L.append("\n### P1-2 前段选参 / 后段验证\n")
        L.append("切点 %d，前段 %d 事件、后段 %d 事件（按交易日 60/40）。\n"
                 % (int(cut), int(h1.sum()), int(h2.sum())))

        # 组合 = (结构档, 加分档, 窗口)，共 60 个
        combos = []
        for g in range(3):
            for b in range(5):
                for k in range(4):
                    m1 = (T == g) & (B == b) & h1
                    m2 = (T == g) & (B == b) & h2
                    if m1.sum() < 500 or m2.sum() < 300:
                        continue
                    combos.append(dict(g=GS[g], b=b, k=k, n1=int(m1.sum()), n2=int(m2.sum()),
                                       e1=float(F[m1, k].mean()), e2=float(F[m2, k].mean())))
        combos.sort(key=lambda x: -x["e1"])
        top = combos[0]
        rank2 = sorted(combos, key=lambda x: -x["e2"]).index(top) + 1
        L.append("- 前段最优组合：**%s|%d / T+%d**，前段净 %+.2f%%，后段净 %+.2f%%（后段在 %d 个组合里排第 %d）"
                 % (top["g"], top["b"], top["k"] + 1, top["e1"] - COST, top["e2"] - COST, len(combos), rank2))
        sel = combos[:5]
        L.append("- 前段前 5 名在后段的表现：")
        for c in sel:
            L.append("  - %s|%d / T+%d：前 %+.2f%% → 后 %+.2f%%（差 %+.2fpp）"
                     % (c["g"], c["b"], c["k"] + 1, c["e1"] - COST, c["e2"] - COST,
                        (c["e2"] - c["e1"])))
        bias = np.mean([c["e1"] - c["e2"] for c in combos])
        pos2 = sum(1 for c in combos if c["e2"] - COST > 0) / len(combos) * 100
        L.append("- 选择偏差：前段减后段的全组合平均 %+.2fpp；后段仍有正净期望的组合占 %.0f%%"
                 % (bias, pos2))
        # 每格固定 hold（模拟 App 只用当前 hold 的表）
        L.append("- 单窗口检验：只看 T+4 时，前段最优格是 **%s**，它在后段净 %+.2f%%"
                 % (sorted([c for c in combos if c["k"] == 3], key=lambda x: -x["e1"])[0]["g"]
                    + "|" + str(sorted([c for c in combos if c["k"] == 3], key=lambda x: -x["e1"])[0]["b"]),
                    sorted([c for c in combos if c["k"] == 3], key=lambda x: -x["e1"])[0]["e2"] - COST))

    open(OUT, "w", encoding="utf-8").write("\n".join(L) + "\n")
    print("\n".join(L))
    print("\n写入", OUT)


if __name__ == "__main__":
    main()
