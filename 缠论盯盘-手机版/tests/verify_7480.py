#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""7.48.0 校验：排序主键切收盘口径 + 三张表按收盘口径重算 + 表口径注释纠正"""
import io, json, os, re, sys
P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
S = os.path.join(P, 'src', 'com', 'doubao', 'chanlun')
T = os.path.join(P, 'tools')
ok = fail = 0
def A(c, m):
    global ok, fail
    if c: ok += 1
    else:
        fail += 1; print('FAIL ' + m)
def rd(p): return io.open(p, encoding='utf-8').read()
da = rd(os.path.join(S, 'Data.java'))
bs = rd(os.path.join(P, 'build.sh'))

# --- 重算产物存在且口径正确 ---
ct = json.load(io.open(os.path.join(T, 'close_tables.json'), encoding='utf-8'))
A(ct['meta']['caliber'] == 'close', '重算产物口径 = close')
A(ct['meta']['n'] == 2547598, '全样本 254.8 万条')
A(ct['meta']['days'] == 1430, '1430 个交易日')
A(len(ct['PAYOFF']) == 12 and len(ct['RG']) == 5 and len(ct['MKT2']) == 3, '三张表结构完整')

# --- 关键：PAYOFF 与新值一致 → 证明旧表本来就是收盘口径，注释错了 ---
A(ct['PAYOFF'][0] == [364, -292, -464, 574], 'PAYOFF 首格重算仍为 364/-292（旧表本就是收盘口径）')
A('static final int[][] PAYOFF' in da and '364, -292, -464, 574' in da, 'PAYOFF 数值未被误改')
A('旧注释写的「T+1 开盘买」是错的' in da, 'PAYOFF 注释已纠正口径')

# --- RG / RGW / RGN 换新值 ---
A('-29, -47, -58, -72' in da, 'RG 加分0 换为收盘口径 -29/-47/-58/-72')
A('46, 51, 81, 105' in da, 'RG 加分4 换为 46/51/81/105')
A('static int[] RGN = {239388, 468462, 337903, 88313, 8078};' in da, 'RGN 换新样本数')
A('RGCUT = "20251118"' in da, '窗口起点更新为 20251118')

# --- MKT2 换新值 + 注释写清旧表是开盘口径 ---
A('{11, 37, 68, 61, 142}' in da, 'MKT2 跌市行换新')
A('{-113, -84, -34, 23, 55}' in da, 'MKT2 平市行换新')
A('{51, 63, 87, 11, -245}' in da, 'MKT2 涨市行换新')
A('15/15 逐格复现，偏差 0' in da, '注释写明旧表 100% 是开盘口径')
A('{false, true, true, false, false}' in da, 'MKT2F 涨市行随新值更新')

# --- 排序主键切到 WEXP ---
A('int[] e = wexpM(bi);' in da, 'expOf 主键改为 wexpM（收盘口径）')
A('static int[] wexpM(int bi)' in da, '新增 wexpM')
A('static int[] oexpM(int bi)' in da, 'oexpM 保留作对照')
A(all(x in da for x in ('WEXP[gi][bi][h]', 'OEXP[gi][bi][h]')), '两张表各自独立加权')
A('这是排序主键' in da, 'wexpM 注释标明主键身份')

# --- 门逻辑未被偷偷改动（用户明确拒绝自动改门槛）---
A('if (k == 2 && bi >= 3) return 1;' in da, '涨市+加分>=3 拦截规则原样保留')
A('if (k == 1 && bi <= 1) return 1;' in da, '平市+加分<=1 拦截规则原样保留')

# --- 文案：缩量涨停改两口径对照；口径行更新 ---
A('若错过尾盘、次日开盘追' in da, '缩量涨停文案改两口径对照')
A('7.48.0 起排序主键、近一年窗口、市场档表都已切「当日收盘买」' in da, '口径提示行更新')

m = re.search(r'--version-code (\d+)', bs); v = re.search(r'--version-name "([\d.]+)"', bs)
A(m and int(m.group(1)) >= 142, 'versionCode >= 142')
A(v and tuple(int(x) for x in v.group(1).split('.')) >= (7, 48, 0), 'versionName >= 7.48.0')
print('7.48.0 校验：%d 项通过，%d 项失败' % (ok, fail))
sys.exit(1 if fail else 0)
