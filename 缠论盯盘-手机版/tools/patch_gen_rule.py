# -*- coding: utf-8 -*-
import io
P = 'tools/gen_features.py'
s = io.open(P, encoding='utf-8').read()

if 'F-060' not in s:
    anchor = """add('F-052', '构建链与签名', 'tool', 'tool', 'build.sh + keys/chanlun.jks',
    'aapt2→javac→d8→apksigner；证书 SHA-256 固定，可覆盖安装', '', 'v1.0', ['版本号 7.3 / code 65'])"""
    add = anchor + """
add('F-060', '改动即校验 + 影响面回溯（硬规则）', 'tool', 'rule', '功能清单 + tests/verify_tbl.py',
    '任何代码/参数改动后必须跑功能表校验；改动条目 related 所列功能必须一并回归；'
    '有一条 FAIL 不得升版本号；改动与结果写进 功能变更记录.jsonl（只追加）',
    'build.sh 闸门', 'v7.4',
    ['规则条目：改动即校验 已登记', '每条功能都登记了影响面', '影响面引用不悬空'])"""
    assert anchor in s, 'F-052 anchor missing'
    s = s.replace(anchor, add, 1)

if 'REL = {' not in s:
    rel = '''REL = {
    'F-002': ['F-003', 'F-004', 'F-005', 'F-006'],
    'F-003': ['F-004', 'F-005'],
    'F-006': ['F-008', 'F-009'],
    'F-007': ['F-010', 'F-016', 'F-017'],
    'F-008': ['F-010', 'F-011', 'F-012', 'F-031'],
    'F-009': ['F-011'],
    'F-010': ['F-011', 'F-012', 'F-031'],
    'F-014': ['F-015', 'F-017'],
    'F-016': ['F-017', 'F-018'],
    'F-017': ['F-014'],
    'F-018': ['F-016', 'F-017'],
    'F-030': ['F-031'],
    'F-031': ['F-010'],
    'F-040': ['F-008'],
    'F-050': ['F-051'],
    'F-051': ['F-060'],
}


def main():'''
    assert 'def main():' in s
    s = s.replace('def main():', rel, 1)

if "f['related']" not in s:
    s = s.replace("""    feats = []
    for f in F:""", """    feats = []
    for f in F:
        f['related'] = REL.get(f['id'], [])""", 1)

s = s.replace(
    "policy='只停用不删行；变更写 功能变更记录.jsonl；校验结果回写 last_check'),",
    "policy='只停用不删行；变更写 功能变更记录.jsonl；校验结果回写 last_check；改动后必须跑校验、related 一并回归，FAIL 不升版本'),", 1)

io.open(P, 'w', encoding='utf-8').write(s)
print('patched')
