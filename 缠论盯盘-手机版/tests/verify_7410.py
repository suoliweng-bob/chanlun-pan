#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""7.41.0 校验：名单页拆「可执行 / 观察」两段，观察不给买卖指令"""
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
da = rd('Data.java'); st = rd('StateTac.java')
bs = io.open(os.path.join(P, 'build.sh'), encoding='utf-8').read()

A('static final List<String> PKROW_OK' in da, '可执行段列表')
A('static final List<String> PKROW_W' in da, '观察段列表')
A('if (o.optInt("ok") == 1) {' in da, '按 ok 分流')
A('PKROW_W.add(o.optString("code")' in da, '观察行独立拼装（7.42 起不再用截断法）')
A('观察行压成四项' in da, '观察行改成四项紧凑写法')
A('【今日空仓】没有一只过日级门槛' in da, '可执行为空时写今日空仓')
A('空仓是结论，不是漏跑' in da, '空仓不是漏跑')
A('【今日可执行 ' in da, '可执行段标题')
A('【观察 ' in da and '不给买卖指令' in da, '观察段标题与约束')
A('经滚动 250 日复核' in st, 'A 通道一买带滚动复核（7.43 起替代单年主导单句）')
A('仍不上执行' in st, '一买仍不上执行')

m = re.search(r'--version-code (\d+)', bs); v = re.search(r'--version-name "([\d.]+)"', bs)
A(m and int(m.group(1)) >= 134, 'versionCode >= 134')
A(v and tuple(int(x) for x in v.group(1).split('.')) >= (7, 41, 0), 'versionName >= 7.41.0')
print('7.41.0 校验：%d 项通过，%d 项失败' % (ok, fail))
sys.exit(1 if fail else 0)
