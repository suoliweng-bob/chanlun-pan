# -*- coding: utf-8 -*-
"""生成/维护《功能清单.json》：全系统功能的唯一登记处。

用法：python3 tools/gen_features.py          # 首次生成（已有则只补缺失 ID，不改历史）
以后新增功能：往 FEATURES 里加一条，再跑一次；停用功能不要删行，把 status 改成 "off"。
"""
import io, json, os, sys, datetime

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.abspath(os.path.join(ROOT, '..', '功能清单.json'))

F = []


def add(fid, name, side, cat, code, spec, deps='', since='v1.0', checks=None, status='active', risk=''):
    F.append(dict(id=fid, name=name, side=side, cat=cat, code=code, spec=spec, deps=deps,
                  status=status, since=since, checks=checks or [], last_check={'date': '', 'result': ''},
                  risk=risk))


# ============ 手机端 ============
add('F-001', '行情刷新（手动 + 定时）', 'mobile', 'data',
    'Data.refresh / RefreshService / RefreshJob',
    '15 只池子批量取腾讯行情，写入 cache；深刷清 KCACHE 重取日线/30分/分时',
    '腾讯 qt.gtimg.cn', 'v1.0', ['主页 onResume 触发 rebuildPool / 指数重渲染'])
add('F-002', '日线中枢（6% zigzag）', 'mobile', 'algo',
    'Data.calcKline / zigzag / 中枢取最后4端点3段重叠',
    'ZD=各段低点最高，ZG=各段高点最低；ZG≤ZD 记笔延伸；补当日实时K线',
    '同花顺 d.10jqka 日线', 'v1.0', ['日线中枢：最后4端点3段重叠'])
add('F-003', '买卖点判定', 'mobile', 'algo',
    'Data.calcKline（buy/sell 字段）',
    '一买/二买/三买、三卖、顶背驰；卖点优先于买点展示', '日线+30分', 'v1.0',
    ['Data.selfWin 存在（个股自身胜率）'])
add('F-004', '目标位与短线失效', 'mobile', 'algo',
    'Data.target',
    '目标=ZG之上最近压力，无则 ZG+(ZG-ZD)；短线失效=30分ZD，未成型兜底 support[0]',
    '日线+30分', 'v1.0', ['目标位计算存在（压力/兜底）'])
add('F-005', '支撑压力两档三档', 'mobile', 'algo',
    'Data.calcKline（support/resist）',
    '支撑=下方底点降序2档，压力=上方顶点升序3档', '日线', 'v1.0', ['支撑压力计算存在'])
add('F-006', '结构档 t1（A/B/C）', 'mobile', 'algo',
    'Data.t1grade',
    'A=向上笔且价>MA5且 faildist≥3；C=非向上未站MA5 或 faildist<3；其余 B',
    '日线', 'v6.0', ['Detail 显示个股自身（同结构档）'])
add('F-007', '加分五项 + 可做度', 'mobile', 'algo',
    'Data.grade',
    '①5日主力净额0~1亿 ②纳指>1% ③量比>2.5 ④当日涨幅>6% ⑤板块翻红；≥3→A/T+3，2→B/T+2，1→C/T+1，0→C/不做',
    '新浪资金流/腾讯纳指/东财板块', 'v6.0', ['AutoCand 取资金与板块后再算加分'])
add('F-008', '四档胜率（查表）', 'mobile', 'algo',
    'Data.winRate / winrate.json',
    '结构档×加分×窗口四档；样本<200 回退只按加分', 'winrate.json', 'v6.9', ['列表有综合胜率独立行'])
add('F-009', '个股胜率（历史回溯 + 本地台账）', 'mobile', 'algo',
    'Data.selfWin + Samples',
    '两套口径同处一行：①历史回溯＝该票同结构档逐日回溯 T+1~T+4（步长2，≥20 次才显示）；'
    '②本地台账＝每日记结构档/加分/收盘并回填 T+1~T+4（同结构同加分 ≥10 条显示）', '同花顺日线 / Store.samples', 'v7.1',
    ['Data.selfWin 存在（个股自身胜率）', '个股胜率两套口径同处一行', 'Samples 台账键存在'],
    risk='两套口径不同（向前记 vs 向后看），同一行里标清来源与样本数')
