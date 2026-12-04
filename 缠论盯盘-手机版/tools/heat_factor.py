# -*- coding: utf-8 -*-
"""单只个股的「市场热度影响因子」计算器。

专业口径要点（与 heat_sens.py 的粗糙版区别）：
  1) 剔除大盘 beta：先控制等权市场收益，再取 Δ热度 的增量系数，
     否则算出来的只是「跟随大盘」，不是「对热度的敏感」。
  2) 非对称：热度上行日 / 下行日 分别估斜率，两者之差才是「涨时跟得紧、跌时扛得住」，
     单一斜率会把两个方向平均掉，实盘用不上。
  3) 显著性：Newey-West(lag=5) HAC 标准误，日频收益有自相关，普通 OLS 会高估 t 值。
  4) 稳定性：前后半样本分别估，同号率与差值给「这个 β 是不是靠几段行情撑出来的」。
  5) 可比性：横截面 z 分数 + 分位，不同板块的 β 量级不可直接比大小。

输出 tools/heat_factor.json 与 tools/heat_factor_cyb.csv（创业板池）。
"""
import argparse
import csv
import glob
import io
import json
import os

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, "cache", "bars_nfq")
WIN = 500          # 每票取末 500 行
MIN_OBS = 180      # 参与回归的最少交易日
DENSE = 3000       # 当日有效票数达此值才算「完整交易日」


def load_panel():
    files = sorted(glob.glob(os.path.join(CACHE, "*.json")))
    rows, dates = {}, set()
    for fp in files:
        code = os.path.basename(fp)[:-5]
        try:
            d = json.load(io.open(fp, encoding="utf-8"))[-WIN:]
        except Exception:
            continue
        if d:
            rows[code] = d
            dates.update(x[0] for x in d)
    dates = sorted(dates)
    di = {d: i for i, d in enumerate(dates)}
    codes = sorted(rows)
    C = np.full((len(codes), len(dates)), np.nan)
    A = np.full((len(codes), len(dates)), np.nan)
    for i, c in enumerate(codes):
        for x in rows[c]:
            j = di[x[0]]
            C[i, j] = float(x[4])
            A[i, j] = float(x[4]) * float(x[5])
    return codes, dates, C, A


def dense_dates(C, A, dates, drop_today=True):
    """只保留样本充足的完整交易日；当天盘中半日线一律剔除。"""
    R = np.full_like(C, np.nan)
    R[:, 1:] = C[:, 1:] / C[:, :-1] - 1.0
    R[np.abs(R) > 0.5] = np.nan
    today = dates[-1]
    keep = []
    for j in range(1, C.shape[1]):
        ok = (~np.isnan(R[:, j])).sum()
        if ok >= DENSE and not (drop_today and j == C.shape[1] - 1 and ok < 0.9 * len(R)):
            keep.append(j)
    return R, np.array(keep, dtype=int)


def zs(x):
    x = np.asarray(x, float)
    m, s = np.nanmean(x), np.nanstd(x)
    return (x - m) / s if s > 1e-12 else np.zeros_like(x)


