#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""7.51.0 校验：观察区只放「合格但没排进名单」的票，ST/流动性不足的进 skip，不再混进观察"""
import io, json, os, re, sys
P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
T = os.path.join(P, 'tools')
ok = fail = 0
def A(c, m):
    global ok, fail
    if c: ok += 1
    else:
        fail += 1; print('FAIL ' + m)
pk = io.open(os.path.join(T, 'pick.py'), encoding='utf-8').read()
pj = json.load(io.open(os.path.join(T, 'pick.json'), encoding='utf-8'))

A('BAD = [dict(c, why=bad(c)) for c in PICK if bad(c)]' in pk, 'pick.py 拆出 BAD')
A('GOOD = [c for c in PICK if not bad(c)]' in pk, 'pick.py 拆出 GOOD')
A('WATCH = [c for c in GOOD if c not in FILL]' in pk, 'WATCH 只从 GOOD 里取')
A('skip=[{"code": c["code"]' in pk, 'pick.json 输出 skip 清单')
A('n_skip_bad=len(BAD)' in pk, '输出剔除数')

A('skip' in pj and isinstance(pj['skip'], list), '产物里有 skip')
A(pj.get('n_skip_bad', 0) > 0, '剔除数 > 0（实际 %s）' % pj.get('n_skip_bad'))
A(all('why' in x for x in pj['skip']), 'skip 每条带原因')
A(all(('ST' in x['name'] or '退' in x['name'] or '额' in x['why']) for x in pj['skip']),
  'skip 里是 ST/流动性这类硬剔除')
w = pj.get('watch') or []
A(len(w) > 0, '观察区非空')
A(not [x for x in w if 'ST' in x['name'] or '退' in x['name']], '观察区无 ST/退市（实际 %s）' % [x['name'] for x in w])
A(all(x.get('net', -9) > 0 for x in w), '观察区都是净期望为正的合格票')
A(all(x['name'] != x['code'] for x in w), '观察区名称都已补全')
A(len(w) <= 8, '观察区最多 8 只')
A(pj.get('buy') == 'close', '仍是收盘买口径')
A(len(pj['picks']) <= 12, '名单不超 12 只')
bs = io.open(os.path.join(P, 'build.sh'), encoding='utf-8').read()
m = re.search(r'--version-code (\d+)', bs); v = re.search(r'--version-name "([\d.]+)"', bs)
A(m and int(m.group(1)) >= 145, 'versionCode >= 145')
A(v and tuple(int(x) for x in v.group(1).split('.')) >= (7, 51, 0), 'versionName >= 7.51.0')
print('7.51.0 校验：%d 项通过，%d 项失败' % (ok, fail))
sys.exit(1 if fail else 0)