add('F-010', '综合胜率五项修正 + ★分级', 'mobile', 'algo',
    'Data.adjWin',
    '基线+位置(贴ZD+3/破ZD-8/贴ZG-4)+换手+量比+主力+板块，按窗口衰减；≥42★高胜，<35偏低',
    '行内字段', 'v7.1', ['Data.adjWin 存在（五项修正）', 'adjWin 五项都在'])
add('F-011', '详情页读数（一句话读法+胜率四行）', 'mobile', 'ui',
    'DetailActivity',
    '结构/加分逐项/结论三行；格子-自身-综合三层胜率；修正明细', '', 'v6.4',
    ['详情页有综合胜率行', '详情页有 ★高胜 分级', '详情页有个股自身行'])
add('F-012', '列表页卡片与汇总结论', 'mobile', 'ui',
    'ListActivity.card / summary',
    '每卡：价/关键位/买点/综合胜率★/修正明细；顶部汇总"可做 N · 等回踩 N · 不做 N · 买点 N"',
    '', 'v6.4', ['列表有综合胜率独立行', '列表有 ★高胜 分级'])
add('F-013', '主页指数横排（五支：上证/深成/创业板/沪深300/中证2000）', 'mobile', 'ui',
    'StMainActivity.renderMarket',
    '上证/深成/创业板/沪深300/中证2000 点位+带符号涨跌幅，涨红跌绿；每行 3 格最多两行；'
    '8.39.9 起指数跟随 30 秒轻量档刷新（Data.tickIdx），不等全量刷新；清单唯一出处 Data.IDX',
    '腾讯指数 + 东财（中证2000）', 'v6.8',
    ['主页指数卡渲染函数存在', '指数清单单一出处（首页与指数页同源）', '指数五支齐全（沪深300 + 中证2000）',
     '指数跟随刷新（30 秒轻量档也刷指数）'])
add('F-014', '观察区（批次/状态/生命周期）', 'mobile', 'ui',
    'ScanPoolActivity + Store.scanHygiene',
    '按扫出时间分批；状态：已破ZD/站上ZG/等信号/旧信号；超 7 自然日自动归档、总量上限 30 条、'
    '归档写 scan_arch 留结局原料；进页面自动清理一次', '', 'v4.0',
    ['观察区识别自动行并标注', '观察区超期归档（>7 自然日）', '观察区总量上限 30 条',
     '观察区 onResume 自动清理', '归档留结局原料 scan_arch', '自动候选写完也清一次'])
add('F-015', '观察区一键加主池', 'mobile', 'ui',
    'ScanPoolActivity（TextView 按钮 + Toast）',
    '修复自绘按钮强转 Button 导致的闪退；加入后主页立即可见', '', 'v6.6', ['观察区加主池不崩'])
add('F-016', '全市场选票（四步扫描）', 'mobile', 'auto',
    'ScanActivity',
    '取样=全市场快照+预筛（与自动候选同口径）→日线结构过滤→30分共振→板块热度；同板块≤3', '东财+同花顺', 'v7.5',
    ['手动扫描走动态阈值'])
add('F-017', '收盘后自动候选', 'mobile', 'auto',
    'AutoCand',
    '15:05 后每日一次；全市场快照取样；破ZD/过热/顶背驰/加分<2 剔除；前20名补算30分共振；同板块≤2、上限10；写观察区带|auto',
    '新浪涨幅榜+同花顺+新浪资金+东财板块', 'v7.3',
    ['AutoCand 有当日去重日期键', 'AutoCand 收盘后 15:05 才跑', 'AutoCand 硬剔已破 ZD',
     'AutoCand 加分门槛走参数', 'AutoCand 同板块 ≤2', 'AutoCand 上限 10',
     'AutoCand 写入观察区带 |auto 标记', 'AutoCand 取资金与板块后再算加分',
     '主页 onResume 触发自动候选', '观察区识别自动行并标注'])
