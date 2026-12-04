# -*- coding: utf-8 -*-
"""8.0.4 回归：公告硬事件过滤（生成端 + 界面标签 + 版本）"""
import io, json, os, re, sys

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


pick = json.load(io.open(os.path.join(R, 'tools', 'pick.json'), encoding='utf-8'))
ann_src = io.open(os.path.join(R, 'tools', 'ann.py'), encoding='utf-8').read()
pick_src = io.open(os.path.join(R, 'tools', 'pick.py'), encoding='utf-8').read()
data_src = io.open(os.path.join(R, 'src/com/doubao/chanlun/Data.java'), encoding='utf-8').read()
build = io.open(os.path.join(R, 'build.sh'), encoding='utf-8').read()

ck('ann.py 有硬事件分类', "'减持'" in ann_src and "'解禁'" in ann_src and "'预亏'" in ann_src)
ck('ann.py 有软事件分类', "'回购'" in ann_src and "'增持'" in ann_src)
ck('ann.py 只认窗口内公告', 'A - B).days <= win' in ann_src)
ck('ann.py 排除减持完成/回复/停牌前', "'实施完成'" in ann_src and "'回复'" in ann_src and "'停牌前'" in ann_src)
ck('pick.py 有 --no-ev 开关', '--no-ev' in pick_src)
ck('pick.py 硬事件降级观察', 'EV_SKIP' in pick_src and '降级观察' in pick_src)
ck('pick.py 落盘 n_ev_skip', 'n_ev_skip=EV_SKIP' in pick_src)
ck('pick.json 带 n_ev_skip', 'n_ev_skip' in pick)
ck('pick.json 可做票 evchk=1', any(p.get('evchk') == 1 for p in pick['picks']))
ck('被拦票 cap=2 且在观察区', any(w.get('cap') == 2 for w in pick.get('watch', [])))
blocked = [w for w in pick.get('watch', []) if w.get('cap') == 2]
ck('被拦票原因写「近 10 日」', bool(blocked) and '近 10 日' in blocked[0].get('why', ''))
ck('被拦票不进可做', all(p.get('ok') != 1 or p.get('cap') is None for p in pick['picks'] if p.get('cap') == 2))
ck('Data.java 有事件标签', 'evTags' in data_src and '事件 ' in data_src)
ck('版本 >= 154 / 8.0.4', int(build.split('--version-code ')[1].split()[0]) >= 154 and [int(x) for x in build.split('--version-name "')[1].split('"')[0].split('.')] >= [8, 0, 4])
ck('pick.json 版本一致', pick.get('ver', '').startswith('PICK-'))

print('\n%d PASS / %d FAIL' % (ok, fail))
sys.exit(1 if fail else 0)
