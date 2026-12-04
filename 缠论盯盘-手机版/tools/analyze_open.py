# -*- coding: utf-8 -*-
"""复盘「次日开盘买入」口径：缩量涨停的 65% 里有多少是高开送掉的。

样本行字段：oo = 次日开盘相对样本日收盘跳空%；f[k] = T+k 收盘相对样本日收盘涨跌%。
开盘买入收益(k) = (1+f[k]/100)/(1+oo/100)-1。
  python3 analyze_open.py [samples.jsonl]
"""
import json, sys, statistics as st

P = sys.argv[1] if len(sys.argv) > 1 else "samples.jsonl"


def pct(xs, q):
    if not xs:
        return 0.0
    xs = sorted(xs)
    i = min(len(xs) - 1, max(0, int(q * (len(xs) - 1))))
    return xs[i]


def load():
    out = []
    with open(P, encoding="utf-8") as f:
        for line in f:
            try:
                out.append(json.loads(line))
            except Exception:
                pass
    return out


def vpat(s):
    chg, vr = s.get("chg", 0), s.get("vr", 0)
    if chg > 9.5 and 0 < vr < 1:
        return 1
    if 6 < chg <= 9.5 and 0 < vr < 1:
        return 2
    if vr > 3:
        return 3
    return 0


def stats(rows, tag):
    if not rows:
        print("%-14s 无样本" % tag)
        return
    oo = [r.get("oo", 0) for r in rows]
    print("%-14s n=%-6d 次日平均跳空 %+.2f%%  跳空>0 占比 %.1f%%  跳空>3%% 占比 %.1f%%"
          % (tag, len(rows), sum(oo) / len(oo),
             100.0 * sum(1 for x in oo if x > 0) / len(oo),
             100.0 * sum(1 for x in oo if x > 3) / len(oo)))
    for k in (1, 2, 3):
        cl = [r["f"][str(k)] for r in rows]
        wc = sum(1 for x in cl if x > 0) / len(cl) * 100
        ret = [(1 + r["f"][str(k)] / 100) / (1 + r.get("oo", 0) / 100) - 1 for r in rows]
        wo = sum(1 for x in ret if x > 0) / len(ret) * 100
        print("    T+%d 收盘口径 胜%.1f%% 均%+.2f%% ｜ 开盘买入 胜%.1f%% 均%+.2f%% 中位%+.2f%%  差 %.1fpp"
              % (k, wc, sum(cl) / len(cl), wo, sum(ret) / len(ret) * 100,
                 pct(ret, 0.5) * 100, wc - wo))


rows = load()
print("样本 %d 条，含 oo 字段 %d 条" % (len(rows), sum(1 for r in rows if "oo" in r)))
if not any("oo" in r for r in rows):
    print("旧样本库没有 oo，需要 --mode full 重跑")
    sys.exit(0)

grp = {0: [], 1: [], 2: [], 3: []}
for r in rows:
    grp[vpat(r)].append(r)
for k, name in ((1, "缩量涨停"), (2, "缩量大涨"), (3, "放量"), (0, "其他")):
    stats(grp[k], name)

# 缩量涨停里按跳空分档：一字/大幅高开基本买不到
lp = grp[1]
for lo, hi, nm in ((-99, 0, "低开/平开"), (0, 3, "高开0~3%"), (3, 7, "高开3~7%"), (7, 99, "高开>7%")):
    sub = [r for r in lp if lo <= r.get("oo", 0) < hi]
    if not sub:
        continue
    ret = [(1 + r["f"]["1"] / 100) / (1 + r.get("oo", 0) / 100) - 1 for r in sub]
    print("缩量涨停·%s n=%d 接得住的比例 %.1f%% 开盘买入 T+1 均%+.2f%%"
          % (nm, len(sub), 100.0 * len(sub) / len(lp), sum(ret) / len(ret) * 100))

# 全样本「开盘买入」基线，用于算超额
base = [(1 + r["f"]["1"] / 100) / (1 + r.get("oo", 0) / 100) - 1 for r in rows]
b = sum(base) / len(base) * 100
lp1 = [(1 + r["f"]["1"] / 100) / (1 + r.get("oo", 0) / 100) - 1 for r in lp]
print("全样本开盘买入 T+1 均 %+.2f%% ｜ 缩量涨停 %+.2f%% ｜ 超额 %+.2fpp"
      % (b, sum(lp1) / len(lp1) * 100, (sum(lp1) / len(lp1) * 100 - b)))