add('F-018', '条件建议（确认后生效）', 'mobile', 'param',
    'Opt（pending/accept/ignore/快照）',
    '按当日温度+近10日快照给偏强/中性/偏弱三档阈值；只提示，采用才写生效键；忽略当天不再提示',
    '市场快照缓存', 'v7.3',
    ['Opt 有 pending（待确认）', 'Opt accept 才写生效键', 'Opt ignore 只记流水不生效',
     'Opt 温度三档', 'Opt 保留近 10 日快照', '观察区有建议条与两个按钮', '自动候选也走动态阈值',
     '采用后回报新阈值', '观察区常显当前条件', '扫描页开扫前报当前条件'])
add('F-019', '自选池增删', 'mobile', 'ui',
    'MainActivity + Store.setPool',
    '搜索加/删；顺序即展示顺序；上限提示', '', 'v1.0', ['自选池写入不丢'])
add('F-020', '价格提醒', 'mobile', 'auto',
    'Alert',
    '上/下轨价格提醒，触发通知', '', 'v5.0', ['价格提醒键存在'], 'paused')
add('F-021', '后台自动刷新间隔', 'mobile', 'auto',
    'RefreshService / WorkManager',
    '设定间隔（默认 60s）后台取数刷新卡片与小部件', '', 'v1.0', ['自动间隔设置可读写'])
add('F-022', '桌面小部件', 'mobile', 'ui',
    'WidgetProvider',
    '桌面 2×2 卡片显示池内关键价与胜率', '', 'v1.0', ['小部件 Provider 已注册'], 'paused')
add('F-023', '开机自启', 'mobile', 'auto',
    'BootReceiver / AlarmReceiver',
    '开机恢复定时刷新与提醒', '', 'v1.0', ['BootReceiver 已注册'], 'paused')
add('F-025', '搜索（代码/名称）', 'mobile', 'ui',
    'Data.search + MainActivity 搜索框',
    '输代码或名称模糊匹配，命中后直接进详情；无网时退化为池内匹配', '', 'v1.0', ['搜索取数存在'])
add('F-027', '内置帮助页', 'mobile', 'ui',
    'HelpActivity + res/raw/help.txt',
    '字段释义、读法、纪律、口径说明；随版本更新帮助文本', '', 'v1.0', ['帮助文本已内置'])
add('F-028', '设置页（参数与开关）', 'mobile', 'ui',
    'MainActivity 设置区 + Store.setDbl',
    '刷新间隔、提醒开关；改动即写 Store 键（当前筛选条件在观察区/扫描页常显，见 F-018）', '', 'v1.0',
    ['自动间隔设置可读写'])
add('F-026', '板块归属与板块涨幅', 'mobile', 'data',
    'Data.boardOf + Store.boards',
    '东财 slist 取所属板块与板块涨跌幅，缓存 30 分钟', '东财 push2', 'v6.7', ['观察区显示板块行'])

# ============ 电脑端 ============
add('F-030', '面板卡片渲染', 'pc', 'ui', 'widget.ps1',
    '600×972 浮层，卡片：名称/价/涨幅/结构档/买点/关键位/目标/综合胜率/修正明细', 'panel_data.json',
    'v1.0', ['电脑端功能人工核对'], 'active', risk='改文案用 here-string，避免引号闭合报错')
add('F-031', '电脑版综合胜率 + ★', 'pc', 'algo/ui', 'fetch.py + widget.ps1',
    '五项修正与手机同口径；≥42 名称前★、行字亮金放大；<35 偏低灰', '', 'v7.2', ['电脑端功能人工核对'], 'active')
add('F-032', '浮层一句话读法', 'pc', 'ui', 'widget.ps1（hover 三行）',
    '结构/加分/结论三行 + 四档胜率原文', '', 'v6.x', ['电脑端功能人工核对'], 'active')
