# -*- coding: utf-8 -*-
"""8.2.0 回归：战法页文案白话化 + 买点口径 + 数据行 + 买带实测说明"""
import io
import json
import os

R = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ok = fail = 0


def ck(name, cond):
    global ok, fail
    if cond:
        ok += 1
        print('PASS', name)
    else:
        fail += 1
        print('FAIL', name)


data = io.open(os.path.join(R, 'src', 'com', 'doubao', 'chanlun', 'Data.java'), encoding='utf-8').read()
tint = io.open(os.path.join(R, 'src', 'com', 'doubao', 'chanlun', 'Tint.java'), encoding='utf-8').read()
build = io.open(os.path.join(R, 'build.sh'), encoding='utf-8').read()
pick = json.load(io.open(os.path.join(R, 'tools', 'pick.json'), encoding='utf-8'))
bb = json.load(io.open(os.path.join(R, 'tools', '_buyband.json'), encoding='utf-8'))

# 1) 买点行
ck('买点行标「尾盘照价」', '尾盘照价' in data)
ck('买点行不再写「接 x–y」', 's.append("接 ")' not in data)
ck('止损行改「收盘破 x 就走」', '收盘破' in data and '就走' in data)
ck('计划行拆成买/卖两行（防「第4天」被拆）', 's.append("\\n").append(pickSell' in data)

# 2) 卖出阶梯
ck('卖出阶梯用「第N天」', 's.append("第").append(k).append("天' in data)
ck('首选档排最前（两轮输出）', 'for (int pass = 0; pass < 2; pass++)' in data)
ck('弱档标「（弱）」', 's.append("（弱）")' in data)
ck('第4天仍标必清', '必清' in data)

# 3) 第二行白话
ck('加分档改「5项过N」', '" ｜ 5项过"' in data)
ck('期望改「预期每笔」', '预期每笔' in data)
ck('格均改「同格历史」', '同格历史' in data and '同类历史均' not in data)
ck('票卡修正改「低位/追高」', '低位' in data and '追高' in data and '%超跌' not in data)

# 4) 表头数据行
ck('表头有数据行「数据 … 收盘」', '数据 ' in data and ' 收盘' in data)
ck('表头显示候选只数', 'PKNCAND' in data and '候选 ' in data)
ck('表头显示名称覆盖', 'PKNNAME' in data and '名称 ' in data)
ck('门槛措辞统一为「预期每笔」', '门槛：预期每笔' in data)
# 4b) 8.2.2 非交易日口径
ck('休市提示写在数据行', '今天休市，按上一交易日读' in data and '"\\n"' in data)
ck('观察区标战法全市场口径', '战法全市场口径' in data)
ck('自动候选标明成交额榜取样', '成交额榜取样' in io.open(os.path.join(R, 'src/com/doubao/chanlun/MainActivity.java'), encoding='utf-8').read())
ck('对比页标题带日期', 'Data.pickDateWord()' in io.open(os.path.join(R, 'src/com/doubao/chanlun/ListActivity.java'), encoding='utf-8').read())


# 5) 详情说明
ck('详情有「为什么买价和收盘价差不多」', '为什么买价和收盘价差不多' in data)
ck('详情有「这页的字怎么读」', '这页的字怎么读' in data)
ck('详情给了接到率实测', '92.2%' in data and '37.8%' in data)
ck('详情说明同档换市况会反向', '在涨市第2天' in data)

# 6) 上色
ck('Tint 计划行改以「买」开头', 't.indexOf("｜") >= 0' in tint and 'startsWith("买")' in tint)
ck('Tint 给「第N天」上金色', 'line.charAt(e) == \'天\'' in tint)

# 7) 不可断空格（防「第4天」被拆行）
ck('关键片段用不可断空格', data.count('\\u00A0') >= 5)

# 8) 数据一致性
ck('pick.json 名称全覆盖', pick.get('n_name', 0) == pick.get('n_cand', -1) > 0)
ck('pick.json 与上一版名单一致（6 只）', pick.get('tactics_live') == 6 and len([p for p in pick['picks'] if p.get('ok') == 1]) == 6)
ck('买带实测有全样本分档', len(bb.get('all', [])) >= 7)
ck('实测显示放宽买带成交率下降', [x for x in bb['all'] if x['hang'] == -2.0][0]['rate'] < 40)

# 9) 版本（最后一项：前面任何一条挂了都不该升版本）
ck('版本 >= 8.2.0', [int(x) for x in build.split('--version-name "')[1].split('"')[0].split('.')] >= [8, 2, 0] and '--version-code ' in build)

print('\n%d PASS / %d FAIL' % (ok, fail))
raise SystemExit(1 if fail else 0)
