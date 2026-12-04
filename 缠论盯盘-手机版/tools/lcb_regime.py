# -*- coding: utf-8 -*-
"""市场冷热 → LCB 动态阈值：稳健性回测（只研究、不写生产逻辑）。

问题：LCB 的固定阈值 0.30 能否按市场冷热（breadth 站上 MA20 比例）分档动态调整。
方法（全 walk-forward、无前视、日等权，避免票加权幻觉）：
  1. 从全量 bars 构建 1411 天面板（覆盖 2021 热 / 2022 冷 / 2024-2026 完整冷热周期）；
  2. 每个评估日 j 只用 [j-250, j-1] 的日级因子格均值，算每格 m / se / LCB（T+4 主口径，与 lcb.json 一致）；
  3. 按当日 breadth 分 冷 / 中 / 热 三档，统计各档下不同 LCB 阈值放行组的实际 T+1~T+4 净期望；
  4. 分年看「放行净期望转正阈值」是否稳定，并做样本外（前段定阈值、后段验证）。

判据：若冷/热状态的转正阈值在分年、样本外稳定且差异显著（>标准误），动态阈值才成立；
      若乱跳或差异不显著，则与 κ 连续化一样属噪声拟合，不做。

产物：tools/lcb_regime.json
"""
import glob
import io
import json
import os
import time

import numpy as np

from recalc_gate import build_cells, day_cells, roll, W, NCELL

HERE = os.path.dirname(os.path.abspath(__file__))
BARS = os.path.join(HERE, "cache", "bars_nfq")
COST = 0.15 / 100.0
COLD_HI, HOT_LO = 0.35, 0.55          # 冷 <.35，中 .35-.55，热 >=.55
THR_GRID = np.round(np.arange(-0.6, 1.01, 0.1), 2)
MIN_DAYS = 60


def say(m):
    print("[%s] %s" % (time.strftime("%H:%M:%S"), m), flush=True)


def load_full_panel():
    breadth = json.load(io.open(os.path.join(HERE, "breadth.json"), encoding="utf-8"))
    cal = sorted(breadth.keys())
    didx = {d: i for i, d in enumerate(cal)}
    T = len(cal)
    files = sorted(glob.glob(os.path.join(BARS, "*.json")))
    n = len(files)
    C = np.full((n, T), np.nan, dtype=np.float32)
    H = np.full((n, T), np.nan, dtype=np.float32)
    L = np.full((n, T), np.nan, dtype=np.float32)
    V = np.full((n, T), np.nan, dtype=np.float32)
    codes = []
    for i, fp in enumerate(files):
        codes.append(os.path.basename(fp)[:-5])
        d = json.load(io.open(fp, encoding="utf-8"))
        for r in d:
            j = didx.get(r[0])
            if j is None:
                continue
            H[i, j] = r[2]
            L[i, j] = r[3]
            C[i, j] = r[4]
            V[i, j] = r[5]
    br = np.array([breadth[d] for d in cal], dtype=np.float64)
    return np.array(codes), cal, C, H, L, V, br


def forward_returns(C):
    """r_k[i,j] = C[j+k]/C[j]-1，k=1..4。"""
    n, T = C.shape
    C64 = C.astype(np.float64)
    out = []
    for k in range(1, 5):
        r = np.full((n, T), np.nan)
        r[:, :T - k] = C64[:, k:] / C64[:, :-k] - 1.0
        r[C64 <= 0] = np.nan
        out.append(r)
    return out


def walk_forward_lcb(net, cid, ok):
    """每日每格 walk-forward 的 m%、se%、lcb%（T+4 口径）。"""
    T = net.shape[1]
    d = day_cells(net, cid, ok)
    hav = (d["cnt"] > 0).astype(float)
    mu_day = np.where(d["cnt"] > 0, d["sum"] / np.maximum(d["cnt"], 1), 0.0)
    mu2_day = np.where(d["cnt"] > 0, mu_day ** 2, 0.0)
    D = roll(hav, W)
    Ms = roll(mu_day, W)
    M2 = roll(mu2_day, W)
    mu = np.where(D > 0, Ms / np.maximum(D, 1), np.nan)
    var = np.where(D > 1, M2 / np.maximum(D, 1) - mu ** 2, np.nan)
    se = np.sqrt(np.maximum(var, 0) / np.maximum(D, 1))
    obs_days = D
    m_pct = mu * 100.0
    se_pct = se * 100.0
    lcb_pct = m_pct - se_pct
    return m_pct, se_pct, lcb_pct, obs_days


def regime_of(br):
    reg = np.full(br.shape, 1, dtype=int)      # 0 冷 1 中 2 热
    reg[br < COLD_HI] = 0
    reg[br >= HOT_LO] = 2
    return reg


