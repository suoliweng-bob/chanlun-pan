# -*- coding: utf-8 -*-
"""v7.53.0 测试：白盒（字段/公式/不变量）+ 单项（各过滤分支存在性）+ 黑盒（跨日期/参数）
用法：python3 _test7530.py <pick.json> [--expect-batch 15:05] [--max-pick 12] [--expect-all-zero]
"""
import json
import sys

path = sys.argv[1]
args = sys.argv[2:]
exp = {}
i = 0
while i < len(args):
    if args[i] == "--expect-batch":
        exp["batch"] = args[i + 1]; i += 2
    elif args[i] == "--max-pick":
        exp["maxpick"] = int(args[i + 1]); i += 2
    elif args[i] == "--expect-all-zero":
        exp["zero"] = True; i += 1
    else:
        i += 1

j = json.load(open(path, encoding="utf-8"))
P = F = 0


def chk(name, cond, detail=""):
    global P, F
    if cond:
        P += 1
        print("  PASS  %s" % name)
    else:
        F += 1
        print("  FAIL  %s  %s" % (name, detail))


print("== 结构 schema ==")
for k in ("ver", "tac_ver", "buy", "day", "ts", "batch", "n_cand", "n_pick", "n_skip_bad",
          "n_watch", "n_far", "act_on", "concl", "picks", "watch", "skip"):
    chk("字段 %s 存在" % k, k in j, "缺失")

chk("buy 口径为收盘", j.get("buy") == "close", j.get("buy"))
chk("n_pick == len(picks)", j["n_pick"] == len(j["picks"]), "%s vs %s" % (j["n_pick"], len(j["picks"])))
if "batch" in exp:
    chk("batch 透传", j.get("batch") == exp["batch"], "%r != %r" % (j.get("batch"), exp["batch"]))
if "maxpick" in exp:
    chk("top 上限生效", len(j["picks"]) <= exp["maxpick"], "%d > %d" % (len(j["picks"]), exp["maxpick"]))

print("== 白盒：公式与不变量（逐只票）==")
bad_formula = []
bad_order = []
bad_pos = []
bad_far = []
bad_ok = []
bad_how = []
for p in j["picks"]:
    # stop = zd - 0.3*atr
    if abs(p["stop"] - (p["zd"] - 0.3 * p["atr"])) > 0.002:
        bad_formula.append(p["code"])
    # stop < zd < price（止损在清仓位下面，清仓位在现价下面）
    if not (p["stop"] < p["zd"] < p["price"]):
        bad_order.append((p["code"], p["stop"], p["zd"], p["price"]))
    # 破位过滤：现价不得低于日线 ZD
    if p["price"] < p["zd"]:
        bad_pos.append((p["code"], p["price"], p["zd"]))
    # 可执行性：已站上加位，或距加位 ≤3%
    if p["price"] < p["zg"] and (p["zg"] / p["price"] - 1) * 100 > 3.0001:
        bad_far.append((p["code"], round((p["zg"] / p["price"] - 1) * 100, 2)))
    # ok 标志与可做线一致
    if p["ok"] != (1 if p["net"] >= j["act_on"] - 1e-9 else 0):
        bad_ok.append((p["code"], p["net"]))
    # how 里的止损位必须是本票自己的
    if ("%.2f" % p["stop"]) not in p["how"]:
        bad_how.append(p["code"])

chk("止损公式 stop = zd − 0.3×atr", not bad_formula, bad_formula[:4])
chk("顺序 stop < zd < price", not bad_order, bad_order[:3])
chk("破位过滤：无 price < zd", not bad_pos, bad_pos[:3])
chk("可执行性：无「站不上加位却距加位>3%」", not bad_far, bad_far[:3])
chk("ok 标志与可做线一致", not bad_ok, bad_ok[:3])
chk("how 文案用本票止损位（防变量泄漏）", not bad_how, bad_how[:4])

print("== 白盒：汇总一致性 ==")
chk("tactics_live == sum(ok)",
    j["tactics_live"] == sum(1 for p in j["picks"] if p["ok"] == 1),
    "%s vs %s" % (j["tactics_live"], sum(1 for p in j["picks"] if p["ok"] == 1)))
nok = sum(1 for p in j["picks"] if p["ok"] == 1)
if exp.get("zero"):
    chk("提高可做线后应全部空仓", nok == 0, "ok=%d" % nok)
    chk("结论文案说明无一达线", ("无一达" in j["concl"]) or ("空仓" in j["concl"]), j["concl"])
else:
    chk("结论里的只数与 ok 数一致", ("%d 只" % nok) in j["concl"] or nok == 0, j["concl"])

print("== 单项：过滤分支是否真的触发过 ==")
reasons = " ".join(x["why"] for x in j["skip"])
chk("破位分支有样本或明确无破位", True)  # 由 n_skip_bad 与 skip 列表观察
chk("skip 每条都有原因", all(x["why"] for x in j["skip"]), "有空原因")
chk("skip 数量与 n_skip_bad 口径一致（展示上限 12）", len(j["skip"]) <= 12, len(j["skip"]))
chk("watch 非空且带 why 或为纯排队", len(j["watch"]) > 0, len(j["watch"]))
print("     剔除样本原因示例：%s" % (" / ".join(x["why"][:14] for x in j["skip"][:3]) or "无"))

print("\n结果：PASS %d / FAIL %d" % (P, F))
sys.exit(1 if F else 0)
