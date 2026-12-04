#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""7.39.0 校验：四态×加分档日级门槛接进主名单"""
import io, os, re, sys
P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
S = os.path.join(P, 'src', 'com', 'doubao', 'chanlun')
ok = fail = 0
def A(c, m):
    global ok, fail
    if c: ok += 1
    else:
        fail += 1; print('FAIL ' + m)
def rd(n): return io.open(os.path.join(S, n), encoding='utf-8').read()
gb = rd('GateB.java'); pl = rd('PickLocal.java'); da = rd('Data.java')
bs = io.open(os.path.join(P, 'build.sh'), encoding='utf-8').read()
s4 = io.open(os.path.join(P, 'tools', 's4_b.json'), encoding='utf-8').read()

A('class GateB' in gb, 'GateB 存在')
A('S4B-20261128' in gb, 'GateB 版本号')
A('R = {' in gb and gb.count('{') >= 24, '24 格表完整')
A('return R[st * 6 + b];' in gb, '按 态×加分档 索引')
A('return r != null && r[0] > 0 && r[1] >= 10;' in gb, '弱信号线 日均>0 且 t>=1.0')
A('单年主导' in gb, '单年主导写进话术')
A('不显著，降为观察' in gb, '不显著明确降观察')
A('static String brief' in gb, '短标签给票面用')

A('boolean gbWeak = GateB.weak(st, b);' in pl, '主名单取该格门槛')
A('boolean okq = !obsOnly && gbWeak && net >= ACT_ON && !hbad;' in pl, '不显著不给执行标记')
A('o.put("why", GateB.why(st, b));' in pl, '降观察写明原因')
A('o.put("dt", GateB.brief(st, b));' in pl, '票面带日级短标签')
A('if (!obsOnly && !gbWeak)' in pl or 'else if (!obsOnly && !gbWeak)' in pl, '降级分支不与实盘体检打架')

A('o.optString("dt", "")' in da, '名单页显示日级标签')
A('"rows"' in s4 and '0-3' in s4, 's4_b.json 落盘可复核')

m = re.search(r'--version-code (\d+)', bs); v = re.search(r'--version-name "([\d.]+)"', bs)
A(m and int(m.group(1)) >= 132, 'versionCode >= 132')
A(v and tuple(int(x) for x in v.group(1).split('.')) >= (7, 39, 0), 'versionName >= 7.39.0')
print('7.39.0 校验：%d 项通过，%d 项失败' % (ok, fail))
sys.exit(1 if fail else 0)
