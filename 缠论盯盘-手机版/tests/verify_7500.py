#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""7.50.0 校验：名单里的 ST / 已封涨停 / 名称未知一律不进首选（本机与离线同口径）"""
import io, json, os, re, sys
P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
S = os.path.join(P, 'src', 'com', 'doubao', 'chanlun')
T = os.path.join(P, 'tools')
ok = fail = 0
def A(c, m):
    global ok, fail
    if c: ok += 1
    else:
        fail += 1; print('FAIL ' + m)
def rd(p): return io.open(p, encoding='utf-8').read()
pl = rd(os.path.join(S, 'PickLocal.java'))
pk = rd(os.path.join(T, 'pick.py'))
bs = rd(os.path.join(P, 'build.sh'))

# --- 本机（PickLocal）---
A('boolean cm20 = r.code.startsWith("300")' in pl, '本机区分 20cm 与 10cm')
A('r.chgp >= (cm20 ? 19.5 : 9.5)' in pl, '本机按板块用不同涨停阈值')
A('r.name.contains("ST") || r.name.contains("退")' in pl, '本机挡 ST/退市')
A('r.name == null || r.name.isEmpty() || r.name.equals(r.code)' in pl, '本机挡名称未知')
A('nSkip++; continue;' in pl, '命中走跳过分支')

# --- 离线（pick.py）---
i_name = pk.find('名称必须先补全再做避雷')
i_bad = pk.find('def bad(c):')
A(i_name > 0, 'pick.py 新增名称补全步骤')
A(i_bad > i_name, '名称补全在 bad() 之前（顺序是关键）')
A('if nm == c["code"]:' in pk, 'pick.py 挡名称未知')
A('名称没取到，判断不了是不是 ST' in pk, '名称未知的理由写清')
A('if "ST" in nm or "退" in nm' in pk, 'ST 判断保留')
A('_w = [x["code"] for x in WATCH[:12]' in pk, '观察区名称补到 12 只')

# --- 实际产物：这次重跑必须干净 ---
pj = json.load(io.open(os.path.join(T, 'pick.json'), encoding='utf-8'))
names = [p['name'] for p in pj['picks']]
A(not [n for n in names if 'ST' in n or '退' in n], 'pick.json 里无 ST/退市（实际 %s）' % names)
A(not [p['code'] for p in pj['picks'] if p['name'] == p['code']], 'pick.json 里无「代码当名字」')
A(all(p['ch'] < 9.5 or p['code'][:3] in ('300', '301') for p in pj['picks']), '主板无已封涨停票')
A(all(p['ch'] < 19.5 for p in pj['picks']), '20cm 板也无已封涨停票')
A(pj.get('buy') == 'close', '名单仍是收盘买口径')
A('当日收盘买（尾盘照价）' in (pj['picks'][0].get('how') or ''), '买法文案是收盘口径')
A(len(pj['picks']) <= 12, '名单不超 12 只')

m = re.search(r'--version-code (\d+)', bs); v = re.search(r'--version-name "([\d.]+)"', bs)
A(m and int(m.group(1)) >= 144, 'versionCode >= 144')
A(v and tuple(int(x) for x in v.group(1).split('.')) >= (7, 50, 0), 'versionName >= 7.50.0')
print('7.50.0 校验：%d 项通过，%d 项失败' % (ok, fail))
sys.exit(1 if fail else 0)
