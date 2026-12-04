# -*- coding: utf-8 -*-
"""7.30.0 本机战法选股：内置战法表完整性 + 映射规则 + 触发时点断言"""
import io, os, re, json, sys

P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
S = os.path.join(P, "src/com/doubao/chanlun")
ok = fail = 0
def ck(name, cond, extra=""):
    global ok, fail
    if cond:
        ok += 1
    else:
        fail += 1
        print("FAIL", name, extra)

# ---------- TacTable ----------
tj = io.open(os.path.join(S, "TacTable.java"), encoding="utf-8").read()
m = re.search(r'T\s*=\s*\n?\s*"([^"]+)"', tj)
ck("TacTable 有 T 常量", m is not None)
body = m.group(1) if m else ""
rows = [x for x in body.split(";") if x]
ck("过门条数=107", len(rows) == 107, len(rows))

src = json.load(io.open(os.path.join(P, "tools/tactics.json"), encoding="utf-8"))
passed = src["passed"]
ck("与 tactics.json 条数一致", len(rows) == len(passed))

bad = []
for r, x in zip(rows, passed):
    p = [float(v) for v in r.split(",")]
    oo = -1 if x.get("oo") is None else int(x["oo"])
    exp = [x["mkt"], x["blo"], x["bhi"], oo, x["hold"], x["perday"], x["avg"], x["wr"], x["pay"], x["n"]]
    if len(p) != 10: bad.append(("len", r)); continue
    for a, b in zip(p, exp):
        if abs(a - float(b)) > 0.0015: bad.append((r, exp)); break
ck("每行字段与 tactics.json 逐项一致", not bad, bad[:2])

# 取值域
pms = [int(float(v.split(",")[0])) for v in rows]
cks = [int(float(v.split(",")[3])) for v in rows]
hds = [int(float(v.split(",")[4])) for v in rows]
bnds = [(int(float(v.split(",")[1])), int(float(v.split(",")[2]))) for v in rows]
ck("市场档 ∈{0,1,2}", set(pms) <= {0, 1, 2}, set(pms))
ck("跳空档 ∈{-1,0,1}", set(cks) <= {-1, 0, 1}, set(cks))
ck("持有期 ∈{1,2,3,4}", set(hds) <= {1, 2, 3, 4}, set(hds))
ck("加分档 0<=blo<=bhi<=4", all(0 <= a <= b <= 4 for a, b in bnds))
ck("每条 perday>0（过门必要条件）", all(float(v.split(",")[5]) > 0 for v in rows))
ck("每条 n>=1200", all(int(float(v.split(",")[9])) >= 1200 for v in rows))
ck("每条 avg>0", all(float(v.split(",")[6]) > 0 for v in rows))

# ---------- 映射规则（与 PickLocal.mapTac 同逻辑的 Python 复刻）----------
T = [[float(v) for v in r.split(",")] for r in rows]
def map_tac(mkt, b):
    best = None; span = 9; per = -1e9
    for x in T:
        if int(x[0]) != mkt or not (x[1] <= b <= x[2]): continue
        sp = x[2] - x[1]
        if sp < span or (sp == span and x[5] > per):
            best, span, per = x, sp, x[5]
    return best

b1 = map_tac(1, 4)
ck("平市加分4 命中精确档", b1 is not None and b1[1] == 4 and b1[2] == 4, b1)
ck("平市加分4 取日均最高持有期(T+1, 低开≤0)", b1 is not None and int(b1[4]) == 1 and int(b1[3]) == 0, b1)
ck("平市加分4 日均 +0.208", b1 is not None and abs(b1[5] - 0.208) < 0.002, b1)
b3 = map_tac(1, 3)
ck("平市加分3 落到 3-3 档（优先最窄）", b3 is not None and b3[1] == 3 and b3[2] == 3, b3)
ck("平市加分3 持有 T+2 低开≤0", b3 is not None and int(b3[4]) == 2 and int(b3[3]) == 0, b3)
b0 = map_tac(1, 0)
ck("平市加分0 无战法（环境门：平市+加分<=1 不做）", b0 is None, b0)
d4 = map_tac(0, 4)
ck("跌市加分4 → 低开≤0 T+1（日均最高）", d4 is not None and int(d4[4]) == 1 and int(d4[3]) == 0, d4)
r4 = map_tac(2, 4)
ck("涨市加分4 无战法（涨市+加分>=3 不做）", r4 is None, r4)

# 净期望 = perday + 位置修正
def net(per, flag):
    adj = -0.30 if flag == 1 else (0.20 if flag == -1 else 0.0)
    return round(per + adj, 2)
AVG4 = b1[6]
ck("净期望用笔均净（avg）而非日均", "tk[6] + adj" in io.open(os.path.join(S, "PickLocal.java"), encoding="utf-8").read())
ck("平市加分4 正常位置净 +0.21", abs(net(AVG4, 0) - 0.21) < 0.006, net(AVG4, 0))
ck("平市加分4 冲高位置净 -0.09（不过线）", abs(net(AVG4, 1) + 0.09) < 0.006, net(AVG4, 1))
ck("平市加分4 超跌位置净 +0.41（过线）", abs(net(AVG4, -1) - 0.41) < 0.006, net(AVG4, -1))

# ---------- PickLocal 源码常量 ----------
pl = io.open(os.path.join(S, "PickLocal.java"), encoding="utf-8").read()
ck("午间预览 11:32", "AM = 1132" in pl)
ck("收盘定稿 15:05", "PM = 1505" in pl)
ck("达线 0.30", "ACT_ON = 0.30" in pl)
ck("每战法最多 6 只 / 总 12", "PER_TAC = 6" in pl and "TOTAL = 12" in pl)
ck("涨停避雷 ch>=9.5", "r.chgp >= 9.5" in pl)
ck("位置修正 -0.30 / +0.20", "-0.30" in pl and "0.20" in pl)
ck("当天本机结果优先", "applyIfToday" in pl)
ck("只在交易日跑", "tradeDay()" in pl)
ck("每槽位当天只跑一次", 'K_KEYS' in pl and "mark(ctx, slot)" in pl)
ck("输出走 Data.applyPick（同 pick.json 结构）", "Data.applyPick(js)" in pl)

# 触发点挂载
svc = io.open(os.path.join(S, "RefreshService.java"), encoding="utf-8").read()
job = io.open(os.path.join(S, "RefreshJob.java"), encoding="utf-8").read()
main = io.open(os.path.join(S, "MainActivity.java"), encoding="utf-8").read()
ck("RefreshService 每 tick 触发", "PickLocal.maybeRun" in svc)
ck("RefreshJob 兜底触发", "PickLocal.maybeRun" in job)
ck("MainActivity 有本机重算入口", "PickLocal.run" in main and "本机重算" in main)
ck("战法正文优先本机", "setTacTxt" in main)

# 构建版本
b = io.open(os.path.join(P, "build.sh"), encoding="utf-8").read()
ck("版本 ≥7.30.0 / code ≥122", int(re.search(r'--version-code (\d+)', b).group(1)) >= 122)

print("断言 %d 项：FAIL %d" % (ok + fail, fail))
sys.exit(1 if fail else 0)