def main():
    codes, cal, C, H, L, V, br = load_full_panel()
    say("面板 %d 只 × %d 天（%s ~ %s）" % (len(codes), len(cal), cal[0], cal[-1]))
    cid, ch, _, _ = build_cells(codes, C, H, L, V)
    rets = forward_returns(C)
    nets = [r - COST for r in rets]
    ok4 = np.isfinite(nets[3])
    T = len(cal)

    m_pct, se_pct, lcb_pct, obs_days = walk_forward_lcb(nets[3], cid, ok4)
    # 每只票当日的 LCB = 所在格当日 LCB；lcb_pct 形状 (天, 格)，axis0=天、axis1=格
    jj = np.broadcast_to(np.arange(T), cid.shape)
    stock_lcb = lcb_pct[jj, np.maximum(cid, 0)]
    cell_obs = obs_days[jj, np.maximum(cid, 0)]
    valid = np.isfinite(stock_lcb) & (cell_obs >= MIN_DAYS)

    reg = regime_of(br)
    yrs = np.array([d[:4] for d in cal])
    reg_names = ("冷", "中", "热")

    # 把每只票每日拉成记录的向量化统计：按 (状态, 阈值) 做日等权
    def table(mask_year=None):
        res = {}
        for rname, rg in zip(reg_names, range(3)):
            rows = []
            for thr in THR_GRID:
                # 放行：状态匹配 + LCB>=阈值 + 有效
                pass_day = np.zeros(T, dtype=int)
                day_vals = {k: [] for k in range(4)}
                for j in range(T):
                    if mask_year is not None and not mask_year(j):
                        continue
                    if reg[j] != rg:
                        continue
                    m = valid[:, j] & (stock_lcb[:, j] >= thr)
                    if m.sum() == 0:
                        continue
                    pass_day[j] = 1
                    for k in range(4):
                        vv = nets[k][m, j]
                        vv = vv[np.isfinite(vv)]
                        if vv.size:
                            day_vals[k].append(float(vv.mean()) * 100)
                ndays = int(sum(pass_day))
                rec = {"thr": round(float(thr), 2), "days": ndays}
                for k in range(4):
                    v = np.array(day_vals[k])
                    rec["t%d_mean" % (k + 1)] = round(float(v.mean()), 3) if v.size else None
                    rec["t%d_win" % (k + 1)] = round(float((v > 0).mean()) * 100, 1) if v.size else None
                rows.append(rec)
            res[rname] = rows
        return res

    say("算全量分状态 × 阈值表 ...")
    full = table()

    say("算分年表 ...")
    by_year = {}
    for y in sorted(set(yrs)):
        by_year[y] = table(lambda j, y=y: yrs[j] == y)

    # 每个状态下「T+4 净期望转正」的最低阈值（全量），用于样本外
    def first_positive(rows, key="t4_mean"):
        for r in rows:
            if r[key] is not None and r[key] > 0 and r["days"] >= 10:
                return r["thr"]
        return None

    pivot_thr = {rn: first_positive(full[rn]) for rn in reg_names}

    # 样本外：用 2024 及以前定每状态阈值，2025-2026 验证；并报告该阈值在样本外的实际表现
    say("算样本外（<=2024 定阈值，2025-26 验证）...")
    early = table(lambda j: int(cal[j][:4]) <= 2024)
    early_thr = {rn: first_positive(early[rn]) for rn in reg_names}

    def oos_perf(rg, thr):
        if thr is None:
            return None
        dv = {k: [] for k in range(4)}
        nd = 0
        for j in range(T):
            if int(cal[j][:4]) <= 2024 or reg[j] != rg:
                continue
            m = valid[:, j] & (stock_lcb[:, j] >= thr)
            if m.sum() == 0:
                continue
            nd += 1
            for k in range(4):
                vv = nets[k][m, j]
                vv = vv[np.isfinite(vv)]
                if vv.size:
                    dv[k].append(float(vv.mean()) * 100)
        out = {"thr": thr, "days": nd}
        for k in range(4):
            v = np.array(dv[k])
            out["t%d_mean" % (k + 1)] = round(float(v.mean()), 3) if v.size else None
        return out

    oos = {rn: oos_perf(rg, early_thr[rn]) for rn, rg in zip(reg_names, range(3))}

    # 各状态天数分布（全量 / 分年）
    reg_count = {rn: int((reg == rg).sum()) for rn, rg in zip(reg_names, range(3))}

    out = {
        "n_days": T, "window": W, "regime_edges": [COLD_HI, HOT_LO],
        "thr_grid": [round(float(x), 2) for x in THR_GRID],
        "regime_days": reg_count,
        "full": full,
        "by_year": by_year,
        "pivot_thr_full": pivot_thr,
        "early_thr": early_thr,
        "oos_2025_26": oos,
    }
    json.dump(out, io.open(os.path.join(HERE, "lcb_regime.json"), "w", encoding="utf-8"),
              ensure_ascii=False, indent=1)

    # ---------- 打印 ----------
    say("\n各状态天数：" + json.dumps(reg_count, ensure_ascii=False))
    for rn in reg_names:
        say("\n【%s】阈值 → 放行天数 / T+2 / T+4 净期望%%（全量）" % rn)
        for r in full[rn]:
            say("  LCB>=%4.1f  天%4d  T+2 %6s  T+4 %6s" % (
                r["thr"], r["days"],
                ("%+.3f" % r["t2_mean"]) if r["t2_mean"] is not None else "  n/a",
                ("%+.3f" % r["t4_mean"]) if r["t4_mean"] is not None else "  n/a"))
    say("\n全量转正阈值：" + json.dumps(pivot_thr, ensure_ascii=False))
    say("前段(<=2024)转正阈值：" + json.dumps(early_thr, ensure_ascii=False))
    say("样本外(2025-26)表现：" + json.dumps(oos, ensure_ascii=False))
    say("\n写出 lcb_regime.json")


if __name__ == "__main__":
    main()
