# -*- coding: utf-8 -*-
"""7.32.0：战法表远程更新 + 两档重算 + 漏档补跑 + 状态行"""
import io, os, re, sys
P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
S = os.path.join(P, "src/com/doubao/chanlun")
pl = io.open(os.path.join(S, "PickLocal.java"), encoding="utf-8").read()
ma = io.open(os.path.join(S, "MainActivity.java"), encoding="utf-8").read()
dt = io.open(os.path.join(S, "Data.java"), encoding="utf-8").read()
wr = io.open(os.path.join(S, "WrSync.java"), encoding="utf-8").read()
ok = fail = 0
def ck(n, c, e=""):
    global ok, fail
    if c: ok += 1
    else:
        fail += 1; print("FAIL", n, e)

# 表来源
ck("生效表：prefs 优先、内置兜底", 'K_TAC' in pl and 'return TacTable.T;' in pl)
ck("解析 passed 生成行", 'optJSONArray("passed")' in pl and 'blo' in pl)
ck("oo 为 null 记 -1", 'x.isNull("oo") ? -1' in pl)
ck("build 用生效表", 'tacBody(ctx).split(";")' in pl)
ck("版本显示用 tacVer", 'tacVer(ctx)' in pl)

# 更新只升不降
ck("更新比对版本（<= 不覆盖）", 'v.compareTo(cur) <= 0' in pl)
ck("格式不对不动表", 'pa == null || pa.length() == 0' in pl)
ck("更新写 prefs 两处", 'putString(K_TAC, s)' in pl and 'putString(K_TACV, v)' in pl)
ck("WrSync 有 tactics.json 地址", 'tactics.json' in wr)

# 两档重算
ck("快速重算只写 now/chg2/broken", all(k in pl for k in ['put("now"', 'put("chg2"', 'put("broken"']))
seg = pl[pl.index("static void quickDo0"):pl.index("/** 页面顶部状态行")]
ck("快速重算不改名单成分", 'put("picks"' not in seg and 'cur.put("picks"' not in seg)
ck("快速重算用快照价", 'PickTrack.quote(code)' in seg)
ck("标准重算仍走全市场", 'AutoCand.pool(ctx)' in pl)
ck("弹窗有快速/标准两档", '快速重算' in ma and '标准重算' in ma)
ck("旧「重新拉表」已下线", '重新拉表' not in ma)
ck("名单行显示现价与破位", 'o.has("now")' in dt and '破位' in dt)

# 补跑
i_op = pl.index('if (!done(c, "op"))')
i_am = pl.index('if (!done(c, "am"))')
i_rv = pl.index('if (!done(c, "rv"))')
i_pm = pl.index('done(c, "pm")) run(c, "pm")')
ck("补跑顺序 op→am→rv→pm", i_op < i_am < i_rv < i_pm)
ck("一次 tick 只跑一档", 'run(c, "am"); return;' in pl and 'review(c); return;' in pl)
ck("补算带时刻标记", '（补算 ' in pl and 'slotTag' in pl)
ck("am 迟于 14:45 才标补算", '"am".equals(slot) && hm() >= RV' in pl)

# 状态行
ck("状态行含日期/时刻/表版/达线数", all(k in pl for k in ['名单 ', '只达线', '战法表 ']))
ck("非当天名单有提示", '不是今天的' in pl)
ck("状态行在正文前", 'PickLocal.statusTxt(this) + "\\n\\n" + Data.pickTxt()' in ma)

# 版本比较（同长度字符串比较）
ck("新版>旧版", "TAC-20261130" > "TAC-20261127")
ck("同版不算新", not ("TAC-20261127" > "TAC-20261127"))

b = io.open(os.path.join(P, "build.sh"), encoding="utf-8").read()
ck("版本 ≥7.32.0", int(re.search(r'--version-code (\d+)', b).group(1)) >= 124)
print("断言 %d 项：FAIL %d" % (ok + fail, fail))
sys.exit(1 if fail else 0)
