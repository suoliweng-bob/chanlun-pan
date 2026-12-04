# -*- coding: utf-8 -*-
"""7.35.0：龙头族三族纸面跑（首阴 / 断板 / 二板+深低开）"""
import io, os, re
P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
S = os.path.join(P, "src/com/doubao/chanlun")
def rd(n): return io.open(os.path.join(S, n), encoding="utf-8").read()
dc = rd("DragonLocal.java")
dt = rd("DragonTac.java")
pl = rd("PickLocal.java")
ma = rd("MainActivity.java")
bs = io.open(os.path.join(P, "build.sh"), encoding="utf-8").read()
ok = fail = 0
def ck(n, c, e=""):
    global ok, fail
    if c: ok += 1
    else:
        fail += 1; print("FAIL", n, e)

# ---- 冻结口径不许走样 ----
ck("净期望 0.710/0.458/1.500", "{0.710, 0.458, 1.500}" in dt)
ck("成本 0.15", "COST = 0.15" in dt)
ck("强涨门 3.0", "HOT = 3.0" in dt)
ck("合计上限 4", "TOTAL_CAP = 4" in dt)
ck("分族上限 2/3/1", "{2, 3, 1}" in dt)
ck("样本量 2043/15411/1144", "{2043, 15411, 1144}" in dt)
ck("三族年份三条全正", "0.23, 0.85, 1.08" in dt and "0.28, 0.58, 0.43" in dt and "0.86, 1.54, 2.13" in dt)

# ---- 三族判定条件 ----
ck("首阴：连板≥2 且跌≤-4%", "h >= 2 && ch <= -4" in dc)
ck("断板：昨日涨停、今未封、-2%~+6%", "ch >= -2 && ch <= 6" in dc)
ck("二板+：连板≥2 明日看低开", 'o.optInt("h") < 2' in dc and 'fam == DragonTac.LOWOPEN' in dc)
ck("低开门槛 -3%", "oo <= -3" in dc)
ck("族三只取低开最深 1 只", "DragonTac.CAP[DragonTac.LOWOPEN]" in dc and "Collections.sort(low" in dc)

# ---- 时间与数据 ----
ck("只在收盘后判涨停", "if (t < 1500) return" in dc)
ck("强涨档关闭整族", "m20 > DragonTac.HOT / 100.0" in dc and "明日只记录不出票" in dc)
ck("池子只留 6 日", "MAXDAY = 6" in dc)
ck("快照 20 页", "PAGES = 20" in dc)
ck("20% 板按 30/688", 'code.startsWith("30") || code.startsWith("688")' in dc)
ck("ST 按 4.5%", "st ? 4.5 : 9.5" in dc)
ck("北交所 30% 板", 'code.startsWith("8") || code.startsWith("4")' in dc)
ck("拿不到快照不覆盖", "snap.isEmpty()) return" in dc)
ck("隔太久不硬做旧候选", "gapDays(base, day) > 4" in dc)
ck("当天只执行一次", "hasDay(tr, day)" in dc)
ck("卖点用现价、扣成本", "(q[2] / op - 1) * 100 - DragonTac.COST" in dc)
ck("三族只做 T+1（当日买当日卖）", 'o.optString("day")' in dc and "day.equals(o.optString(\"day\"))" in dc)

# ---- 四个时点挂点 ----
ck("15:05 先结算龙头族", "DragonLocal.settle(ctx)" in pl)
ck("15:05 写完名单再生成候选", "DragonLocal.pump(ctx)" in pl)
ck("9:31 记开盘同拍执行", "DragonLocal.exec(c)" in pl)
ck("三个挂点都在 pm/op 分支内", pl.count("DragonLocal.") == 3)
ck("战法页接龙头族文本", "DragonLocal.txt(this)" in ma)
ck("纸面跑不并入今日名单", "不并入今日名单" in dc)
ck("页面对账目标写明", "30 个交易日或 60 笔" in dc)

# ---- 版本 ----
ck("code >= 127", int(re.search(r'--version-code (\d+)', bs).group(1)) >= 127)
ck("version >= 7.35.0", '7.35.0' <= re.search(r'--version-name "(\d+\.\d+\.\d+)"', bs).group(1))

print(("OK %d" % ok) if fail == 0 else ("FAIL %d / ok %d" % (fail, ok)))
raise SystemExit(1 if fail else 0)
