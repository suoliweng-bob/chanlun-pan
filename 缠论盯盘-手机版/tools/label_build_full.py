# -*- coding: utf-8 -*-
"""全市场标签 + 可成交掩码 + 三障碍 + π 表。

与 label_build.py 的区别（这一版才是对的）：
  1. 口径是「扫描池」= 沪深主板 + 创业板（60/00/30），不是只有创业板；
     科创板 618 只虽然缓存里有，但 AutoCand.passPool 明确剔 688，这里同样不进池。
  2. 加可成交掩码：收盘封在涨停价 → 尾盘照价买不到，该锚点作废；
     次日开盘一字涨停 → 开盘买也买不到，另记一列。
  3. 加三障碍标签：先到 +5% / 先破 -3% / 4 日到期，同日双触判下障先到。
  4. 出 π 表：板块 × 涨幅档 × 波动档 × 位置档，给扫描用。

输出：
  labels_full.npz        全池逐票逐日标签（含 trad / trad_next / up_first / dn_first）
  labels_full_summary.json 基准率（分板块、分涨幅档、掩码前后）
  pi_full.json           π 表（可成交样本）
"""
import glob
import io
import json
import os

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, "cache", "bars_nfq")
WIN = 520
COST = 0.15 / 100.0
KS = (1, 2, 3, 4)
UP_TH, DN_TH, HOR = 0.05, -0.03, 4
PREFIX = ("60", "00", "30")          # 沪主板 / 深主板 / 创业板（688、8、4 不进池）

CH_EDGES = (-9.9, -3.0, 0.0, 2.0, 5.5, 9.5, 99.0)   # 涨幅档，右开
CH_NAMES = ["<-3", "-3~0", "0~2", "2~5.5", "5.5~9.5", ">9.5"]
POS_NAMES = ["低位", "中位", "高位"]
ATR_NAMES = ["低波", "高波"]


def names():
    try:
        d = json.load(io.open(os.path.join(HERE, "cache", "names.json"), encoding="utf-8"))
        return d if isinstance(d, dict) else {}
    except Exception:
        return {}


