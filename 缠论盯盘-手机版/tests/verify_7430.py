#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""7.43.0 校验：一买复核结论、空仓自动恢复提示、缺口 20 笔停用线落地"""
import io, json, os, re, sys
P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
S = os.path.join(P, 'src', 'com', 'doubao', 'chanlun')
ok = fail = 0
def A(c, m):
    global ok, fail
    if c: ok += 1
    else:
        fail += 1; print('FAIL ' + m)
def rd(n): return io.open(os.path.join(S, n), encoding='utf-8').read()

st = rd('StateTac.java'); da = rd('Data.java'); gl = rd('GapLocal.java')
bs = io.open(os.path.join(P, 'build.sh'), encoding='utf-8').read()

# 1) 一买复核结论
A('经滚动 250 日复核' in st, '一买写明滚动 250 日复核')
A('日胜率只有 50%' in st, '写明靠赔率不靠胜率')
A('t 0.02' in st, '写明最近窗口 t 接近 0')
A('2026 已转负' in st, '写明 2026 转负')
A('仍不上执行' in st, '结论仍是暂不上执行')
A('2024 单年主导）看着可用' not in st, '删掉旧的单年主导表述')

# 2) 空仓自动恢复
A('会自动恢复出票，不用手动开闸' in da, '空仓段写明自动恢复')
A('每天 11:40 出表、15:05 复算' in da, '写明刷新时点')
A('空仓是结论，不是漏跑' in da, '原有结论句保留')

# 3) 缺口停用线
A('static double[] roll20(Context c)' in gl, '新增 roll20')
A('rs.size() < 20' in gl, '只取最近 20 笔')
A('o.has("ret")' in gl, '只算已结算')
A('static boolean stopped(Context c)' in gl, '新增 stopped')
A('r[0] >= 20 && r[1] < 0' in gl, '满 20 笔且累计为负才停')
A('if (stopped(c)) {' in gl, 'scan 开头拦停')
A('已按停用线自动停' in gl, '停用写进 stage')
A('满 20 笔才判' in gl, '不满 20 笔写明不判')
A('页面会标「已停用」' not in gl, '删掉只声明不实现的旧文案')

# 4) 逻辑模拟：台账 20 笔为负必停、19 笔为负不停、20 笔但累计为正不停
def roll20(rets):
    r = list(rets)[-20:]
    return len(r), sum(r), sum(1 for x in r if x > 0)
def stopped(rets):
    n, s, w = roll20(rets)
    return n >= 20 and s < 0
A(stopped([-0.2] * 20), '20 笔全负 → 停')
A(not stopped([-0.2] * 19), '19 笔负 → 不停（样本不足）')
A(not stopped([-0.1] * 19 + [5.0]), '20 笔但累计为正（+3.1）→ 不停')
A(stopped([-1.0] * 25), '25 笔负只取最近 20 笔仍停')
n, s, w = roll20([1, -1, 2, -3])
A(abs(s + 1) < 1e-9 and n == 4 and w == 2, '累计与赢笔数计算正确')

# 5) 复核数据表存在且为正窗口占多数
sp = os.path.join(P, 'tools', 'stab_1buy.json')
A(os.path.exists(sp), 'stab_1buy.json 已落盘')
if os.path.exists(sp):
    d = json.load(io.open(sp, encoding='utf-8'))
    A(d['all']['nd'] == 69, '全样本 69 个观测日')
    A(abs(d['all']['dmean'] - 0.727) < 0.01, '全样本日均 0.727%')
    A(d['roll_summary']['windows'] == 10, '10 个滚动窗口')
    A(d['roll_summary']['pos'] == 10, '10 个窗口全为正')
    A(d['by_year']['2026']['dmean'] < 0, '2026 已转负')
    A(d['by_year']['2024']['dmean'] > 2, '2024 日均 >2%（旧结论的由来）')

m = re.search(r'--version-code (\d+)', bs); v = re.search(r'--version-name "([\d.]+)"', bs)
A(m and int(m.group(1)) >= 136, 'versionCode >= 136')
A(v and tuple(int(x) for x in v.group(1).split('.')) >= (7, 43, 0), 'versionName >= 7.43.0')
print('7.43.0 校验：%d 项通过，%d 项失败' % (ok, fail))
sys.exit(1 if fail else 0)
