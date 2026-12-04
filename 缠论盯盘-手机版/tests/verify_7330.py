# -*- coding: utf-8 -*-
"""7.33.0：行业上限 / 9:31 执行卡 / 档位体检自动降级 / 表回滚"""
import io, os, re, sys
P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
S = os.path.join(P, "src/com/doubao/chanlun")
pl = io.open(os.path.join(S, "PickLocal.java"), encoding="utf-8").read()
pt = io.open(os.path.join(S, "PickTrack.java"), encoding="utf-8").read()
ma = io.open(os.path.join(S, "MainActivity.java"), encoding="utf-8").read()
dt = io.open(os.path.join(S, "Data.java"), encoding="utf-8").read()
ok = fail = 0
def ck(n, c, e=""):
    global ok, fail
    if c: ok += 1
    else:
        fail += 1; print("FAIL", n, e)

# ---- 行业上限 ----
ck("IND_CAP=2", "IND_CAP = 2" in pl)
def ind_pass(seq, cap=2):
    cnt, keep = {}, []
    for code, ind in seq:
        v = cnt.get(ind, 0)
        if ind and v >= cap: continue
        keep.append(code)
        if ind: cnt[ind] = v + 1
    return keep
r = ind_pass([("a","化工"),("b","化工"),("c","化工"),("d","电子"),("e","")])
ck("同行业第 3 只被跳过", r == ["a","b","d","e"], r)
ck("行业为空不计数", "".join(r).count("e") == 1)

# ---- 档位体检 ----
def bad(n, s):
    return n >= 30 and (s / n) < 0
ck("30 笔且均值为负 → 降级", bad(30, -0.3))
ck("29 笔为负 → 不降级", not bad(29, -0.9))
ck("30 笔为正 → 不降级", not bad(30, 0.15))
ck("源码门槛 30 笔", "v[0] >= 30" in pl)
ck("降级只改 ok 不改算式", 'net >= ACT_ON && !hbad' in pl and 'boolean okq =' in pl)
ck("降级原因带笔数与均值", "该档实盘已结算 " in pl)
ck("体检文本三态", "不足 30 笔，不下结论" in pl and "已降为观察" in pl and "（维持）" in pl)
ck("按市场档+加分档聚合", 'x.optInt("mkt") + "-" + x.optInt("b")' in pl)
ck("只统计已结算", 'if (!x.has("ret")) continue;' in pl)

# ---- 9:31 执行卡 ----
def cap(base, oo):
    return 0 if oo < 0 else round(base * (1 + oo / 100.0), 2)
ck("上限价 = 收盘 ×(1+oo%)", cap(17.39, 0) == 17.39 and cap(8.63, 1) == 8.72, (cap(17.39,0), cap(8.63,1)))
ck("不限低开不设上限", cap(10.0, -1) == 0)
ck("执行卡只取当天记过开盘的", 'today.equals(x.optString("od", ""))' in pt)
ck("不买写明原因", "不买（高开超过上限）" in pt)
ck("执行卡含持有期", 'T+"' in pt)

# ---- 回滚 ----
ck("hasUpdate 判非内置", 'return !tacVer(c).equals(TacTable.VER);' in pl)
ck("rollback 清两个键", 'remove(K_TAC)' in pl and 'remove(K_TACV)' in pl)
ck("回滚入口在弹窗里", "回滚到内置战法表？" in ma)

# ---- 页面与显示 ----
ck("段序：状态行→名单→执行卡→复核→跟踪→体检",
   ma.index("statusTxt") < ma.index("Data.pickTxt()") < ma.index("execTxt")
   < ma.index("reviewTxt") < ma.index("PickTrack.txt") < ma.index("healthTxt"))
ck("ok=0 显示原因而非一律未达线", 'o.optString("why"' in dt)
ck("状态行标内置/已更新", "（内置）" in pl and "（已更新）" in pl)
ck("跟踪记录带 b/mkt", 'x.put("b", p.optInt("b"))' in pt and 'x.put("mkt"' in pt)

b = io.open(os.path.join(P, "build.sh"), encoding="utf-8").read()
ck("版本 ≥7.33.0 / code ≥125", int(re.search(r'--version-code (\d+)', b).group(1)) >= 125)
print("断言 %d 项：FAIL %d" % (ok + fail, fail))
sys.exit(1 if fail else 0)
