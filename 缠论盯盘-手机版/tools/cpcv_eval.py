# -*- coding: utf-8 -*-
"""CPCV 组合清洗交叉验证：ACT_ON 阈值的样本外稳健性。

- 按交易日切 N=6 组，每次留 k=2 组测试，共 C(6,2)=15 条路径
- purge：训练日若其 [t,t+LB] 标签窗与任一测试日相交则剔除
- embargo：每个测试组结束后再剔除 LB 个训练日
- 每条路径用训练段算每格预测净期望，再在测试日评估各阈值与动态选参
- 输出：样本外日等权净期望（各阈值/动态），并按测试日去重
"""
import os
from itertools import combinations
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
N_GRP = 6
K_TEST = 2
LB = 4          # 标签最长持有天数（purge/embargo 用）
MIN_TR = 200
THS = [0.1, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8]
MIN_DAILY = 3.0


def load(npz, prefix):
    z = np.load(os.path.join(HERE, npz))
    F = z["f"][:, 3].astype(np.float64)
    t, b, d, day = z["t"], z["b"], z["d"], z["day"]
    keep = np.isfinite(F) & (d >= 0) & (d < len(day))
    if prefix:
        codes, sk = z["codes"], z["sk"]
        keep &= np.array([str(codes[i]).startswith(prefix) for i in sk])
    return F[keep], t[keep], b[keep], d[keep], day


def run(npz, fixed, prefix, nm):
    F, t, b, d, day = load(npz, prefix)
    gb = t * 5 + b
    ND = len(day)
    grp = np.minimum((np.arange(ND) * N_GRP) // ND, N_GRP - 1)

    # 每个测试日 -> 各策略的样本外实现（跨路径累加后取均值）
    acc = {s: np.full(ND, np.nan) for s in ["dyn"] + ["th%.1f" % x for x in THS]}
    cnt = np.zeros(ND)

    for test_groups in combinations(range(N_GRP), K_TEST):
        test_day = np.isin(grp, test_groups)
        # purge：测试日 ±LB
        purge = np.zeros(ND, bool)
        ti = np.where(test_day)[0]
        for x in ti:
            purge[max(0, x - LB):min(ND, x + LB + 1)] = True
        # embargo：每个测试组末尾之后 LB 日
        for g in test_groups:
            gdays = np.where(grp == g)[0]
            end = gdays.max()
            purge[end + 1:min(ND, end + 1 + LB)] = True
        train_day = (~test_day) & (~purge)

        tr_ev = train_day[d]
        te_ev = test_day[d]
        # 每格训练预测
        trS = np.bincount(gb[tr_ev], weights=F[tr_ev], minlength=15)
        trC = np.bincount(gb[tr_ev], minlength=15)
        pred = np.where(trC >= MIN_TR, trS / np.maximum(trC, 1) - COST, -9.0)
        pv = pred[gb]

        # 动态门槛：训练段日均>=3 中训练净期望最高
        n_train_days = train_day.sum()
        best, bestnet = THS[0], -1e9
        for th in THS:
            m = tr_ev & (pv >= th)
            if m.sum() and m.sum() / n_train_days >= MIN_DAILY:
                net = F[m].mean() - COST
                if net > bestnet:
                    best, bestnet = th, net

        # 测试日逐天实现
        for x in ti:
            em = te_ev & (d == x)
            if em.sum() == 0:
                continue
            row = {}
            for th in THS:
                m = em & (pv >= th)
                row["th%.1f" % th] = (F[m].mean() - COST) if m.sum() else np.nan
            m = em & (pv >= best)
            row["dyn"] = (F[m].mean() - COST) if m.sum() else np.nan
            for s, v in row.items():
                if np.isfinite(v):
                    if not np.isfinite(acc[s][x]):
                        acc[s][x] = 0.0
                    acc[s][x] += v
            cnt[x] += 1

    print("=" * 64)
    print("%s  路径 %d  覆盖测试日 %d" % (nm, len(list(combinations(range(N_GRP), K_TEST))), (cnt > 0).sum()))
    keys = ["th%.1f" % x for x in THS] + ["dyn"]
    valid = cnt > 0
    mat = np.full((valid.sum(), len(keys)), np.nan)
    for j, key in enumerate(keys):
        v = np.where(valid, acc[key] / np.maximum(cnt, 1), np.nan)
        mat[:, j] = v[valid]
    for j, key in enumerate(keys):
        v = mat[:, j]
        v = v[np.isfinite(v)]
        tag = "（现行）" if key == "th%.1f" % fixed else ""
        print("  %-5s 日等权净期望 %+.3f  正日 %.0f%%%s"
              % (key, v.mean(), 100 * (v > 0).mean(), tag))
    return keys, mat


if __name__ == "__main__":
    run("nfq_samples_strict.npz", 0.5, "30", "严格笔")
    run("nfq_samples.npz", 0.3, "30", "6%口径")
