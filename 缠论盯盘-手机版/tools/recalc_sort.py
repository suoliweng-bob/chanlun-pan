# -*- coding: utf-8 -*-
"""排序键回算：哪一级排序真的能选出超额最大的那几只。

只回算「后 6 级」——balp（同池超额）那一级锁定不动，且它需要结构档才能算，
labels 里没有结构，所以这里只回答：去掉 vp/ch/adj/ind 之后，剩下该按什么排。

口径：
  · 候选池 = 可成交 & 涨幅 -3%~5.5%（对齐 max_ch）& 有 T+4 标签
  · 每日按各规则排序取前 N，算平均 net@4 与 x@4（扣成本、按天等权）
  · 全部只用于 t 及以前信息排序，收益取 t 之后，无前视
"""
import io
import json
import os

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
COST = 0.15 / 100.0
TOPN = 12


def feats():
    z = np.load(os.path.join(HERE, "labels_full.npz"))
    codes = z["codes"]
    trad = z["trad"]
    r4 = z["r4"]
    x4 = z["x4"]
    # 特征要自己从 K 线重算：labels 里没有 amt20 / vr / m20 / pos60
    import glob
    nm = json.load(io.open(os.path.join(HERE, "cache", "names.json"), encoding="utf-8"))
    keep = {}
    for i, c in enumerate(codes):
        keep[str(c)] = i
    dates = [str(d) for d in z["dates"]]
    n, T = r4.shape
    amt20 = np.full((n, T), np.nan)
    vr = np.full((n, T), np.nan)
    m20 = np.full((n, T), np.nan)
    pos60 = np.full((n, T), np.nan)
    C = np.full((n, T), np.nan)
    H = np.full((n, T), np.nan)
    L = np.full((n, T), np.nan)
    V = np.full((n, T), np.nan)
    for fp in sorted(glob.glob(os.path.join(HERE, "cache", "bars_nfq", "*.json"))):
        code = os.path.basename(fp)[:-5]
        i = keep.get(code)
        if i is None:
            continue
        d = json.load(io.open(fp, encoding="utf-8"))
        mp = {str(x[0]): k for k, x in enumerate(d)}
        for j, dd in enumerate(dates):
            k = mp.get(dd)
            if k is None:
                continue
            C[i, j] = float(d[k][4])
            H[i, j] = float(d[k][2])
            L[i, j] = float(d[k][3])
            V[i, j] = float(d[k][5])
    amt = C * V
    for j in range(20, T):
        amt20[:, j] = np.nanmean(amt[:, j - 19:j + 1], axis=1)
    v5 = np.full((n, T), np.nan)
    for j in range(5, T):
        v5[:, j] = np.nanmean(V[:, j - 4:j + 1], axis=1)
    vr = np.where(v5 > 0, V / v5, np.nan)
    for j in range(20, T):
        m20[:, j] = C[:, j] / C[:, j - 20] - 1.0
    mn = np.full((n, T), np.nan)
    mx = np.full((n, T), np.nan)
    for j in range(60, T):
        mn[:, j] = np.nanmin(L[:, j - 59:j + 1], axis=1)
        mx[:, j] = np.nanmax(H[:, j - 59:j + 1], axis=1)
    pos60 = (C - mn) / np.where(mx > mn, mx - mn, np.nan)
    ch = np.full((n, T), np.nan)
    ch[:, 1:] = C[:, 1:] / C[:, :-1] - 1.0
    return dict(codes=codes, dates=dates, trad=trad, r4=r4, x4=x4, C=C,
                amt20=amt20, vr=vr, m20=m20, pos60=pos60, ch=ch)


def pick_stats(F, order, N=TOPN, mask=None):
    """按 order 升序排序，每日取前 N，返回 (net4 均值, x4 均值, 胜率, 天数)"""
    net, xs, days = [], [], 0
    r4, x4, trad = F["r4"], F["x4"], F["trad"]
    ok = np.isfinite(r4) & trad
    if mask is not None:
        ok &= mask
    n, T = r4.shape
    for j in range(T):
        m = ok[:, j]
        if m.sum() < N + 20:
            continue
        idx = np.where(m)[0]
        k = order(F, idx, j)
        if k is None or k.size < N:
            continue
        sel = k[:N]
        net.append(np.nanmean(r4[sel, j]) - COST)
        xs.append(np.nanmean(x4[sel, j]))
        days += 1
    if not days:
        return None
    return dict(net=round(float(np.mean(net)) * 100, 3), x=round(float(np.mean(xs)) * 100, 3),
                win=round(float(np.mean([1 if v > 0 else 0 for v in net])) * 100, 1), days=days)


def s_rand(F, idx, j):
    return idx


def s_amt_lo(F, idx, j):
    v = F["amt20"][idx, j]
    v = np.where(np.isfinite(v), v, np.inf)
    return idx[np.argsort(v)]


