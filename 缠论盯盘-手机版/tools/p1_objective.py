# -*- coding: utf-8 -*-
"""P1 客观检验：
1) 由数据反推样本量门槛（SE 判据）与收缩强度 k（经验贝叶斯）
2) 市况回填（沪深300 20日涨幅，与 mktBucket 同规则）
3) 三套权重方案 walk-forward 对比：全样本 / 年衰减 / 市况分档
输出 P1_客观检验.md
"""
import json
import os

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.abspath(os.path.join(HERE, "..", "..", "P1_客观检验.md"))
JOBS = [("严格笔", "nfq_samples_strict.npz"), ("6%口径", "nfq_samples.npz")]
GS = ("A", "B", "C")
COST = 0.15
SE_TARGET = 0.15          # 期望标准误上限 = 成本本身（由「误差与成本同量级则正负无意义」推出）


def regime_map():
    """沪深300 20日涨幅 → 市况档，规则与 Data.mktBucket 完全一致（±0.02%）"""
    d = json.load(open(os.path.join(HERE, "_hs300_long.json"), encoding="utf-8"))
    day = np.array([int(x[0]) for x in d])
    cl = np.array([float(x[1]) for x in d])
    m20 = np.full(len(d), np.nan)
    m20[20:] = (cl[20:] / cl[:-20] - 1) * 100
    rg = np.where(m20 < -0.02, 0, np.where(m20 > 0.02, 2, 1))
    return dict(zip(day.tolist(), rg.tolist()))


