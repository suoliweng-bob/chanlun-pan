# -*- coding: utf-8 -*-
import io
P = 'tests/verify_tbl.py'
s = io.open(P, encoding='utf-8').read()

if 'TBLDATA' not in s:
    s = s.replace("""CHECKS = {""", """_T = {}


def TBLDATA():
    if 'd' not in _T:
        _T['d'] = json.load(io.open(TBL, encoding='utf-8'))
    return _T['d']


CHECKS = {""", 1)
    s = s.replace("""    'APK 内包含核心类': apk_has_classes,""", """    'APK 内包含核心类': apk_has_classes,
    '规则条目：改动即校验 已登记': lambda: any(f['id'] == 'F-060' and '不得升版本' in f['spec']
                                          for f in TBLDATA()['features']),
    '每条功能都登记了影响面': lambda: all(isinstance(f.get('related'), list) for f in TBLDATA()['features']),
    '影响面引用不悬空': lambda: all(r in [x['id'] for x in TBLDATA()['features']]
                              for f in TBLDATA()['features'] for r in f.get('related', [])),""", 1)

# 必填字段加 related
s = s.replace("req = ['id', 'name', 'side', 'cat', 'code', 'spec', 'status', 'since', 'checks', 'last_check']",
              "req = ['id', 'name', 'side', 'cat', 'code', 'spec', 'status', 'since', 'checks', 'last_check', 'related']", 1)

# Markdown 加影响面列
s = s.replace("out.append('| ID | 功能 | 分类 | 状态 | 引入 | 校验 | 代码位置 |')\n        out.append('|---|---|---|---|---|---|---|')",
              "out.append('| ID | 功能 | 分类 | 状态 | 引入 | 校验 | 代码位置 | 影响面 |')\n        out.append('|---|---|---|---|---|---|---|---|')", 1)
s = s.replace("""            out.append('| %s | %s | %s | %s | %s | %s %s | `%s` |' % (
                f['id'], f['name'], f['cat'], stt, f['since'], mk,
                f['last_check']['date'][5:] if f['last_check']['date'] else '', f['code'][:46]))""",
"""            out.append('| %s | %s | %s | %s | %s | %s %s | `%s` | %s |' % (
                f['id'], f['name'], f['cat'], stt, f['since'], mk,
                f['last_check']['date'][5:] if f['last_check']['date'] else '', f['code'][:46],
                ','.join(f.get('related') or []) or '—'))""", 1)

io.open(P, 'w', encoding='utf-8').write(s)
print('patched')
