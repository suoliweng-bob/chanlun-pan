# -*- coding: utf-8 -*-
"""研究第四类：入池净期望过滤 + 仓位档（β / 日波动）。

问题一（入池过滤）：现在名单里"净期望"只是排序键，不作为门槛。如果把它当门槛，
  会不会真的提高实盘期望？用 walk-forward 验证：每个月只用该月之前的样本算格子期望，
  再在当月按预测净期望筛样本，看真实 T+2 净收益怎么变。样本内自证不算数。

问题二（仓位档）：用户的口径是"仓位按可能亏多少定"。那么"可能亏多少"应该由
  β（跟大盘的联动）还是 σ（自身日波动）来定？把同一批样本按 β 和 σ 分五档，
  看每档的真实左尾（q10）与均值，谁的斜率更接近线性，谁就该进仓位公式。

口径：f 是 T+1..T+4 毛收益（%），成本假设双边 0.12%（pct 0.06 × 2）。
"""
import io
import json
import os
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
COST = 0.12
MIN_CELL = 500
MIN_STOCK = 60


def load(strict=False):
    fn = "nfq_samples_strict.npz" if strict else "nfq_samples.npz"
    z = np.load(os.path.join(HERE, fn))
    a = {k: z[k] for k in z.files}
    return a


def wk_mean(x):
    return float(np.mean(x)) if len(x) else 0.0


def q(x, p):
    return float(np.percentile(x, p)) if len(x) else 0.0


def part1(a, k=1):
    """k=1 → T+2（系统主卖窗口）。"""
    d = a["d"].astype(np.int64)
    b = a["b"].astype(np.int64)
    vp = a["vp"].astype(np.int64)
    f = a["f"][:, k].astype(np.float64)
    ok = a["ok"][:, k].astype(bool)
    mon = d // 100
    months = sorted(set(mon.tolist()))

    cell = b * 3 + vp
    ncell = int(cell.max()) + 1
    rows = []
    for m in months:
        tr = (mon < m) & ok
        te = (mon == m) & ok
        if tr.sum() < 50000 or te.sum() < 5000:
            continue
        pred = np.full(ncell, np.nan)
        for c in range(ncell):
            v = f[tr & (cell == c)]
            if len(v) >= MIN_CELL:
                pred[c] = np.median(v)
        p_te = np.take(pred, cell[te])
        real = f[te] - COST
        rows.append((m, p_te, real))

    if not rows:
        return []
    out = []
    for tau in (None, 0.0, 0.3, 0.6, 1.0):
        allres, keep = [], []
        for m, p_te, real in rows:
            if tau is None:
                sel = np.ones(len(real), bool)
            else:
                sel = np.nan_to_num(p_te, nan=-9.0) > tau
            allres.append(real[sel])
            keep.append(sel.mean())
        r = np.concatenate(allres)
        out.append({"tau": tau, "n": int(len(r)), "keep": float(np.mean(keep)),
                    "mean": wk_mean(r), "win": float((r > 0).mean() * 100),
                    "q10": q(r, 10), "q90": q(r, 90)})
    return out


