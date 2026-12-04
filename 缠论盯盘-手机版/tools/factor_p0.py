# -*- coding: utf-8 -*-
"""P0 口径对照 + 胜率/幅度分通道拆解。

两件事：
  ① 同一批因子，在两个预测目标下分别求 IC：
       口径 CC = close[t] → close[t+k]（现在全市场通行的算法）
       口径 ON = close[t] → open[t+1]（尾盘照价买、次日开盘卖，本系统真实可实现收益）
     两者之差就是"隔夜幻觉"。
  ② 每个十分档拆成：胜率 p、平均盈 aw、平均亏 al、盈亏比、净期望、中位数。
     为什么要拆：净期望相同、p 与 aw/al 完全不同的组合，实盘行为差别极大，
     短持有期尤其如此（连续小亏会把仓位纪律先打崩），不能用单一 net 概括。
"""
import glob
import io
import json
import os

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, "cache", "bars_nfq")
WIN = 520
DENSE = 3000


def load():
    rows, dates = {}, set()
    for fp in sorted(glob.glob(os.path.join(CACHE, "*.json"))):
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
    O = np.full((len(codes), len(dates)), np.nan)
    V = np.full((len(codes), len(dates)), np.nan)
    for i, c in enumerate(codes):
        for x in rows[c]:
            j = di[x[0]]
            O[i, j] = float(x[1])
            C[i, j] = float(x[4])
            V[i, j] = float(x[5])
    return codes, dates, O, C, V


def rnk(x):
    out = np.full_like(x, np.nan)
    for j in range(x.shape[1]):
        col = x[:, j]
        m = ~np.isnan(col)
        if m.sum() < 100:
            continue
        r = np.empty(m.sum(), float)
        r[np.argsort(col[m], kind="mergesort")] = np.arange(m.sum(), dtype=float)
        out[m, j] = r
    return out


def ic_series(F, Y):
    Fr, Yr = rnk(F), rnk(Y)
    n, T = F.shape
    out = np.full(T, np.nan)
    both = (~np.isnan(F)) & (~np.isnan(Y))
    for j in range(T):
        m = both[:, j]
        if m.sum() < 300:
            continue
        a = Fr[m, j] - Fr[m, j].mean()
        b = Yr[m, j] - Yr[m, j].mean()
        sa, sb = a.std(), b.std()
        if sa > 1e-12 and sb > 1e-12:
            out[j] = float((a * b).mean() / (sa * sb))
    return out


def stat(v):
    if v.size < 60:
        return None
    icir = v.mean() / v.std() if v.std() > 1e-12 else np.nan
    return dict(ic=round(float(v.mean()), 4), icir=round(float(icir), 3),
                t=round(float(icir * np.sqrt(v.size)), 2),
                pos=round(float((v > 0).mean()), 3), n=int(v.size))


