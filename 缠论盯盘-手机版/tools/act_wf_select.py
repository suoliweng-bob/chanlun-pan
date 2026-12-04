# -*- coding: utf-8 -*-
"""ACT_ON 真 walk-forward 选参：每季只用之前季度选阈值，再在当季检验。

- 训练段：每格(t,b)历史均值 - 成本 = 预测净期望 pred（训练样本<200 的格不参评）
- 选 θ：训练段内，满足「日均可选事件 >=3」的门槛中，取训练净期望最高者
- 测试段：用选出的 θ 过滤当季事件，记录实际净期望；同时记录现行固定门槛
- 输出：动态选参 vs 固定门槛的季度等权净期望、正季占比、配对差与不确定性
"""
import os
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
THS = [0.1, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8]
MIN_TR = 200
MIN_DAILY = 3.0
JOBS = [("nfq_samples.npz", 0.30, "6% 阈值口径"),
        ("nfq_samples_strict.npz", 0.50, "严格笔口径")]
UNIVERSES = [("30", "创业板(实盘口径)"), (None, "全市场(参照)")]


def yq_of(x):
    return (x // 10000) * 10 + ((x // 100) % 100 - 1) // 3


def load(npz, prefix):
    z = np.load(os.path.join(HERE, npz))
    F = z["f"][:, 3].astype(np.float64)
    t = z["t"].astype(np.int16)
    b = z["b"].astype(np.int16)
    d = z["d"].astype(np.int64)
    day = z["day"].astype(np.int64)
    keep = np.isfinite(F) & (d >= 0) & (d < len(day))
    if prefix is not None:
        codes = z["codes"]
        sk = z["sk"]
        keep &= np.array([str(codes[i]).startswith(prefix) for i in sk])
    return F[keep], t[keep], b[keep], d[keep], day


def run(npz, fixed_th, name, prefix, uname):
    F, t, b, d, day = load(npz, prefix)
    gb = t * 5 + b
    YQ = yq_of(day[d])
    segs = np.unique(YQ)
    ND = len(segs)

    # 每段每格 sum/cnt，以及每段每日事件数（用于可行性）
    S = np.zeros((15, ND))
    C = np.zeros((15, ND))
    for si in range(ND):
        m = YQ == segs[si]
        for g in range(15):
            mm = m & (gb == g)
            C[g, si] = mm.sum()
            S[g, si] = F[mm].sum()

    dyn, fix, chosen = [], [], []
    for si in range(2, ND):
        te = YQ == segs[si]
        if te.sum() < 1000:
            continue
        trS = S[:, :si].sum(1)
        trC = C[:, :si].sum(1)
        pred = np.where(trC >= MIN_TR, trS / np.maximum(trC, 1) - COST, -9.0)
        pv = pred[gb]

        # 训练段事件，用于选 θ（净期望 + 日均可选只数）
        trmask = np.zeros(len(F), bool)
        for j in range(si):
            trmask |= YQ == segs[j]
        n_train_days = len(np.unique(d[trmask]))
        best_th, best_net = None, -1e9
        for th in THS:
            m = trmask & (pv >= th)
            if m.sum() == 0:
                continue
            daily = m.sum() / max(n_train_days, 1)
            net = F[m].mean() - COST
            if daily >= MIN_DAILY and net > best_net:
                best_net, best_th = net, th
        if best_th is None:  # 训练段无可行门槛，回退最宽松
            best_th = THS[0]

        def realized(th):
            m = te & (pv >= th)
            if m.sum() == 0:
                return np.nan, 0
            return F[m].mean() - COST, int(m.sum())

        r_dyn, n_dyn = realized(best_th)
        r_fix, n_fix = realized(fixed_th)
        dyn.append(r_dyn)
        fix.append(r_fix)
        chosen.append((int(segs[si]), best_th, n_dyn, n_fix))

    dyn = np.array(dyn)
    fix = np.array(fix)
    paired = dyn - fix
    valid = np.isfinite(paired)
    paired = paired[valid]
    # bootstrap 配对差的不确定性
    rng = np.random.default_rng(7)
    boots = np.array([rng.choice(paired, len(paired), replace=True).mean()
                      for _ in range(2000)])
    print("=" * 60)
    print("%s ｜ %s" % (name, uname))
    print("样本事件 %d" % len(F))
    print("各季选中门槛:", [(q, th) for q, th, _, _ in chosen])
    print("测试季数: %d" % len(dyn))
    print("动态选参  季度等权净期望 %+.3f%%  正季 %.0f%%"
          % (np.nanmean(dyn), 100 * np.nanmean(dyn > 0)))
    print("固定 %.2f  季度等权净期望 %+.3f%%  正季 %.0f%%"
          % (fixed_th, np.nanmean(fix), 100 * np.nanmean(fix > 0)))
    print("配对差(动态-固定) 均值 %+.3fpp  中位数 %+.3fpp"
          % (paired.mean(), np.median(paired)))
    print("  bootstrap 95%% 区间 [%+.3f, %+.3f]"
          % (np.percentile(boots, 2.5), np.percentile(boots, 97.5)))
    print("  胜出季占比 %.0f%%" % (100 * (paired > 0).mean()))
    # 子时段稳定性：前半 vs 后半
    half = len(paired) // 2
    print("  前半差 %+.3fpp / 后半差 %+.3fpp"
          % (paired[:half].mean(), paired[half:].mean()))
    return chosen, dyn, fix, paired


def main():
    for npz, fixed_th, name in JOBS:
        for prefix, uname in UNIVERSES:
            run(npz, fixed_th, name, prefix, uname)


if __name__ == "__main__":
    main()
