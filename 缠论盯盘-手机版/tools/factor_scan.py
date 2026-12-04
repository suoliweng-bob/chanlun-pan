# -*- coding: utf-8 -*-
"""候选因子体检：横截面 IC / ICIR / 分层单调性（T+1~T+4 同池超额）。

为什么必须先跑这一步再谈"设计"：
  一个因子能不能进决策，不看它听起来有没有道理，看三件事——
  ① 方向稳不稳（IC 均值 / IC 胜率）；
  ② 是不是靠几段行情撑起来的（ICIR 与 t 值，t = ICIR*sqrt(天数)）；
  ③ 分档后是不是单调（单调性差的因子只能二分，不能给权重）。
  只有三关都过的，才允许进"排序/否决"；过不了的，只能进"展示"。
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
    V = np.full((len(codes), len(dates)), np.nan)
    for i, c in enumerate(codes):
        for x in rows[c]:
            j = di[x[0]]
            C[i, j] = float(x[4])
            V[i, j] = float(x[5])
    return codes, dates, C, V


def rnk(x):
    """逐列秩（忽略 NaN），返回与输入同形的秩矩阵。"""
    out = np.full_like(x, np.nan)
    for j in range(x.shape[1]):
        col = x[:, j]
        m = ~np.isnan(col)
        if m.sum() < 100:
            continue
        order = np.argsort(col[m], kind="mergesort")
        r = np.empty(order.size, float)
        r[order] = np.arange(order.size, dtype=float)
        out[m, j] = r
    return out


def corr_ic(F, RF):
    """逐日 Spearman：因子值秩 vs 远期收益秩。返回每日 IC 数组。"""
    n, T = F.shape
    ics = np.full(T, np.nan)
    Fr, Rr = rnk(F), rnk(RF)
    both = (~np.isnan(F)) & (~np.isnan(RF))
    for j in range(T):
        m = both[:, j]
        if m.sum() < 300:
            continue
        a, b = Fr[m, j], Rr[m, j]
        a = a - a.mean()
        b = b - b.mean()
        sa, sb = a.std(), b.std()
        if sa > 1e-12 and sb > 1e-12:
            ics[j] = float((a * b).mean() / (sa * sb))
    return ics


def main():
    codes, dates, C, V = load()
    R = np.full_like(C, np.nan)
    R[:, 1:] = C[:, 1:] / C[:, :-1] - 1.0
    R[np.abs(R) > 0.5] = np.nan
    n, T = C.shape

    keep = [j for j in range(T) if (~np.isnan(R[:, j])).sum() >= DENSE]
    j0, j1 = keep[0], keep[-1] + 1
    C, V, R = C[:, j0:j1], V[:, j0:j1], R[:, j0:j1]
    dd = dates[j0:j1]
    T = C.shape[1]
    print("面板 %d 只 × %d 个完整交易日（%s ~ %s）" % (n, T, dd[0], dd[-1]))

    amt = V * C
    amt20 = np.full_like(C, np.nan)
    atr = np.full_like(C, np.nan)
    vr = np.full_like(C, np.nan)
    vstd20 = np.full_like(C, np.nan)
    for t in range(T):
        if t >= 5:
            base = np.nanmean(V[:, t - 5:t], axis=1)
            vr[:, t] = V[:, t] / np.where(base > 0, base, np.nan)
        if t >= 20:
            amt20[:, t] = np.nanmean(amt[:, t - 20:t], axis=1)
            vstd20[:, t] = np.nanstd(R[:, t - 19:t + 1], axis=1)
            hi = np.nanmax(C[:, t - 19:t + 1], axis=1)
            lo = np.nanmin(C[:, t - 19:t + 1], axis=1)
            atr[:, t] = (hi - lo) / 20.0 / np.where(C[:, t] > 0, C[:, t], np.nan) * 100

    def ago(k):
        out = np.full_like(C, np.nan)
        out[:, k:] = C[:, k:] / C[:, :-k] - 1.0
        return out

    pos60 = np.full_like(C, np.nan)
    for t in range(60, T):
        hi = np.nanmax(C[:, t - 59:t + 1], axis=1)
        lo = np.nanmin(C[:, t - 59:t + 1], axis=1)
        pos60[:, t] = (C[:, t] - lo) / np.where(hi - lo > 1e-9, hi - lo, np.nan)

    F = {
        "ch 当日涨幅": R,
        "m5 近5日动量": ago(5),
        "m20 近20日动量": ago(20),
        "vr 量比": vr,
        "amt20 近20日均额(log)": np.log(np.where(amt20 > 0, amt20, np.nan)),
        "atr20 ATR占比": atr,
        "vol20 近20日波动": vstd20,
        "pos60 60日位置": pos60,
        "rev5 短期反转(负5日动量)": -ago(5),
    }

    res = {}
    for name, f in F.items():
        row = {}
        for k in (1, 2, 3, 4):
            fwd = np.full_like(C, np.nan)
            fwd[:, :-k] = C[:, k:] / C[:, :-k] - 1.0
            ics = corr_ic(f, fwd)
            v = ics[~np.isnan(ics)]
            if v.size < 60:
                row["T+%d" % k] = None
                continue
            icir = v.mean() / v.std() if v.std() > 1e-12 else np.nan
            row["T+%d" % k] = dict(ic=round(float(v.mean()), 4),
                                   icir=round(float(icir), 3),
                                   t=round(float(icir * np.sqrt(v.size)), 2),
                                   pos=round(float((v > 0).mean()), 3),
                                   n=int(v.size))
        # T+1 分层单调性
        fwd1 = np.full_like(C, np.nan)
        fwd1[:, :-1] = C[:, 1:] / C[:, :-1] - 1.0
        dec = np.full((10, T), np.nan)
        for t in range(T):
            m = (~np.isnan(f[:, t])) & (~np.isnan(fwd1[:, t]))
            if m.sum() < 500:
                continue
            fv, rv = f[m, t], fwd1[m, t]
            ex = rv - np.median(rv)
            q = np.argsort(np.argsort(fv)) * 10 // fv.size
            for b in range(10):
                s = ex[q == b]
                if s.size:
                    dec[b, t] = s.mean()
        dm = np.nanmean(dec, axis=1)
        row["decile_T1"] = [round(float(x) * 100, 3) for x in dm]
        row["spread_T1"] = round(float(dm[-1] - dm[0]) * 100, 3)
        mk = np.nanmean(dec, axis=1)
        ok = mk[~np.isnan(mk)]
        row["mono"] = round(float(np.corrcoef(np.arange(ok.size), ok)[0, 1]), 2) if ok.size > 3 else None
        res[name] = row

    json.dump(res, io.open(os.path.join(HERE, "factor_scan.json"), "w", encoding="utf-8"),
              ensure_ascii=False, indent=1)

    print("\n%-24s %-7s %-7s %-7s %-6s %-6s %-6s" % ("因子", "IC(T+1)", "ICIR", "t", "胜率", "顶底差%", "单调"))
    rows = []
    for name, r in res.items():
        a = r.get("T+1")
        if not a:
            continue
        rows.append((abs(a["icir"]), name, a, r))
    for _, name, a, r in sorted(rows, reverse=True):
        print("%-24s %+0.4f  %+0.3f  %+6.2f  %.2f   %+6.3f   %s"
              % (name, a["ic"], a["icir"], a["t"], a["pos"], r["spread_T1"], r["mono"]))

    print("\n各因子 T+1 十分档同池超额（%，第1档=因子最小 → 第10档=最大）")
    for _, name, a, r in sorted(rows, reverse=True):
        print("  %-24s %s" % (name, " ".join("%+.2f" % x for x in r["decile_T1"])))
    print("\n已写出 factor_scan.json")
    return 0


if __name__ == "__main__":
    raise SystemExit(main() or 0)
