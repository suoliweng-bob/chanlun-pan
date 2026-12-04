# -*- coding: utf-8 -*-
"""前提诊断：格子强弱在季度间是否有持续性（向量化单遍 bincount）。"""
import os
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))


def yq_of(x):
    return (x // 10000) * 10 + ((x // 100) % 100 - 1) // 3


def diag(npz, prefix, nm):
    z = np.load(os.path.join(HERE, npz))
    F = z["f"][:, 3].astype(np.float64)
    t = z["t"]
    b = z["b"]
    d = z["d"]
    day = z["day"]
    keep = np.isfinite(F) & (d >= 0) & (d < len(day))
    if prefix:
        codes = z["codes"]
        sk = z["sk"]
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
    M = np.where(Cm > 0, Sm / np.maximum(Cm, 1) - 0.15, np.nan)

    pear, spear, allp, allr = [], [], [], []
    for si in range(2, ND):
        if Cm[si].sum() < 1000:
            continue
        trS = Sm[:si].sum(0)
        trC = Cm[:si].sum(0)
        pred = np.where(trC >= 200, trS / np.maximum(trC, 1) - 0.15, np.nan)
        real = M[si]
        v = np.isfinite(pred) & np.isfinite(real)
        if v.sum() >= 6:
            x, y = pred[v], real[v]
            pear.append(np.corrcoef(x, y)[0, 1])
            rx, ry = np.argsort(np.argsort(x)), np.argsort(np.argsort(y))
            spear.append(np.corrcoef(rx, ry)[0, 1])
            allp += list(x)
            allr += list(y)
    pear = np.array(pear)
    # 季度间自相关
    a, bq = [], []
    for g in range(15):
        for si in range(1, ND):
            if np.isfinite(M[si, g]) and np.isfinite(M[si - 1, g]):
                a.append(M[si - 1, g])
                bq.append(M[si, g])
    acorr = np.corrcoef(a, bq)[0, 1]
    print("### %s (%s)" % (nm, prefix or "全市场"))
    print("  训练预测→当季实现 Pearson %+.3f (正季 %.0f%%), Spearman %+.3f"
          % (pear.mean(), 100 * (pear > 0).mean(), np.mean(spear)))
    print("  池化相关 %+.3f (n=%d)" % (np.corrcoef(allp, allr)[0, 1], len(allp)))
    print("  格子均值季度间自相关 %+.3f" % acorr)


if __name__ == "__main__":
    for npz, nm in [("nfq_samples.npz", "6%口径"), ("nfq_samples_strict.npz", "严格笔")]:
        diag(npz, "30", nm)
