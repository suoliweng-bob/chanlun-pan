# -*- coding: utf-8 -*-
"""外部模型试验台（model_lab）

目的：手上这套系统 561 天里只有 zigzag A|1 一档站得住，其余全是噪声。
在继续加功能之前，先拿同一把尺子量一批**有公开文献/长期实践支撑**的模型，
看哪一个在「创业板 + 尾盘照价买 + T+1~T+4」这条约束下真的有超额。

规矩：
    1. 只做评估，不接 pick.py、不改 App。哪个模型过了门，才谈得上单独开一条产线。
    2. 尺子必须和现有表一致：不复权除权连续化、成本 0.15%、买入=当日收盘、卖出=T+k 收盘。
    3. 超额 = 模型当日均值 − 池子当日均值（配对），要报 t 值和前后半稳定性，
       只报总均值的话，一波牛市就能把任何模型吹成正的。

用法：
    python3 model_lab.py                 # 561 天全量
    python3 model_lab.py --start 20240805 --end 20261127 --top 10
"""
import argparse
import glob
import json
import os
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
BARS = os.path.join(HERE, "cache", "bars_nfq")
COST = 0.15          # 与格子表同口径（买卖合计，百分点）
MAX_CH = 9.5         # 尾盘照价买，涨停买不到
MIN_AMT = 0.5        # 20 日均成交额下限（亿）
TOP = 10


def load_matrix(start, end):
    files = sorted(glob.glob(os.path.join(BARS, "300*.json")) + glob.glob(os.path.join(BARS, "301*.json")))
    raw = []
    dates = set()
    for fp in files:
        try:
            rows = json.load(open(fp))
        except Exception:
            continue
        if len(rows) < 200:
            continue
        rows.sort(key=lambda r: r[0])
        raw.append((os.path.basename(fp)[:-5], rows))
        dates.update(int(r[0]) for r in rows if int(r[0]) >= start)
    axis = np.array(sorted(d for d in dates if start <= d <= end), dtype=np.int64)
    D = len(axis)
    S = len(raw)
    idx = {int(d): i for i, d in enumerate(axis)}
    o = np.full((D, S), np.nan, np.float32)
    h = np.full((D, S), np.nan, np.float32)
    l = np.full((D, S), np.nan, np.float32)
    c = np.full((D, S), np.nan, np.float32)
    v = np.full((D, S), np.nan, np.float32)
    for j, (code, rows) in enumerate(raw):
        for r in rows:
            i = idx.get(int(r[0]))
            if i is None:
                continue
            o[i, j] = r[1]
            h[i, j] = r[2]
            l[i, j] = r[3]
            c[i, j] = r[4]
            v[i, j] = r[5]
    return axis, raw, o, h, l, c, v


def adj_close(c):
    """除权连续化：|日涨跌|>21% 视为断点，收益累乘（与 pick.py 同一条规则）。"""
    prev = np.where(c[:-1] > 0, c[:-1], np.nan)
    chg = np.zeros_like(c)
    chg[1:] = np.where((c[1:] > 0) & (prev > 0), (c[1:] / prev - 1) * 100, 0)
    chg[np.abs(chg) > 21] = 0
    adj = 100 * np.cumprod(1 + np.nan_to_num(chg) / 100.0, axis=0)
    adj[c <= 0] = np.nan
    return adj, chg


def roll_mean(a, n):
    out = np.full_like(a, np.nan)
    cs = np.nancumsum(np.nan_to_num(a), axis=0)
    cnt = np.cumsum(~np.isnan(a), axis=0)
    for i in range(n - 1, len(a)):
        s = cs[i] - (cs[i - n] if i >= n else 0)
        k = cnt[i] - (cnt[i - n] if i >= n else 0)
        out[i] = np.where(k == n, s / np.maximum(k, 1), np.nan)
    return out


