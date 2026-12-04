# -*- coding: utf-8 -*-
"""市场热度敏感度分解：热度上升时，哪一类股票受影响更大。

为什么不用「比较涨幅」这种土办法：涨幅高只说明它当期涨了，不说明是热度带来的。
专业做法是把它拆成可复现的统计量：

  ① 热度是可观测的日频指标（广度 / 成交额 / 涨停家数），三者各自标准化后合成，
     并单独用「上涨家数占比」做稳健性对照（它对个别大票拉指数免疫）。
  ② 个股敏感度 β：把个股日收益对「热度变化 Δheat」做时间序列回归。
     β 大 = 这只票的涨跌对热度增量更敏感，而不是它本身波动大。
  ③ 条件超额：按热度水平分档（低/中/高），看各组 T+1~T+4 的同池超额差。
     β 说的是「跟得紧不紧」，条件超额说的是「赚不赚钱」，两者必须分开看。
  ④ 分组维度只选能事前知道的：板块、成交额规模、波动、60 日位置、量比。
     全部用当日前值或滚动 60 日中位数，不用未来信息。

输出 tools/heat_sens.json；终端打印人可读的结论表。
"""
import glob
import io
import json
import os
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, "cache", "bars_nfq")
WIN = int(os.environ.get("HEAT_WIN", "400"))     # 参与计算的交易日数
MIN_OBS = 150                                     # 回归最少样本


def load_panel():
    files = sorted(glob.glob(os.path.join(CACHE, "*.json")))
    rows = {}
    dates = set()
    for fp in files:
        code = os.path.basename(fp)[:-5]
        try:
            d = json.load(io.open(fp, encoding="utf-8"))
        except Exception:
            continue
        if not d:
            continue
        d = d[-WIN:]
        rows[code] = d
        dates.update(x[0] for x in d)
    dates = sorted(dates)
    di = {d: i for i, d in enumerate(dates)}
    codes = sorted(rows)
    n, T = len(codes), len(dates)
    C = np.full((n, T), np.nan)
    A = np.full((n, T), np.nan)
    for i, c in enumerate(codes):
        for x in rows[c]:
            j = di[x[0]]
            C[i, j] = float(x[4])
            A[i, j] = float(x[4]) * float(x[5])
    return codes, dates, C, A


def daily_heat(codes, C, A):
    """逐日热度三件套 + 合成。"""
    R = np.full_like(C, np.nan)
    R[:, 1:] = C[:, 1:] / C[:, :-1] - 1.0
    R[np.abs(R) > 0.5] = np.nan          # 除权断点/异常，不参与统计
    board = np.array([c[:2] for c in codes])
    lim = np.where(np.isin(board, ("30", "68")), 0.195, 0.095)
    out = []
    for j in range(C.shape[1]):
        r = R[:, j]
        ok = ~np.isnan(r)
        if ok.sum() < 1000:
            out.append((np.nan,) * 4)
            continue
        breadth = float((r[ok] > 0).mean())
        amt = float(np.nansum(A[:, j]))
        lu = float((r[ok] >= lim[ok]).mean())
        out.append((breadth, amt, lu, float(np.nanmedian(r[ok]))))
    return R, out


def zs(x):
    x = np.asarray(x, dtype=float)
    m = np.nanmean(x)
    s = np.nanstd(x)
    return (x - m) / s if s > 1e-12 else np.zeros_like(x)


def group_beta(beta, mask, label, res, min_n=40):
    b = beta[mask & ~np.isnan(beta)]
    if b.size < min_n:
        return
    res.append(dict(group=label, n=int(b.size), beta_mean=round(float(b.mean()), 4),
                    beta_med=round(float(np.median(b)), 4),
                    beta_p25=round(float(np.percentile(b, 25)), 4),
                    beta_p75=round(float(np.percentile(b, 75)), 4)))


