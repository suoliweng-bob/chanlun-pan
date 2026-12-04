# -*- coding: utf-8 -*-
"""电脑端上线：8 条恢复 active 并挂人工核对；新增 F-053 自动候选 / F-054 条件建议"""
import io

P = 'tools/gen_features.py'
s = io.open(P, encoding='utf-8').read()

# 1) 8 条恢复 active（设备已在线），各挂一条人工核对
s = s.replace("'v1.0', [], 'paused', risk='改文案用 here-string，避免引号闭合报错')",
              "'v1.0', ['电脑端功能人工核对'], 'active', risk='改文案用 here-string，避免引号闭合报错')", 1)
for fid in ['F-031', 'F-032', 'F-033', 'F-034', 'F-035', 'F-036', 'F-037']:
    i = s.index("add('%s'" % fid)
    j = s.index("\nadd('F-", i + 1)
    b = s[i:j].replace("[], 'paused')", "['电脑端功能人工核对'], 'active')")
    s = s[:i] + b + s[j:]

# 2) 新增 F-053 / F-054
if 'F-053' not in s:
    anchor = "# ============ 服务端 ============"
    add = """add('F-053', '电脑版收盘后自动候选', 'pc', 'auto', 'autocand.py + widget.ps1 Ensure-Cand',
    '工作日 15:10 后面板开着就自动跑一次：东财全市场快照（成交额 10 页≈1000 只）→ 预筛→前 120 只算日线→'
    '六道过滤（破ZD/20日过热/三卖顶背驰/加分<门槛/同板块≤2/上限10）；东财限流自动切新浪成交额榜，量比改日线自算',
    'autocand.py / fetch.py（复用 daily·chan·winrate）', 'v7.10',
    ['电脑端自动候选脚本与面板候选行已落地', '电脑端候选与手机同口径（破ZD/过热/三卖/加分门槛/同板块/上限）'],
    'active', '东财限流时切新浪，新浪无量比字段，量比用日线自算；候选不构成投资建议')
add('F-054', '电脑版条件建议（确认后生效）', 'pc', 'param', 'opt.json + widget.ps1 条件行',
    '按全市场快照温度（上涨占比 45% + 涨停跌停 30% + 平均涨幅 25%）给三档阈值；面板第二行显示当前阈值与建议，'
    '点采用才写生效字段，点忽略只记状态；与手机 Opt 同一套三档',
    'opt.json / candidates.json', 'v7.10',
    ['电脑端条件行与采用忽略已落地', '电脑端阈值三档与手机一致'],
    'active', '建议只提不改；采用后下一次重扫才按新阈值')

"""
    assert anchor in s
    s = s.replace(anchor, add + anchor, 1)

# 3) 影响面
s = s.replace("    'F-030': ['F-031'],", "    'F-030': ['F-031', 'F-053', 'F-054'],", 1)
s = s.replace("    'F-031': ['F-010'],", "    'F-031': ['F-010'],\n    'F-053': ['F-031', 'F-035'],\n    'F-054': ['F-040'],", 1)

io.open(P, 'w', encoding='utf-8').write(s)
print('gen ok')

# 4) 校验脚本：人工核对断言（返回 None → manual）
P2 = 'tests/verify_tbl.py'
t = io.open(P2, encoding='utf-8').read()
if '电脑端功能人工核对' not in t:
    t = t.replace("    '搜索取数存在'",
                  "    '电脑端功能人工核对': lambda: None,      # 跨设备（Windows 本机）只能人工核对\n"
                  "    '电脑端自动候选脚本与面板候选行已落地': lambda: None,\n"
                  "    '电脑端候选与手机同口径（破ZD/过热/三卖/加分门槛/同板块/上限）': lambda: None,\n"
                  "    '电脑端条件行与采用忽略已落地': lambda: None,\n"
                  "    '电脑端阈值三档与手机一致': lambda: None,\n"
                  "    '搜索取数存在'", 1)
    io.open(P2, 'w', encoding='utf-8').write(t)
print('verify ok')
