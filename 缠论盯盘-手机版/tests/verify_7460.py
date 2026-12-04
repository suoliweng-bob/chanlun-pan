#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""7.46.0 校验：全表过门 4 条（笔级→日级→能不能做）写进战法页，且数字与 tail_scan.json 一致"""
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

tt = rd(os.path.join(S, 'TableTop.java'))
da = rd(os.path.join(S, 'Data.java'))
bs = rd(os.path.join(P, 'build.sh'))

# 1) 结构
A('final class TableTop' in tt, 'TableTop 类存在')
A('static final String VER = "TS-20261128"' in tt, '带表版本')
A(tt.count('{"首板封死') + tt.count('{"缺口未补') == 4, '恰好 4 条过门')
A('static String txt()' in tt, '有 txt() 拼装')
A('买不到（收盘封板）' in tt, '首板两条写明买不到')
A('不显著，小仓验证' in tt, '缺口双创写明不显著')
A('日级为负，已关' in tt, '缺口主板写明已关')

# 2) 页面接入：战法页在今日战法之后、可执行之前
A('b.append("\\n\\n").append(TableTop.txt());' in da, '战法页插入 TableTop')
i1 = da.find('【今日战法】')
i2 = da.find('TableTop.txt()')
i3 = da.find('【今日可执行 ')
A(i1 > 0 and i2 > i1 and i3 > i2, '插入位置：今日战法后、可执行前')

# 3) 数字必须与 tail_scan.json 的 pass 4 条一致
d = json.load(io.open(os.path.join(T, 'tail_scan.json'), encoding='utf-8'))
res, ps = d['res'], d['pass']
A(len(ps) == 4, 'tail_scan 过门正好 4 条')
for name in ps:
    v = res[name]
    A(('%.2f' % v['T1C']).replace('-', '-') in tt or ('%+.2f' % v['T1C']) in tt
      or (('%.2f' % v['T1C']) if v['T1C'] >= 0 else ('%.2f' % v['T1C'])) in tt,
      '笔级净 %s = %.2f 出现在页面' % (name, v['T1C']))
    s4 = v['s4'][0]
    A(('%.2f' % s4['dmean']) in tt, '日级均值 %s = %.2f 出现在页面' % (name, s4['dmean']))
    A(('%.1f' % s4['t']) in tt, '日级 t %s = %.1f 出现在页面' % (name, s4['t']))

# 4) 结论方向：日级 t 最高的是首板封死（买不到），缺口主板为负
sm = {n: res[n]['s4'][0] for n in ps}
bridge = [n for n in ps if '首板' in n]
A(all(sm[n]['t'] > 6 for n in bridge), '首板封死 t 均 >6（唯一显著族）')
main_gap = [n for n in ps if '缺口' in n and '主板' in n][0]
A(sm[main_gap]['dmean'] < 0, '缺口主板日级为负（与页面「已关」一致）')
cy_gap = [n for n in ps if '缺口' in n and '双创' in n][0]
A(0 < sm[cy_gap]['t'] < 1, '缺口双创 t 在 0~1（不显著但为正）')

m = re.search(r'--version-code (\d+)', bs); v = re.search(r'--version-name "([\d.]+)"', bs)
A(m and int(m.group(1)) >= 139, 'versionCode >= 139')
A(v and tuple(int(x) for x in v.group(1).split('.')) >= (7, 46, 0), 'versionName >= 7.46.0')
print('7.46.0 校验：%d 项通过，%d 项失败' % (ok, fail))
sys.exit(1 if fail else 0)