add('F-033', '说明窗口', 'pc', 'ui', 'help.ps1/.vbs, 说明.txt',
    '面板内可打开的使用说明与字段释义', '', 'v1.0', ['电脑端功能人工核对'], 'active')
add('F-034', '桌面图标与启停', 'pc', 'auto', '打开面板.vbs, 缠论盯盘.lnk',
    '桌面双击启动，不随开机自启；关闭走面板按钮/结束进程', '', 'v1.0', ['电脑端功能人工核对'], 'active')
add('F-035', '电脑端取数', 'pc', 'data', 'fetch.py',
    '自选池 10 只：腾讯行情+同花顺日线+新浪资金+东财板块，输出 panel_data.json', '同上', 'v1.0', ['电脑端功能人工核对'], 'active')
add('F-036', '电脑端自选池增删', 'pc', 'ui', 'widget.ps1 + watchlist.json',
    '面板内增删，落盘 watchlist.json', '', 'v1.0', ['电脑端功能人工核对'], 'active')
add('F-037', '电脑端自检脚本', 'pc', 'tool', 'check_syntax.ps1, _shot_win.ps1',
    '改完语法校验 + 重启 + 截图留证', '', 'v1.0', ['电脑端功能人工核对'], 'active')

add('F-053', '电脑版收盘后自动候选', 'pc', 'auto', 'autocand.py + widget.ps1 Ensure-Cand',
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

# ============ 服务端 ============
add('F-040', '每日胜率表重算（含三道质量门）', 'server', 'auto', 'tools/market_table.py + 定时任务 23:30',
    '全市场回溯生成样本→聚合 cells/byb/byg→winrate.json；1.9万样本约100秒；'
    '出表前过三道质量门：总样本下限、单格样本下限、与上一版偏差上限，任一不过则不出表', '新浪/同花顺/东财/腾讯',
    'v7.0', ['重算脚本存在且可运行', '质量门条件已写入任务'])
add('F-042', '定时任务集', 'server', 'auto', '豆包定时任务',
    '盘前预判/开盘段/上午段/午间复盘/午后段/收盘复盘/次日板块推荐/月度归档/早八点外盘', '', 'v1.0', [])

# ============ 工程 ============
add('F-051', '质量校验（算法复刻 + 表驱动断言）', 'tool', 'tool',
    'tests/test_all.py + tests/verify_tbl.py + 功能清单.json',
    '①算法复刻：18 项接口连通与算法对照（联网）；②表驱动：读表逐项跑断言、回写"最近校验"、生成 Markdown；有 FAIL 则构建失败',
    '', 'v7.4', ['自测 18 项全过', '功能表可解析且含全部必填字段', '功能表 ID 唯一'])
add('F-052', '构建链与签名', 'tool', 'tool', 'build.sh + keys/chanlun.jks',
    'aapt2→javac→d8→apksigner；证书 SHA-256 固定，可覆盖安装', '', 'v1.0', ['版本号与构建脚本一致'])
add('F-060', '改动即校验 + 影响面回溯（硬规则）', 'tool', 'rule', '功能清单 + tests/verify_tbl.py',

    '任何代码/参数改动后必须跑功能表校验；改动条目 related 所列功能必须一并回归；'
    '有一条 FAIL 不得升版本号；改动与结果写进 功能变更记录.jsonl（只追加）',
    'build.sh 闸门', 'v7.4',
    ['规则条目：改动即校验 已登记', '每条功能都登记了影响面', '影响面引用不悬空'])
add('F-064', '结局回收学习（第 3 层）', 'mobile', 'param', 'ScanLearn.java + Opt opt_bonus_min',
    '归档样本用日线回算 T+1 与 4 日最高，满 15 条统计命中率，反推加分门槛收紧或放宽，出建议后必须点「采用」才改参数',
    'ScanLearn.run / Opt.K_BONUS / AutoCand 加分门槛', 'v7.8',
    ['回收学习：T+1 回算存在', '回收学习：样本满 15 条才建议', '回收学习：建议人工确认才生效', '回收学习：观察区后台触发', '加分门槛默认 2 可改', 'AutoCand 加分门槛走参数'],
    'active', '命中率阈值 45%/55% 为保守初值；样本 15 条起，节假日样本会滞后')
add('F-061', '观察区单票轻量取数', 'mobile', 'perf', 'Data.quickOne + DetailActivity.autoCompute',
    '观察区/搜索里不在主池的票点「详细」当场取行情+日线结构，1~2 秒；失败再退回全量深算',
    'Data.quickOne / Store.setCache / DetailActivity.autoCompute', 'v7.6',
    ['单票轻量取数 quickOne 存在', '详情页先走轻量取数再退回全量'], 'active', '轻量口径不含30/60分与资金，与全量详情可能略有差异')

REL = {
    'F-002': ['F-003', 'F-004', 'F-005', 'F-006', 'F-007', 'F-008', 'F-009', 'F-010', 'F-011', 'F-012'],
    'F-003': ['F-004', 'F-011', 'F-012'],
    'F-004': ['F-011', 'F-012'],
    'F-005': ['F-011', 'F-012'],
    'F-006': ['F-007', 'F-008', 'F-009', 'F-010', 'F-011', 'F-012'],
    'F-007': ['F-008', 'F-010', 'F-016', 'F-017', 'F-064'],
    'F-008': ['F-010', 'F-011', 'F-012'],
    'F-009': ['F-011'],
    'F-010': ['F-011', 'F-012', 'F-031'],
    'F-011': ['F-014', 'F-015'],
    'F-012': ['F-014'],
    'F-014': ['F-061'],
    'F-016': ['F-017', 'F-018'],
    'F-017': ['F-014'],
    'F-018': ['F-014'],
    'F-030': ['F-031', 'F-053', 'F-054'],
    'F-031': ['F-010'],
    'F-053': ['F-031', 'F-035'],
    'F-054': ['F-040'],
    'F-040': ['F-042'],
    'F-050': ['F-051'],
    'F-051': ['F-060'],
}

MERGE_INTO = {
    'F-024': 'F-009', 'F-041': 'F-040', 'F-050': 'F-051', 'F-062': 'F-018', 'F-063': 'F-014',
}


def main():
    today = datetime.date.today().isoformat()
    old = None
    if os.path.exists(OUT):
        old = json.load(io.open(OUT, encoding='utf-8'))
    old_map = {}
    if old:
        for f in old.get('features', []):
            old_map[f['id']] = f

    feats = []
    for f in F:
        f['related'] = REL.get(f['id'], [])
        o = old_map.get(f['id'])
        if o:
            f['last_check'] = o.get('last_check', f['last_check'])
            f['since'] = o.get('since', f['since'])
            if o.get('status') == 'off':
                f['status'] = 'off'
            elif o.get('status') == 'paused' and f['status'] == 'active':
                f['status'] = 'paused'
        feats.append(f)

    for k, o in old_map.items():
        if k not in [x['id'] for x in F]:
            if o.get('side') == 'phone':
                o['side'] = 'mobile'
            if k in MERGE_INTO:
                o['status'] = 'off'
                o['merged_to'] = MERGE_INTO[k]
                if '已并入' not in o.get('spec', ''):
                    o['spec'] = o.get('spec', '') + '；已并入 ' + MERGE_INTO[k]
                o['related'] = []
                o['checks'] = []
            else:
                o['status'] = o.get('status', 'off')
            feats.append(o)

    tbl = dict(meta=dict(table='功能清单', version='1.0', updated=today,
                         policy='只停用不删行；合并条目留 off 行并写 merged_to；变更写 功能变更记录.jsonl；'
                                '校验结果回写 last_check；改动后必须跑校验、related 一并回归，FAIL 不升版本'),
               features=feats)
    io.open(OUT, 'w', encoding='utf-8').write(json.dumps(tbl, ensure_ascii=False, indent=1))
    print('写出 %s：%d 条功能' % (OUT, len(feats)))


if __name__ == '__main__':
    main()