def rsi2(adj, n=2):
    d = np.diff(adj, axis=0)
    up = np.where(d > 0, d, 0)
    dn = np.where(d < 0, -d, 0)
    out = np.full_like(adj, np.nan)
    for i in range(n, len(adj)):
        g = up[i - n:i].mean(axis=0)
        ls = dn[i - n:i].mean(axis=0)
        rs = np.where(ls > 0, g / np.where(ls > 0, ls, 1), 99)
        out[i] = 100 - 100 / (1 + rs)
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--start", type=int, default=20240805)
    ap.add_argument("--end", type=int, default=20261127)
    ap.add_argument("--top", type=int, default=TOP)
    a = ap.parse_args()

    # 市场状态：沪深300 20 日涨跌 → 跌/平/涨 三档（与 App 的 rg 档同一分法）
    try:
        hs = json.load(open(os.path.join(HERE, "cache", "hs300.json"), encoding="utf-8"))
        hd = {int(r["day"].replace("-", "")): float(r["close"]) for r in hs}
        hk = sorted(hd)
    except Exception:
        hd, hk = {}, []

    def regime(day):
        if not hd or day not in hd:
            return "?"
        i = hk.index(day)
        if i < 20:
            return "?"
        m20 = (hd[day] / hd[hk[i - 20]] - 1) * 100
        return "跌<-2%" if m20 < -2 else ("涨>+2%" if m20 > 2 else "平-2~+2%")

    axis, raw, o, h, l, c, v = load_matrix(a.start, a.end)
    D, S = c.shape
    print("创业板 %d 只，%d 个交易日 %d~%d" % (S, D, axis[0], axis[-1]))

    adj, chg = adj_close(np.nan_to_num(c, nan=0.0) + (np.isnan(c)) * 1e-9)
    adj = np.where(np.isnan(c), np.nan, adj)
    sc = adj / np.where(c > 0, c, np.nan)
    ha, la = h * sc, l * sc

    ma5, ma10, ma20, ma60 = (roll_mean(adj, n) for n in (5, 10, 20, 60))
    vma5 = roll_mean(v, 5)
    vma20 = roll_mean(v, 20)
    vr = v / vma5
    amt20 = roll_mean(v * c, 20) / 1e8
    ret5 = np.full_like(adj, np.nan)
    ret20 = np.full_like(adj, np.nan)
    ret5[5:] = (adj[5:] / adj[:-5] - 1) * 100      # 百分点
    ret20[20:] = (adj[20:] / adj[:-20] - 1) * 100
    r2 = rsi2(adj, 2)
    tr = np.maximum(ha - la, np.maximum(np.abs(ha - np.vstack([adj[:1], adj[:-1]])),
                                        np.abs(la - np.vstack([adj[:1], adj[:-1]]))))
    atrp = roll_mean(tr, 20) / adj * 100
    hi20 = np.full_like(adj, np.nan)
    with np.errstate(all="ignore"):
        for i in range(19, D):
            sl = ha[max(0, i - 19):i + 1]
            mx = np.nanmax(np.where(np.isnan(sl), -np.inf, sl), axis=0)
            hi20[i] = np.where(np.isfinite(mx), mx, np.nan)
    dd20 = (adj / hi20 - 1) * 100                      # 距 20 日高的回撤（负数为回撤）
    shadow = (np.minimum(o, c) - l) / np.where(c > 0, c, np.nan) * 100   # 下影线占比

    fwd = {}
    for k in (1, 2, 3, 4):
        fk = np.full_like(adj, np.nan)
        if D > k:
            fk[:-k] = (adj[k:] / adj[:-k] - 1) * 100
        fwd[k] = fk

    MODEL_NAMES = ["A 五日反转(价>MA60)", "B RSI2超跌(价>MA60)", "C 20日突破+放量", "D 回踩MA10(多头排列)",
               "E 低波动(价>MA60)", "H 反转+缩量", "I 反转+长下影", "J 反转+低波动",
               "K 温和回撤(-8~-15%)", "L RSI2<5+影线+缩量", "F 五日动量(正对照)", "G 二十日动量(正对照)"]
    res = {k: {"day": [], "pick": 0} for k in MODEL_NAMES}
    pool_day = []
    pool_rows = []
    reg_rows = []
    detail = []

    for d in range(60, D - 4):
        base = (~np.isnan(adj[d])) & (~np.isnan(amt20[d])) & (amt20[d] >= MIN_AMT) \
            & (adj[d] > 2) & (np.abs(chg[d]) < MAX_CH) & (~np.isnan(ma60[d]))
        if base.sum() < 50:
            continue
        pf = fwd[2][d]
        ok = base & ~np.isnan(pf)
        if ok.sum() < 30:
            continue
        pool_m = np.nanmean(pf[ok])
        pool_day.append(pool_m)
        pool_rows.append((int(axis[d]), float(pool_m)))
        reg_rows.append((int(axis[d]), regime(int(axis[d]))))

        cands = {}
        # A 五日反转：跌得最多且仍在 MA60 上方
        m = base & (adj[d] > ma60[d]) & ~np.isnan(ret5[d])
        cands["A 五日反转(价>MA60)"] = (m, -ret5[d])
        # B RSI2 超跌
        m = base & (adj[d] > ma60[d]) & (r2[d] <= 10)
        cands["B RSI2超跌(价>MA60)"] = (m, -r2[d])
        # C 20 日新高 + 放量
        m = base & (adj[d] >= hi20[d] * 0.99) & (vr[d] >= 1.5) & (chg[d] > 0)
        cands["C 20日突破+放量"] = (m, vr[d])
        # D 均线多头 + 回踩 MA10 + 缩量
        m = base & (ma5[d] > ma10[d]) & (ma10[d] > ma20[d]) & (la[d] <= ma10[d]) \
            & (adj[d] > ma10[d]) & (vr[d] <= 1.0)
        cands["D 回踩MA10(多头排列)"] = (m, -vr[d])
        # E 低波动
        m = base & (adj[d] > ma60[d]) & ~np.isnan(atrp[d])
        cands["E 低波动(价>MA60)"] = (m, -atrp[d])
        # H 反转 + 缩量（卖压衰竭）
        m = base & (adj[d] > ma60[d]) & (ret5[d] <= -3) & (vr[d] <= 0.7)
        cands["H 反转+缩量"] = (m, -ret5[d])
        # I 反转 + 长下影（盘中砸下去有人接）
        m = base & (adj[d] > ma60[d]) & (ret5[d] <= -3) & (shadow[d] >= 1.0)
        cands["I 反转+长下影"] = (m, shadow[d])
        # J 反转 + 低波动
        m = base & (adj[d] > ma60[d]) & (ret5[d] <= -3) & ~np.isnan(atrp[d])
        cands["J 反转+低波动"] = (m, -atrp[d])
        # K 反转 + 温和回撤（−8~−15%，不接崩盘）
        m = base & (adj[d] > ma60[d]) & (dd20[d] <= -8) & (dd20[d] >= -15)
        cands["K 温和回撤(-8~-15%)"] = (m, -ret5[d])
        # L RSI2<5 + 长下影 + 缩量（三条件同时）
        m = base & (adj[d] > ma60[d]) & (r2[d] < 5) & (shadow[d] >= 1.0) & (vr[d] <= 1.0)
        cands["L RSI2<5+影线+缩量"] = (m, -r2[d])
        # F/G 动量正对照（不追涨停，只比强弱）
        m = base & ~np.isnan(ret5[d])
        cands["F 五日动量(正对照)"] = (m, ret5[d])
        m = base & ~np.isnan(ret20[d])
        cands["G 二十日动量(正对照)"] = (m, ret20[d])

        for name, (mask, score) in cands.items():
            idxs = np.where(mask)[0]
            if len(idxs) < 5:
                res[name]["day"].append((axis[d], np.nan, int(len(idxs))))
                continue
            sc_ok = score[idxs]
            order = idxs[np.argsort(-np.nan_to_num(sc_ok, nan=-9e9))][:a.top]
            vals = [pf[i] for i in order if not np.isnan(pf[i])]
            if not vals:
                res[name]["day"].append((axis[d], np.nan, 0))
                continue
            res[name]["day"].append((axis[d], float(np.mean(vals)), len(vals)))
            if name.startswith("J "):
                res[name].setdefault("codes", {})[str(int(axis[d]))] = [raw[i][0] for i in order]
            res[name]["pick"] += len(vals)
            if name.startswith(("A ", "B ")):
                for i in order[:3]:
                    detail.append((int(axis[d]), raw[i][0], name, round(float(fwd[1][d][i] or 0), 2),
                                   round(float(fwd[2][d][i] or 0), 2), round(float(ret5[d][i] * 100 or 0), 1)))

    dump = {k: [[int(a), (None if m != m else round(float(m), 4)), int(n)] for a, m, n in v["day"]]
            for k, v in res.items()}
    json.dump(dump, open(os.path.join(HERE, "_model_lab_days.json"), "w", encoding="utf-8"),
              ensure_ascii=False)
    json.dump(res["J 反转+低波动"].get("codes", {}),
              open(os.path.join(HERE, "_model_lab_jcodes.json"), "w", encoding="utf-8"), ensure_ascii=False)
    # 池子逐日毛均值单列一份，供 model_gate_check.py 算同日配对超额（分档准入用）
    json.dump({str(int(d)): round(float(m), 4) for d, m in pool_rows},
              open(os.path.join(HERE, "_model_lab_pool.json"), "w", encoding="utf-8"), ensure_ascii=False)
    pd_arr = np.array(pool_day)
    print("\n池子 T+2 均值 %+.2f%%（%d 天）" % (pd_arr.mean(), len(pd_arr)))
    pv = {}
    for d, m in pool_rows:
        r = dict(reg_rows).get(d, "?")
        pv.setdefault(r, []).append(m)
    print("池子分档：" + " ".join("%s 毛%+0.2f%% 净%+0.2f%%(n%d)" % (k, np.mean(v), np.mean(v) - COST, len(v))
                                for k, v in sorted(pv.items()) if k != "?"))
    print("\n%-24s %7s %7s %7s %8s %7s %7s %7s  %s" % ("模型", "笔数", "T+2净", "胜率2", "超额", "t值", "前半", "后半", "按市场档超额"))
    out = {}
    for name in MODEL_NAMES:
        rows = [(d, m) for d, m, _n in res[name]["day"] if not np.isnan(m)]
        if len(rows) < 60:
            print("%-24s 样本不足" % name)
            continue
        vals = np.array([m for _, m in rows]) - COST
        # 超额必须同日配对：模型当日均值 − 池子当日均值，再对逐日超额做 t 检验
        pmap = dict(pool_rows)
        ex_arr = np.array([m - pmap[d] for d, m in rows])
        t = ex_arr.mean() / (ex_arr.std(ddof=1) / np.sqrt(len(ex_arr))) if len(ex_arr) > 2 else 0
        h = len(vals) // 2
        wr = np.mean([1 if x + COST > 0 else 0 for x in vals]) * 100
        rmap = dict(reg_rows)
        seg = {}
        for k, (d, m) in enumerate(rows):
            r = rmap.get(d, "?")
            seg.setdefault(r, []).append(m - pmap[d])
        segn = {}
        for (d, m) in rows:
            segn.setdefault(rmap.get(d, "?"), []).append(m - COST)
        segtxt = " ".join("%s 净%+0.2f/超%+0.2f(n%d)" % (k, np.mean(segn[k]), np.mean(v), len(v))
                          for k, v in sorted(seg.items()) if k != "?")
        print("%-24s %7d %+7.2f %6.1f%% %+8.2f %7.1f %+7.2f %+7.2f  %s" % (
            name, len(vals), vals.mean(), wr, ex_arr.mean(), t, vals[:h].mean() - COST, vals[h:].mean() - COST, segtxt))
        out[name] = dict(n=int(len(vals)), t2=round(float(vals.mean()), 3), wr2=round(float(wr), 1),
                         excess=round(float(ex_arr.mean()), 3), t=round(float(t), 2),
                         h1=round(float(vals[:h].mean() - COST), 3), h2=round(float(vals[h:].mean() - COST), 3))

    json.dump(out, open(os.path.join(HERE, "_model_lab.json"), "w", encoding="utf-8"),
              ensure_ascii=False, indent=1)
    print("\n写出 _model_lab.json")


if __name__ == "__main__":
    main()
