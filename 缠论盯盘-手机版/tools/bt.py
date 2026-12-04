# -*- coding: utf-8 -*-
"""选股策略回测（走样本外）：单元格净期望 + 每日 TopK + 按档位持有。

规则：
  信号日 d 收盘出信号 → 次日开盘买入（用 oo 折算）→ 持有 N* 日收盘卖出
  N* 与格子期望均只用「当月之前」的样本估计（walk-forward，无未来信息）
  过滤：次日高开 > 3% 不做；净期望 ≤ 0 不做；每天只取 Score 最高的 K 只
  成本：默认双边 0.15%（可调 0.10/0.20 做敏感性）

用法：python3 bt.py [--start 20240101] [--cost 0.15]
"""
import json, os, sys, time
from collections import defaultdict

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "samples_all.jsonl")


def say(s):
    print("[%s] %s" % (time.strftime("%H:%M:%S"), s), flush=True)


def open_ret(f, oo):
    """次日开盘买入 → 收盘卖出 的收益率（%）"""
    return ((1 + f / 100.0) / (1 + oo / 100.0) - 1) * 100


def load_monthly():
    """按月累计每个单元格每个 N 的开盘口径收益和与样本数（用于滚动估计）"""
    agg = defaultdict(lambda: [0.0, 0])   # (ym, t, b, n) -> [sum, cnt]
    n = 0
    with open(SRC) as f:
        for line in f:
            n += 1
            if n % 1000000 == 0:
                say("读取 %d 万行" % (n // 10000))
            o = json.loads(line)
            ym = int(o["d"]) // 100
            t, b, oo = o["t"], o["b"], o.get("oo", 0)
            fw = o["f"]
            for k in (1, 2, 3, 4):
                v = open_ret(fw[str(k)], oo)
                cell = agg[(ym, t, b, k)]
                cell[0] += v
                cell[1] += 1
    say("月度聚合完成 %d 个键" % len(agg))
    return agg


def monthly_expect(agg):
    """每月每种 (t,b) 的最优 N 与期望（只用当月之前的样本，滚动累计）"""
    months = sorted({k[0] for k in agg})
    run = defaultdict(lambda: [0.0, 0])   # (t,b,k) -> [sum,cnt] 累计
    out = {}                              # ym -> {(t,b): (N*, exp)}
    for m in months:
        # 用此前的累计（不含当月）
        best = {}
        for (t, b) in {(x[0], x[1]) for x in run}:
            bb = None
            for k in (1, 2, 3, 4):
                s, c = run.get((t, b, k), [0.0, 0])
                if c >= 300:
                    e = s / c
                    if bb is None or e > bb[1]:
                        bb = (k, e)
            if bb:
                best[(t, b)] = bb
        out[m] = best
        # 把当月样本并入累计
        for (ym, t, b, k), (s, c) in agg.items():
            if ym == m:
                run[(t, b, k)][0] += s
                run[(t, b, k)][1] += c
    return out


def collect(start):
    """按 (交易日, 单元格) 聚合：各持有期的收益均值/正收益占比/只数。
    同一单元格内分数相同、选哪只无差别，因此用单元格内均值与正收益率做组合近似，
    省掉把几百万行明细常驻内存（明细级回测见下一版）。"""
    daily = defaultdict(lambda: defaultdict(lambda: [0.0, 0.0, 0]))
    # daily[日][(t,b)] = [sum_r1..r4 的列表? ] 用 dict k->[sum,pos,n]
    daily = defaultdict(lambda: defaultdict(lambda: {1: [0.0, 0, 0], 2: [0.0, 0, 0],
                                                    3: [0.0, 0, 0], 4: [0.0, 0, 0]}))
    n = 0
    with open(SRC) as f:
        for line in f:
            n += 1
            if n % 2000000 == 0:
                say("collect 读取 %d 万行" % (n // 10000))
            d = int(line[6:14]) if line[5] == '"' else int(line[5:13])
            if d < start:
                continue
            o = json.loads(line)
            oo = o.get("oo", 0)
            if oo > 3:
                continue
            cell = daily[d][(o["t"], o["b"])]
            fw = o["f"]
            for k in (1, 2, 3, 4):
                v = open_ret(fw[str(k)], oo)
                a = cell[k]
                a[0] += v
                a[1] += 1 if v > 0 else 0
                a[2] += 1
    say("测试期 %d 个交易日" % len(daily))
    return daily


def simulate(daily, EX, K, cap, cost, fixed_n=None, minnet=0.0):
    """返回 (每日 [(权重, 收益%, 持有N, 选中只数)], 总选中只数, 总正收益只数)"""
    out = {}
    tot = pos = 0
    for d in sorted(daily):
        ym = d // 100
        est = None
        for back in range(0, 4):
            if (ym - back) in EX and EX[ym - back]:
                est = EX[ym - back]
                break
        if not est:
            continue
        rows = []
        for (t, b), cell in daily[d].items():
            e = est.get((t, b))
            if not e:
                continue
            nstar, exp = e
            if exp - cost <= minnet:
                continue
            k = fixed_n or nstar
            a = cell[k]
            if a[2] < 1:
                continue
            rows.append((exp - cost, a[0] / a[2], a[1] / a[2], a[2], k))
        if not rows:
            continue
        rows.sort(reverse=True)
        w = min(cap, 1.0 / K)
        left = K
        day = []
        for score, mean_r, pos_share, cnt, k in rows:
            if left <= 0:
                break
            take = min(cnt, left)
            left -= take
            day.append((w, mean_r - cost, k, take, pos_share))
            tot += take
            pos += pos_share * take
        if day:
            out[d] = day
    return out, tot, pos


def report(sim, tot, pos, label):
    if not sim:
        print("%-24s 无交易" % label)
        return None
    days = sorted(sim)
    idx = {d: i for i, d in enumerate(days)}
    pnl = defaultdict(float)
    gross = 0.0
    cnt = 0
    for d, day in sim.items():
        for w, r, k, take, ps in day:
            gross += r * take
            cnt += take
            step = w * r / 100.0 / k
            for i in range(k):
                j = idx[d] + i
                if j < len(days):
                    pnl[j] += step * take
    eq = 1.0
    peak = 1.0
    mdd = 0.0
    for j in range(len(days)):
        eq *= (1 + pnl.get(j, 0.0))
        peak = max(peak, eq)
        mdd = min(mdd, eq / peak - 1)
    ann = (eq ** (243.0 / max(len(days), 1)) - 1) * 100
    avg = gross / cnt if cnt else 0
    wr = pos / tot * 100 if tot else 0
    print("%-24s 只数 %6d  日均 %.1f  单笔均值 %+.3f%%  胜率 %.1f%%  年化 %+6.1f%%  回撤 %.1f%%"
          % (label, tot, tot / max(len(days), 1), avg, wr, ann, mdd * 100))
    return dict(n=tot, avg=avg, wr=wr, ann=ann, mdd=mdd * 100)


def main():
    start = 20240101
    cost = 0.15
    minnet = 0.0
    if "--start" in sys.argv:
        start = int(sys.argv[sys.argv.index("--start") + 1])
    if "--cost" in sys.argv:
        cost = float(sys.argv[sys.argv.index("--cost") + 1])
    if "--minnet" in sys.argv:
        minnet = float(sys.argv[sys.argv.index("--minnet") + 1])
    t0 = time.time()
    agg = load_monthly()
    EX = monthly_expect(agg)
    del agg
    daily = collect(start)
    print()
    print("=" * 112)
    print("走样本外回测  %d 起  成本 %.2f%%  入场=次日开盘  过滤=高开>3%%不做/净期望≤0不做" % (start, cost))
    print("=" * 112)
    res = {}
    for K in (3, 5, 10):
        for cap in (0.15, 0.20, 0.25):
            sim, tot, pos = simulate(daily, EX, K, cap, cost, minnet=minnet)
            r = report(sim, tot, pos, "K=%d 仓位%.0f%%" % (K, cap * 100))
            if r:
                res[(K, cap)] = r
    print("-" * 112)
    sim, tot, pos = simulate(daily, EX, 5, 0.20, cost, fixed_n=1)
    report(sim, tot, pos, "对照：只做T+1 K=5")
    print()
    if res:
        best = max(res.items(), key=lambda kv: kv[1]["ann"])
        print("最优参数：K=%d 仓位上限 %.0f%%  年化 %+.1f%%  最大回撤 %.1f%%  单笔均值 %+.3f%%"
              % (best[0][0], best[0][1] * 100, best[1]["ann"], best[1]["mdd"], best[1]["avg"]))
    say("完成 %.0fs" % (time.time() - t0))


if __name__ == "__main__":
    main()
