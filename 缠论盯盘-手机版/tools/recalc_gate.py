# -*- coding: utf-8 -*-
"""判定回算：现在这条「净期望 ≥ 0.30」筛掉了什么；换成 LCB + 双通道会差多少。

两件事：
  1. 配额曲线补组合波动 —— N* 用 net/σ 定，不单看收益。
  2. 判定规则逐年对比 —— 每条规则每天过几只、过的那几只实际赚多少。

口径（全部 walk-forward，无前视）：
  · 格子 = 板块 × 涨幅档 × 波动档 × 位置档（与 pi_full.json 同一套维度）
  · 第 t 日只用 [t-W, t-1] 的格子统计，W=250
  · 格子的 SE 用「每日格子均值的标准差 / √天数」；T+4 窗口重叠，按笔数算 SE 会把区间压得过窄
"""
import glob
import io
import json
import os

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
COST = 0.15 / 100.0
W = 250
CH_EDGES = (-9.9, -3.0, 0.0, 2.0, 5.5, 9.5, 99.0)
NCELL = 2 * 6 * 2 * 3


def panel():
    z = np.load(os.path.join(HERE, "labels_full.npz"))
    codes = z["codes"]
    dates = [str(d) for d in z["dates"]]
    trad = z["trad"]
    r4 = z["r4"].astype(np.float64)
    n, T = r4.shape
    idx = {str(c): i for i, c in enumerate(codes)}
    arr = {k: np.full((n, T), np.nan) for k in "CHLV"}
    for fp in sorted(glob.glob(os.path.join(HERE, "cache", "bars_nfq", "*.json"))):
        c = os.path.basename(fp)[:-5]
        i = idx.get(c)
        if i is None:
            continue
        d = json.load(io.open(fp, encoding="utf-8"))
        mp = {str(x[0]): k for k, x in enumerate(d)}
        for j, dd in enumerate(dates):
            k = mp.get(dd)
            if k is None:
                continue
            arr["C"][i, j] = float(d[k][4])
            arr["H"][i, j] = float(d[k][2])
            arr["L"][i, j] = float(d[k][3])
            arr["V"][i, j] = float(d[k][5])
    return codes, dates, trad, r4, arr["C"], arr["H"], arr["L"], arr["V"]


def build_cells(codes, C, H, L, V):
    n, T = C.shape
    ch = np.full((n, T), np.nan)
    ch[:, 1:] = C[:, 1:] / C[:, :-1] - 1.0
    chb = np.digitize(np.nan_to_num(ch, nan=-99) * 100.0, CH_EDGES[1:-1])
    prev = np.roll(C, 1, axis=1)
    tr = np.fmax(H - L, np.fmax(np.abs(H - prev), np.abs(L - prev)))
    atr = np.full((n, T), np.nan)
    for j in range(20, T):
        atr[:, j] = np.nanmean(tr[:, j - 19:j + 1], axis=1) / C[:, j]
    atrb = (np.nan_to_num(atr, nan=0) >= 0.035).astype(int)
    mn = np.full((n, T), np.nan)
    mx = np.full((n, T), np.nan)
    for j in range(60, T):
        mn[:, j] = np.nanmin(L[:, j - 59:j + 1], axis=1)
        mx[:, j] = np.nanmax(H[:, j - 59:j + 1], axis=1)
    pos = (C - mn) / np.where(mx > mn, mx - mn, np.nan)
    posb = np.digitize(np.nan_to_num(pos, nan=-1), (0.34, 0.67))
    cyb = np.array([str(c)[:2] == "30" for c in codes])[:, None].astype(int)
    cid = ((cyb * 6 + chb) * 2 + atrb) * 3 + posb
    amt20 = np.full((n, T), np.nan)
    amt = C * V
    for j in range(20, T):
        amt20[:, j] = np.nanmean(amt[:, j - 19:j + 1], axis=1)
    return cid, ch, C, amt20


