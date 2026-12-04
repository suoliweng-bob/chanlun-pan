#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""按票算六档窗口的净期望（0.001%，已扣 0.15% 双边成本）。

用途：详情页「净期望 · 样本窗口」和首页列表要显示**每只票自己的**数，而不是同格共用的格子值。
口径与 gen_winrate_bi.py 完全一致：
  0 点 = 入选当日收盘（尾盘照价买）
  收益 = T+k 收盘 / 当日收盘 - 1，再扣 COST
  有效样本 = T+4 有价
  窗口 = 最近 k 个交易日（r10/r22/r66/r130/r250）+ 全样本

输入：tools/_cand2_<bi>.jsonl、tools/_bars_mm.npy
输出：tools/stock_net_<bi>.json
  {"ver","bi","cost","u":3,"w":[6 个窗口键], "c":{code:[[e1,e2,e3,e4,n,wr] ×6]}}
  u=3 表示 e 的单位是 0.001pp（毫分）。9.1.1 及以前的表是 0.01pp，App 见到 u≠3 会直接拒装。

用法：python3 gen_stock_net.py zigzag|strict
"""
import json
import os
import sys
import time

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
WINS = [("r10", 10), ("r22", 22), ("r66", 66), ("r130", 130), ("r250", 250), ("all", None)]
MIN_KEEP = 30
# P1-8 实测开关：NET_TIER=1 时按近 250 日日均成交额分三档扣成本（0.50 / 0.30 / 0.15）：
# 清单说的是「小市值、低换手票的净期望偏乐观」，尾盘照价买的假设在流动性差的票上不成立。
TIER_ON = os.environ.get("NET_TIER", "1") == "1"   # 9.7.0：默认开成本分档，NET_TIER=0 退回统一 0.15
# 9.5.3（P1-9）：T+4 拿不到价时不能再丢弃，那等于把亏得最狠的一批样本删掉（幸存者偏差）。
#   PEN     ：拿不到价（退市/停牌到底）记这个收益（%，已含最差情形），默认 -10
#   MAXGAP  ：T+k 与 T 相隔超过这么多自然日（长期停牌后复牌）也按 PEN 处理——
#             跨几十天的价格变化不是 4 日收益，按 4 日样本统计会污染均值
PEN = float(os.environ.get("NET_PEN", "-10"))
MAXGAP = int(os.environ.get("NET_MAXGAP", "30"))


_MD = np.array([0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334], dtype=np.int64)


def ymd2ord(a):
    """YYYYMMDD → 自公元 1 年的序数（够算自然日差）。

    为什么必须转：日期是 YYYYMMDD 整数编码，直接相减不是天数——
    20240902 - 20240827 = 75，实际只隔 6 天。第一版「跨期 >30 天」判定就是栽在这上面，
    差点把一半正常样本当成长期停牌剔掉。
    """
    y = a // 10000
    m = (a // 100) % 100
    d = a % 100
    leap = ((y % 4 == 0) & (y % 100 != 0)) | (y % 400 == 0)
    return y * 365 + (y - 1) // 4 - (y - 1) // 100 + (y - 1) // 400 + _MD[np.clip(m - 1, 0, 11)] + ((m > 2) & leap) + d


def load_mm():
    """默认用前复权（_bars_mm_qfq），没有则退回不复权。

    9.4.0：不复权序列在除权日会机械下跳（10 送 10 = -50%），这笔样本被记成巨亏，
    直接拉低该票净期望，而净期望就是「可做」判定的输入。见 doc/缠论盯盘-已有功能缺点清单.md P0-3。
    用 NET_SRC=nfq 可显式走旧口径，便于对账。
    """
    src = os.environ.get("NET_SRC", "qfq").strip().lower()
    npy, mp = "_bars_mm_qfq.npy", "_bars_mm_qfq.json"
    if src == "nfq" or not os.path.exists(os.path.join(HERE, npy)):
        npy, mp = "_bars_mm.npy", "_bars_mm.json"
        src = "nfq"
    arr = np.load(os.path.join(HERE, npy), mmap_mode="r")
    meta = json.load(open(os.path.join(HERE, mp), encoding="utf-8"))
    return arr, {c: i for i, c in enumerate(meta["codes"])}, meta["offsets"], src, int(meta.get("asof") or 0)


def load_nfq():
    """不复权表（_bars_mm.npy），只在前复权表覆盖不足时补缺口用。

    12-05：前复权表唯一输入 cache/bars（bars_legacy，01 前复权）自 11-27 按声明关闭，
    _bars_mm_qfq 永久停在 20261126；不复权表由 bars_nfq（core 组）每天更新。
    qfq 覆盖不到 T+4 的日子，用同票同 T 的不复权收盘价补，避免最近十个交易日样本整批丢弃。
    """
    arr = np.load(os.path.join(HERE, "_bars_mm.npy"), mmap_mode="r")
    meta = json.load(open(os.path.join(HERE, "_bars_mm.json"), encoding="utf-8"))
    return arr, {c: i for i, c in enumerate(meta["codes"])}, meta["offsets"], "nfq", 0


def main():
    bi = (sys.argv[1] if len(sys.argv) > 1 else "zigzag").strip().lower()
    cand_p = os.path.join(HERE, "_cand2_%s.jsonl" % bi)
    if not os.path.exists(cand_p):
        cand_p = os.path.join(HERE, "_cand_%s.jsonl" % bi)
    out_p = os.environ.get("NET_OUT") or os.path.join(HERE, "stock_net_%s.json" % bi)
    if not os.path.exists(cand_p):
        print("缺少 %s" % cand_p)
        return 1

    t0 = time.time()
    day, codei, t1, bb, ch, vr = [], [], [], [], [], []
    codes, cidx = [], {}
    for ln in open(cand_p, encoding="utf-8"):
        p = ln.rstrip("\n").split("\t")
        if len(p) < 6:
            continue
        c = p[1]
        ci = cidx.get(c)
        if ci is None:
            ci = len(codes)
            cidx[c] = ci
            codes.append(c)
        day.append(int(p[0]))
        codei.append(ci)
        t1.append(int(p[2]))
        bb.append(int(p[3]))
        ch.append(float(p[4]))
        vr.append(float(p[5]))
    day = np.array(day, dtype=np.int64)
    codei = np.array(codei, dtype=np.int32)
    N = len(day)
    print("候选 %d 行 / %d 只 / 解析 %.1fs" % (N, len(codes), time.time() - t0), flush=True)

    # P1-8 后半句（T 日收盘封板 = 尾盘根本买不进）：
    # 样本按「T 日收盘买入」结算，可 T 日收在涨停价上时这个买入价是成交不了的假价。
    # 默认关（NET_SKIP_LIMIT=1 才剔），因为会削样本，要人点头。
    if os.environ.get("NET_SKIP_LIMIT", "1") == "1":   # 9.7.1：默认剔（NET_SKIP_LIMIT=0 可保留）
        def _lim(c):
            if c.startswith(("68", "30")):
                return 20.0
            if c.startswith(("4", "8", "9")):
                return 30.0
            return 10.0
        li = np.array([_lim(c) for c in codes], dtype=np.float32)
        chA = np.array(ch, dtype=np.float32)
        keep = chA < (li[codei] - 0.3)
        n0 = len(day)
        day = day[keep]; codei = codei[keep]
        t1 = np.array(t1, dtype=np.int64)[keep]
        bb = np.array(bb, dtype=np.int64)[keep]
        print("封板剔除：%d → %d 行（−%.2f%%）" % (n0, int(keep.sum()), (1 - keep.mean()) * 100), flush=True)
        N = len(day)
    n_pen = [0]
    n_far = [0]
    n_live = [0]
    arr, midx, moff, src, asof = load_mm()
    qfq_asof = asof          # 前复权表本身算到哪天（样本 asof 在后面会被改成 days_sorted[-1]）
    # 12-05：前复权表 _bars_mm_qfq 的唯一输入是 cache/bars（bars_legacy，01 前复权），
    # 该源自 11-27 按 data_sources 声明关闭，表永久停在 20261126。qfq 覆盖不到 T+4 时，
    # 最近十来个交易日的样本会整批当「未走完」丢弃 → r10 窗一个样本都没有 → 旧版在这里
    # IndexError 整层回滚（12-04 夜连续两轮）。两条修法都不改历史口径：
    #   ① 缺口位置用同票同 T 的不复权价补，qfq 有价的地方一律不动；
    #   ② 某窗真的空着就跳过该窗，不再崩。
    arr2 = midx2 = moff2 = None
    fill_on = False
    if src == "qfq":
        try:
            arr2, midx2, moff2, _s2, _a2 = load_nfq()
            fill_on = True
            print("不复权备用表已载入：前复权 asof=%s，缺口用它补" % (asof or "?"), flush=True)
        except Exception as e:
            print("不复权备用表加载失败（只用前复权）：%s" % e, flush=True)
    asof_ord = int(ymd2ord(np.array([asof], dtype=np.int64))[0]) if asof else 0
    F = np.full((N, 4), np.nan, dtype=np.float32)
    n_fill = [0]

    def calc_ticket(dts, cls, dd, dd_o, cost_i, nrow):
        """单票 4 档收益：T+k 收盘 / T 收盘 - 1，再扣该票成本；拿不到价填 NaN。

        返回 (矩阵, 越界记惩罚笔数, 越界未走完笔数, 跨期过长笔数)。
        """
        out = np.full((nrow, 4), np.nan, dtype=np.float32)
        c_pen = c_live = c_far = 0
        if len(dts) < 2:
            return out, c_pen, c_live, c_far
        i = np.searchsorted(dts, dd, side="right") - 1
        good = (i >= 0) & (dts[np.clip(i, 0, len(dts) - 1)] == dd)
        base = np.where(good, cls[np.clip(i, 0, len(dts) - 1)], np.nan)
        oo = ymd2ord(dts)
        for k in range(1, 5):
            jj = i + k
            okk = good & (jj < len(dts))
            val = np.where(okk, (cls[np.clip(jj, 0, len(dts) - 1)] / base - 1) * 100 - cost_i, np.nan)
            # 越界分两种，必须分开处理（P1-9）：
            #   ① 个股数据仍活跃、只是"整表还没走到 T+4"——样本未完成，丢弃；
            #      若一律记 -10，最近几天这批样本会整批灌进 r10/r22 短窗，
            #      实测 r10 中位 -1.77→-2.89pp、>0 比例 10.4%→2.4%，全是假象。
            #   ② 个股最后一根 K 明显早于全表 asof——真停更/退市，属于清单点名的幸存者偏差，
            #      记为最差情形 PEN（默认 -10pp）纳入统计，不许丢弃。
            over = good & (jj >= len(dts))
            if over.any():
                dead = (asof_ord - int(oo[-1])) > 10
                if dead:
                    val = np.where(over, PEN - cost_i, val)
                    c_pen += int(over.sum())
                else:
                    c_live += int(over.sum())
            # 跨期过长 = 长期停牌后复牌：也不是 4 日收益，同样按惩罚记
            if okk.any():
                gap = oo[np.clip(jj, 0, len(dts) - 1)] - dd_o
                far = okk & (gap > MAXGAP)
                if far.any():
                    val = np.where(far, PEN - cost_i, val)
                c_far += int(far.sum())
            out[:, k - 1] = val
        return out, c_pen, c_live, c_far

    order = np.argsort(codei, kind="stable")
    pos = 0
    while pos < N:
        ci = int(codei[order[pos]])
        j = pos
        while j < N and int(codei[order[j]]) == ci:
            j += 1
        rows_idx = order[pos:j]
        pos = j
        code = codes[ci]
        bq = b2 = None
        ci2 = midx.get(code)
        if ci2 is not None:
            blk = arr[moff[ci2]:moff[ci2 + 1]]
            if blk.shape[0] >= 2:
                bq = blk
        if fill_on:
            c2 = midx2.get(code)
            if c2 is not None:
                blk2 = arr2[moff2[c2]:moff2[c2 + 1]]
                if blk2.shape[0] >= 2:
                    b2 = blk2
        if bq is None and b2 is None:
            continue
        dd = day[rows_idx]
        dd_o = ymd2ord(dd)
        ref = bq if bq is not None else b2
        cost_i = COST
        if TIER_ON:
            tv = ref[-250:, 5] * ref[-250:, 4]
            amt = float(np.nanmedian(tv)) / 1e8 if tv.size else 0.0
            cost_i = 0.50 if amt < 0.5 else (0.30 if amt < 3.0 else COST)
        v = np.full((len(rows_idx), 4), np.nan, dtype=np.float32)
        if bq is not None:
            v, p1, l1, f1 = calc_ticket(bq[:, 0].astype(np.int64), bq[:, 4], dd, dd_o, cost_i, len(rows_idx))
            n_pen[0] += p1
            n_live[0] += l1
            n_far[0] += f1
        if b2 is not None:
            miss = ~np.isfinite(v[:, 3])
            if miss.any():
                v2, p2, _l2, f2 = calc_ticket(b2[:, 0].astype(np.int64), b2[:, 4], dd, dd_o, cost_i, len(rows_idx))
                got = miss & np.isfinite(v2[:, 3])
                if got.any():
                    v[got] = v2[got]
                    n_fill[0] += int(got.sum())
                    n_pen[0] += p2
                    n_far[0] += f2
        F[rows_idx] = v
    print("收益完成 %.1fs，有效样本 %d（越界记惩罚 %d / 越界未走完丢弃 %d / 跨期>%d天记惩罚 %d / 前复权缺口用不复权补 %d 笔）"
          % (time.time() - t0, int(np.isfinite(F[:, 3]).sum()), n_pen[0], n_live[0], MAXGAP, n_far[0], n_fill[0]), flush=True)

    ok = np.isfinite(F[:, 3])
    days_sorted = np.array(sorted(set(day.tolist())), dtype=np.int64)
    NC = len(codes)

    # 9.2.1：每窗每票给三个统计量（单位 0.001pp 毫分，已扣成本）：
    # mean（算术均值）/ median（中位数）/ p90（最好 10% 分位，best10），加 n 与 wr。
    # 旧版 ×10 把单位错存成 0.1%、显示按毫分 /1000，数字被缩小 100 倍——这里统一 ×1000 修正。
    # 六档只是样本窗口切得不同，算法完全一样。
    stats = (np.mean, np.median, lambda x: np.percentile(x, 90))
    out = {}
    for key, k in WINS:
        if k is None:
            m = ok
        else:
            cut = days_sorted[-k] if len(days_sorted) >= k else days_sorted[0]
            m = ok & (day >= cut)
        # 该窗子集按代码排序一次，分段切片——不做逐票全量布尔扫描
        sub_idx = np.where(m)[0]
        if sub_idx.size == 0:
            # 12-05：该窗一个有效样本都没有时跳过。旧版会让 bounds 生成 (0,0)，
            # 接着 sub_ci[0] 打空数组 → IndexError → 整层回滚（12-04 夜 r10 就是这么崩的）。
            print("  %-5s 无有效样本，跳过该窗" % key, flush=True)
            continue
        sub_ci = codei[sub_idx]
        srt = np.argsort(sub_ci, kind="stable")
        sub_idx, sub_ci = sub_idx[srt], sub_ci[srt]
        bounds = np.concatenate(([0], np.where(sub_ci[1:] != sub_ci[:-1])[0] + 1, [len(sub_ci)]))
        for a, b in zip(bounds[:-1], bounds[1:]):
            ci = int(sub_ci[a])
            block = F[sub_idx[a:b]]
            row = []
            for stat in stats:
                for h in range(4):
                    row.append(int(round(float(stat(block[:, h])) * 1000.0)))
            wr = int(round((block[:, 3] > 0).mean() * 100.0))
            row += [int(b - a), wr]
            out.setdefault(codes[ci], {})[key] = row
        print("  %-5s 笔数 %d" % (key, int(m.sum())), flush=True)

    # 统一成固定 6 档顺序（该窗没样本补 14 个 0），并按总样本量过滤
    dst = {}
    for c, byw in out.items():
        rows = [byw.get(key, [0] * 14) for key, _k in WINS]
        tot = sum(r[12] for r in rows)
        if tot < MIN_KEEP:
            continue
        dst[c] = rows

    # asof：这张表算到哪个交易日（样本每天收盘后每只票多一笔，APP 靠它判断要不要重拉）
    asof = int(days_sorted[-1]) if len(days_sorted) else 0
    # P2-13：参数指纹进表。构建时 param_fp 重算一遍比对，参数改了忘重算表会被挡在打包前
    try:
        sys.path.insert(0, HERE)
        from param_fp import pfp as _pfp
        _p, _ = _pfp()
    except Exception as e:
        _p = ""
        print("参数指纹跳过：%s" % e)
    j = {"ver": "STOCKNET3-%s" % time.strftime("%Y%m%d"), "bi": bi, "cost": COST, "u": 3, "pen": PEN,
         "pfp": _p, "src": src, "qfq_asof": qfq_asof, "fill": n_fill[0],
         "asof": asof, "w": [w[0] for w in WINS], "n": len(dst), "c": dst}
    open(out_p, "w", encoding="utf-8").write(json.dumps(j, ensure_ascii=False, separators=(",", ":")))
    print("输出 %s：%d 只 / %.1f KB / %.1fs"
          % (out_p, len(dst), os.path.getsize(out_p) / 1024.0, time.time() - t0))
    return 0


if __name__ == "__main__":
    sys.exit(main())
