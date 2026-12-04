#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
组合层回测：把线上这套「结构档 × 加分 b × 市场闸 × GateB × 门槛 × 配额 × 仓位」
按天跑一遍 2021-01 ~ 2026-11，用样本里的真实 T+N 收益结算，看净值 / 回撤 / 空仓率。

目的不是证明这套能赚钱，而是回答三个事：
  1. 现在这套规则一年到底能出手几天、平均几只；
  2. 三重收窄（平市全停 + 涨市只 1~2 分 + 0.30% 门槛）空掉了多少时间；
  3. 放宽门槛/闸门，净值是变好还是变差。

口径说明（与线上一致 / 近似的部分都写明）：
  一致：加分 b、结构档、R250EXP 格子期望、0.30% 门槛、市场档总闸、GateB、配额 8/6、仓位上限。
  近似：当日缺口与收红两道过滤无法复刻（样本无最低价），故只用「涨幅 1~9% 且未封板」；
        同行业配额跳过（样本只有数值型 ind，没有行业名）；市场状态用市场档近似 GateB 的 4 态。

结算：收益取样本 f[i, hold-1]（%），每笔扣 0.15% 双边；仓位为组合权重。
"""
import json
import io
import os
import sys
import numpy as np

TOOLS = os.path.dirname(os.path.abspath(__file__))
SAMP = os.path.join(TOOLS, "nfq_samples.npz")
WIN = os.path.join(TOOLS, "winrate.json")
HS = os.path.join(TOOLS, "hs300_long.json")

# GateB.R：4 态 × 6 档，{笔均x100, t x10, 笔数, 单年主导}
GATEB = [
    [[-7, -5, 176, 0], [-8, -7, 176, 0], [8, 5, 176, 0], [-2, -1, 176, 0], [45, 15, 154, 0], [0, 0, 0, 1]],
    [[-32, -25, 221, 0], [-20, -18, 221, 0], [-41, -24, 221, 0], [-6, -2, 189, 0], [0, 0, 0, 1], [0, 0, 0, 1]],
    [[-20, -21, 182, 0], [-23, -22, 182, 0], [-14, -12, 182, 0], [1, 0, 177, 0], [74, 15, 101, 0], [0, 0, 0, 1]],
    [[4, 4, 317, 0], [1, 2, 317, 0], [34, 18, 317, 0], [61, 14, 311, 0], [4, 0, 136, 0], [0, 0, 0, 1]],
]


def gateb_block(st, b):
    if st < 0 or st > 3 or b < 0 or b > 5:
        return False
    r = GATEB[st][b]
    return r[0] < 0 and r[1] <= -15


def load_cells():
    it = json.load(io.open(WIN, encoding="utf-8"))["ints"]
    w = it["R250EXP"]
    w2 = it.get("WEXP", {})
    out = []
    for g in ("A", "B", "C"):
        row = []
        for b in range(5):
            v = (w.get(g) or {}).get(str(b))
            if v is None:
                v = (w2.get(g) or {}).get(str(b))
            row.append(list(v) if v else [0, 0, 0, 0])  # 与 cell250 回退一致：缺格返回全 0
        out.append(row)
    return out  # [gi][b][hold]


def load_mkt(day):
    """市场档：沪深300 20 日动量 ±2% → 0 跌 / 1 平 / 2 涨；缺数据的日子沿用上一档"""
    if not os.path.exists(HS):
        return np.ones(len(day), dtype=np.int8)
    j = json.load(io.open(HS, encoding="utf-8"))
    rows = j if isinstance(j, list) else j.get("data", [])
    dmap = {}
    for r in rows:
        if isinstance(r, dict):
            ds = str(r.get("day", "")).replace("-", "")[:8]
            cl = float(r.get("close", 0))
        else:
            ds = str(r[0]).replace("-", "")[:8]
            cl = float(r[2])
        if len(ds) == 8 and cl > 0:
            dmap[ds] = cl
    ds_sorted = sorted(dmap)
    pos = {d: i for i, d in enumerate(ds_sorted)}
    out = np.ones(len(day), dtype=np.int8)
    last = 1
    for i, dv in enumerate(day.astype(int)):
        k = pos.get(str(dv))
        if k is None or k < 20:
            out[i] = last
            continue
        c0 = dmap[ds_sorted[k - 20]]
        c1 = dmap[ds_sorted[k]]
        m20 = (c1 / c0 - 1.0) * 100.0
        last = 0 if m20 < -2.0 else (2 if m20 > 2.0 else 1)
        out[i] = last
    return out


def run(d, E, mk, thresh=0.30, allow=None, cap_by_mkt=None, total=8, per_tac=6):
    """allow[k] = 该市场档允许的 b 集合；cap_by_mkt[k] = 总仓位上限 %"""
    dd = d["d"].astype(np.int32)
    t = d["t"].astype(np.int8)
    b = d["b"].astype(np.int8)
    ch = d["ch"].astype(np.float32)
    f = d["f"].astype(np.float32)
    mae = d["mae"].astype(np.float32)
    day = d["day"].astype(np.int64)

    if allow is None:
        allow = {0: {0, 1}, 1: set(), 2: {1, 2}}
    if cap_by_mkt is None:
        cap_by_mkt = {0: 30, 1: 0, 2: 100}

    order = np.argsort(dd, kind="stable")
    dd_s, t_s, b_s = dd[order], t[order], b[order]
    ch_s, f_s, mae_s = ch[order], f[order], mae[order]

    bounds = np.searchsorted(dd_s, np.arange(len(day) + 1))
    nav = 1.0
    navs = []
    monthly = {}
    traded_days = 0
    total_picks = 0
    picks_per_day = []
    zero_days = 0
    tac_used = {}

    for di in range(len(day)):
        lo, hi = bounds[di], bounds[di + 1]
        k = int(mk[di])
        cap = cap_by_mkt.get(k, 0)
        rows = []
        if hi > lo and cap > 0 and allow.get(k):
            tt = t_s[lo:hi]
            bb = b_s[lo:hi]
            cc = ch_s[lo:hi]
            ff = f_s[lo:hi]
            mm = mae_s[lo:hi]
            # 涨幅 1~9（未封板），与线上硬剔同口径
            m = (cc >= 1.0) & (cc <= 9.0)
            idx = np.nonzero(m)[0]
            for j in idx:
                bj = int(bb[j])
                if bj not in allow[k]:
                    continue
                st = 0 if k == 2 else (1 if k == 0 else 2)
                if gateb_block(st, bj):
                    continue
                cell = E[int(tt[j])][bj]
                h = int(np.argmax(cell))  # 锁 T+1 起，取该格最优持有期
                net = cell[h] / 100.0
                if net < thresh:
                    continue
                risk = abs(float(mm[j, h]))
                if risk < 0.3:
                    risk = 0.3
                rows.append((net / risk, j, h, bj))
        if not rows:
            zero_days += 1
            navs.append(nav)
            picks_per_day.append(0)
            continue
        rows.sort(reverse=True)
        used = {}
        chosen = []
        for _, j, h, bj in rows:
            key = (k, bj, h)
            if used.get(key, 0) >= per_tac:
                continue
            used[key] = used.get(key, 0) + 1
            chosen.append((j, h, bj))
            if len(chosen) >= total:
                break
        n = len(chosen)
        if n == 0:
            zero_days += 1
            navs.append(nav)
            picks_per_day.append(0)
            continue
        per = min(25.0, cap / n)
        r_day = 0.0
        for j, h, bj in chosen:
            r = float(ff[j, h]) - 0.15
            r_day += per / 100.0 * (r / 100.0)
            tac_used[(k, bj, h)] = tac_used.get((k, bj, h), 0) + 1
        nav *= (1.0 + r_day)
        traded_days += 1
        total_picks += n
        picks_per_day.append(n)
        ym = str(day[di])[:6]
        monthly[ym] = monthly.get(ym, 0.0) + r_day
        navs.append(nav)

    navs = np.array(navs, dtype=np.float64)
    peak = np.maximum.accumulate(navs)
    dd_max = float(np.min(navs / peak - 1.0)) if len(navs) else 0.0
    years = len(day) / 243.0
    cagr = (nav ** (1.0 / years) - 1.0) if years > 0 and nav > 0 else 0.0
    mvals = np.array(list(monthly.values()), dtype=np.float64)
    win_rate = float((mvals > 0).mean()) if len(mvals) else 0.0
    return {
        "nav": round(float(nav), 4),
        "cagr%": round(cagr * 100, 2),
        "maxdd%": round(dd_max * 100, 2),
        "month_win%": round(win_rate * 100, 1),
        "traded_days": traded_days,
        "zero_days": zero_days,
        "day_use%": round(100.0 * traded_days / len(day), 1),
        "avg_picks_per_traded_day": round(total_picks / traded_days, 2) if traded_days else 0,
        "total_picks": total_picks,
        "top_tac": sorted(((list(k), v) for k, v in tac_used.items()), key=lambda x: -x[1])[:5],
    }


def main():
    if not os.path.exists(SAMP):
        print("缺样本：" + SAMP)
        sys.exit(1)
    d = np.load(SAMP, allow_pickle=True)
    day = d["day"].astype(np.int64)
    mk = load_mkt(day)
    E = load_cells()

    print("样本期 %s ~ %s，%d 个交易日，市场档分布 跌/平/涨 = %s"
          % (day[0], day[-1], len(day), np.bincount(mk, minlength=3).tolist()))

    scen = [
        ("A 现状（平市全停 / 涨市只1~2 / 跌市只0~1 / 门槛0.30%）",
         dict(thresh=0.30, allow={0: {0, 1}, 1: set(), 2: {1, 2}}, cap_by_mkt={0: 30, 1: 0, 2: 100})),
        ("B 只放开平市（平市放0~1，其余不变）",
         dict(thresh=0.30, allow={0: {0, 1}, 1: {0, 1}, 2: {1, 2}}, cap_by_mkt={0: 30, 1: 30, 2: 100})),
        ("C 门槛降到 0.15%（闸门不变）",
         dict(thresh=0.15, allow={0: {0, 1}, 1: set(), 2: {1, 2}}, cap_by_mkt={0: 30, 1: 0, 2: 100})),
        ("D 涨市放开到 1~4 分 + 门槛0.15%",
         dict(thresh=0.15, allow={0: {0, 1}, 1: set(), 2: {1, 2, 3, 4}}, cap_by_mkt={0: 30, 1: 0, 2: 100})),
        ("E 全放开（三档都放0~4，门槛0.15%）",
         dict(thresh=0.15, allow={0: {0, 1, 2, 3, 4}, 1: {0, 1, 2, 3, 4}, 2: {0, 1, 2, 3, 4}},
              cap_by_mkt={0: 30, 1: 30, 2: 100})),
    ]
    res = []
    for name, kw in scen:
        r = run(d, E, mk, **kw)
        r["name"] = name
        res.append(r)
        print("\n%s\n  净值 %.3f ｜ 年化 %.2f%% ｜ 最大回撤 %.1f%% ｜ 月胜率 %.1f%%"
              % (name, r["nav"], r["cagr%"], r["maxdd%"], r["month_win%"]))
        print("  出手 %d 天（占 %.1f%%）｜ 空仓 %d 天 ｜ 交易日均 %.2f 只 ｜ 共 %d 笔"
              % (r["traded_days"], r["day_use%"], r["zero_days"],
                 r["avg_picks_per_traded_day"], r["total_picks"]))
        if r["top_tac"]:
            print("  主力战法 " + "；".join("市场%d·b%d·T+%d %d笔" % (k[0], k[1], k[2] + 1, v) for k, v in r["top_tac"][:3]))

    out = os.path.join(TOOLS, "bt_portfolio.json")
    json.dump({"sample": [int(day[0]), int(day[-1]), len(day)],
               "mkt_dist": np.bincount(mk, minlength=3).tolist(),
               "scenarios": res}, io.open(out, "w", encoding="utf-8"),
              ensure_ascii=False, indent=1)
    print("\n已写 " + out)


if __name__ == "__main__":
    main()
