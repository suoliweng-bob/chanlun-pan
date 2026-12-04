# -*- coding: utf-8 -*-
"""CPCV 推断：平稳自助法(保留自相关) + 配对置换检验。"""
import os
import sys
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from cpcv_eval import run

MEAN_BLOCK = 10
BOOT = 3000
rng = np.random.default_rng(11)


def stat_bootstrap_index(T):
    idx = np.zeros(T, int)
    idx[0] = rng.integers(T)
    p = 1.0 / MEAN_BLOCK
    for t in range(1, T):
        if rng.random() < p:
            idx[t] = rng.integers(T)
        else:
            idx[t] = idx[t - 1] + 1
            if idx[t] >= T:
                idx[t] = 0
    return idx


def infer(npz, fixed, nm):
    keys, mat = run(npz, fixed, "30", nm)
    # 仅保留所有策略都有限的日，保证配对
    okday = np.isfinite(mat).all(axis=1)
    mat = mat[okday]
    T = len(mat)
    ki = {k: j for j, k in enumerate(keys)}
    fcol = ki["th%.1f" % fixed]
    dcol = ki["dyn"]
    pairs = [("dyn", "fixed", dcol, fcol),
             ("fixed", "th0.1", fcol, ki["th0.1"]),
             ("fixed", "th0.4", fcol, ki["th0.4"]),
             ("fixed", "th0.6", fcol, ki["th0.6"])]
    print("-" * 64)
    print("%s  配对日 %d" % (nm, T))
    for a, b, ca, cb in pairs:
        diff = mat[:, ca] - mat[:, cb]
        # 平稳自助
        bs = np.empty(BOOT)
        for r in range(BOOT):
            ix = stat_bootstrap_index(T)
            bs[r] = diff[ix].mean()
        lo, hi = np.percentile(bs, [2.5, 97.5])
        # 配对置换（随机交换 A/B 标签）
        sign = rng.choice([-1, 1], size=(BOOT, T))
        perm = (sign * diff).mean(axis=1)
        pval = (np.abs(perm) >= abs(diff.mean())).mean()
        print("  %-5s-%-5s 差 %+.3f  自助95%% [%+.3f,%+.3f]  置换p %.3f"
              % (a, b, diff.mean(), lo, hi, pval))


if __name__ == "__main__":
    infer("nfq_samples_strict.npz", 0.5, "严格笔")
    infer("nfq_samples.npz", 0.3, "6%口径")
