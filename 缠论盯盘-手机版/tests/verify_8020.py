#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""8.0.2 校验：接货区 + 卖出阶梯 + 期望门槛 + 判决行瘦身 + 表头收全局信息"""
import io, os, sys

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
pk = rd(os.path.join(P, 'tools', 'pick.json'))

# 1) 三个新显示块
A('static String pickPlan(' in data, 'pickPlan 已定义')
A('static String pickSell(' in data, 'pickSell 已定义')
A('b.append(pickPlan(o));' in data, '第三行改用计划行')

# 2) 接货区：下沿 0.5% 且不得低于 ZD
A('double lo = p * 0.995;' in data, '接货下沿＝现价×(1−0.5%)')
A('if (zd > 0 && lo < zd) lo = zd;' in data, '接货下沿受 ZD 约束')

# 3) 卖出阶梯：只列有档位的，标首选与必清
A('JSONObject lad = o.optJSONObject("lad");' in data, '读 lad 阶梯字段')
A('s.append("（首选）")' in data, '最短档标「首选」')
A('必清' in data and ('s.append(" 必清")' in data or '必清")' in data), 'T+4 标「必清」')

# 4) 期望带门槛，门槛用 act_on 真值而不是写死
A('pctTxt(PKACT)' in data, '门槛取 act_on 真值')
A('static String netSrc(' in data and '"tac_avg"' in data and '"adj"' in data, '第二行讲清期望＝格均＋位置修正')

# 5) 判决行瘦身：不再重复大盘与只数，只留量能/守位/事件
seg = data[data.index('static String pickVerdict'):]
seg = seg[:seg.index('static String pickPlan')]
A('大盘在跌' not in seg and '大盘横着走' not in seg, '判决行不再重复大盘')
A('今天只' not in seg, '判决行不再重复只数')
A('放量' in seg and '参考位' in seg and '事件未查' not in seg, '判决行＝量能/参考位（事件不逐行重复）')

# 6) 表头收全局：只数 + 隔夜纳指
A(('今天只 ' in data or '可做 ' in data) and '隔夜纳指' in data, '表头显示只数与隔夜纳指')
A('【怎么读名单】' in data, '详情页有接货区/卖价/破位/期望读法')
A('个股公告只接「硬事件」黑名单' in data, '详情页明示事件源口径（8.0.5 已接硬事件）')

# 7) Tint 接住计划行，且颜色仍取自统一表
A('t.startsWith("接")' in tint, 'Tint 已按「接」分流')
A('static void planLine(' in tint, 'planLine 已定义')
A('mark(s, line, off, "破", STOP, false)' in tint, '破位用黄')

# 8) 数据侧：pick.json 真有阶梯，且卖价高于买价
import json
d = json.loads(pk)
has = [p for p in d['picks'] if p.get('lad')]
A(len(has) > 0, 'pick.json 含 lad 阶梯（%d 只）' % len(has))
A(all(v['tgt'] > 0 for p in has for v in p['lad'].values()), '阶梯目标价均为正')
A(all('wr' in v and 'n' in v for p in has for v in p['lad'].values()), '阶梯带胜率与样本')

# 9) 版本
A(int(build.split('--version-code ')[1].split()[0]) >= 152, 'versionCode >= 152')
A([int(x) for x in build.split('--version-name "')[1].split('"')[0].split('.')] >= [8, 0], 'versionName >= 8.0')

print('8.0.2 校验：%d 项通过，%d 项失败' % (ok, fail))
sys.exit(1 if fail else 0)
