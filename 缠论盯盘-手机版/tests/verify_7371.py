#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""7.37.1 校验：统计口径修正（按日聚合 + 日级 t + Wilson 下界 + 近 250 日 + 单年主导 + 样本门槛）"""
import io, os, re, sys

P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(P, 'src', 'com', 'doubao', 'chanlun')
ok = fail = 0
def A(cond, msg):
    global ok, fail
    if cond: ok += 1
    else:
        fail += 1
        print('FAIL ' + msg)

def rd(p): return io.open(p, encoding='utf-8').read()
gt = rd(os.path.join(SRC, 'GapTac.java'))
data = rd(os.path.join(SRC, 'Data.java'))
tm = rd(os.path.join(P, 'tools', 'tail_multi.py'))
bs = rd(os.path.join(P, 'build.sh'))

# ---- 统计脚本侧 ----
A('def _wilson(' in tm, 'tools 里有 Wilson 下界函数')
A('def _daily(m):' in tm, 'tools 里有按日聚合函数')
A('np.unique(dd, return_inverse=True)' in tm, '按交易日分组而非按笔')
A('sums / np.maximum(cnts, 1)' in tm, '日内多票取等权均值')
A("sd = float(dp.std(ddof=1))" in tm, '日收益序列算标准差')
A('t = mean / (sd / np.sqrt(nd))' in tm, '日级 t 检验')
A('u > u.max() - 250' in tm, '滚动 250 日窗口')
A('def _s4(m):' in tm, '单格体检函数 _s4')
A("'domin': 1 if top >= 0.7 else 0" in tm, '单年主导判定 70%')
A("out['s4']" in tm, '体检结果写进 json')

# ---- 战法侧 ----
A('GAP-20261128S4D' in gt, '缺口战法版本标 S4D（按日口径）')
A('public static final double[][] DMEAN' in gt, '日级日均净溢价表')
A('public static final double[][] TV' in gt, '日级 t 值表')
A('public static final int[][] ND' in gt, '日级观测天数表')
A('{0.10, -0.08, -0.19, -0.23}' in gt, '双创四态日级数字与重跑一致')
A('{-0.16, -0.07, -0.27, -0.18}' in gt, '主板四态日级数字与重跑一致')
A('Math.abs(t) < 2 ? "不显著，只当小仓验证" : "显著"' in gt, 't<2 自动标注不显著')
A('日（t ' in gt and '%/日' in gt, '页面同时给日级与 t')
A('{1, 0, 0, 0},   // 双创' in gt, '双创只留主升')
A('{0, 0, 0, 0}    // 主板' in gt, '主板四态全关')
A('按日聚合后只有' in gt, '不开仓时说明用日级数字')

# ---- 名单页口径提示 ----
A('按日聚合成等权组合后复核' in data, '名单页写明口径修正')
A('日级 t 值普遍 <2，不显著' in data, '名单页写明不显著')
A('首板封死族' in data and '买不到' in data, '名单页点明唯一显著但买不到')

# ---- 版本 ----
m = re.search(r'--version-code (\d+)', bs)
v = re.search(r'--version-name "([\d.]+)"', bs)
A(m and int(m.group(1)) >= 130, 'versionCode >= 130')
A(v and tuple(int(x) for x in v.group(1).split('.')) >= (7, 37, 1), 'versionName >= 7.37.1')

print('7.37.1 校验：%d 项通过，%d 项失败' % (ok, fail))
sys.exit(1 if fail else 0)
