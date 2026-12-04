#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
组合层回测 v2（批次法）

逐日复刻线上「结构档 × 加分 b × 市场档总闸 × GateB × 0.30% 门槛 × 配额 8/6 × 仓位上限」，
用样本真实 T+4 收益结算，输出净值 / 回撤 / 胜率 / 出手率 / 归因。

为什么用 4 天批次而不是日复利：样本只有 T+1..T+4 累计收益，没有逐日路径，日复利会重复计入同一段涨幅。
按 4 个交易日一批（批首选股、批末按 T+4 结算），批间不重叠。等于只用 1/4 资金周转，年化绝对值偏低，
但不同方案之间可直接比较。

两套期望来源：
  table —— 直接读线上 winrate.json 的 R250EXP（复刻线上决策）
  wf    —— walk-forward，只用该日之前 250 天样本自估格子期望（检验"期望算对了会怎样"，抗前视）
"""
import json
import io
import os
import numpy as np

TOOLS = os.path.dirname(os.path.abspath(__file__))
SAMP = os.path.join(TOOLS, "nfq_samples.npz")
WIN = os.path.join(TOOLS, "winrate.json")
HS = os.path.join(TOOLS, "hs300_long.json")
WINSOR = 12.0
BATCH = 4

GATEB = [
    [[-7, -5, 176, 0], [-8, -7, 176, 0], [8, 5, 176, 0], [-2, -1, 176, 0], [45, 15, 154, 0], [0, 0, 0, 1]],
    [[-32, -25, 221, 0], [-20, -18, 221, 0], [-41, -24, 221, 0], [-6, -2, 189, 0], [0, 0, 0, 1], [0, 0, 0, 1]],
    [[-20, -21, 182, 0], [-23, -22, 182, 0], [-14, -12, 182, 0], [1, 0, 177, 0], [74, 15, 101, 0], [0, 0, 0, 1]],
    [[4, 4, 317, 0], [1, 2, 317, 0], [34, 18, 317, 0], [61, 14, 311, 0], [4, 0, 136, 0], [0, 0, 0, 1]],
]


def pick_hold(cell, bj):
    """复刻 Data.bestHold(gi,bi)：b>=4 只做隔夜；其余 T+2 比 T+1 优出 15（0.01%）才延 T+2，永不排 T+3/T+4"""
    if bj >= 4:
        return 0
    if cell is None or len(cell) < 4:
        return 0
    return 1 if cell[1] >= cell[0] + 15 else 0


def gateb_block(st, b):
    if st < 0 or st > 3 or b < 0 or b > 5:
        return False
    r = GATEB[st][b]
    return r[0] < 0 and r[1] <= -15


def load_cells():
    it = json.load(io.open(WIN, encoding="utf-8"))["ints"]
    w, w2 = it["R250EXP"], it.get("WEXP", {})
    out = []
    for g in ("A", "B", "C"):
        row = []
        for b in range(5):
            v = (w.get(g) or {}).get(str(b)) or (w2.get(g) or {}).get(str(b))
            row.append(list(v) if v else [0, 0, 0, 0])
        out.append(row)
    return np.array(out, dtype=np.float32)


def load_mkt(day):
    if not os.path.exists(HS):
        return np.ones(len(day), dtype=np.int8)
    rows = json.load(io.open(HS, encoding="utf-8"))
    dmap = {}
    for r in rows:
        ds = str(r["day"]).replace("-", "")[:8]
        cl = float(r["close"])
        if len(ds) == 8 and cl > 0:
            dmap[ds] = cl
    keys = sorted(dmap)
    pos = {d: i for i, d in enumerate(keys)}
    out = np.ones(len(day), dtype=np.int8)
    last = 1
    for i, dv in enumerate(day.astype(int)):
        k = pos.get(str(dv))
        if k is None or k < 20:
            out[i] = last
            continue
        m20 = (dmap[keys[k]] / dmap[keys[k - 20]] - 1.0) * 100.0
        last = 0 if m20 < -2.0 else (2 if m20 > 2.0 else 1)
        out[i] = last
    return out


def prep(d):
    dd = d["d"].astype(np.int32)
    order = np.argsort(dd, kind="stable")
    return {"dd": dd[order], "t": d["t"].astype(np.int8)[order],
            "b": d["b"].astype(np.int8)[order], "ch": d["ch"].astype(np.float32)[order],
            "f": d["f"].astype(np.float32)[order]}


def cells_wf(P, bounds, di, look=250):
    lo = bounds[max(0, di - look)]
    hi = bounds[di]
    g = np.zeros((3, 5, 4), dtype=np.float32)
    if hi <= lo:
        return g
    t, b, ch, f = P["t"][lo:hi], P["b"][lo:hi], P["ch"][lo:hi], P["f"][lo:hi]
    m = (ch >= 1.0) & (ch <= 9.0)
    for gi in range(3):
        for bi in range(5):
            sel = m & (t == gi) & (b == bi)
            if int(sel.sum()) >= 30:
                g[gi, bi] = f[sel].mean(axis=0) * 100.0
    return g


def run(P, E, mkt, day, thresh=0.30, allow=None, cap_by_mkt=None,
        total=8, per_tac=6, mode="table", look=250):
    """日频决策 + 4 槽轮动：每天用当日样本选票，占 1/4 资金，持有 4 天（T+4 结算，收益摊 4 天）"""
    if allow is None:
        allow = {0: {0, 1}, 1: set(), 2: {1, 2}}
    if cap_by_mkt is None:
        cap_by_mkt = {0: 30, 1: 0, 2: 100}

    bounds = np.searchsorted(P["dd"], np.arange(len(day) + 1))
    nav, navs = 1.0, []
    trades, by_mkt, by_gi = [], {0: [], 1: [], 2: []}, {0: [], 1: [], 2: []}
    holds = {}
    zero = 0
    for di in range(len(day)):
        k = int(mkt[di])
        cap = cap_by_mkt.get(k, 0)
        pool = []
        if cap > 0 and allow.get(k):
            cur = E if mode == "table" else cells_wf(P, bounds, di, look)
            lo, hi = bounds[di], bounds[di + 1]
            if hi > lo:
                t, b, ch = P["t"][lo:hi], P["b"][lo:hi], P["ch"][lo:hi]
                m = (ch >= 1.0) & (ch <= 9.0)
                st = 0 if k == 2 else (1 if k == 0 else 2)
                for j in np.nonzero(m)[0]:
                    bj, gj = int(b[j]), int(t[j])
                    if bj not in allow[k] or gateb_block(st, bj):
                        continue
                    cell = cur[gj, bj]
                    h = pick_hold(cell, bj)
                    exp = float(cell[h]) / 100.0
                    if exp < thresh:
                        continue
                    pool.append((exp, j, bj, gj, h))
        if not pool:
            zero += 1
            navs.append(nav)
            continue
        pool.sort(reverse=True)
        used, chosen = {}, []
        for exp, j, bj, gj, h in pool:
            key = (k, gj, bj, h)
            if used.get(key, 0) >= per_tac:
                continue
            used[key] = used.get(key, 0) + 1
            chosen.append((j, gj, bj, h))
            if len(chosen) >= total:
                break
        n = len(chosen)
        lo = bounds[di]
        per = min(25.0, cap / n)
        rs = []
        for j, gj, bj, h in chosen:
            r = float(np.clip(P["f"][lo + j, h], -WINSOR, WINSOR)) - 0.15
            rs.append(r)
            by_mkt[k].append(r)
            by_gi[gj].append(r)
            holds[h] = holds.get(h, 0) + 1
            trades.append((int(day[di]), r, k, gj, bj))
        # 当日这批只占 cap 的 1/4 资金，收益按 4 天摊
        nav *= (1.0 + (per / 100.0) * (float(np.sum(rs)) / 100.0) / BATCH)
        navs.append(nav)

    navs = np.array(navs, dtype=np.float64)
    peak = np.maximum.accumulate(navs) if len(navs) else np.array([1.0])
    maxdd = float(np.min(navs / peak - 1.0)) if len(navs) else 0.0
    yrs = max(len(day) / 243.0, 1e-9)
    tr = np.array([x[1] for x in trades], dtype=np.float64) if trades else np.array([0.0])
    res = {
        "nav": round(float(nav), 4),
        "cagr%": round(float(nav ** (1.0 / yrs) - 1.0) * 100, 2) if nav > 0 else -100.0,
        "maxdd%": round(maxdd * 100, 2),
        "days": len(day),
        "empty": zero,
        "use%": round(100.0 * (len(day) - zero) / len(day), 1),
        "picks": len(trades),
        "picks_per_year": round(len(trades) / yrs, 0),
        "avg_picks": round(len(trades) / max(1, len(day) - zero), 2),
        "avg_ret%": round(float(tr.mean()), 3),
        "winrate%": round(100.0 * float((tr > 0).mean()), 1),
        "by_mkt": {str(k): [len(v), round(float(np.mean(v)), 3) if v else 0.0] for k, v in by_mkt.items()},
        "by_gi": {str(k): [len(v), round(float(np.mean(v)), 3) if v else 0.0] for k, v in by_gi.items()},
        "hold_mix": {"T+%d" % (h + 1): n for h, n in sorted(holds.items())},
    }
    if trades:
        ex = [r for dt, r, *_ in trades if not (20240201 <= dt <= 20240212)]
        if ex:
            res["avg_ret_ex2402%"] = round(float(np.mean(ex)), 3)
            res["n_ex2402"] = len(ex)
    return res


def main():
    d = np.load(SAMP, allow_pickle=True)
    day = d["day"].astype(np.int64)
    mkt = load_mkt(day)
    P, E = prep(d), load_cells()
    print("样本 %s~%s  %d 交易日｜市场档 跌/平/涨 = %s"
          % (day[0], day[-1], len(day), np.bincount(mkt, minlength=3).tolist()))

    scen = [
        ("A 现状 平市全停/涨市1~2/跌市0~1/门槛0.30",
         dict(allow={0: {0, 1}, 1: set(), 2: {1, 2}}, cap_by_mkt={0: 30, 1: 0, 2: 100}, thresh=0.30)),
        ("B 去掉平市全停（平市放0~1）",
         dict(allow={0: {0, 1}, 1: {0, 1}, 2: {1, 2}}, cap_by_mkt={0: 30, 1: 30, 2: 100}, thresh=0.30)),
        ("C 门槛降到0.15",
         dict(allow={0: {0, 1}, 1: set(), 2: {1, 2}}, cap_by_mkt={0: 30, 1: 0, 2: 100}, thresh=0.15)),
        ("D 涨市放1~4分+门槛0.15",
         dict(allow={0: {0, 1}, 1: set(), 2: {1, 2, 3, 4}}, cap_by_mkt={0: 30, 1: 0, 2: 100}, thresh=0.15)),
        ("E 全放开 三档0~4分/门槛0.15",
         dict(allow={0: set(range(5)), 1: set(range(5)), 2: set(range(5))},
              cap_by_mkt={0: 30, 1: 30, 2: 100}, thresh=0.15)),
        ("F 跌市放0~4（给C-b2开门）/门槛0.30",
         dict(allow={0: set(range(5)), 1: set(), 2: {1, 2}}, cap_by_mkt={0: 30, 1: 0, 2: 100}, thresh=0.30)),
    ]
    rows = []
    for mode in ("table", "wf"):
        print("\n===== 期望来源：%s =====" % ("线上表 R250EXP" if mode == "table" else "walk-forward 250日自估"))
        for name, kw in scen:
            r = run(P, E, mkt, day, mode=mode, **kw)
            r["name"], r["mode"] = name, mode
            rows.append(r)
            print("%s\n  净值%.2f 年化%+.1f%% 回撤%.1f%% 出票%.0f%% 笔%d(年均%.0f) 每笔%+.2f%% 胜率%.0f%%"
                  % (name, r["nav"], r["cagr%"], r["maxdd%"], r["use%"], r["picks"],
                     r["picks_per_year"], r["avg_ret%"], r["winrate%"]))
            print("     持有期分布 %s｜市场档 %s｜结构档 %s" % (r["hold_mix"], r["by_mkt"], r["by_gi"]))
            if "avg_ret_ex2402%" in r:
                print("     剔2024-02极端反弹后每笔%+.2f%%（n=%d）" % (r["avg_ret_ex2402%"], r["n_ex2402"]))
    json.dump({"period": [int(day[0]), int(day[-1]), len(day)],
               "mkt_dist": np.bincount(mkt, minlength=3).tolist(),
               "winsor": WINSOR, "hold": "bestHold(T+1为主/T+2)", "slots": BATCH, "scenarios": rows},
              io.open(os.path.join(TOOLS, "bt_portfolio.json"), "w", encoding="utf-8"),
              ensure_ascii=False, indent=1)
    print("\n已写 bt_portfolio.json")


if __name__ == "__main__":
    main()
