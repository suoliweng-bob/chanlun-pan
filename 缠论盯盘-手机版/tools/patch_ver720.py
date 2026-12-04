# -*- coding: utf-8 -*-
"""补齐 7.20 条目：文件改动理由 + 7 个 pending 关联项结论。只改这一条记录。"""
import json, io

P = '/home/user/Doubao/chats/38454381042666754/版本日志.jsonl'
rows = [json.loads(l) for l in io.open(P, encoding='utf-8') if l.strip()]
idx = [i for i, r in enumerate(rows) if str(r.get('ver')) == '7.20'][-1]
r = rows[idx]

WHY = {
    'pc:fetch.py': '换不复权新表常量（WR/WRN/WRB/WS/WEXP/OWR/OEXP/VPWR/VPN/VPEX、TBLVER、base 478/base30 415）；加分规则加"五项全中→3 分 + heat 标记"；输出字典加 heat；PANELVER 1.0→7.20',
    'pc:widget.ps1': '新增过热提示行（8.5pt 红字）；加分显示 /5 改 /4（四处）',
    '缠论盯盘-手机版/build.sh': '--version-code 81→82、--version-name 7.19→7.20',
    '缠论盯盘-手机版/src/com/doubao/chanlun/Data.java': 'sync_wr.py 换整张不复权表（含 VPWR/VPN/VPEX、TBL_VER=20261127-nfq2547595、BASE_OV 478/BASE_30 415/BASE_DAY 20261016）；grade() 加"五项全中→3 分 + heat=1"；Row 增 heat 字段；序列化输出 heat；新增 heatTxt()；清掉重复的 WR 注释行',
    '缠论盯盘-手机版/src/com/doubao/chanlun/DetailActivity.java': '持有期行下方插入过热红色提示（Data.heatTxt）',
    '缠论盯盘-手机版/src/com/doubao/chanlun/ListActivity.java': '加分显示 /5→/4；heat 命中追加"· 过热不追"',
    '缠论盯盘-手机版/tests/verify_tbl.py': 'F-070 断言改为与 nfq_samples.npz 的样本数比对（原比对 samples.jsonl，旧前复权样本库已停用）',
    '缠论盯盘-手机版/tools/reg_features.py': '同上断言实现同步',
    '缠论盯盘-手机版/tools/reg_features2.py': 'F-070 的 code/spec 文本改为 mkt_nfq.py + nfq_samples.npz 口径',
}
for f in r['files']:
    if f['p'] in WHY:
        f['why'] = WHY[f['p']]
    elif f.get('new') and f['p'].endswith('mkt_nfq.py'):
        f['why'] = '新纳入：不复权版胜率表重算脚本（替代 market_table.py 前复权口径，154 秒全量出表）'

CONC = {
    'F-014': ('changed', '观察区卡片展示的"建议持有期"胜率随新表数值变化（同档胜率普遍下调 0.2~2.5pp），逻辑与按钮行为未改；仍在观察区点"详细"会被加池的问题沿用上轮结论，本轮未动'),
    'F-015': ('no-change', '一键加主池的按钮与流程未改，仅卡片文案里的 /5 改 /4'),
    'F-016': ('changed', '全市场选票的排序与星级基于 WEXP/OWEXP 新值（A|4、B|4 格子期望下调最多），选出的名单会变化；四步扫描流程本身未改'),
    'F-017': ('changed', '收盘后自动候选沿用同一套表与加分规则，五项全中的票由 4 分档降为 3 分档并带 heat 标记'),
    'F-040': ('changed', '本版即本轮重算主体：23:30 任务改跑 mkt_nfq.py（不复权 + 除权连续化 + 增量 zigzag），窗口随主力资金缓存 2024-08-05 起，六道门全过；旧 market_table.py 保留不再作为出表口径'),
    'F-064': ('changed', 'opt_bonus_min 判定的加分分布因"五项全中→3 分"整体下移一档，回收学习的样本分组口径随之变化'),
    'F-070': ('changed', '出表脚本由 market_table.py（前复权、samples.jsonl）换成 mkt_nfq.py（不复权、nfq_samples.npz），样本 849,056→2,547,595、股票 2,106→5,189；断言实现同步改'),
}
for it in r['impact']:
    if it['id'] in CONC:
        it['r'], it['why'] = CONC[it['id']]

r['note'] = ('不复权重算 + 过热档处理。新表 20261127-nfq2547595：样本 2,547,595 / 5,189 只 / 2024-08-05~2026-11-20，'
             '六道门全过；五项全中（n=2,173，次日 35.9%、净 −1.87%）由 4 分改记 3 分并双端提示。')
io.open(P, 'w', encoding='utf-8').write(
    '\n'.join(json.dumps(x, ensure_ascii=False) for x in rows) + '\n')
print('patched ver 7.20: files', len(r['files']), 'impact', len(r['impact']),
      'pending', sum(1 for i in r['impact'] if i['r'] == 'pending'))
