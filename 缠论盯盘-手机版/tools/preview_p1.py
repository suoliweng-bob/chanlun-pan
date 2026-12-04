# -*- coding: utf-8 -*-
"""P1 预演：不改代码，只统计 thin / OOS 分半 / 年度等权 三项标记会命中哪些格、砍掉多少。
输出 markdown 到项目目录 P1预演统计.md
"""
import json
import os

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.abspath(os.path.join(HERE, "..", "..", "P1预演统计.md"))
JOBS = [("严格笔", "nfq_samples_strict.npz", "wr_strict.json"),
        ("6%口径", "nfq_samples.npz", "wr_zigzag.json")]
GS = ("A", "B", "C")
K = 200          # 收缩强度
THIN = 300       # 样本薄阈值
DRIFT = 5.0      # 年度漂移阈值（pp）


def load(npz):
    z = np.load(os.path.join(HERE, npz))
    F = z["f"].astype(np.float64)
    ok = np.isfinite(F[:, 3])
    day = z["day"][z["d"]]                      # 每事件对应 yyyymmdd
    return F, ok, z["t"], z["b"], day


def wr_exp(e):
    if e.size == 0:
        return None
    return float((e > 0).mean() * 100), float(e.mean())


def run(name, npz, tab):
    F, ok, T, B, day = load(npz)
    Fk = F[ok]
    ymd = day[ok]
    ball = [wr_exp(Fk[:, k])[0] for k in range(4)]
    days = np.unique(ymd)
    cut = days[int(len(days) * 0.6)]
    h1 = ymd <= cut
    h2 = ~h1
    yrs = (ymd // 10000).astype(int)
    uy = np.unique(yrs)

    rows = []
    for g in range(3):
        for b in range(5):
            m = (T[ok] == g) & (B[ok] == b)
            n = int(m.sum())
            if n == 0:
                continue
            e = Fk[m]
            y = yrs[m]
            hh1, hh2 = h1[m], h2[m]
            r = dict(g=GS[g], b=b, n=n, thin=n < THIN)
            wr = [None] * 4
            shr = [None] * 4
            oos1 = [None] * 4
            oos2 = [None] * 4
            eq = [None] * 4
            drift = [0.0] * 4
            for k in range(4):
                a = wr_exp(e[:, k])
                if a is None:
                    continue
                wr[k], ex = a
                shr[k] = (n * wr[k] + K * ball[k]) / (n + K)
                x1 = wr_exp(e[hh1, k])
                x2 = wr_exp(e[hh2, k])
                oos1[k] = None if x1 is None else x1[0]
                oos2[k] = None if x2 is None else x2[0]
                ws = []
                for u in uy:
                    mu = y == u
                    if mu.sum() < 30:
                        continue
                    z2 = wr_exp(e[mu, k])
                    if z2:
                        ws.append(z2[0])
                eq[k] = None if not ws else float(np.mean(ws))
                if eq[k] is not None:
                    drift[k] = eq[k] - wr[k]
            r.update(wr=wr, shr=shr, oos1=oos1, oos2=oos2, eq=eq, drift=drift)
            # 不稳定性：后段与全样本期望符号相反，或后段胜率跨 50% 反向
            r["unstable"] = any(
                oos2[k] is not None and ((oos2[k] - 50) * (wr[k] - 50) < 0)
                for k in range(4))
            r["yrdrift"] = any(abs(drift[k]) > DRIFT for k in range(4))
            rows.append(r)

    # 汇总：三标记命中、以及禁选后每窗口剩多少格/多少样本
    thin = [r for r in rows if r["thin"]]
    uns = [r for r in rows if r["unstable"]]
    drf = [r for r in rows if r["yrdrift"]]
    tot = sum(r["n"] for r in rows)

    def cover(banned):
        left = [r for r in rows if id(r) not in banned]
        return len(left), sum(x["n"] for x in left) / tot * 100

    L = []
    L.append("## %s（%s）\n" % (name, npz))
    L.append("全样本 %d 事件 / 15 格；总体胜率 T+1..T+4 = %s\n"
             % (int(ok.sum()), "、".join("%.1f%%" % x for x in ball)))
    L.append("| 格 | n | 胜率T+4 | 收缩后 | 前60%% | 后40%% | 后-前pp | 年度等权 | 漂移pp | 标记 |")
    L.append("|---|---|---|---|---|---|---|---|---|---|")
    for r in rows:
        tag = []
        if r["thin"]:
            tag.append("样本薄")
        if r["unstable"]:
            tag.append("后段翻转")
        if r["yrdrift"]:
            tag.append("年度%+.1f" % r["drift"][3])
        f = lambda v: "—" if v is None else "%.1f" % v
        dd = None if (r["oos1"][3] is None or r["oos2"][3] is None) else r["oos2"][3] - r["oos1"][3]
        L.append("| %s\\|%d | %d | %s | %s | %s | %s | %s | %s | %+.1f | %s |" % (
            r["g"], r["b"], r["n"], f(r["wr"][3]), f(r["shr"][3]),
            f(r["oos1"][3]), f(r["oos2"][3]), "—" if dd is None else "%+.1f" % dd,
            f(r["eq"][3]), r["drift"][3],
            "、".join(tag) if tag else "—"))
    dec = [r for r in rows if r["oos1"][3] is not None and r["oos2"][3] is not None
           and r["oos2"][3] - r["oos1"][3] <= -3 and r["n"] >= 50000]
    L.append("")
    L.append("- **衰减格**（后段比前段胜率低 ≥3pp 且 n≥5万）：%s"
             % ("、".join("%s|%d(%+.1fpp)" % (r["g"], r["b"], r["oos2"][3] - r["oos1"][3]) for r in dec) if dec else "无"))
    nl, cl = cover({id(x) for x in thin})
    L.append("- 样本薄（n<%d）：**%d 格**（占样本 %.1f%%），禁选后 15 格剩 %d 格、覆盖 %.1f%% 样本"
             % (THIN, len(thin), 100 - cl, nl, cl))
    nl2, cl2 = cover({id(x) for x in thin} | {id(x) for x in uns})
    L.append("- 再加后段翻转：命中 %d 格，禁选后剩 %d 格、覆盖 %.1f%% 样本"
             % (len(uns), nl2, cl2))
    nl3, cl3 = cover({id(x) for x in thin} | {id(x) for x in uns} | {id(x) for x in drf})
    L.append("- 再加年度漂移（>%.0fpp）：命中 %d 格，三标记全开只剩 **%d 格**、覆盖 %.1f%% 样本"
             % (DRIFT, len(drf), nl3, cl3))
    L.append("")
    return "\n".join(L), rows


def main():
    out = ["# P1 预演统计（不改代码，只算影响面）\n",
           "口径：当日收盘买、T+N 收盘卖；样本 `f` 矩阵；n 为该格参与计算的事件数。",
           "标记定义：样本薄 = n<%d；后段翻转 = 后 40%% 样本的胜率跨过 50%% 且方向与全样本相反；" % THIN,
           "年度漂移 = 分年等权胜率与全样本胜率差 >%.0fpp。\n" % DRIFT]
    for name, npz, tab in JOBS:
        s, rows = run(name, npz, tab)
        out.append(s)
    p = OUT
    open(p, "w", encoding="utf-8").write("\n".join(out))
    print("\n".join(out))
    print("写入", p)


if __name__ == "__main__":
    main()
