# -*- coding: utf-8 -*-
"""7.31.0：14:45 复核 + 9:31 开盘记录 + T+N 结算（静态断言 + 规则复刻）"""
import io, os, re, sys

P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
S = os.path.join(P, "src/com/doubao/chanlun")
pl = io.open(os.path.join(S, "PickLocal.java"), encoding="utf-8").read()
pt = io.open(os.path.join(S, "PickTrack.java"), encoding="utf-8").read()
ma = io.open(os.path.join(S, "MainActivity.java"), encoding="utf-8").read()

ok = fail = 0
def ck(n, c, e=""):
    global ok, fail
    if c: ok += 1
    else:
        fail += 1
        print("FAIL", n, e)

# ---- 时点 ----
ck("四档时点齐备", "OP = 931" in pl and "AM = 1132" in pl and "RV = 1445" in pl and "PM = 1505" in pl)
ck("9:31 记开盘槽位", 'if (!done(c, "op"))' in pl and 'PickTrack.recordOpen(c)' in pl)
ck("14:45 复核槽位", 'if (!done(c, "rv")) { review(c); return; }' in pl)
ck("15:05 定稿落跟踪", '"pm".equals(slot)' in pl and 'PickTrack.addDay' in pl)
ck("15:05 先结算再定稿", pl.index("PickTrack.settle(ctx)") < pl.index("stage = \"取市场档\""))

# ---- 复核规则复刻 ----
def review(in_list, was):
    """in_list: [{code,price,fail}], was: {code: price} -> (kept, out, gone, newin)"""
    out, kept = [], []
    for p in in_list:
        if p["fail"] > 0 and p["price"] > 0 and p["price"] < p["fail"]:
            out.append(p)
        else:
            kept.append(p)
    kept_codes = {p["code"] for p in kept}
    gone = [c for c in was if c not in kept_codes]
    newin = [p["code"] for p in kept if p["code"] not in was]
    return kept, out, gone, newin

L = [{"code": "a", "price": 10.0, "fail": 9.8},
     {"code": "b", "price": 9.5, "fail": 9.8},
     {"code": "c", "price": 11.2, "fail": 0}]
kept, out, gone, newin = review(L, {"a": 10.2, "b": 9.9, "c": 11.0})
ck("跌破失效位的移出", [x["code"] for x in out] == ["b"], out)
ck("没跌破（含量化无失效位）的留下", [x["code"] for x in kept] == ["a", "c"], kept)
ck("剔除清单为空时不算剔除", len(review([{"code": "c", "price": 11.2, "fail": 0}], {})[1]) == 0)

# ---- 低开条件 / 结算复刻 ----
def okopen(oo, base, open_px):
    return 1 if (oo < 0 or base <= 0 or open_px <= base * (1 + oo / 100.0)) else 0

ck("低开≤0 条件：平开算成立", okopen(0, 10.0, 10.0) == 1)
ck("低开≤0 条件：高开 1 分不成立", okopen(0, 10.0, 10.01) == 0)
ck("低开≤1 条件：高开 1% 内成立", okopen(1, 10.0, 10.10) == 1)
ck("不限低开（oo=-1）恒成立", okopen(-1, 10.0, 10.9) == 1)

def ret(open_px, exit_px):
    return round((exit_px / open_px - 1) * 100 - 0.15, 2)

ck("结算扣 0.15%（+2% 毛 → +1.85% 净）", ret(10.0, 10.2) == 1.85, ret(10.0, 10.2))
ck("结算亏损同样扣成本（-2% 毛 → -2.15% 净）", ret(10.0, 9.8) == -2.15, ret(10.0, 9.8))

# ---- 跟踪记录规则 ----
ck("只有达线票进跟踪", 'p.optInt("ok") != 1) continue' in pt)
ck("当天只记一次", 'day.equals(o.optString("day"))' in pt)
ck("没满足低开的不计结算", 'x.optInt("okopen", 0) != 1) continue' in pt)
ck("已结算不重复结算", 'x.has("ret")' in pt)
ck("按日线第 hold 根收盘结算", 'at + hold' in pt)
ck("先粗筛自然日再取数（省请求）", 'days(day, today) < hold' in pt)
ck("只追加不删历史（上限 240 日）", "MAXITEMS = 240" in pt)
ck("成本 0.15% 常量", "COST = 0.15" in pt)
ck("统计由记录字段算（平均净/胜率）", "sum / done" in pt and "win * 100.0 / done" in pt)

# ---- 展示 ----
ck("战法页追加复核段", "PickLocal.reviewTxt(this)" in ma)
ck("战法页追加跟踪段", "PickTrack.txt(this)" in ma)
ck("reviewTxt 只在当天有效", 'Data.now().substring(0, 10).equals(rv.optString("day"' in pl)
ck("剔除原因由价格字段拼出", '"现价 " + Data.fmt(price, 2) + " 跌破失效位 "' in pl)

# ---- 版本 ----
b = io.open(os.path.join(P, "build.sh"), encoding="utf-8").read()
ck("版本 ≥7.31.0", int(re.search(r'--version-code (\d+)', b).group(1)) >= 123)

print("断言 %d 项：FAIL %d" % (ok + fail, fail))
sys.exit(1 if fail else 0)
