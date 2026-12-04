#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""8.0.1 校验：战法名单加「判决行」（白话四段），只加显示、不动筛选与口径"""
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


data = rd(os.path.join(S, 'Data.java'))
tint = rd(os.path.join(S, 'Tint.java'))
build = rd(os.path.join(P, 'build.sh'))
body = '\n'.join(rd(os.path.join(S, f)) for f in os.listdir(S) if f.endswith('.java'))

# 1) 判决行生成器存在，且只用已解析字段
A('static String pickVerdict(' in data, 'pickVerdict 已定义')
A('b.append("\\n").append(pickVerdict(o));' in data, '可做票第三行后接判决行')
A('pickVerdict' in data and data.count('pickVerdict') >= 2, '判决行被名单调用')

# 2) 四段齐全（只有这四类判断，不引入新口径）
# 8.0.2：大盘与只数上提表头，判决行只留量能/守位；此处按当前口径校验
for kw in ['放量', '缩量', '已站上', '参考位', '已跌破参考位']:
    A(kw in data, '判决行含「%s」' % kw)
for kw in ['大盘横着走', '大盘在涨', '大盘在跌']:
    A(kw in data, '表头/详情仍用「%s」' % kw)

# 3) 数据只读已有字段，禁止新增取数
seg = data[data.index('static String pickVerdict'):]
seg = seg[:seg.index('static String clsOf')]
for f in ['"vr"', '"price"', '"zg"', '"zd"']:
    A(f in seg, '判决行读 %s' % f)
A('RefreshService' not in seg and 'http' not in seg, '判决行不取网络、只读已有字段')

# 4) 分级上色接入，且色值来自统一表
A('verdictLine(' in tint, 'Tint 有 verdictLine')
A('t.startsWith("大盘")' in tint, 'Tint 已按「大盘」分流到判决行')
A('BLUE = 0xFF4EA6FF' in tint, '量能蓝用 Ui 同款 #4EA6FF')
A('0xFF4EA6FF' in tint and '0xFFFFD166' in tint, '判决行颜色取自统一调色板')

# 5) 观察票不给判决行（只有 ok=1 且非 far 的票进名单主体）
A('o.optInt("ok") != 1 || o.optInt("far") == 1) continue;' in data, '观察票不进名单主体，故无判决行')

# 6) 没有新增散色
legacy = ['0xFFF2635F', '0xFF4FBF8B', '0xFF5BD8A0', '0xFF7FC8E8', '0xFFE8C070']
A(not [c for c in legacy if c in body], '无旧散色回潮')

# 7) 版本
A(int(build.split('--version-code ')[1].split()[0]) >= 151, 'versionCode >= 151')
A([int(x) for x in build.split('--version-name "')[1].split('"')[0].split('.')] >= [8, 0], 'versionName >= 8.0')

print('8.0.1 校验：%d 项通过，%d 项失败' % (ok, fail))
sys.exit(1 if fail else 0)
