#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""7.53.2 校验：名单一只票三行（谁+价 / 能不能做 / 买卖点）、配色更亮、内置样例入口"""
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


d = rd(os.path.join(S, 'Data.java'))
t = rd(os.path.join(S, 'Tint.java'))
m = rd(os.path.join(S, 'MainActivity.java'))

# 三行排版
br = d[d.index('static String pickBrief()'):]
br = br[:br.index('static String clsOf')]
A('static final List<JSONObject> PKP' in d, '保留结构化名单 PKP')
A('PKP.add(o);' in d, 'applyPick 填充 PKP')
A(('可做 · 结构' in br) or ('"可做 ｜ "' in br) or ('"可做 ｜ 结构"' in br), '第二行写「可做 ｜ 行业 ｜ 结构档 ｜ 加分 ｜ 期望」（8.0.2 起，8.0.3 起带行业）')
A(('" ｜ 止损 "' in br) or ('" ｜ 破 "' in br) or ('收盘破' in br), '第三行有止损（8.0.2 起为「破 xx」/8.2.0 起为「收盘破」）')
A('" ｜ T+"' in br or '卖 T+' in br or '卖 第' in br, '第三行有持有期（8.2.0 起为「卖 第N天」）')
A('"买 "' in br or '"接 "' in br or ('"买\\u00A0"' in br), '第三行有买点（8.2.0 起为「买 lo–hi」）')
A(('样本' not in br) or ('T+1 实数' in d), '名单正文不再出现「样本 N 笔」长句（8.0.5 起只留在 T+1 实数段）')
A('今收' not in br, '不再用「今收 xx，结构 x」套话')
A('2026' not in br, '无硬编码日期')
A('只观察' in br, '观察段带「只观察」标签')

# 配色更亮
A('public static final int HI = 0xFFFFFFFF' in t, '票名用纯白')
A('public static final int DIM = 0xFF95A3B1' in t, '灰字提到 95A3B1（旧 7E8B99 太暗）')
A('public static final int MID = 0xFFBCC9D6' in t, '次级色更亮')
A('public static final int CODE = 0xFF9AA9B8' in t, '代码比旧版亮一档')
A('static void stockLine' in t and 'static void statusLine' in t and 'static void pointLine' in t,
  '三种行各有一套上色')
A('if (t.startsWith("买")) { pointLine' in t, '点位行单独识别')
A('color(s, off + bar, off + line.length(), DIM)' in t, '行尾入场条件压灰')

# 弹窗观感 + 样例入口
A('box.setBackgroundColor(0xFF15181D)' in m, '弹窗实心深底（不再透出灰）')
A('tv.setTextColor(0xFFE8EFF7)' in m, '正文基色提亮')
A('void sampleDialog()' in m, '有样例弹窗')
A('看分级上色样例（固定 3 只，不读实盘）' in m, '统计页有样例入口')
A('样例 · 只用来看配色与排版，不是今天的名单' in m, '样例里写明「不是今天名单」')

# 版本
b = rd(os.path.join(P, 'build.sh'))
mc = re.search(r'--version-code (\d+)', b)
v = re.search(r'--version-name "([\d.]+)"', b)
A(mc and int(mc.group(1)) >= 148, 'versionCode >= 148')
A(v and tuple(int(x) for x in v.group(1).split('.')) >= (7, 53, 2), 'versionName >= 7.53.2')

print('7.53.2 校验：%d 项通过，%d 项失败' % (ok, fail))
sys.exit(1 if fail else 0)