def main():
    codes, dates, C, A = load_panel()
    print("载入 %d 只 × %d 个交易日（%s ~ %s）" % (len(codes), len(dates), dates[0], dates[-1]))
    R, heat = daily_heat(codes, C, A)
    breadth = np.array([h[0] for h in heat], dtype=float)
    amt = np.array([h[1] for h in heat], dtype=float)
    lu = np.array([h[2] for h in heat], dtype=float)
    heat_z = 0.5 * zs(breadth) + 0.3 * zs(np.log(np.where(amt > 0, amt, np.nan))) + 0.2 * zs(lu)
    dheat = np.full_like(heat_z, np.nan)
    dheat[1:] = heat_z[1:] - heat_z[:-1]

    valid = ~np.isnan(dheat) & ~np.isnan(breadth)
    x = dheat[valid]
    xv = np.var(x)
    print("热度日数 %d ｜ Δheat 标准差 %.3f" % (x.size, xv ** 0.5))

    # ---------- β：个股收益对 Δheat 的回归斜率
    Y = R[:, valid]
    xc = x - x.mean()
    denom = float((xc ** 2).sum())
    beta = np.full(len(codes), np.nan)
    r2 = np.full(len(codes), np.nan)
    for i in range(len(codes)):
        y = Y[i]
        ok = ~np.isnan(y)
        if ok.sum() < MIN_OBS:
            continue
        yy = y[ok]
        xx = xc[ok]
        d2 = float((xx ** 2).sum())
        if d2 <= 1e-12:
            continue
        bb = float((xx * (yy - yy.mean())).sum() / d2)
        pred = yy.mean() + bb * xx
        ss = float(((yy - yy.mean()) ** 2).sum())
        beta[i] = bb
        r2[i] = 1 - float(((yy - pred) ** 2).sum()) / ss if ss > 0 else np.nan

    # ---------- 事前分组（全部用滚动 60 日，截止到当日）
    T = C.shape[1]
    amt60 = np.nanmedian(A[:, -60:], axis=1)
    vol60 = np.nanstd(R[:, -60:], axis=1)
    amt_ma20 = np.nanmedian(A[:, -20:], axis=1)
    amt_d = A[:, -1] / np.where(amt_ma20 > 0, amt_ma20, np.nan)
    win60 = C[:, -60:]
    hi = np.nanmax(win60, axis=1)
    lo = np.nanmin(win60, axis=1)
    pos = (C[:, -1] - lo) / np.where(hi - lo > 1e-9, hi - lo, np.nan)
    board = np.array([c[:2] for c in codes])

    res = []
    group_beta(beta, board == "30", "创业板(30)", res)
    group_beta(beta, board == "60", "沪主板(60)", res)
    group_beta(beta, board == "00", "深主板(00)", res)
    group_beta(beta, board == "68", "科创板(68)", res)

    def by_q(v, name, nq=5):
        ok = ~np.isnan(v) & ~np.isnan(beta)
        if ok.sum() < nq * 40:
            return
        qs = np.nanpercentile(v[ok], np.linspace(0, 100, nq + 1))
        for k in range(nq):
            m = ok & (v >= qs[k]) & (v <= qs[k + 1])
            group_beta(beta, m, "%s Q%d" % (name, k + 1), res, min_n=20)

    by_q(np.log(np.where(amt60 > 0, amt60, np.nan)), "日均成交额")
    by_q(vol60, "日波动")
    by_q(pos, "60日位置", 3)
    by_q(amt_d, "当日量比", 5)
    by_q(r2, "热度解释度R²", 3)

    # ---------- 条件超额：热度分档 × T+1~T+4 同池超额
    idx_valid = np.where(valid)[0]
    h = heat_z[idx_valid]
    dh = dheat[idx_valid]

    def terc(v):
        a, b = np.nanpercentile(v, 33), np.nanpercentile(v, 67)
        return np.where(v <= a, 0, np.where(v >= b, 2, 1))   # 0低 1中 2高

    static = {}
    okall = ~np.isnan(beta)
    lv = np.log(np.where(amt60 > 0, amt60, np.nan))
    q = np.nanpercentile(lv[okall], [33, 67])
    static["小市值(成交额后1/3)"] = okall & (lv <= q[0])
    static["大市值(成交额前1/3)"] = okall & (lv >= q[1])
    static["创业板"] = okall & (board == "30")
    static["沪主板"] = okall & (board == "60")
    qv = np.nanpercentile(vol60[okall], [33, 67])
    static["低波动"] = okall & (vol60 <= qv[0])
    static["高波动"] = okall & (vol60 >= qv[1])
    static["创业板+低波动"] = okall & (board == "30") & (vol60 <= qv[0])
    static["创业板+高波动"] = okall & (board == "30") & (vol60 >= qv[1])

    def cond_table(tag):
        out = {}
        for k in (1, 2, 3, 4):
            acc = {n: np.zeros(3) for n in static}
            cnt = {n: np.zeros(3) for n in static}
            for p, j in enumerate(idx_valid[:-k]):
                jj = j + k
                base, fw = C[:, j], C[:, jj]
                ok = ~np.isnan(base) & ~np.isnan(fw) & (base > 0)
                if ok.sum() < 1000:
                    continue
                ret = np.where(ok, fw / base - 1.0, np.nan)
                ex = ret - np.nanmedian(ret[ok])
                g = tag[p]
                for n, mask in static.items():
                    m = mask & ok
                    if m.sum():
                        acc[n][g] += np.nansum(np.where(m, ex, 0))
                        cnt[n][g] += m.sum()
            out["T+%d" % k] = {}
            for n in static:
                v = acc[n] / np.maximum(cnt[n], 1)
                out["T+%d" % k][n] = dict(
                    low=round(float(v[0]) * 100, 2), mid=round(float(v[1]) * 100, 2),
                    high=round(float(v[2]) * 100, 2),
                    d=round(float(v[2] - v[0]) * 100, 2),
                    n_low=int((tag == 0).sum()), n_high=int((tag == 2).sum()),
                    obs_low=int(cnt[n][0]), obs_high=int(cnt[n][2]))
        return out

    tag_h = terc(h)
    tag_d = terc(dh)
    cond = cond_table(tag_h)        # 按热度水平分档
    cond_d = cond_table(tag_d)      # 按当日热度变化(升温/降温)分档

    # ---------- 这两天截面（用户说的「从这两天就能看出」）
    recent = {}
    for j in range(max(0, T - 3), T):
        r = R[:, j]
        ok = ~np.isnan(r)
        if ok.sum() < 1000:
            continue
        d = dates[j]
        rec = dict(breadth=round(float(breadth[j]) * 100, 1),
                   limit_up=int(np.nansum(r[ok] >= np.where(np.isin(board, ("30", "68")), 0.195, 0.095)[ok])),
                   median_ret=round(float(np.nanmedian(r[ok])) * 100, 2),
                   amt_yi=round(float(np.nansum(A[:, j])) / 1e8, 0),
                   by_board={})
        for nm, m in (("创业板", board == "30"), ("沪主板", board == "60"),
                      ("科创板", board == "68"), ("深主板", board == "00")):
            mm = m & ok
            if mm.sum():
                rec["by_board"][nm] = round(float(np.nanmedian(r[mm])) * 100, 2)
        # 大小市值当日表现
        for nm, mask in (("小市值", static["小市值(成交额后1/3)"]),
                         ("大市值", static["大市值(成交额前1/3)"])):
            mm = mask & ok
            if mm.sum():
                rec["by_board"][nm] = round(float(np.nanmedian(r[mm])) * 100, 2)
        recent[d] = rec

    out = dict(win=WIN, dates=[dates[0], dates[-1]], n_stocks=len(codes),
               heat_def="0.5*z(上涨家数占比)+0.3*z(log 全市场成交额)+0.2*z(涨停家数占比)",
               dheat_std=round(float(xv ** 0.5), 4),
               beta_by_group=res, cond_excess_level=cond, cond_excess_dheat=cond_d,
               tag_level_days=[int((tag_h == 0).sum()), int((tag_h == 2).sum())],
               tag_dheat_days=[int((tag_d == 0).sum()), int((tag_d == 2).sum())], recent=recent)
    json.dump(out, io.open(os.path.join(HERE, "heat_sens.json"), "w", encoding="utf-8"),
              ensure_ascii=False, indent=1)

    print("\n=== β（个股收益对 Δ热度 的敏感度，按事前分组）===")
    for r in res:
        print("  %-16s n=%-5d β中位 %+7.3f  [%+6.3f, %+6.3f]"
              % (r["group"], r["n"], r["beta_med"], r["beta_p25"], r["beta_p75"]))
    for lbl, tab in (("热度水平(高−低)", cond), ("热度变化(升温−降温)", cond_d)):
        print("\n=== " + lbl + " 的同池超额差，单位 % ===")
        for k in ("T+1", "T+2", "T+3", "T+4"):
            print("  " + k + "  " + "  ".join(n + " " + format(tab[k][n]["d"], "+.2f") for n in tab[k]))
    print("\n=== 最近三日截面 ===")
    for d, v in recent.items():
        print("  %s 广度%.1f%% 涨停%d只 中位%+.2f%% 成交额%.0f亿 %s"
              % (d, v["breadth"], v["limit_up"], v["median_ret"], v["amt_yi"], v["by_board"]))
    print("\n已写出 heat_sens.json")
    return 0


if __name__ == "__main__":
    sys.exit(main() or 0)
