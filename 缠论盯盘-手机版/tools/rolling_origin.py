# -*- coding: utf-8 -*-
"""滚动原点一步超前预测：前一日预测次日，次日实际值校正（在线更新）。

预测目标：当日信号池的 T+1 等权收益（次日实际值）。
三种预测器：
  EXP  扩展样本均值（递归，不衰减）
  EWMA 固定增益指数平滑（自适应预期）
  KF   卡尔曼局部水平模型（Q/R 仅在预热段估计后冻结，再向前滤波）
误差校正统一形式：mu <- mu + K*(actual - mu)
"""
import os
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
WARMUP = 60
ALPHA = 0.1


def daily_series(npz):
    z = np.load(os.path.join(HERE, npz))
    d, day = z["d"], z["day"]
    if "ok" in z.files:
        sel = z["ok"][:, 0] > 0.5
    else:
        sel = np.isfinite(z["f"][:, 0])
    f = z["f"][:, 0]
    s = np.bincount(d[sel], weights=f[sel], minlength=len(day))
    n = np.bincount(d[sel], minlength=len(day))
    r = np.where(n > 0, s / np.maximum(n, 1), np.nan)
    keep = np.isfinite(r)
    return r[keep], day[keep]


def run(npz, nm):
    r, days = daily_series(npz)
    T = len(r)
    # 预热段估计 KF 的 Q、R（方法矩：R=残差方差，Q=一阶差分方差-R）
    w = r[:WARMUP]
    R = np.var(w - np.mean(w))
    d1 = np.diff(w)
    Q = max(np.var(d1) - R, 1e-6)

    # 初始化（预热段末）
    mu_exp = np.mean(w)
    mu_ew = mu_exp
    mu_kf = mu_exp
    P = R
    fc = {"EXP": [], "EWMA": [], "KF": []}
    actual = []
    for t in range(WARMUP, T):
        # —— 前一日做出的预测 ——
        fc["EXP"].append(mu_exp)
        fc["EWMA"].append(mu_ew)
        fc["KF"].append(mu_kf)
        y = r[t]
        actual.append(y)
        # —— 次日实际值到达，校正 ——
        # 扩展均值：增益随样本数缩小
        k_exp = 1.0 / (t + 1)
        mu_exp = mu_exp + k_exp * (y - mu_exp)
        # EWMA：固定增益
        mu_ew = mu_ew + ALPHA * (y - mu_ew)
        # Kalman：自适应增益
        P_pred = P + Q
        K = P_pred / (P_pred + R)
        mu_kf = mu_kf + K * (y - mu_kf)
        P = (1 - K) * P_pred

    actual = np.array(actual)
    print("### %s  评估天数 %d（%d~%d）" % (nm, len(actual), days[WARMUP], days[-1]))
    print("  实际序列 均值 %+.3f  标准差 %.3f" % (actual.mean(), actual.std()))
    for k in ("EXP", "EWMA", "KF"):
        p = np.array(fc[k])
        rmse = np.sqrt(np.mean((p - actual) ** 2))
        corr = np.corrcoef(p, actual)[0, 1]
        sign = np.mean(np.sign(p) == np.sign(actual))
        print("  %-4s RMSE %.3f  预测-实际相关 %+.3f  方向命中 %.2f  预测均值 %+.3f"
              % (k, rmse, corr, sign, p.mean()))


if __name__ == "__main__":
    run("nfq_samples.npz", "6%口径")
    run("nfq_samples_strict.npz", "严格笔")
