#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""7.53.1 校验：弹窗文字分级上色（亮/中/灰三档，涨红跌绿），且三个显示点都接上"""
import io, os, re, sys

P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
S = os.path.join(P, 'src', 'com', 'doubao', 'chanlun')
ok = fail = 0


def A(c, m):
    global ok, fail
    if c:
        ok += 1
    else:
        fail += 1
        print('FAIL ' + m)


def rd(p):
    return io.open(p, encoding='utf-8').read()


t = rd(os.path.join(S, 'Tint.java'))
m = rd(os.path.join(S, 'MainActivity.java'))

# 三档色阶是否定义齐
A('public static final int HI' in t, '有亮档 HI')
A('public static final int DIM' in t, '有灰档 DIM')
A('public static final int MID' in t, '有中档 MID')
A('0xFFFF6B6B' in t, '涨用红（A股习惯）')
A('0xFF35D98A' in t, '跌用绿')
A('public static final int KEY' in t and 'public static final int STOP' in t, '关键词/止损各有一色')

# 规则
A('static boolean isStockLine(String line)' in t, '能识别票行（序号 + 6 位代码）')
A('static void pct(SpannableString s, String line, int off)' in t, '涨跌幅单独上色')
A('line.charAt(e - 1) != \'%\' ' in t or "line.charAt(e - 1) != '%'" in t, '只认带 % 的数字为涨跌幅')
A('static void mark(SpannableString s, String line, int off, String kw' in t, '关键词按词标色')
A('color(s, off + i, off + i + 2, KEY)' in t, '「可做」用金且加粗')
A('color(s, off + k, off + k + 2, STOP)' in t, '「止损」用黄')
A('mark(s, line, off, "只观察", MID, true)' in t, '「只观察」压成次级色')
A('color(s, off + cs, off + cs + 6, CODE)' in t, '代码压灰')
A('size(s, off + cs, off + cs + 6, 0.9f)' in t, '代码缩小一档')
A('bold(s, off + ns, off + ne)' in t, '票名加粗')
A('size(s, off + ns, off + ne, 1.15f)' in t, '票名放大')
A('public static CharSequence head(String raw)' in t, '头部单独一套规则')

# 是否真的接到显示上（不是只写了个类没接线）
A('head.setText(Tint.head(Data.pickHead()))' in m, '战法弹窗头部接上')
A('tv.setText(Tint.of(Data.pickBrief()' in m, '战法弹窗正文接上')
A('tv.setText(Tint.of(PickLocal.statusTxt(this)' in m, '统计页接上')
A(m.count('Tint.of(') >= 2 and m.count('Tint.head(') >= 1, '三处显示点都在用 Tint')
A('tv.setTextColor(0xFFE8EFF7)' in m, '正文基色是浅色（Span 只做局部覆盖）')

# 版本
b = rd(os.path.join(P, 'build.sh'))
mc = re.search(r'--version-code (\d+)', b)
v = re.search(r'--version-name "([\d.]+)"', b)
A(mc and int(mc.group(1)) >= 147, 'versionCode >= 147')
A(v and tuple(int(x) for x in v.group(1).split('.')) >= (7, 53, 1), 'versionName >= 7.53.1')

print('7.53.1 校验：%d 项通过，%d 项失败' % (ok, fail))
sys.exit(1 if fail else 0)
