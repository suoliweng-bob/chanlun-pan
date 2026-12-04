# -*- coding: utf-8 -*-
"""8.1.1 回归：名称缓存按天自动刷新（腾讯为主源）+ 学到即回写 + 覆盖率门槛 + 四档一致"""
import io, json, os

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


nm = io.open(os.path.join(R, 'tools', 'names.py'), encoding='utf-8').read()
pk = io.open(os.path.join(R, 'tools', 'pick.py'), encoding='utf-8').read()
build = io.open(os.path.join(R, 'build.sh'), encoding='utf-8').read()
pick = json.load(io.open(os.path.join(R, 'tools', 'pick.json'), encoding='utf-8'))
cache = json.load(io.open(os.path.join(R, 'tools', 'cache', 'names.json'), encoding='utf-8'))

ck('names.py 主力换腾讯 qt.gtimg.cn', 'qt.gtimg.cn' in nm)
ck('names.py 东财只做兜底', 'ulist.np' in nm)
ck('names.py 有 GBK 解码', "decode('gbk'" in nm)
ck('names.py 有回写 save()', 'def save(' in nm)
ck('names.py 有节流 sleep', 'time.sleep' in nm)
ck('pick.py 有按天刷新', '20 * 3600' in pk)
ck('pick.py 覆盖率也算过期', '0.8 * len(CAND)' in pk)
ck('pick.py 学到即回写', '_names.save(NAMES)' in pk)
ck('names 缓存覆盖候选 80% 以上', len(cache) >= 0.8 * pick['n_cand'])
ck('缓存里有可做票的名字', all(p['code'] in cache for p in pick['picks'] if p.get('ok') == 1))
ck('版本 >= 8.1.1', '--version-code ' in build and [int(x) for x in build.split('--version-name "')[1].split('"')[0].split('.')] >= [8, 1, 1])

print('\n%d PASS / %d FAIL' % (ok, fail))
raise SystemExit(1 if fail else 0)
