#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""7.49.0 校验：战法弹窗改两段式（结论大字 + 精简正文），长文本收进「统计」二级页"""
import io, os, re, sys
P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
S = os.path.join(P, 'src', 'com', 'doubao', 'chanlun')
ok = fail = 0
def A(c, m):
    global ok, fail
    if c: ok += 1
    else:
        fail += 1; print('FAIL ' + m)
def rd(p): return io.open(p, encoding='utf-8').read()
da, ma = rd(os.path.join(S, 'Data.java')), rd(os.path.join(S, 'MainActivity.java'))

# --- Data 侧三件套 ---
A('static String pickHead()' in da, '新增 pickHead（结论行）')
A('static String pickBrief()' in da, '新增 pickBrief（精简正文）')
A('static String pickDetail()' in da, '原长文改名 pickDetail')
A('static final List<String[]> PKT' in da, '战法结构化字段 PKT')
A('static String tacShort(String name)' in da, '新增 tacShort（战法名瘦身）')
A('bonus + " " + hold' in da, '瘦身只留加分档+持有期')
A('没有一只过日级门槛 —— 这是结论，不是漏跑。' in da, '空仓结论保留且只出现一次')
A('最高净期望 +' in da, '主视图给出最高净期望')
A('其余 ").append(PKT.size() - top).append(" 条 ≤+' in da, '其余战法折叠成一句')
A('Math.min(PKROW_W.size(), 8)' in da, '观察区主视图最多 8 只')
A('不构成投资建议' in da, '风险提示保留')

# --- 主视图不该再出现的重复信息 ---
br = da[da.find('static String pickBrief()'):da.find('static String pickDetail()')]
A('次日低开' not in br, '主视图不再重复「次日低开」条件')
A('表版本' not in br, '主视图不再有表版本行')
A('【全表过门' not in br, '主视图不再放全表过门长段')
A('赔率' not in br, '主视图不再放赔率与样本数')
dt = da[da.find('static String pickDetail()'):]
A('TableTop.txt()' in dt, '全表过门留在统计页')
A('【口径】' in dt, '口径说明留在统计页')

# --- MainActivity 侧 ---
A('void showStats()' in ma, '新增统计二级页')
A('head.setTextSize(15.5f)' in ma, '结论行放大')
A('Typeface.DEFAULT_BOLD' in ma, '结论行加粗')
A('void setTacTxt(TextView head, TextView tv)' in ma, 'setTacTxt 改两参数')
A('.setNeutralButton("统计"' in ma, '主弹窗按钮改为「统计」')
A('void pickRecalc(final TextView head, final TextView tv)' in ma, 'pickRecalc 跟两参数')
A('Data.pickHead()' in ma and 'Data.pickBrief()' in ma, '主视图只取 head+brief')
A('Data.pickDetail()' in ma, '统计页取 pickDetail')
A('战法表更新' in ma, '战法表更新入口保留（移进统计页）')
# 主视图不得再拼那些长模块
body = ma[ma.find('void setTacTxt(TextView head'):ma.find('TextView mkBtn(String s)')]
for mod in ('PickTrack.execTxt', 'reviewTxt', 'healthTxt', 'GapLocal.txt', 'DragonLocal.txt'):
    A(mod not in body, '主视图已移出 ' + mod)
for mod in ('PickTrack.execTxt', 'healthTxt', 'GapLocal.txt', 'DragonLocal.txt'):
    A(mod in ma[ma.find('void showStats()'):ma.find('void pickRecalc')], '统计页已收纳 ' + mod)

bs = rd(os.path.join(P, 'build.sh'))
m = re.search(r'--version-code (\d+)', bs); v = re.search(r'--version-name "([\d.]+)"', bs)
A(m and int(m.group(1)) >= 143, 'versionCode >= 143')
A(v and tuple(int(x) for x in v.group(1).split('.')) >= (7, 49, 0), 'versionName >= 7.49.0')
print('7.49.0 校验：%d 项通过，%d 项失败' % (ok, fail))
sys.exit(1 if fail else 0)
