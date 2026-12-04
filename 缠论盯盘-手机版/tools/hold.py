# -*- coding: utf-8 -*-
"""持有期曲线（T+1..T+N）与做单决策卡。

口径：
  入场 = 次日开盘价（记为 e）；也支持今收（--entry close）
  持有 N 日：第 i+N 根日线收盘卖出
  胜率_N  : 卖出价 > 入场价
  净期望_N: 平均收益率 − 成本（默认 0.15%）
  MAE_N   : 持有期内（第 1..N 根）最低价相对入场价的最大回撤
  跳空分档: 次日开盘相对前收（g ≤0 / 0~3 / 3~7 / >7）

用法：
  python3 hold.py 603416            # 单票决策卡
  python3 hold.py 603416 --cost 0.15 --maxn 10
"""
import json, os, sys, time
import market_table as m

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = m.CACHE


def load(code, keep=1800):
    p = os.path.join(CACHE, "bars", code + ".json")
    return json.load(open(p))[:keep]


def curve(b, entry="open", cost=0.15, maxn=10):
    """返回 [(N, n, wr, netexp, mae_med, mae_p10)]"""
    out = []
    rows = []
    for i in range(70, len(b) - maxn - 1):
        zs = m.zig([x[2] for x in b[:i + 1]], [x[3] for x in b[:i + 1]], 0.06)
        zg, zd = m.zgzd(zs)
        if zd <= 0:
            continue
        c = b[i][4]
        e = b[i + 1][1] if entry == "open" else c
        if not e or e <= 0:
            continue
        gap = (b[i + 1][1] / c - 1) * 100
        rets, maes = {}, {}
        low = 1e9
        for k in range(1, maxn + 1):
            lo = min(x[3] for x in b[i + 1:i + k + 1])
            low = min(low, lo)
            rets[k] = (b[i + k][4] / e - 1) * 100
            maes[k] = (low / e - 1) * 100
        rows.append(dict(d=b[i][0], gap=gap, r=rets, mae=maes))
    for k in range(1, maxn + 1):
        rs = [x["r"][k] for x in rows]
        ms = [x["mae"][k] for x in rows]
        n = len(rs)
        if not n:
            continue
        wr = sum(1 for v in rs if v > 0) / n * 100
        exp = sum(rs) / n - cost
        ms.sort()
        out.append((k, n, round(wr, 1), round(exp, 2),
                    round(ms[n // 2], 2), round(ms[max(0, n // 10)], 2)))
    return out, rows


def by_gap(rows, k):
    buckets = [("低开/平开 ≤0", lambda g: g <= 0), ("高开 0~3%", lambda g: 0 < g <= 3),
               ("高开 3~7%", lambda g: 3 < g <= 7), ("高开 >7%", lambda g: g > 7)]
    out = []
    for name, f in buckets:
        sub = [x["r"][k] for x in rows if f(x["gap"])]
        if len(sub) >= 20:
            out.append((name, len(sub), round(sum(1 for v in sub if v > 0) / len(sub) * 100, 1),
                        round(sum(sub) / len(sub) - 0.15, 2)))
    return out


def card(code, entry="open", cost=0.15, maxn=10):
    b = load(code)
    if len(b) < 200:
        print("数据不足：%d 根" % len(b))
        return
    cs, rows = curve(b, entry, cost, maxn)
    print("=" * 62)
    print("%s  日线 %d 根  %s ~ %s  入场=%s  成本=%.2f%%"
          % (code, len(b), b[0][0], b[-1][0], "次日开盘" if entry == "open" else "今收", cost))
    print("=" * 62)
    print(" N   样本   胜率    净期望    MAE中位   MAE-10%分位")
    best = None
    for k, n, wr, exp, med, p10 in cs:
        flag = ""
        if best is None or exp > best[3]:
            best = (k, n, wr, exp)
        print(" T+%-2d %5d  %5.1f%%  %+6.2f%%   %6.1f%%   %7.1f%%"
              % (k, n, wr, exp, med, p10))
    if best:
        print("-" * 62)
        print("最优持有期：T+%d   净期望 %+.2f%%   胜率 %.1f%%   样本 %d"
              % (best[0], best[3], best[2], best[1]))
    print("按次日跳空分档（T+%d 口径）：" % best[0])
    for name, n, wr, exp in by_gap(rows, best[0]):
        print("   %-12s n=%4d  胜率 %5.1f%%  净期望 %+6.2f%%" % (name, n, wr, exp))
    return cs


if __name__ == "__main__":
    code = sys.argv[1] if len(sys.argv) > 1 else "603416"
    entry = "close" if "--entry" in sys.argv and "close" in sys.argv else "open"
    cost = 0.15
    if "--cost" in sys.argv:
        cost = float(sys.argv[sys.argv.index("--cost") + 1])
    card(code, entry, cost)
