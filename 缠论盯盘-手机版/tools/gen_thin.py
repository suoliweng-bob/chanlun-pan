# -*- coding: utf-8 -*-
"""按 SE 判据给 wr_*.json 打「样本薄」标记。
判据：SE(exp)=sd/sqrt(n) ≤ 0.15pp（成本量级），need=(sd/0.15)^2；取 T+4（最严）为准。
写 THIN[3][5]（1=薄）与 NEED[4]。
"""
import json, os
import numpy as np
HERE = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
JOBS = [("nfq_samples_strict.npz", "wr_strict.json"), ("nfq_samples.npz", "wr_zigzag.json")]
for npz, tab in JOBS:
    z = np.load(os.path.join(HERE, npz)); F = z["f"].astype(np.float64)
    ok = np.isfinite(F[:, 3]); F = F[ok]
    sd = [float(F[:, k].std(ddof=1)) for k in range(4)]
    need = [int(np.ceil((s / COST) ** 2)) for s in sd]
    T = z["t"][ok]; B = z["b"][ok]
    thin = [[0] * 5 for _ in range(3)]
    for g in range(3):
        for b in range(5):
            n = int(((T == g) & (B == b)).sum())
            thin[g][b] = 1 if n < need[3] else 0
    p = os.path.join(HERE, tab); d = json.load(open(p, encoding="utf-8"))
    d["THIN"] = thin; d["NEED"] = need
    d["thincal"] = "SE≤%.2fpp 判据：need=(sd/%.2f)^2，取 T+4" % (COST, COST)
    json.dump(d, open(p, "w", encoding="utf-8"), ensure_ascii=False, separators=(",", ":"))
    print(tab, "sd", [round(x, 2) for x in sd], "need", need, "thin", thin, os.path.getsize(p))
