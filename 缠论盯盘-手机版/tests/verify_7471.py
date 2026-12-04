#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""7.47.1 校验：两套口径不可混看的提示 + 战法页口径行仍生效"""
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
da = rd(os.path.join(S, 'Data.java'))
bs = rd(os.path.join(P, 'build.sh'))

A('买入口径 ' in da, '战法页仍有买入口径行')
A('收盘买（尾盘照价）' in da, '能显示收盘买')
A('开盘买（次日开盘）' in da, '能显示开盘买')
A('详情页与表检查里的胜率/期望仍是「次日开盘买」口径' in da, '新增两口径不可混看提示')
A('两市口径不能混着看' in da, '提示写清后果')
# 提示必须在口径行之后（先给结论再给提醒）
i1 = da.find('买入口径 ')
i2 = da.find('两市口径不能混着看')
A(i1 > 0 and i2 > i1, '提示紧跟口径行')
A(i2 - i1 < 900, '提示与口径行在同一段落内')
# 旧表注释未删，口径标注还在
A('次日开盘买' in da, '内嵌表口径标注保留')
m = re.search(r'--version-code (\d+)', bs); v = re.search(r'--version-name "([\d.]+)"', bs)
A(m and int(m.group(1)) >= 141, 'versionCode >= 141')
A(v and tuple(int(x) for x in v.group(1).split('.')) >= (7, 47, 1), 'versionName >= 7.47.1')
print('7.47.1 校验：%d 项通过，%d 项失败' % (ok, fail))
sys.exit(1 if fail else 0)