def main():
    codes, dates, O, C, V = load()
    n, T0 = C.shape
    R = np.full_like(C, np.nan)
    R[:, 1:] = C[:, 1:] / C[:, :-1] - 1.0
    R[np.abs(R) > 0.5] = np.nan
    keep = [j for j in range(T0) if (~np.isnan(R[:, j])).sum() >= DENSE]
    a, b = keep[0], keep[-1] + 1
    C, O, V, R = C[:, a:b], O[:, a:b], V[:, a:b], R[:, a:b]
    dd = dates[a:b]
    T = C.shape[1]
    print("面板 %d 只 × %d 日（%s ~ %s）" % (n, T, dd[0], dd[-1]))

    amt = V * C
    amt20 = np.full_like(C, np.nan)
    vr = np.full_like(C, np.nan)
    vstd = np.full_like(C, np.nan)
    atr = np.full_like(C, np.nan)
    for t in range(T):
        if t >= 5:
            base = np.nanmean(V[:, t - 5:t], axis=1)
            vr[:, t] = V[:, t] / np.where(base > 0, base, np.nan)
        if t >= 20:
            amt20[:, t] = np.nanmean(amt[:, t - 20:t], axis=1)
            vstd[:, t] = np.nanstd(R[:, t - 19:t + 1], axis=1)
            hi, lo = np.nanmax(C[:, t - 19:t + 1], axis=1), np.nanmin(C[:, t - 19:t + 1], axis=1)
            atr[:, t] = (hi - lo) / 20.0 / np.where(C[:, t] > 0, C[:, t], np.nan) * 100
    pos60 = np.full_like(C, np.nan)
    for t in range(60, T):
        hi, lo = np.nanmax(C[:, t - 59:t + 1], axis=1), np.nanmin(C[:, t - 59:t + 1], axis=1)
        pos60[:, t] = (C[:, t] - lo) / np.where(hi - lo > 1e-9, hi - lo, np.nan)

    def ago(k):
        o = np.full_like(C, np.nan)
        o[:, k:] = C[:, k:] / C[:, :-k] - 1.0
        return o

    F = {"vr": vr, "amt20": np.log(np.where(amt20 > 0, amt20, np.nan)),
         "pos60": pos60, "ch": R, "vol20": vstd, "m20": ago(20),
         "m5": ago(5), "atr20": atr}

    # 两个口径的预测目标
    on = np.full_like(C, np.nan)
    on[:, :-1] = O[:, 1:] / C[:, :-1] - 1.0          # 隔夜：次日开盘 vs 今收
    cc1 = np.full_like(C, np.nan)
    cc1[:, :-1] = C[:, 1:] / C[:, :-1] - 1.0
    cc4 = np.full_like(C, np.nan)
    cc4[:, :-4] = C[:, 4:] / C[:, :-4] - 1.0

    print("\n=== 口径对照（IC / ICIR / t）===")
    print("%-8s %-22s %-22s %-22s" % ("因子", "CC 次日", "ON 隔夜(可实现)", "CC T+4"))
    tab = {}
    for name, f in F.items():
        r = {}
        for lbl, Y in (("cc1", cc1), ("on", on), ("cc4", cc4)):
            v = ic_series(f, Y)
            r[lbl] = stat(v[~np.isnan(v)])
        tab[name] = r
        def s(k):
            x = r[k]
            return "IC%+.4f t%+5.2f  " % (x["ic"], x["t"]) if x else "     —          "
        print("%-8s %-22s %-22s %-22s" % (name, s("cc1"), s("on"), s("cc4")))

    print("\n=== 分通道：按因子十分档拆 胜率/幅度（口径 ON 隔夜，与 T+4）===")
    rows = []
    for name, f in F.items():
        for lbl, Y, k in (("ON", on, 1), ("T+4", cc4, 4)):
            m_all = (~np.isnan(f)) & (~np.isnan(Y))
            if m_all.sum() < 10000:
                continue
            fv, yv = f[m_all], Y[m_all]
            q = np.argsort(np.argsort(fv)) * 10 // fv.size
            out = []
            for bi in range(10):
                s = yv[q == bi]
                if s.size < 100:
                    out.append(None)
                    continue
                w, l = s[s > 0], s[s <= 0]
                out.append(dict(p=round(float((s > 0).mean()) * 100, 1),
                                aw=round(float(w.mean()) * 100, 3) if w.size else 0.0,
                                al=round(float(l.mean()) * 100, 3) if l.size else 0.0,
                                exp=round(float(s.mean()) * 100, 3),
                                med=round(float(np.median(s)) * 100, 3)))
            rows.append((name, lbl, out))

    for name, lbl, out in rows:
        print("\n%s ｜ %s" % (name, lbl))
        print("   档  胜率%%   均盈%%   均亏%%   净期望%%  中位%%")
        for i, o in enumerate(out):
            if o:
                print("   %2d  %5.1f  %+7.3f  %+7.3f  %+8.3f  %+7.3f"
                      % (i + 1, o["p"], o["aw"], o["al"], o["exp"], o["med"]))

    json.dump(dict(panel=[dd[0], dd[-1]], ic=tab,
                   deciles=[dict(factor=a, target=b, rows=c) for a, b, c in rows]),
              io.open(os.path.join(HERE, "factor_p0.json"), "w", encoding="utf-8"),
              ensure_ascii=False, indent=1)
    print("\n已写出 factor_p0.json")
    return 0


if __name__ == "__main__":
    raise SystemExit(main() or 0)
