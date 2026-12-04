# -*- coding: utf-8 -*-
"""从事件级 npz 样本算真中位数与尾部 CVaR10，注入 wr_*.json 的 MED/CV10/MN。
MED[结构档][加分档][窗口] = 该格 T+N 收益的整体中位数（%）
CV10 同形 = 最差 10% 样本均值（%，负数越大尾越重）
MN[结构档][加分档] = 该格有效样本数
口径：当日收盘买、T+N 收盘卖，与 winrate2 表同源字段 f（收益%）。
"""
import json
import os

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
JOBS = [("nfq_samples_strict.npz", "wr_strict.json"),
        ("nfq_samples.npz", "wr_zigzag.json")]
GS = ("A", "B", "C")


def calc(npz):
    z = np.load(os.path.join(HERE, npz))
    F = z["f"].astype(np.float64)
    T = z["t"]
    B = z["b"]
    ok = np.isfinite(F[:, 3])
    med = [[[None] * 4 for _ in range(5)] for _ in range(3)]
    cv = [[[None] * 4 for _ in range(5)] for _ in range(3)]
    mn = [[0] * 5 for _ in range(3)]
    for g in range(3):
        for b in range(5):
            m = ok & (T == g) & (B == b)
            n = int(m.sum())
            mn[g][b] = n
            if n < 500:
                continue
            e = F[m]
            for k in range(4):
                col = e[:, k]
                col = col[np.isfinite(col)]
                if col.size < 500:
                    continue
                med[g][b][k] = round(float(np.median(col)), 2)
                q = np.percentile(col, 10)
                tail = col[col <= q]
                cv[g][b][k] = round(float(tail.mean()), 2)
    return dict(MED=med, CV10=cv, MN=mn, src=npz)


def main():
    for npz, tab in JOBS:
        p = os.path.join(HERE, tab)
        d = json.load(open(p, encoding="utf-8"))
        r = calc(npz)
        d["MED"] = r["MED"]
        d["CV10"] = r["CV10"]
        d["MN"] = r["MN"]
        d["medcal"] = "全样本事件级中位｜收盘买收盘卖｜单位%｜n<500 置 None"
        json.dump(d, open(p, "w", encoding="utf-8"), ensure_ascii=False, separators=(",", ":"))
        print("==", tab, "<-", npz)
        for g in range(3):
            for b in range(5):
                print("  %s|%d n=%d med=%s cv10=%s" % (GS[g], b, r["MN"][g][b],
                                                       r["MED"][g][b], r["CV10"][g][b]))
        print("  bytes", os.path.getsize(p))


if __name__ == "__main__":
    main()
