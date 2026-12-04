# -*- coding: utf-8 -*-
"""v7.28.33 市场档 × 加分档：常量一致性 + 门禁规则 + 不侵入净期望"""
import io, json, os, re, sys

P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DJ = os.path.join(P, 'src', 'com', 'doubao', 'chanlun', 'Data.java')
DA = os.path.join(P, 'src', 'com', 'doubao', 'chanlun', 'DetailActivity.java')
REF = os.path.join(P, 'tools', 'mkt2_const.json')
src = io.open(DJ, encoding='utf-8').read()
act = io.open(DA, encoding='utf-8').read()
ref = json.load(open(REF))
ok = fail = 0

def chk(cond, name, extra=''):
    global ok, fail
    if cond:
        ok += 1; print('PASS ' + name)
    else:
        fail += 1; print('FAIL ' + name + ('  ' + extra if extra else ''))

def grab(name):
    m = re.search(r'static final int\[\]\[\] ' + name + r' = \{(.*?)\};', src, re.S)
    rows = re.findall(r'\{([^{}]*)\}', m.group(1))
    return [[int(x.strip()) for x in r.split(',') if x.strip()] for r in rows]

V = grab('MKT2'); N = grab('MKT2N')
chk(V == ref['V'], 'MKT2 15 格与 tools/mkt2_const.json 一致', str(V))
chk(N == ref['N'], 'MKT2N 样本数与样本库一致')
chk(len(V) == 3 and all(len(r) == 5 for r in V), 'MKT2 为 3 市场 × 5 加分档')

# 门禁规则（静态复现 Data.mktEnvGate）
flags = ref['F']
def gate(k, bi):
    if not flags[k][bi]:
        return 0
    if k == 2 and bi >= 3:
        return 1
    if k == 1 and bi <= 1:
        return 1
    return 0
chk(gate(2, 3) == 1 and gate(2, 4) == 1, '涨市 + 加分≥3 → 不做（T+4 −0.50% / −4.82%）')
chk(gate(1, 0) == 1 and gate(1, 1) == 1, '平市 + 加分≤1 → 不做（T+4 −0.91% / −0.65%）')
chk(gate(0, 4) == 0, '跌市 + 加分4 不拦（+1.37%，顺风）')
chk(gate(2, 2) == 0, '涨市 + 加分2 不拦（+0.75%）')
chk(gate(1, 3) == 0, '平市 + 加分3 前后半段反向 → 不拦')

# 数据方向性：跌市高分最好、涨市高分最差、平市低分最差
chk(V[0][4] > V[0][2] > V[0][0], '跌市：加分4 > 加分2 > 加分0')
chk(V[2][2] > V[2][4], '涨市：加分2 明显好于 加分4')
chk(V[1][0] < 0 and V[1][1] < 0, '平市：低加分档为负')

# 不侵入净期望
body = src[src.index('static int expOf('): src.index('static int expOf(') + 3000] if 'static int expOf(' in src else ''
chk('MKT2' not in body, '净期望 expOf 未引用 MKT2（只做展示与降级）')
chk('static final int ACT_ON = 30;' in src, 'ACT_ON 仍为 0.30（未放宽）')
chk('envBad' in act and 'mktEnvGate' in act, '详情页已接入环境门')
chk(act.find('mktEnvTxt') > 0, '详情页已展示市场环境行')
chk('stale || envBad' in act or 'kill = stale || envBad' in act, '环境门与近一年老化门并列生效（都只降不升）')

print('\n合计：PASS %d / FAIL %d' % (ok, fail))
sys.exit(1 if fail else 0)