def s_amt_hi(F, idx, j):
    v = F["amt20"][idx, j]
    v = np.where(np.isfinite(v), v, -np.inf)
    return idx[np.argsort(-v)]


def s_vr_lo(F, idx, j):
    v = F["vr"][idx, j]
    v = np.where(np.isfinite(v), v, np.inf)
    return idx[np.argsort(v)]


def s_vr_hi(F, idx, j):
    v = F["vr"][idx, j]
    v = np.where(np.isfinite(v), v, -np.inf)
    return idx[np.argsort(-v)]


def s_ch_lo(F, idx, j):
    v = F["ch"][idx, j]
    v = np.where(np.isfinite(v), v, np.inf)
    return idx[np.argsort(v)]


def s_ch_hi(F, idx, j):
    v = F["ch"][idx, j]
    v = np.where(np.isfinite(v), v, -np.inf)
    return idx[np.argsort(-v)]


def s_m20_lo(F, idx, j):
    v = F["m20"][idx, j]
    v = np.where(np.isfinite(v), v, np.inf)
    return idx[np.argsort(v)]


def s_pos_mid(F, idx, j):
    v = F["pos60"][idx, j]
    d = np.where(np.isfinite(v), np.abs(v - 0.5), np.inf)
    return idx[np.argsort(d)]


def s_amt_then_vr(F, idx, j):
    a = F["amt20"][idx, j]
    a = np.where(np.isfinite(a), a, np.inf)
    v = F["vr"][idx, j]
    v = np.where(np.isfinite(v), v, np.inf)
    return idx[np.lexsort((v, a))]


def s_vr_then_amt(F, idx, j):
    a = F["amt20"][idx, j]
    a = np.where(np.isfinite(a), a, np.inf)
    v = F["vr"][idx, j]
    v = np.where(np.isfinite(v), v, np.inf)
    return idx[np.lexsort((a, v))]


RULES = [("随机（基准）", s_rand), ("成交额 小优先", s_amt_lo), ("成交额 大优先", s_amt_hi),
         ("量比 小优先", s_vr_lo), ("量比 大优先", s_vr_hi),
         ("涨幅 小优先", s_ch_lo), ("涨幅 大优先", s_ch_hi),
         ("20日涨幅 小优先", s_m20_lo), ("60日位置 靠中", s_pos_mid),
         ("成交额→量比", s_amt_then_vr), ("量比→成交额", s_vr_then_amt)]


def main():
    F = feats()
    C = F["ch"]
    # 候选池 = passPool 的硬条件（价 3~150、成交额 ≥0.5 亿）+ 涨幅 -3%~5.5%
    P = F["C"]
    m_ch = (np.isfinite(C) & (C >= -0.03) & (C <= 0.055)
            & np.isfinite(P) & (P >= 3.0) & (P <= 150.0)
            & np.isfinite(F["amt20"]) & (F["amt20"] >= 5e7))
    print(f"面板 {F['r4'].shape[0]} 只 x {F['r4'].shape[1]} 日，候选池：可成交 & 涨幅 -3%~5.5%")
    res = {}
    print(f"\n{'排序规则':<16}{'net@4':>9}{'x@4':>9}{'日胜率':>8}{'天数':>7}")
    for nm, fn in RULES:
        s = pick_stats(F, fn, TOPN, m_ch)
        if s:
            res[nm] = s
            print(f"{nm:<16}{s['net']:>+9.3f}{s['x']:>+9.3f}{s['win']:>7.1f}%{s['days']:>7}")

    # 分板块
    print("\n分板块（同样规则）")
    cyb = np.array([str(c)[:2] == "30" for c in F["codes"]])[:, None]
    for nm, fn in (("成交额 小优先", s_amt_lo), ("量比 小优先", s_vr_lo), ("随机（基准）", s_rand)):
        a = pick_stats(F, fn, TOPN, m_ch & cyb)
        b = pick_stats(F, fn, TOPN, m_ch & (~cyb))
        print(f"  {nm:<12} 创业板 net {a['net']:+.3f}% / x {a['x']:+.3f}% ｜ 主板 net {b['net']:+.3f}% / x {b['x']:+.3f}%")

    # 配额曲线：N* 由边际超额转负决定
    print("\n配额曲线（成交额→量比，前 N 只）")
    curve = []
    for N in (4, 6, 8, 10, 12, 15, 18, 22, 26, 30):
        s = pick_stats(F, s_amt_then_vr, N, m_ch)
        curve.append(dict(N=N, net=s["net"], x=s["x"], win=s["win"]))
        print(f"  N={N:>2}  net {s['net']:+.3f}%  x {s['x']:+.3f}%  日胜率 {s['win']:.1f}%")

    json.dump(dict(rules=res, curve=curve, topn=TOPN),
              io.open(os.path.join(HERE, "recalc_sort.json"), "w", encoding="utf-8"),
              ensure_ascii=False, indent=1)
    print("\n已写出 recalc_sort.json")


if __name__ == "__main__":
    main()