def day_cells(net, cid, ok):
    T = net.shape[1]
    out = {k: np.zeros((T, NCELL)) for k in ("sum", "cnt", "spos", "cpos", "sneg", "cneg")}
    for j in range(T):
        m = ok[:, j]
        if not m.any():
            continue
        c = cid[m, j]
        v = net[m, j]
        out["sum"][j] = np.bincount(c, weights=v, minlength=NCELL)
        out["cnt"][j] = np.bincount(c, minlength=NCELL)
        out["spos"][j] = np.bincount(c, weights=np.where(v > 0, v, 0), minlength=NCELL)
        out["cpos"][j] = np.bincount(c, weights=(v > 0).astype(float), minlength=NCELL)
        out["sneg"][j] = np.bincount(c, weights=np.where(v < 0, v, 0), minlength=NCELL)
        out["cneg"][j] = np.bincount(c, weights=(v < 0).astype(float), minlength=NCELL)
    return out


def roll(M, w):
    cs = np.vstack([np.zeros((1, M.shape[1])), np.cumsum(M, axis=0)])
    T = M.shape[0]
    out = np.full_like(M, np.nan, dtype=np.float64)
    for t in range(T):
        out[t] = cs[t] - cs[max(0, t - w)]
    return out


def main():
    codes, dates, trad, r4, C, H, L, V = panel()
    cid, ch, C, amt20 = build_cells(codes, C, H, L, V)
    net = r4 - COST
    ok = np.isfinite(net) & trad
    T = net.shape[1]
    print(f"面板 {net.shape[0]} 只 x {T} 日（{dates[0]} ~ {dates[-1]}）")

    d = day_cells(net, cid, ok)
    hav = (d["cnt"] > 0).astype(float)
    mu_day = np.where(d["cnt"] > 0, d["sum"] / np.maximum(d["cnt"], 1), 0.0)
    mu2_day = np.where(d["cnt"] > 0, (d["sum"] / np.maximum(d["cnt"], 1)) ** 2, 0.0)
    D = roll(hav, W)
    Ms = roll(mu_day, W)
    M2 = roll(mu2_day, W)
    mu = np.where(D > 0, Ms / np.maximum(D, 1), np.nan)
    var = np.where(D > 1, M2 / np.maximum(D, 1) - mu ** 2, np.nan)
    se = np.sqrt(np.maximum(var, 0) / np.maximum(D, 1))
    cnt = roll(d["cnt"], W)
    cp = roll(d["cpos"], W)
    pit = np.where(cnt > 0, cp / np.maximum(cnt, 1), np.nan)
    aw = np.where(cp > 0, roll(d["spos"], W) / np.maximum(cp, 1), np.nan)
    cn = roll(d["cneg"], W)
    al = np.where(cn > 0, roll(d["sneg"], W) / np.maximum(cn, 1), np.nan)
    payoff = np.where(np.isfinite(aw) & np.isfinite(al) & (al < 0), aw / np.abs(al), np.nan)

    # 候选池 = passPool 硬条件 + max_ch
    cand = (ok & (ch >= -0.03) & (ch <= 0.055)
            & np.isfinite(amt20) & (amt20 >= 5e7)
            & np.isfinite(C) & (C >= 3) & (C <= 150))

    # ---------------- 1) 配额曲线 ----------------
    print("\n=== 配额曲线（成交额小优先）===")
    print(f"{'N':>3}{'笔均 net':>10}{'笔 σ':>8}{'net/σ':>8}{'组合 σ':>9}{'net/σp':>8}")
    curve = []
    for Nq in (4, 6, 8, 10, 12, 15, 18, 22, 26, 30):
        pf, indiv = [], []
        for j in range(T):
            m = cand[:, j]
            if m.sum() < Nq + 20:
                continue
            ix = np.where(m)[0]
            a = np.where(np.isfinite(amt20[ix, j]), amt20[ix, j], np.inf)
            sel = ix[np.argsort(a)[:Nq]]
            v = net[sel, j]
            v = v[np.isfinite(v)]
            if v.size == 0:
                continue
            pf.append(float(np.mean(v)))
            indiv.extend(v.tolist())
        pf, indiv = np.array(pf), np.array(indiv)
        curve.append(dict(N=Nq, net=round(float(pf.mean()) * 100, 3),
                          sd_bar=round(float(indiv.std()) * 100, 3),
                          sharpe=round(float(pf.mean() / indiv.std()), 3),
                          sd_pf=round(float(pf.std()) * 100, 3),
                          sharpe_pf=round(float(pf.mean() / pf.std()), 3)))
        print(f"{Nq:>3}{pf.mean()*100:>+10.3f}{indiv.std()*100:>8.2f}{pf.mean()/indiv.std():>8.3f}"
              f"{pf.std()*100:>9.2f}{pf.mean()/pf.std():>8.3f}")

    # ---------------- 2) 判定规则 ----------------
    print("\n=== 判定规则（walk-forward，格子窗口 250 日，z=1.0）===")

    def run(fn):
        rows = []
        for j in range(60, T):
            c_ = cid[:, j]
            m = cand[:, j] & np.isfinite(mu[j, c_])
            if m.sum() < 20:
                continue
            cc = c_[m]
            pas = fn(mu[j, cc] * 100, se[j, cc] * 100, pit[j, cc], payoff[j, cc], cnt[j, cc])
            pick = net[m, j][pas]
            pick = pick[np.isfinite(pick)]
            rows.append((dates[j], int(pick.size), float(np.mean(pick)) if pick.size else np.nan))
        return rows

    def show(rows, name):
        by = {}
        allv = []
        for dt, k, v in rows:
            a = by.setdefault(dt[:4], [0, 0, []])
            a[0] += k
            a[1] += 1
            if np.isfinite(v):
                a[2].append(v)
                allv.append(v)
        out = {}
        for y in sorted(by):
            k, nd, vs = by[y]
            mean = float(np.mean(vs)) * 100 if vs else float("nan")
            win = float(np.mean([x > 0 for x in vs])) * 100 if vs else float("nan")
            out[y] = dict(pick=round(k / nd, 1), net=round(mean, 3), win=round(win, 1), days=nd)
        tot = (f"全期 net {np.mean(allv)*100:+.3f}%  胜率 {np.mean([x>0 for x in allv])*100:.1f}%"
               f"  日均 {sum(r[1] for r in rows)/len(rows):.1f} 只") if allv else "无样本"
        detail = " ｜ ".join(f"{y} {out[y]['net']:+.3f}%/{out[y]['pick']:.1f}只" for y in sorted(out))
        print(f"  {name:<26}{tot}")
        print(f"  {'':26}{detail}")
        return out

    rules = [
        ("A 现值 net≥0.30", lambda m, s, p, y, n: m >= 0.30),
        ("B LCB≥0.30", lambda m, s, p, y, n: (m - s) >= 0.30),
        ("C LCB≥0 且 胜率≥45%", lambda m, s, p, y, n: ((m - s) >= 0.0) & (p >= 0.45)),
        ("D LCB≥0 且 赔率≥1.2", lambda m, s, p, y, n: ((m - s) >= 0.0) & (y >= 1.2)),
        ("E LCB≥0 且 (胜率45 或 赔率1.2)", lambda m, s, p, y, n: ((m - s) >= 0.0) & ((p >= 0.45) | (y >= 1.2))),
        ("F E + 格子≥800笔", lambda m, s, p, y, n: ((m - s) >= 0.0) & ((p >= 0.45) | (y >= 1.2)) & (n >= 800)),
        ("G 不过判定（全买）", lambda m, s, p, y, n: np.ones(m.shape, dtype=bool)),
    ]
    res = {}
    for nm, fn in rules:
        res[nm] = show(run(fn), nm)

    print("\n=== 当日动态门槛（替固定 0.30）===")
    dyn = []
    for j in range(60, T):
        c_ = cid[:, j]
        m = cand[:, j] & np.isfinite(mu[j, c_])
        if m.sum() < 50:
            continue
        cc = c_[m]
        cn_ = mu[j, cc] * 100
        thr = max(0.15, float(np.percentile(cn_, 60)))
        pas = ((cn_ - se[j, cc] * 100) >= thr) & ((pit[j, cc] >= 0.45) | (payoff[j, cc] >= 1.2))
        pick = net[m, j][pas]
        pick = pick[np.isfinite(pick)]
        dyn.append((dates[j], int(pick.size), float(np.mean(pick)) if pick.size else np.nan))
    show(dyn, "H LCB≥当日P60")

    json.dump(dict(curve=curve, rules=res, W=W),
              io.open(os.path.join(HERE, "recalc_gate.json"), "w", encoding="utf-8"),
              ensure_ascii=False, indent=1)
    print("\n已写出 recalc_gate.json")


if __name__ == "__main__":
    main()