def main():
    nm = names()
    codes, rows = [], []
    DATES = set()
    for fp in sorted(glob.glob(os.path.join(CACHE, "*.json"))):
        code = os.path.basename(fp)[:-5]
        if code[:2] not in PREFIX:
            continue
        n0 = str(nm.get(code, ""))
        if "ST" in n0 or "退" in n0:
            continue
        try:
            d = json.load(io.open(fp, encoding="utf-8"))[-WIN:]
        except Exception:
            continue
        if len(d) < 60:
            continue
        codes.append(code)
        rows.append(d)
        DATES.update(x[0] for x in d)

    dates = sorted(DATES)
    di = {d: i for i, d in enumerate(dates)}
    n, T = len(codes), len(dates)
    O = np.full((n, T), np.nan)
    H = np.full((n, T), np.nan)
    L = np.full((n, T), np.nan)
    C = np.full((n, T), np.nan)
    V = np.full((n, T), np.nan)
    for i, d in enumerate(rows):
        for x in d:
            j = di[x[0]]
            O[i, j] = float(x[1])
            H[i, j] = float(x[2])
            L[i, j] = float(x[3])
            C[i, j] = float(x[4])
            V[i, j] = float(x[5])
    del rows

    # 裁掉稀疏日与最后一个半日（今日盘中）
    dens = np.isfinite(C).sum(axis=0)
    keep = np.where(dens >= 0.6 * np.nanmax(dens))[0]
    a, b = int(keep[0]), int(keep[-1]) + 1      # 闭区间 → 切片右端要 +1
    O, H, L, C, V = O[:, a:b], H[:, a:b], L[:, a:b], C[:, a:b], V[:, a:b]
    dd = dates[a:b]
    # 最后一个交易日若只有部分票有数据（半日线），整列丢弃
    while dd and np.isfinite(C[:, -1]).sum() < 0.5 * np.isfinite(C[:, -2]).sum():
        O, H, L, C, V = O[:, :-1], H[:, :-1], L[:, :-1], C[:, :-1], V[:, :-1]
        dd = dd[:-1]
    n, T = C.shape
    print(f"面板 {n} 只 x {T} 日（{dd[0]} ~ {dd[-1]}）")

    cyb = np.array([c[:2] == "30" for c in codes])
    cybM = np.repeat(cyb[:, None], C.shape[1], axis=1)
    mult = np.where(cyb, 1.2, 1.1)[:, None]

    # ---------- 可成交掩码 ----------
    prev = np.full_like(C, np.nan)
    prev[:, 1:] = C[:, :-1]
    lim = np.round(prev * mult, 2)
    sealed = C >= lim - 0.005                       # 收盘封在涨停
    trad = np.isfinite(C) & (C > 0) & (V > 0) & (~sealed)
    limn = np.full_like(C, np.nan)
    limn[:, :-1] = np.round(C[:, :-1] * mult[:, :1], 2)
    trad_next = np.full_like(C, np.nan)
    trad_next[:, :-1] = (O[:, 1:] > 0) & (O[:, 1:] < limn[:, :-1] - 0.005)

    # ---------- 标签 ----------
    lab = {}
    on1 = np.full((n, T), np.nan)
    on1[:, :-1] = O[:, 1:] / C[:, :-1] - 1.0
    lab["on1"] = on1
    for k in KS:
        x = np.full((n, T), np.nan)
        x[:, :-k] = C[:, k:] / C[:, :-k] - 1.0
        lab[f"r{k}"] = x
    mfe = np.full((n, T), np.nan)
    mae = np.full((n, T), np.nan)
    for k in KS:
        hh = np.full((n, T), np.nan)
        ll = np.full((n, T), np.nan)
        for j in range(1, k + 1):
            hh[:, :-k] = np.fmax(hh[:, :-k], H[:, j:j + T - k])
            ll[:, :-k] = np.fmin(ll[:, :-k], L[:, j:j + T - k])
        mfe = np.where(np.isnan(mfe), hh / C - 1.0, np.fmax(mfe, hh / C - 1.0))
        mae = np.where(np.isnan(mae), ll / C - 1.0, np.fmin(mae, ll / C - 1.0))
    lab["mfe4"], lab["mae4"] = mfe, mae

    # ---------- 三障碍 ----------
    up = np.full((n, T), np.nan)
    dn = np.full((n, T), np.nan)
    first = np.zeros((n, T), dtype=np.int8)       # 1=先到上障 2=先到下障 0=到期
    for j in range(1, HOR + 1):
        hh = np.full((n, T), np.nan)
        ll = np.full((n, T), np.nan)
        hh[:, :-j] = H[:, j:j + T - j]
        ll[:, :-j] = L[:, j:j + T - j]
        hit_up = hh / C - 1.0 >= UP_TH
        hit_dn = ll / C - 1.0 <= DN_TH
        # 同一天双触：保守判下障先到
        new_up = hit_up & (first == 0) & (~hit_dn)
        new_dn = hit_dn & (first == 0)
        first[new_up] = 1
        first[new_dn] = 2
    valid_path = np.isfinite(lab["r4"])
    up[valid_path] = (first[valid_path] == 1)
    dn[valid_path] = (first[valid_path] == 2)
    lab["up_first"], lab["dn_first"] = up, dn
    lab["bar3"] = np.where(valid_path, first, -1).astype(np.float32)

    # ---------- 同池超额（可成交样本的中位数） ----------
    for k in KS:
        r = lab[f"r{k}"].copy()
        r[~trad] = np.nan
        med = np.nanmedian(r, axis=0)
        x = lab[f"r{k}"] - med[None, :]
        x[~np.isfinite(lab[f"r{k}"])] = np.nan
        lab[f"x{k}"] = x
    r = lab["on1"].copy()
    r[~trad] = np.nan
    med = np.nanmedian(r, axis=0)
    lab["x_on"] = lab["on1"] - med[None, :]

    # ---------- 特征档 ----------
    ch = np.full((n, T), np.nan)
    ch[:, :] = np.where(np.isfinite(prev), C / prev - 1.0, np.nan)
    tr = np.fmax(H - L, np.fmax(np.abs(H - prev), np.abs(L - prev)))
    atr = np.full((n, T), np.nan)
    for j in range(20, T):
        atr[:, j] = np.nanmean(tr[:, j - 19:j + 1], axis=1) / C[:, j]
    mn = np.full((n, T), np.nan)
    mx = np.full((n, T), np.nan)
    for j in range(60, T):
        mn[:, j] = np.nanmin(L[:, j - 59:j + 1], axis=1)
        mx[:, j] = np.nanmax(H[:, j - 59:j + 1], axis=1)
    pos = (C - mn) / np.where(mx > mn, mx - mn, np.nan)

    chb = np.digitize(np.nan_to_num(ch, nan=-99) * 100.0, CH_EDGES[1:-1])
    posb = np.digitize(np.nan_to_num(pos, nan=-1), (0.34, 0.67))
    atrb = (np.nan_to_num(atr, nan=0) >= 0.035).astype(int)

    # ---------- 基准率 ----------
    def stat(v, mask):
        v = v[mask & np.isfinite(v)]
        if v.size == 0:
            return None
        nv = v - COST
        w = nv[nv > 0]
        l = nv[nv <= 0]
        return dict(n=int(v.size), mean=round(float(v.mean()) * 100, 3),
                    med=round(float(np.median(v)) * 100, 3),
                    win_net=round(float((nv > 0).mean()) * 100, 2),
                    payoff=round(float(w.mean() / abs(l.mean())), 2) if w.size and l.size else None)

    ok_path = np.isfinite(lab["r4"])
    base = {}
    for bname, bm in (("主板", ~cybM), ("创业板", cybM)):
        base[bname] = {}
        for key in ("on1", "r1", "r2", "r3", "r4"):
            base[bname][key] = dict(all=stat(lab[key], bm & ok_path),
                                    trad=stat(lab[key], bm & ok_path & trad))
    base["三障碍"] = {}
    for bname, bm in (("主板", ~cybM), ("创业板", cybM)):
        m = bm & ok_path & trad
        u, d = lab["up_first"][m], lab["dn_first"][m]
        base["三障碍"][bname] = dict(n=int(m.sum()),
                                     up=round(float((u == 1).mean()) * 100, 1),
                                     dn=round(float((d == 1).mean()) * 100, 1),
                                     expire=round(float(((u != 1) & (d != 1)).mean()) * 100, 1))
    base["全池"] = {"三障碍": dict(
        n=int((ok_path & trad).sum()),
        up=round(float((lab["up_first"][ok_path & trad] == 1).mean()) * 100, 1),
        dn=round(float((lab["dn_first"][ok_path & trad] == 2).mean()) * 100, 1))}

    # 涨幅档 × 掩码前后（决定 max_ch）
    bych = []
    for bi in range(len(CH_NAMES)):
        m0 = ok_path & (chb == bi)
        m1 = m0 & trad
        s0 = stat(lab["r1"], m0)
        s1 = stat(lab["r1"], m1)
        s4 = stat(lab["r4"], m1)
        pu = float((lab["up_first"][m1] == 1).mean()) * 100 if m1.sum() else 0
        pd = float((lab["dn_first"][m1] == 1).mean()) * 100 if m1.sum() else 0
        bych.append(dict(band=CH_NAMES[bi], n_raw=int(m0.sum()), n_trad=int(m1.sum()),
                         t1_raw=s0["mean"] if s0 else None, t1_trad=s1["mean"] if s1 else None,
                         t4_trad=s4["mean"] if s4 else None,
                         win=s1["win_net"] if s1 else None, payoff=s1["payoff"] if s1 else None,
                         p_up=round(pu, 1), p_dn=round(pd, 1)))
        print(f"  涨幅{CH_NAMES[bi]:>8}  n {int(m0.sum()):>7} -> 可成交 {int(m1.sum()):>7}"
              f"  T+1 原{s0['mean'] if s0 else 0:+.2f}% 掩码后{s1['mean'] if s1 else 0:+.2f}%"
              f"  T+4 {s4['mean'] if s4 else 0:+.2f}%  先到上障{pu:.1f}% 先破下障{pd:.1f}%")

    # ---------- π 表 ----------
    cells = []
    mbase = ok_path & trad
    for pb in (0, 1):
        bm = cybM if pb else (~cybM)
        for bi in range(len(CH_NAMES)):
            for ai in (0, 1):
                for pi_ in (0, 1, 2):
                    m = mbase & bm & (chb == bi) & (atrb == ai) & (posb == pi_)
                    nn = int(m.sum())
                    if nn < 500:
                        continue
                    v = lab["up_first"][m]
                    cells.append(dict(board=("cyb" if pb else "main"), ch=bi, atr=ai, pos=pi_,
                                      p_up=round(float((v == 1).mean()), 4),
                                      p_dn=round(float((lab["dn_first"][m] == 1).mean()), 4),
                                      n=nn))
    pi = dict(panel=[dd[0], dd[-1]], base_up=base["全池"]["三障碍"]["up"],
              up_th=UP_TH * 100, dn_th=DN_TH * 100, hor=HOR,
              dims=dict(board=["main", "cyb"], ch=CH_NAMES, pos=POS_NAMES, atr=ATR_NAMES),
              cells=cells)

    out = os.path.join(HERE, "labels_full.npz")
    np.savez_compressed(out, codes=np.array(codes), dates=np.array(dd),
                        trad=trad, trad_next=trad_next,
                        **{k: np.asarray(v, dtype=np.float32) for k, v in lab.items()})
    json.dump(dict(panel=[dd[0], dd[-1]], cost=0.15, universe=dict(n=n, main=int((~cyb).sum()),
                                                                  cyb=int(cyb.sum())),
                   barrier=dict(up=UP_TH, dn=DN_TH, hor=HOR), base=base, by_ch=bych),
              io.open(os.path.join(HERE, "labels_full_summary.json"), "w", encoding="utf-8"),
              ensure_ascii=False, indent=1)
    json.dump(pi, io.open(os.path.join(HERE, "pi_full.json"), "w", encoding="utf-8"),
              ensure_ascii=False)
    print(f"\n已写出 labels_full.npz {os.path.getsize(out)/1e6:.1f} MB，π 表 {len(cells)} 格")
    print(json.dumps(base["三障碍"], ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main() or 0)