def ols_hac(y, X, lag=5):
    """返回 beta、HAC 标准误、R²。y 已无缺失。"""
    n, k = X.shape
    XtX = X.T @ X
    XtXi = np.linalg.pinv(XtX)
    b = XtXi @ (X.T @ y)
    e = y - X @ b
    S = (X * e[:, None]).T @ (X * e[:, None])
    for l in range(1, lag + 1):
        w = 1.0 - l / (lag + 1.0)
        G = (X[l:] * e[l:, None]).T @ (X[:-l] * e[:-l, None])
        S += w * (G + G.T)
    V = XtXi @ S @ XtXi
    se = np.sqrt(np.maximum(np.diag(V), 0))
    ss = float(((y - y.mean()) ** 2).sum())
    r2 = 1 - float((e ** 2).sum()) / ss if ss > 0 else np.nan
    return b, se, r2


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--show", type=int, default=12)
    args = ap.parse_args()

    codes, dates, C, A = load_panel()
    R, idx = dense_dates(C, A, dates)
    R = R[:, idx]
    A = A[:, idx]
    dd = [dates[j] for j in idx]
    T = len(dd)
    print("面板 %d 只 × %d 个完整交易日（%s ~ %s）" % (len(codes), T, dd[0], dd[-1]))

    # ---- 市场与热度
    mkt = np.nanmean(R, axis=0)
    breadth = np.nanmean(R > 0, axis=0)
    amt = np.nansum(A, axis=0)
    lim = np.where(np.isin(np.array([c[:2] for c in codes]), ("30", "68")), 0.195, 0.095)
    lr = np.full(R.shape, False)
    okm = ~np.isnan(R)
    lr[okm] = (R[okm] >= np.broadcast_to(lim[:, None], R.shape)[okm])
    lu = lr.sum(axis=0) / np.maximum(okm.sum(axis=0), 1)
    heat = 0.5 * zs(breadth) + 0.3 * zs(np.log(amt)) + 0.2 * zs(lu)
    dh = np.full(T, np.nan)
    dh[1:] = heat[1:] - heat[:-1]

    ok = ~np.isnan(dh)
    print("有效热度日 %d ｜ corr(Δheat, 市场收益) = %.2f（共线性诊断）"
          % (ok.sum(), np.corrcoef(dh[ok], mkt[ok])[0, 1]))

    xh = dh[ok]
    xm = mkt[ok]
    one = np.ones(ok.sum())
    X_full = np.column_stack([one, xm, xh])
    up = xh > 0
    X_up = np.column_stack([one, xm, xh * up, xh * (~up)])
    half = ok.sum() // 2
    X_h1 = X_full[:half]
    X_h2 = X_full[half:]
    xh1, xm1 = xh[:half], xm[:half]
    xh2, xm2 = xh[half:], xm[half:]

    n = len(codes)
    out = dict(beta_net=np.full(n, np.nan), t_net=np.full(n, np.nan),
               beta_raw=np.full(n, np.nan), r2=np.full(n, np.nan),
               b_up=np.full(n, np.nan), b_dn=np.full(n, np.nan),
               asym=np.full(n, np.nan), b_h1=np.full(n, np.nan),
               b_h2=np.full(n, np.nan), n_obs=np.zeros(n, int),
               b_mkt=np.full(n, np.nan))
    Y = R[:, ok]
    for i in range(n):
        y = Y[i]
        m = ~np.isnan(y)
        if m.sum() < MIN_OBS:
            continue
        out["n_obs"][i] = int(m.sum())
        b, se, r2 = ols_hac(y[m], X_full[m])
        out["beta_net"][i] = b[2]
        out["t_net"][i] = b[2] / se[2] if se[2] > 1e-12 else np.nan
        out["b_mkt"][i] = b[1]
        out["r2"][i] = r2
        # 单因子（不控大盘）作为对照
        x1 = np.column_stack([np.ones(m.sum()), xh[m]])
        out["beta_raw"][i] = ols_hac(y[m], x1)[0][1]
        # 非对称
        if m.sum() >= MIN_OBS:
            bu = ols_hac(y[m], X_up[m])[0]
            out["b_up"][i] = bu[2]
            out["b_dn"][i] = bu[3]
            out["asym"][i] = bu[3] - bu[2]
        # 前后半样本稳定性
        if m[:half].sum() >= 60 and m[half:].sum() >= 60:
            out["b_h1"][i] = ols_hac(y[:half][m[:half]], np.column_stack([np.ones(m[:half].sum()), xm1[m[:half]], xh1[m[:half]]]))[0][2]
            out["b_h2"][i] = ols_hac(y[half:][m[half:]], np.column_stack([np.ones(m[half:].sum()), xm2[m[half:]], xh2[m[half:]]]))[0][2]

    b = out["beta_net"]
    valid = ~np.isnan(b)
    out["z_beta"] = np.where(valid, zs(np.where(valid, b, np.nan)), np.nan)
    rank = np.full(n, np.nan)
    rank[valid] = np.argsort(np.argsort(b[valid])) / max(valid.sum() - 1, 1) * 100
    out["pct_beta"] = rank
    sig = valid & (np.abs(np.nan_to_num(out["t_net"])) >= 2.0)
    same = valid & (np.sign(np.nan_to_num(out["b_h1"])) == np.sign(np.nan_to_num(out["b_h2"])))
    print("显著(t≥2)占比 %.1f%% ｜ 半样本同号占比 %.1f%%" % (100 * sig.sum() / valid.sum(),
                                                        100 * same[valid].sum() / valid.sum()))

    board = np.array([c[:2] for c in codes])
    for nm, mk in (("创业板", board == "30"), ("沪主板", board == "60"),
                   ("科创板", board == "68"), ("深主板", board == "00")):
        v = b[mk & valid]
        print("  %s n=%d β_net 中位 %+0.4f ｜ 分位 25/75 %+0.4f/%+0.4f"
              % (nm, v.size, np.median(v), np.percentile(v, 25), np.percentile(v, 75)))

    # ---- 横截面输出（创业板）
    rows = []
    for i in np.where(board == "30")[0]:
        if np.isnan(b[i]):
            continue
        rows.append(dict(code=codes[i], beta_net=round(float(b[i]), 5),
                         t=round(float(out["t_net"][i]), 2),
                         beta_raw=round(float(out["beta_raw"][i]), 5),
                         beta_mkt=round(float(out["b_mkt"][i]), 4),
                         b_up=round(float(out["b_up"][i]), 5),
                         b_dn=round(float(out["b_dn"][i]), 5),
                         asym=round(float(out["asym"][i]), 5),
                         b_1st=round(float(out["b_h1"][i]), 5),
                         b_2nd=round(float(out["b_h2"][i]), 5),
                         r2=round(float(out["r2"][i]), 4), n=int(out["n_obs"][i]),
                         z=round(float(out["z_beta"][i]), 3),
                         pct=round(float(out["pct_beta"][i]), 1)))
    rows.sort(key=lambda r: -r["beta_net"])
    with io.open(os.path.join(HERE, "heat_factor_cyb.csv"), "w", encoding="utf-8-sig", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0].keys()))
        w.writeheader()
        w.writerows(rows)

    res = dict(panel=[dd[0], dd[-1]], n_stocks=int(valid.sum()),
               corr_dheat_mkt=round(float(np.corrcoef(dh[ok], mkt[ok])[0, 1]), 3),
               heat_now=round(float(heat[-1]), 2), dheat_now=round(float(dh[-1]), 3),
               sig_ratio=round(float(sig.sum() / valid.sum()), 3),
               half_sign_ratio=round(float(same[valid].sum() / valid.sum()), 3),
               cyb=rows)
    json.dump(res, io.open(os.path.join(HERE, "heat_factor.json"), "w", encoding="utf-8"),
              ensure_ascii=False, indent=1)

    print("\n=== 创业板 β_net 最高 %d 只 ===" % args.show)
    for r in rows[:args.show]:
        print("  %s βnet%+0.4f t%+5.1f 上/下%+0.4f/%+0.4f 半样本%+0.4f/%+0.4f R²%.3f 分位%.0f%%"
              % (r["code"], r["beta_net"], r["t"], r["b_up"], r["b_dn"],
                 r["b_1st"], r["b_2nd"], r["r2"], r["pct"]))
    print("\n=== 最低 %d 只 ===" % min(6, args.show))
    for r in rows[-min(6, args.show):]:
        print("  %s βnet%+0.4f t%+5.1f 上/下%+0.4f/%+0.4f 半样本%+0.4f/%+0.4f 分位%.0f%%"
              % (r["code"], r["beta_net"], r["t"], r["b_up"], r["b_dn"],
                 r["b_1st"], r["b_2nd"], r["pct"]))
    print("\n已写出 heat_factor.json / heat_factor_cyb.csv（创业板 %d 只）" % len(rows))
    return 0


if __name__ == "__main__":
    raise SystemExit(main() or 0)
