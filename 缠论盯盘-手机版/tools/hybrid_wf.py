# -*- coding: utf-8 -*-
"""混合算法 walk-forward：锚定固定门槛 + 惯性(近窗) + 收缩(向全池均值)。

每个测试季，对每格 g 只用当季之前数据：
  长估计 μL = 全部历史均值；短估计 μS = 最近 H 季均值（惯性）
  精度合并后再向全池 grand 均值收缩（n0=MIN_TR），得到 μhat
  事件入选条件：μhat(g) >= 锚点（锚点不动）
对照：固定法（μL >= 锚点）。所有元参数取预设原则值，不在测试段调。
"""
import os
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
MIN_TR = 200
H = 2          # 惯性短窗（季度）
N0 = 200       # 收缩强度，等于最小训练样本量


def yq_of(x):
    return (x // 10000) * 10 + ((x // 100) % 100 - 1) // 3


def run(npz, anchor, prefix, nm):
    z = np.load(os.path.join(HERE, npz))
    F = z["f"][:, 3].astype(np.float64)
    t, b, d, day = z["t"], z["b"], z["d"], z["day"]
    keep = np.isfinite(F) & (d >= 0) & (d < len(day))
    if prefix:
        codes, sk = z["codes"], z["sk"]
        keep &= np.array([str(codes[i]).startswith(prefix) for i in sk])
    F, t, b, d = F[keep], t[keep], b[keep], d[keep]
    gb = t * 5 + b
    yq = yq_of(day[d])
    segs = np.unique(yq)
    qidx = np.searchsorted(segs, yq)
    ND = len(segs)
    key = qidx * 15 + gb
    Cm = np.bincount(key, minlength=ND * 15).reshape(ND, 15)
    Sm = np.bincount(key, weights=F, minlength=ND * 15).reshape(ND, 15)

    fix, hyb = [], []
    for si in range(2, ND):
        if Cm[si].sum() < 1000:
            continue
        te = qidx == si
        nL = Cm[:si].sum(0)
        sL = Sm[:si].sum(0)
        lo = max(0, si - H)
        nS = Cm[lo:si].sum(0)
        sS = Sm[lo:si].sum(0)
        grand = sL.sum() / max(nL.sum(), 1)
        # 固定法判定
        keep_fix = (nL >= MIN_TR) & (sL / np.maximum(nL, 1) - COST >= anchor)
        # 混合：精度合并（近窗再计一次）+ 向 grand 收缩
        nC = nL + nS
        sC = sL + sS
        mu = sC / np.maximum(nC, 1)
        muhat = (nC * mu + N0 * grand) / (nC + N0)
        keep_hyb = (nL >= MIN_TR) & (muhat - COST >= anchor)

        def realized(selg):
            m = te & np.isin(gb, np.where(selg)[0])
            if m.sum() == 0:
                return np.nan
            return F[m].mean() - COST

        fix.append(realized(keep_fix))
        hyb.append(realized(keep_hyb))

    fix, hyb = np.array(fix), np.array(hyb)
    paired = hyb - fix
    paired = paired[np.isfinite(paired)]
    rng = np.random.default_rng(7)
    boots = np.array([rng.choice(paired, len(paired), True).mean()
                      for _ in range(2000)])
    print("### %s (%s)  锚点 %.2f" % (nm, prefix or "全市场", anchor))
    print("  固定   季度等权 %+.3f  正季 %.0f%%" % (np.nanmean(fix), 100 * np.nanmean(fix > 0)))
    print("  混合   季度等权 %+.3f  正季 %.0f%%" % (np.nanmean(hyb), 100 * np.nanmean(hyb > 0)))
    print("  配对差 %+.3f  95%%区间 [%+.3f,%+.3f]  胜出季 %.0f%%"
          % (paired.mean(), np.percentile(boots, 2.5), np.percentile(boots, 97.5),
             100 * (paired > 0).mean()))


if __name__ == "__main__":
    run("nfq_samples_strict.npz", 0.50, "30", "严格笔")
    run("nfq_samples.npz", 0.30, "30", "6%口径")
