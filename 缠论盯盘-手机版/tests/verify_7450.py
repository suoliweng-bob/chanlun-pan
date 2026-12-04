#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""7.45.0 校验：按日聚合第 3、4 份实现（tail_multi / s4_b）并入 s4lib，产物零漂移"""
import io, json, os, re, sys
P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
T = os.path.join(P, 'tools')
ok = fail = 0
def A(c, m):
    global ok, fail
    if c: ok += 1
    else:
        fail += 1; print('FAIL ' + m)
def rd(p): return io.open(p, encoding='utf-8').read()

tm = rd(os.path.join(T, 'tail_multi.py'))
sb = rd(os.path.join(T, 's4_b.py'))
lib = rd(os.path.join(T, 's4lib.py'))
bs = rd(os.path.join(P, 'build.sh'))

# 1) 都改用公共库
A('import s4lib as S4' in tm, 'tail_multi 用公共库')
A('import s4lib as S4' in sb, 's4_b 用公共库')
A('return S4.panel_flat(d[m], NET[\'T1C\'][m])' in tm, 'tail_multi 按日聚合转发')
A('S4.panel_flat(d[m], NET[m])' in sb, 's4_b 按日聚合转发')
A('np.unique(dd, return_inverse=True)' not in tm, 'tail_multi 不再自带聚合')
A('np.unique(dd, return_inverse=True)' not in sb, 's4_b 不再自带聚合')
A('def panel_flat(' in lib and 'def stats(' in lib, 's4lib 增扁平聚合与 stats')

# 2) 全工程只剩 s4lib 一份实现
hits = []
for f in os.listdir(T):
    if not f.endswith('.py') or '.bak' in f or f.startswith('_'):
        continue
    try:
        t = rd(os.path.join(T, f))
    except Exception:
        continue
    if 'np.bincount(inv' in t and f != 's4lib.py':
        hits.append(f)
A(hits == [], '除 s4lib 外无第二份按日聚合（实际 %s）' % hits)

# 3) 产物与合并前逐字段一致
def load(p):
    return json.load(io.open(p, encoding='utf-8'))
old = load(os.path.join(T, 's4_b.json.bak-v744')); new = load(os.path.join(T, 's4_b.json'))
A(old == new, 's4_b.json 与合并前完全一致（24 格逐字段）')
old2 = load(os.path.join(T, 'tail_scan.json.bak-v744')); new2 = load(os.path.join(T, 'tail_scan.json'))
A(old2 == new2, 'tail_scan.json 与合并前完全一致（15 族×四态）')
old3 = load(os.path.join(T, 'chan_buy.json.bak-v744')); new3 = load(os.path.join(T, 'chan_buy.json'))
same = True
for k in old3['res']:
    for i, q in enumerate(old3['res'][k]['s4']):
        r = new3['res'][k]['s4'][i]
        if (q is None) != (r is None):
            same = False; break
        if q is None:
            continue
        for f in ('nd', 'dmean', 't', 'dwr', 'wl', 'r250', 'dom'):
            if q.get(f) != r.get(f):
                same = False; break
A(same, 'chan_buy.json 9 类买点日级字段零漂移')
old4 = load(os.path.join(T, 'stab_1buy.json.bak-v744')); new4 = load(os.path.join(T, 'stab_1buy.json'))
A(old4 == new4, 'stab_1buy.json 完全一致')

# 4) 统计口径自洽：24 格中过弱门槛的格数
rows = new['rows']
passn = len([1 for c in rows.values() if float(c['dmean']) > 0 and float(c['t']) >= 1.0])
A(passn <= 6, '24 格过弱门槛仅 %d 格' % passn)
A(len(rows) >= 20, '有样本的格数 >=20（实际 %d）' % len(rows))

m = re.search(r'--version-code (\d+)', bs); v = re.search(r'--version-name "([\d.]+)"', bs)
A(m and int(m.group(1)) >= 138, 'versionCode >= 138')
A(v and tuple(int(x) for x in v.group(1).split('.')) >= (7, 45, 0), 'versionName >= 7.45.0')
print('7.45.0 校验：%d 项通过，%d 项失败' % (ok, fail))
sys.exit(1 if fail else 0)
