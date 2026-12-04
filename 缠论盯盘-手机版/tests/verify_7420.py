#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""7.42.0 校验：观察行压成四项（位置/结构档/日级 t 与日均），去净期望与 why 长句"""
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

da = rd('Data.java'); gb = rd('GateB.java'); pk = rd('PickLocal.java')
bs = io.open(os.path.join(P, 'build.sh'), encoding='utf-8').read()

# GateB 紧凑写法
A('static String briefS(int st, int b)' in gb, 'GateB 增紧凑 briefS')
A('"t" + Data.fmt(r[1] / 10.0, 1)' in gb, 'briefS 输出 t 值')
A('(r[0] >= 0 ? "+" : "")' in gb, 'briefS 带正号')
# PickLocal 输出 dts
A('o.put("dts", GateB.briefS(st, b));' in pk, 'PickLocal 写 dts')
# Data 观察行独立拼装，不再走截断
A('int cut = line.indexOf("\\n    ");' not in da, '不再用截断法拼观察行')
A('String bf = o.optString("dts", "");' in da, '观察行优先用 dts')
A('int t2 = o.optInt("t1"), b2 = o.optInt("b");' in da, '观察行自取结构档与加分')
A('+ " ｜ " + c2 + b2 + " ｜ "' in da, '观察行结构档紧凑写法 A3')
A('bf.isEmpty() ? "无日级样本" : bf' in da, '无样本时兜底文案')
A('" ？")' in da, '观察行尾标不确定')
A('标「？」为不确定' in da, '段头解释问号含义')
A('单只原因见该票详情' in da, 'why 长句移到详情')
A('int wmax = Math.min(PKROW_W.size(), 12);' in da, '观察行最多 12 条')
A('另有 ").append(PKROW_W.size() - wmax).append(" 只，见详情页' in da, '超出写明另有几只')

# 观察行不得含净期望与 why 长句
seg = da[da.find('// 7.42.0 观察行压成四项'):da.find('int wmax')]
A('optDouble("net")' not in seg, '观察行不写净期望')
A('optString("why"' not in seg, '观察行不写 why 长句')
A('optString("how"' not in seg, '观察行不写买法')

# 用真实四态格数据验 briefS 格式
g = json.load(io.open(os.path.join(P, 'tools', 's4_b.json'), encoding='utf-8'))
rows = g['rows']
def fmt(v, n):
    return ('%.' + str(n) + 'f') % v
sample = 0
lens = []
for k, c in rows.items():
    m = float(c['dmean']); t = float(c['t'])
    s = 't' + fmt(t, 1) + ' ' + ('+' if m >= 0 else '') + fmt(m, 2) + '%'
    lens.append(len(s))
    if len(s) > 18:
        fail += 1; print('FAIL briefS 过长 ' + s)
    sample += 1
A(sample >= 20, 's4_b.json 至少 20 格参与格式校验（实际 %d）' % sample)
A(max(lens) <= 18, 'briefS 最长 %d 字符（<=18）' % max(lens))
# 24 格里能出「过门槛」的格数（日均>0 且 t>=1.0），用于确认观察行是常态
passn = len([1 for c in rows.values() if float(c['dmean']) > 0 and float(c['t']) >= 1.0])
A(passn <= 6, '24 格里过弱门槛仅 %d 格，观察为常态' % passn)

m = re.search(r'--version-code (\d+)', bs); v = re.search(r'--version-name "([\d.]+)"', bs)
A(m and int(m.group(1)) >= 135, 'versionCode >= 135')
A(v and tuple(int(x) for x in v.group(1).split('.')) >= (7, 42, 0), 'versionName >= 7.42.0')
print('7.42.0 校验：%d 项通过，%d 项失败' % (ok, fail))
sys.exit(1 if fail else 0)
