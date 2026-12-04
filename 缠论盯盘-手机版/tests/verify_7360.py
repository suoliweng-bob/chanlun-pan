# -*- coding: utf-8 -*-
"""7.36.0：缺口未补战法（双通道：双创盘后定价 / 主板盘中）"""
import io, re, os
P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
S = os.path.join(P, "src/com/doubao/chanlun")
def rd(n): return io.open(os.path.join(S, n), encoding="utf-8").read()
gt = rd("GapTac.java"); gl = rd("GapLocal.java")
pl = rd("PickLocal.java"); ma = rd("MainActivity.java")
bs = io.open(os.path.join(P, "build.sh"), encoding="utf-8").read()
ok = fail = 0
def ck(n, c, e=""):
    global ok, fail
    if c: ok += 1
    else:
        fail += 1; print("FAIL", n, e)

# ---- 冻结口径 ----
ck("净期望 0.479/0.350", "{0.479, 0.350}" in gt)
ck("分档表双创（7.37 四态）", "{2.12, 0.33, -0.01, 0.31}" in gt)
ck("分档表主板（7.37 四态）", "{1.36, 0.28, 0.05, 0.16}" in gt)
ck("开关表双创存在", "int[][] OPEN" in gt)
ck("开关表主板存在", "OPEN[ch][mk]" in gt)
ck("样本量 54719/73111", "{54719, 73111}" in gt)
ck("三年数字", "2.103, 0.225, 0.070" in gt and "1.424, 0.121, 0.042" in gt)
ck("T2 数字", "{1.031, 0.563}" in gt)
ck("成本 0.15", "COST = 0.15" in gt)
ck("单通道 3 只 / 合计 4 只", "PER_CH = 3" in gt and "TOTAL = 4" in gt)

# ---- 档位与通道 ----
ck("档位复用四态状态机（7.37 起）", "StateTac.state" in gt)
ck("双创走盘后（7.38 起 300/301，688 开关关闭）", 'code.startsWith("30") ? CH_CY : CH_MAIN' in gt)
ck("通道名含盘后定价", "双创·盘后定价" in gt and "主板·盘中" in gt)
ck("不开仓要给原因", "不覆盖成本，按规则不开" in gt)

# ---- 判定条件 ----
ck("最低>昨收才算缺口", "(lo / pv - 1) * 100" in gl and "gap < GapTac.GAP_MIN" in gl)
ck("收红", "px <= op" in gl)
ck("涨幅 1~9%", "chg < GapTac.CHG_LO || chg > GapTac.CHG_HI" in gl)
ck("封板剔除（买不到）", "px >= limitPx" in gl)
ck("ST/退市剔除", 'name.contains("退")' in gl and 'name.contains("ST")' in gl)
ck("按缺口幅度排序", "a.optDouble(\"gap\", 0) > b.optDouble(\"gap\", 0)" in gl)
ck("名额按通道分配", "used[ch] >= GapTac.PER_CH" in gl and "total >= GapTac.TOTAL" in gl)

# ---- 三个时点 ----
ck("14:45 记主板", 'int chWant = "rv".equals(slot) ? GapTac.CH_MAIN : GapTac.CH_CY' in gl)
ck("15:05 记双创", 'record(c, slot)' in gl.replace(" ", "") or "record(c, slot)" in gl)
ck("次日才结算", 'if (day.equals(o.optString("day"))) continue;' in gl)
ck("结算扣成本", "- GapTac.COST" in gl)
ck("挂进 build 四个槽位", "GapLocal.tick(ctx, slot)" in pl)
ck("战法页展示", "GapLocal.txt(this)" in ma)
ck("页面写明盘后怎么下单", "盘后固定价格交易" in gl)
ck("空仓也是一种结论", "空仓也是一种结论" in gl)
ck("写明停用线", "连续 20 笔" in gl)
ck("写明只有这一条过门", "其余 14 类已停用" in gl)

# ---- 不能破坏已有 ----
ck("龙头族仍在", "DragonLocal" in ma and "DragonLocal" in pl)

# ---- 版本 ----
_c = re.search(r"--version-code (\d+)", bs)
ck("code >= 128", _c and int(_c.group(1)) >= 128)
_v = re.search(r'--version-name "([\d.]+)"', bs)
ck("version >= 7.36.0", _v and tuple(int(x) for x in _v.group(1).split('.')) >= (7, 36, 0))

print(("OK %d" % ok) if fail == 0 else ("FAIL %d / ok %d" % (fail, ok)))
raise SystemExit(1 if fail else 0)