def part2(a, k=1):
    """按 σ 与 β 分五档。β = cov(个股日收益, 当日全样本均值) / var(当日均值)。"""
    d = a["d"].astype(np.int64)
    ch = a["ch"].astype(np.float64)
    f = a["f"][:, k].astype(np.float64)
    ok = a["ok"][:, k].astype(bool)
    sk = a["sk"].astype(np.int64)

    uniq, inv = np.unique(d, return_inverse=True)
    mkt = np.bincount(inv, weights=ch, minlength=len(uniq)) / np.maximum(
        np.bincount(inv, minlength=len(uniq)), 1)
    m = mkt[inv]
    vm = float(np.var(m))
    if vm <= 0:
        return [], []

    ucod, cinv = np.unique(sk, return_inverse=True)
    n = len(ucod)
    cnt = np.bincount(cinv, minlength=n).astype(float)
    sx = np.bincount(cinv, weights=ch, minlength=n)
    sxx = np.bincount(cinv, weights=ch * ch, minlength=n)
    sm = np.bincount(cinv, weights=m, minlength=n)
    smm = np.bincount(cinv, weights=m * m, minlength=n)
    sxm = np.bincount(cinv, weights=ch * m, minlength=n)
    mean_x = sx / np.maximum(cnt, 1)
    var_x = np.maximum(sxx / np.maximum(cnt, 1) - mean_x ** 2, 0)
    cov = sxm / np.maximum(cnt, 1) - mean_x * (sm / np.maximum(cnt, 1))
    beta = np.where(var_x > 0, cov / np.maximum(var_x, 1e-9), np.nan)
    sd = np.sqrt(var_x)
    okc = cnt >= MIN_STOCK
    beta = np.where(okc, beta, np.nan)
    sd = np.where(okc, sd, np.nan)

    real = f - COST
    def bucket(vals, name):
        v = vals[cinv]
        okm = ok & np.isfinite(v)
        rows = []
        if okm.sum() < 10000:
            return rows
        qs = np.percentile(v[okm], [20, 40, 60, 80])
        idx = np.digitize(v[okm], qs)
        for i in range(5):
            sel = okm & (idx == i) if False else None
        vv = v[okm]
        rr = real[okm]
        ii = np.digitize(vv, qs)
        for i in range(5):
            s = ii == i
            rows.append({"name": name, "bin": i + 1, "n": int(s.sum()),
                         "lo": float(np.min(vv[s])) if s.any() else 0,
                         "hi": float(np.max(vv[s])) if s.any() else 0,
                         "mean": wk_mean(rr[s]), "q10": q(rr[s], 10),
                         "q05": q(rr[s], 5), "win": float((rr[s] > 0).mean() * 100)})
        return rows

    return bucket(sd, "σ"), bucket(beta, "β")


def main():
    a = load(False)
    print("样本 %d 条 / %d 股" % (len(a["d"]), len(a["codes"])))
    r1 = part1(a, 1)
    print("\n== 入池净期望过滤（walk-forward，T+2 净收益，成本 %.2f%%）==" % COST)
    print("门槛    保留%%   样本      均值%%    胜率%%   q10%%    q90%%")
    for x in r1:
        t = "不过滤" if x["tau"] is None else ("期望>%.1f%%" % x["tau"])
        print("%-10s %5.1f  %8d  %6.3f  %5.1f  %6.2f  %6.2f"
              % (t, x["keep"] * 100, x["n"], x["mean"], x["win"], x["q10"], x["q90"]))
    s1, b1 = part2(a, 1)
    print("\n== 仓位档：按 σ（自身日波动）五档 ==")
    print("档  区间%%         n       均值%%    胜率%%   q10%%   q05%%")
    for x in s1:
        print("%d  %5.2f~%5.2f  %7d  %6.3f  %5.1f  %6.2f  %6.2f"
              % (x["bin"], x["lo"], x["hi"], x["n"], x["mean"], x["win"], x["q10"], x["q05"]))
    print("\n== 仓位档：按 β（对全样本均值联动）五档 ==")
    print("档  区间           n       均值%%    胜率%%   q10%%   q05%%")
    for x in b1:
        print("%d  %5.2f~%5.2f  %7d  %6.3f  %5.1f  %6.2f  %6.2f"
              % (x["bin"], x["lo"], x["hi"], x["n"], x["mean"], x["win"], x["q10"], x["q05"]))
    out = {"cost": COST, "filter": r1, "sd": s1, "beta": b1}
    io.open(os.path.join(HERE, "_research4.json"), "w", encoding="utf-8").write(
        json.dumps(out, ensure_ascii=False, indent=1))
    print("\n写 _research4.json")


if __name__ == "__main__":
    main()
