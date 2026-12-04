# -*- coding: utf-8 -*-
"""8.0.5 回归：T+1 弱档 + 名称缓存兜底 + 确定性排序 + 版本"""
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


pick = json.load(io.open(os.path.join(R, 'tools', 'pick.json'), encoding='utf-8'))
tac = json.load(io.open(os.path.join(R, 'tools', 'tactics.json'), encoding='utf-8'))
pick_src = io.open(os.path.join(R, 'tools', 'pick.py'), encoding='utf-8').read()
nm_src = io.open(os.path.join(R, 'tools', 'names.py'), encoding='utf-8').read()
lad_src = io.open(os.path.join(R, 'tools', 'add_ladder.py'), encoding='utf-8').read()
data_src = io.open(os.path.join(R, 'src/com/doubao/chanlun/Data.java'), encoding='utf-8').read()
build = io.open(os.path.join(R, 'build.sh'), encoding='utf-8').read()

# --- T+1 弱档 ---
ck('add_ladder 有 weak1()', 'def weak1' in lad_src)
ck('tactics.json 有 rows_all', 'rows_all' in tac)
wpk = [p for p in pick['picks'] if isinstance(p.get('lad'), dict) and isinstance(p['lad'].get('1'), dict)]
ck('可做票带 lad.1', bool(wpk))
if wpk:
    l1 = wpk[0]['lad']['1']
    ck('lad.1 标 weak=1', l1.get('weak') == 1)
    ck('lad.1 有实数 avg/wr/n/perday', all(k in l1 for k in ('avg', 'wr', 'n', 'perday')))
ck('Data.java 有弱档口径', 'weakTxt' in data_src and '弱档' in data_src)
ck('弱档不占首选', 'first = first && weak' in data_src.replace(' ', '')
   or 'first=first&&weak' in data_src.replace(' ', '')
   or 'isFirst = firstOk && k == firstK' in data_src)

# --- 名称缓存兜底 ---
ck('names.py 存在批量接口', 'ulist.np' in nm_src and 'secid' in nm_src)
ck('names.py 用 curl 绕 urllib', "'curl'" in nm_src)
ck('pick.py 引入 names 缓存', 'import names as _names' in pick_src)
ck('pick.py 建候选时用缓存名', 'NAMES.get(code, code)' in pick_src)
ck('pick.py 东财兜底补名', '_names.refresh(_need)' in pick_src)
ck('pick.py 观察区也用缓存名', 'for x in WATCH[:12]:' in pick_src)
ck('names.json 已落盘', os.path.exists(os.path.join(R, 'tools', 'cache', 'names.json')))
nm = json.load(io.open(os.path.join(R, 'tools', 'cache', 'names.json'), encoding='utf-8'))
ck('names.json 非空', len(nm) > 0)
ck('可做票都有中文名', all(any('\u4e00' <= ch <= '\u9fff' for ch in p['name']) for p in pick['picks']))

# --- 确定性排序 ---
ck('排序键含 -ind 与 code', "(-x[\"score\"], -x[\"amt\"], -x.get(\"ind\", 0.0), str(x[\"code\"]))" in pick_src)
ck('落盘 n_watch', 'n_watch=len(WATCH)' in pick_src)

# --- 版本 ---
ck('版本 >= 8.1.0', [int(x) for x in build.split('--version-name "')[1].split('"')[0].split('.')] >= [8, 1, 0])
ck('pick.json 版本标记', str(pick.get('ver', '')).startswith('PICK-'))

print('\n%d PASS / %d FAIL' % (ok, fail))
sys_exit = 1 if fail else 0
raise SystemExit(sys_exit)
