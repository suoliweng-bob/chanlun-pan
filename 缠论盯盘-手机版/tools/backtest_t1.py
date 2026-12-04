# -*- coding: utf-8 -*-
"""T+1 分组胜率回溯：同一套缠论口径，按“距失效距离 / 收盘位置 / 均线 / 方向 / MACD 柱”分组，
看哪一类结构在次日（T+1）更容易赚钱。样本 = 自选池 10 只的历史日线逐日滚动。

用法：python3 backtest_t1.py
输出：分组表 + 组合过滤前后对比。
"""
import sys, statistics

sys.path.insert(0, ".")
import check_stock as C

POOL = C.POOL_DEFAULT


def mean_or0(x):
    return sum(x) / len(x) if x else 0.0


def record(code, bars):
    out = []
    n = len(bars)
    if n < 60:
        return out
    for i in range(40, n - 1):
        rows = bars[: i + 1]
        pts = C.zigzag(rows)
        if not pts:
            continue
        zg, zd = C.zone(pts)
        c, h, l = rows[-1]["c"], rows[-1]["h"], rows[-1]["l"]
        cl = [b["c"] for b in rows]
        ma5 = mean_or0(cl[-5:])
        ma20 = mean_or0(cl[-20:])
        _, hist = C.macd(cl)
        sup = sorted({round(v, 2) for _, t, v in pts if t == 0 and v < c}, reverse=True)[:2]
        res = sorted({round(v, 2) for _, t, v in pts if t == 1 and v > c})[:3]
        fail = sup[0] if sup else None
        nxt = bars[i + 1]
        out.append(dict(
            code=code, date=rows[-1]["d"],
            faildist=(c / fail - 1) * 100 if fail else None,
            pos=(c - l) / (h - l) * 100 if h > l else 50.0,
            above_ma5=c > ma5, above_ma20=c > ma20,
            upw=pts[-1][1] == 1, hist=hist[-1] > 0,
            broke_zd=(zd is not None and c < zd),
            zg_above=(zg is not None and zg > c),
            tgt=(C._tgt(res, zg, zd, c) or c) / c - 1,
            gap=(nxt["o"] / c - 1) * 100,
            ret=(nxt["c"] / c - 1) * 100,
            high=(nxt["h"] / c - 1) * 100,
        ))
    return out


def stat(rows, label):
    if not rows:
        return None
    wins = sum(1 for r in rows if r["ret"] > 0)
    return dict(label=label, n=len(rows), win=wins / len(rows) * 100,
                ret=mean_or0([r["ret"] for r in rows]),
                high=mean_or0([r["high"] for r in rows]),
                gap=mean_or0([r["gap"] for r in rows]))


def show(rows):
    res = []
    # 1 距失败位
    for lab, lo, hi in [("<0.8%", 0, 0.8), ("0.8~3%", 0.8, 3), ("3~8%", 3, 8), (">8%", 8, 99)]:
        res.append(stat([r for r in rows if r["faildist"] is not None and lo <= r["faildist"] < hi], "距失效 " + lab))
    # 2 收盘位置
    for lab, lo, hi in [("<60%", 0, 60), ("60~78%", 60, 78), (">78%", 78, 101)]:
        res.append(stat([r for r in rows if lo <= r["pos"] < hi], "收盘位置 " + lab))
    # 3 均线
    res.append(stat([r for r in rows if r["above_ma5"]], "站上 MA5"))
    res.append(stat([r for r in rows if not r["above_ma5"]], "破 MA5"))
    # 4 方向
    res.append(stat([r for r in rows if r["upw"]], "向上笔"))
    res.append(stat([r for r in rows if not r["upw"]], "向下笔"))
    # 5 MACD
    res.append(stat([r for r in rows if r["hist"]], "MACD 柱>0"))
    res.append(stat([r for r in rows if not r["hist"]], "MACD 柱<0"))
    # 6 破 ZD
    res.append(stat([r for r in rows if r["broke_zd"]], "已破日线 ZD"))
    # 7 组合
    res.append(stat([r for r in rows if (r["faildist"] or 0) >= 3 and r["pos"] < 78 and r["above_ma5"]],
                    "★ 距失效≥3% + 位置<78% + 站上MA5"))
    res.append(stat([r for r in rows if (r["faildist"] or 0) < 0.8], "✗ 距失效<0.8%（拟剔除）"))
    res.append(stat([r for r in rows if r["pos"] >= 78], "✗ 高位收盘≥78%（拟降权）"))
    res.append(stat([r for r in rows if r["broke_zd"] or (r["faildist"] or 0) < 0.8 or r["pos"] >= 78],
                    "剔除三类后的剩余"))
    return res


def main():
    allrows = []
    for c in POOL:
        try:
            bars = C.daily(c)
            rs = record(c, bars)
            allrows += rs
            print("%s 样本 %d" % (c, len(rs)))
        except Exception as e:
            print("%s 失败 %s" % (c, e))
    print("\n总样本 %d 只 %d 条\n" % (len(POOL), len(allrows)))
    print("%-32s %5s %7s %8s %8s %7s" % ("分组", "样本", "胜率", "平均收益", "平均最高", "平均跳空"))
    for s in show(allrows):
        if s:
            print("%-32s %5d %6.1f%% %+7.2f%% %+7.2f%% %+6.2f%%" % (s["label"], s["n"], s["win"], s["ret"], s["high"], s["gap"]))


if __name__ == "__main__":
    main()
