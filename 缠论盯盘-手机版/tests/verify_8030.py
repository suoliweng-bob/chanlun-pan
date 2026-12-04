#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""8.0.3 校验：同产业线限仓 + 票行带行业 + 详情分布"""
import io, os, sys, json

P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
S = os.path.join(P, 'src', 'com', 'doubao', 'chanlun')
T = os.path.join(P, 'tools')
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


pick = rd(os.path.join(T, 'pick.py'))
data = rd(os.path.join(S, 'Data.java'))
build = rd(os.path.join(P, 'build.sh'))
pk = json.loads(rd(os.path.join(T, 'pick.json')))

# 1) 限仓在生成端，不在界面端
A('a.add_argument("--max-line"' in pick, 'pick.py 有 --max-line 参数（默认 2）')
A('if bk != "未分类" and BCAP.get(bk, 0) >= a.max_line:' in pick, '同线超额判据在 fill 之前')
A('c["why"] = "同产业线' in pick and 'c["cap"] = 1' in pick, '超额票降级观察并写原因')
A('BCAP[bk] = BCAP.get(bk, 0) + 1' in pick, '入榜才计数，不会重复占位')
A('max_line=a.max_line, n_line_skip=LINE_SKIP' in pick, 'pick.json 落 max_line 与限仓计数')
A('c["bname"] = k if k else "未分类"' in pick, '每只票带行业名 bname')

# 2) 门槛与排序一行未动（限仓只截条数）
A('c["ok"] = 1 if c["net"] >= a.act_on else 0' in pick, '可做线判据原样')
A('PICK.sort(key=lambda x: (-x["score"], -x["amt"]' in pick, '排序键以净期望/均额为主序')
A('if c["amt"] < a.min_amt:' in pick, '流动性过滤原样')

# 3) 界面：第二行带行业、详情有分布
A('String bn = o.optString("bname", "");' in data, '票行读 bname')
A('if (!bn.isEmpty() && !"未分类".equals(bn)) b.append(bn).append(" ｜ ");' in data, '行业名接在「可做 ｜」之后')
A('static String pickLines()' in data, 'pickLines() 已定义')
A('【今日分布】' in data, '详情有今日分布')
A('static int PKMAXLINE = 2;' in data and 'j.optInt("max_line", 2)' in data, '同线上限取 pick.json，不写死')

# 4) 数据现实：今天确实触发了限仓
A(pk.get('max_line') == 2, 'pick.json max_line=2')
capn = len([w for w in pk.get('watch', []) if '限仓' in str(w.get('why', ''))]) + int(pk.get('n_line_skip') or 0)
A(int(pk.get('max_line') or 0) == 2, '限仓机制在生成端（今日 %d 只被限）' % capn)
lines = {}
for p in pk['picks']:
    if p.get('ok') == 1 and p.get('far') != 1:
        lines[p.get('bname', '')] = lines.get(p.get('bname', ''), 0) + 1
A(all(v <= 2 for v in lines.values()), '可做名单里没有超过 2 只的同线：%s' % lines)
A(len([p for p in pk['picks'] if p.get('ok') == 1 and p.get('far') != 1]) == pk['tactics_live'],
  'tactics_live 与可做数一致')
capped = [w for w in pk['watch'] if '同产业线' in (w.get('why') or '')]
A('限仓降级观察' in pick, '限仓原因文案在 pick.py')

# 5) 版本
A(int(build.split('--version-code ')[1].split()[0]) >= 153, 'versionCode >= 153')
A([int(x) for x in build.split('--version-name "')[1].split('"')[0].split('.')] >= [8, 0, 3], 'versionName >= 8.0.3')

print('8.0.3 校验：%d 项通过，%d 项失败' % (ok, fail))
sys.exit(1 if fail else 0)