def main():
    L = ["# P1 客观检验（阈值由数据反推 + 三方案前向验证）\n"]
    reg = regime_map()
    L.append("市况规则：沪深300 20 日涨幅 < −0.02% 记跌市、> +0.02% 记涨市、其余平市（与 `Data.mktBucket` 同式）。")
    L.append("市况标签覆盖 %d 个交易日。\n" % len(reg))

    for name, npz in JOBS:
        z = np.load(os.path.join(HERE, npz))
        F = z["f"].astype(np.float64)
        ok = np.isfinite(F[:, 3])
        F = F[ok]
        t = z["t"][ok].astype(np.int64)
        b = z["b"][ok].astype(np.int64)
        ymd = z["day"][z["d"]][ok]
        gb = t * 5 + b
        L.append("\n## %s\n" % name)
        L.append("样本 %d 事件，日期 %d~%d\n" % (len(F), ymd.min(), ymd.max()))

        # ---------- 1) sd 与 SE 门槛 ----------
        sd = [float(F[:, k].std(ddof=1)) for k in range(4)]
        need = [int(np.ceil((s / SE_TARGET) ** 2)) for s in sd]
        L.append("### 1. 样本量门槛（SE 判据）\n")
        L.append("收益标准差 T+1..T+4 = %s" % "、".join("%.2f" % s for s in sd))
        L.append("要求 SE ≤ %.2fpp（成本量级）→ 每格至少 **%d~%d** 条\n" % (SE_TARGET, min(need), max(need)))
        cnt = np.bincount(gb, minlength=15)
        short = ["%s|%d(n=%d)" % (GS[i // 5], i % 5, int(cnt[i])) for i in range(15) if cnt[i] < max(need)]
        L.append("按该判据不足的格：%s\n" % ("、".join(short) if short else "无"))

        # ---------- 2) 经验贝叶斯 k ----------
        p = np.array([float((F[gb == i, 3] > 0).mean()) for i in range(15)])
        n = np.array([float(cnt[i]) for i in range(15)])
        within = float(np.mean(p * (1 - p) / np.maximum(n, 1)))
        between = float(np.var(p, ddof=1)) - within
        k = within / between if between > 0 else float("nan")
        L.append("### 2. 收缩强度 k（经验贝叶斯）\n")
        L.append("组内方差 %.6f、组间方差 %.6f → **k = %.0f**（原设定 200）\n"
                 % (within, between, k))
        L.append("含义：k 越大表示格间差异越不可信、越该往总体均值收缩。\n")

        # ---------- 3) 市况回填 ----------
        rg = np.array([reg.get(int(x), -1) for x in ymd])
        valid = rg >= 0
        L.append("### 3. 市况分布\n")
        for i, lb in enumerate(("跌市", "平市", "涨市")):
            m = rg == i
            L.append("- %s：%d 条（%.1f%%），T+4 净期望 %+.2f%%"
                     % (lb, int(m.sum()), m.sum() / len(rg) * 100, F[m, 3].mean() - COST))
        L.append("")

        # ---------- 4) walk-forward 三方案 ----------
        yrs = (ymd // 10000).astype(np.int64)
        segs = []
        for y, qs in ((2024, (1, 4, 7, 10)), (2025, (1, 4, 7, 10)), (2026, (1, 4, 7, 10))):
            for q in qs:
                segs.append(y * 100 + q)
        seg_of = np.zeros(len(F), dtype=np.int64)
        bounds = [202401, 202404, 202407, 202410, 202501, 202504, 202507, 202510,
                  202601, 202604, 202607, 202610, 202701]
        for i in range(len(bounds) - 1):
            seg_of[(ymd >= bounds[i] * 100 + 1) & (ymd < bounds[i + 1] * 100 + 1)] = i + 1
        # 0 = 2024 之前（训练用）

        NS = len(bounds)  # 段数索引
        def agg(key_seg, key_gb, key_k):
            idx = (key_gb * NS + key_seg).astype(np.int64)
            s = np.bincount(idx, weights=F[:, key_k], minlength=15 * NS)
            c = np.bincount(idx, minlength=15 * NS).astype(np.float64)
            return s.reshape(15, NS), c.reshape(15, NS)

        S = np.zeros((15, NS, 4))
        C = np.zeros((15, NS, 4))
        for kk in range(4):
            s, c = agg(seg_of, gb, kk)
            S[:, :, kk] = s
            C[:, :, kk] = c

        # 年衰减需要的按年聚合
        uy = sorted(set(yrs.tolist()))
        yi = {y: i for i, y in enumerate(uy)}
        yidx = np.array([yi[y] for y in yrs])
        YS = np.zeros((15, len(uy), 4))
        YC = np.zeros((15, len(uy), 4))
        for kk in range(4):
            idx = (gb * len(uy) + yidx).astype(np.int64)
            s = np.bincount(idx, weights=F[:, kk], minlength=15 * len(uy)).reshape(15, len(uy))
            c = np.bincount(idx, minlength=15 * len(uy)).reshape(15, len(uy)).astype(np.float64)
            YS[:, :, kk] = s
            YC[:, :, kk] = c
        seg_year = {0: bounds[0] // 100}
        seg_year.update({i + 1: bounds[i] // 100 for i in range(len(bounds) - 1)})

        rows = []
        for lam in (1.0, 0.98, 0.95, 0.90):
            for scheme in ("all", "year", "regime"):
                if scheme == "all" and lam != 1.0:
                    continue
                mae, dp, ndp, hit = [], [], [], []
                for s in range(1, NS):
                    tr = slice(0, s)
                    # 训练集聚合（全样本 / 按年衰减）
                    if scheme == "all":
                        trS = S[:, tr, :].sum(1)
                        trC = C[:, tr, :].sum(1)
                    elif scheme == "year":
                        # 只用测试段之前的段，按段年份衰减——避免用到测试段所在年份的后续季度
                        cy = seg_year[s]
                        wseg = np.zeros(NS)
                        for tt in range(s):
                            wseg[tt] = lam ** max(0, (cy - seg_year.get(tt, 2023)))
                        trS = (S * wseg[None, :, None]).sum(1)
                        trC = (C * wseg[None, :, None]).sum(1)
                    else:
                        trS, trC = None, None
                    teS = S[:, s, :]
                    teC = C[:, s, :]
                    for g in range(15):
                        for kk in range(4):
                            if teC[g, kk] < 100:
                                continue
                            if scheme == "regime":
                                m = (gb == g) & (seg_of == s)
                                rgs = np.unique(rg[m])
                                rr = int(np.bincount(rg[m]).argmax())
                                mm = (gb == g) & (seg_of < s) & (rg == rr)
                                if mm.sum() < 200:
                                    mm = (gb == g) & (seg_of < s)
                                if mm.sum() < 200:
                                    continue
                                pred = float(F[mm, kk].mean())
                            else:
                                if trC[g, kk] < 200:
                                    continue
                                pred = trS[g, kk] / trC[g, kk]
                            act = teS[g, kk] / teC[g, kk]
                            mae.append(abs(pred - act))
                            if pred - COST > 0:
                                dp.append(teC[g, kk])
                                hit.append(act - COST)
                mae_m = float(np.mean(mae)) if mae else float("nan")
                if dp:
                    wsum = sum(dp)
                    dpn = sum(d * h for d, h in zip(dp, hit)) / wsum
                else:
                    dpn = float("nan")
                rows.append((scheme, lam, mae_m, dpn, sum(dp), len(hit)))
        L.append("### 4. walk-forward 三方案对比（训练=段前全部，测试=当季）\n")
        L.append("| 方案 | λ | 预测 MAE(pp) | 判为可做的子集实际净期望 | 可做样本量 | 格-窗口数 |")
        L.append("|---|---|---|---|---|---|")
        for scheme, lam, mae_m, dpn, dsum, nh in rows:
            nm = {"all": "全样本", "year": "年衰减", "regime": "市况分档"}[scheme]
            L.append("| %s | %s | %.3f | %s | %d | %d |"
                     % (nm, ("%.2f" % lam) if scheme == "year" else "—", mae_m,
                        "—" if dpn != dpn else "%+.3f%%" % dpn, int(dsum), nh))
        best = min([r for r in rows if r[3] == r[3]], key=lambda x: -x[3])
        L.append("")
        L.append("按「可做子集实际净期望优先」的标准，最优方案是 **%s（λ=%s）**，%+.3f%%。\n"
                 % ({"all": "全样本", "year": "年衰减", "regime": "市况分档"}[best[0]], best[1], best[3]))

        # 格×市况 明面表（T+4）
        L.append("**格 × 市况（T+4 净期望，样本 <200 记 —）**\n")
        L.append("| 格 | 跌市 | 平市 | 涨市 |")
        L.append("|---|---|---|---|")
        for g in range(15):
            cells = []
            for i in range(3):
                m = (gb == g) & (rg == i)
                cells.append("%+.2f(n=%d)" % (F[m, 3].mean() - COST, m.sum()) if m.sum() >= 200 else "—")
            L.append("| %s\\|%d | %s |" % (GS[g // 5], g % 5, " | ".join(cells)))
        L.append("")

    open(OUT, "w", encoding="utf-8").write("\n".join(L) + "\n")
    print("\n".join(L))
    print("写入", OUT)


if __name__ == "__main__":
    main()
