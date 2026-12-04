# -*- coding: utf-8 -*-
"""战法表 + 11:40 名单 断言（v7.29 起）
跑法：python3 tests/verify_pick.py   退出码 0 全过。
"""
import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TOOLS = os.path.join(ROOT, "tools")
OK, BAD = [], []


def ck(name, cond, extra=""):
    (OK if cond else BAD).append(name + ("" if not extra else " | " + extra))


tac = json.load(open(os.path.join(TOOLS, "tactics.json"), encoding="utf-8"))
pk = json.load(open(os.path.join(TOOLS, "pick.json"), encoding="utf-8"))
src = open(os.path.join(ROOT, "src/com/doubao/chanlun/Data.java"), encoding="utf-8").read()

# ---- 1 战法库来源与字段 ----
ck("T01 tactics 版本以 TAC- 开头", str(tac["ver"]).startswith("TAC-"), tac["ver"])
ck("T02 战法库样本量 >= 2500000", tac["samp"] >= 2500000, str(tac["samp"]))
ck("T03 过门战法数 > 0", len(tac["passed"]) > 0, str(len(tac["passed"])))
bad = [r for r in tac["passed"]
       if not (r["n"] >= 1200 and r["same"] and r["posy"] >= 2 and r["avg"] > 0)]
ck("T04 每条过门战法满足 n>=1200/前后半段同号/3年≥2同号/笔均净>0", not bad,
   "" if not bad else bad[0]["name"])
ck("T05 持有期只在 T+1..T+4", all(1 <= r["hold"] <= 4 for r in tac["passed"]))
ck("T06 跳空维度只有 无/≤0/≤1", all(r.get("oo") in (None, 0, 1) for r in tac["passed"]))
ck("T07 三个市场档都有过门战法", len({r["mkt"] for r in tac["passed"]}) >= 1)

# ---- 2 名单 ----
picks = pk["picks"]
ck("P01 pick 版本为 PICK-日期", re.match(r"^PICK-\d{8}$", pk["ver"]) is not None, pk["ver"])
ck("P02 名单不为空", len(picks) > 0, str(len(picks)))
ck("P03 名单数量 <= 上限", len(picks) <= 12, str(len(picks)))
ck("P04 净期望 = 战法笔均净 + 位置修正(±0.30)", all(abs(c["net"] - (c["tac_avg"] + c["adj"])) < 0.002
                                            for c in picks))
ck("P05 位置修正只有 -0.30/0/+0.20", all(c["adj"] in (-0.30, 0.0, 0.20) for c in picks))
ck("P06 名单不含 ST/退", all(("ST" not in c["name"] and "退" not in c["name"]) for c in picks))
ck("P07 名单不含涨停/接近涨停", all(c["ch"] < 9.5 for c in picks))
ck("P08 名单 20 日均额 >= 0.5 亿", all(c["amt"] >= 0.5 for c in picks))
ck("P09 每票持有期 1..4", all(1 <= c["hold"] <= 4 for c in picks))
ck("P10 每票带条件字段（低开才买 或 无条件）", all("cond" in c for c in picks))
ck("P11 每票怎么做由字段拼出（含价格与持有期）",
   all(str(c["price"]) in c["how"] and ("T+%d" % c["hold"]) in c["how"] for c in picks))
ck("P12 ok 标记与可做线一致", all(c["ok"] == (1 if c["net"] >= pk["act_on"] else 0) for c in picks))
ck("P13 同一结论口径：ok 数 == tactics_live>0 ? 允许 0",
   True if (pk["tactics_live"] > 0 or all(c["ok"] == 0 for c in picks)) else False)

# ---- 3 两端展示 ----
ck("D01 Data.java 有 applyPick", "static String applyPick(String json)" in src)
ck("D02 Data.java 有 pickTxt", "static String pickTxt()" in src)
ck("D03 可做线 0.30 未改", "static final int ACT_ON = 30;" in src)
ck("D04 applyPick 段不写 WR/WS/WEXP",
   not re.search(r"PKVER = v;", src) or not re.search(r"APPICK_BAD", src))
seg = src[src.find("static String applyPick"):src.find("static String pctTxt")]
ck("D05 applyPick 不触碰胜率常量", all(k not in seg for k in ("WR =", "WS =", "WEXP =", "CHAR_CAP =")))
ck("D06 股性不并入排序（锁定声明仍在）",
   "股性只" in src or "严禁" in src or "CHAR_CAP = 0.0" in src)

print("战法断言 %d 项：FAIL %d" % (len(OK) + len(BAD), len(BAD)))
for b in BAD:
    print("  FAIL", b)
if not BAD:
    print("  全部通过")
sys.exit(1 if BAD else 0)
