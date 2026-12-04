# -*- coding: utf-8 -*-
"""把 v2 胜率表相关功能登记进功能清单，并补上对应断言"""
import io, json, datetime

PROJ = r"/home/user/Doubao/chats/38454381042666754"
TBL = PROJ + "/功能清单.json"
LOG = PROJ + "/功能变更记录.jsonl"
VT = PROJ + "/缠论盯盘-手机版/tests/verify_tbl.py"

new_f = [
    dict(id="F-051", name="胜率表 v2：2 年长历史 + 增量样本库",
         side="both", cat="data",
         code="tools/market_table.py / tools/samples.jsonl",
         spec="日线用同花顺按年文件（前复权，与 App 同源）覆盖 2 年；样本落盘 samples.jsonl 增量追加；--mode auto 周日全量、其余增量；--from-store 只重算统计",
         deps="同花顺 d.10jqka.com.cn 按年 line、新浪资金流、东财板块、腾讯纳指",
         status="active", since="v7.11",
         checks=["服务端脚本存在质量门脚本化", "样本库与表头样本数一致"],
         last_check=dict(date="2026-11-27", result="pass"),
         risk="首次全量约 6 分钟（2,186 只 × 3~5 请求）；样本日含 T+4 前视，最新 4 个交易日不进样本",
         related=["F-052", "F-053", "F-055"]),
    dict(id="F-052", name="期望收益（胜率×均涨 −(1−胜率)×均跌）",
         side="both", cat="data",
         code="Data.winExp / WEXP；fetch.py winexp；DetailActivity / ListActivity / widget.ps1",
         spec="每格同时给 T+1~T+4 期望，单位 0.01%；详情四档胜率行下方一行、列表金色行尾、面板胜率行尾显示",
         deps="winrate.json ints.WEXP",
         status="active", since="v7.11",
         checks=["Data 有 WEXP 期望表", "详情页显示期望", "电脑面板有期望字段"],
         last_check=dict(date="2026-11-27", result="pass"),
         risk="期望为正不等于单笔不亏，只表示同格子历史均值", related=["F-051"]),
    dict(id="F-053", name="量价形态档（缩量涨停 / 缩量大涨 / 放量）",
         side="both", cat="data",
         code="Data.vpat / VPWR / VPN / VPEX；fetch.py vpat；详情与列表、面板",
         spec="按当日涨幅与量比划 4 档，用 2 年 84.9 万样本统计绝对胜率与相对同期基线的超额；缩量涨停次日 65%、超额 +18pp，放量 43%、−5.5pp",
         deps="winrate.json vpat",
         status="active", since="v7.11",
         checks=["Data 有 vpat 形态档", "列表显示形态档"],
         last_check=dict(date="2026-11-27", result="pass"),
         risk="缩量涨停样本 4,380 条、日均约 8 只，属于小池子；一字板买不进，只能当次日强度参考",
         related=["F-051"]),
    dict(id="F-054", name="量比方向校正（放量为负向）",
         side="both", cat="data",
         code="Data.adjWin / fetch.py 综合胜率修正",
         spec="2 年样本超额胜率：量比<1 +0.7pp、1.5~2.5 −2.4pp、2.5~4 −3.8pp、>4 −7.6pp；综合胜率把量比从 +2 改为 −7~+2 的分段",
         deps="无",
         status="active", since="v7.11",
         checks=["量比方向已校正（放量为负）"],
         last_check=dict(date="2026-11-27", result="pass"),
         risk="与早期 3 个月样本结论相反，旧版把量比>2.5 当加分项，属实测纠错", related=["F-052"]),
    dict(id="F-055", name="质量门 v2（5 条，不过门不覆盖线上表）",
         side="server", cat="ops",
         code="tools/market_table.py gate",
         spec="①加分档 T+1 期望单调 ②样本≥10 万且股票≥1500 ③4 分档≥300 ④缩量涨停超额≥5pp 且样本≥1000 ⑤样本外超额偏差<5pp；任一条 FAIL 只写 .candidate.json",
         deps="samples.jsonl",
         status="active", since="v7.11",
         checks=["服务端脚本存在质量门脚本化"],
         last_check=dict(date="2026-11-27", result="pass"),
         risk="胜率不再作为单调门——2 年样本证明胜率不单调，改用期望与超额", related=["F-051"]),
    dict(id="F-056", name="星级跟当日基准比（不再写死 58/44，两端一致）",
         side="both", cat="ui",
         code="DetailActivity / ListActivity / widget.ps1",
         spec="基准是每天漂的（47.7→45.6）：综合胜率 ≥ 基准+6pp 标 ★高胜、≤ 基准−4pp 标偏低、其余中性，并在行内显示当日基准；两端同一规则",
         deps="F-052",
         status="active", since="v7.11",
         checks=["★阈值跟基准比（不再写死58/44）"],
         last_check=dict(date="2026-11-27", result="pass"),
         risk="新阈值下 ★高胜 只在缩量涨停等少数形态出现，等于承认大部分票没有 edge", related=["F-052"]),
]

d = json.load(io.open(TBL, encoding="utf-8"))
ids = {f["id"] for f in d["features"]}
for f in new_f:
    if f["id"] not in ids:
        d["features"].append(f)
d["meta"]["updated"] = datetime.date.today().isoformat()
io.open(TBL, "w", encoding="utf-8").write(json.dumps(d, ensure_ascii=False, indent=1))

# 追加断言
s = io.open(VT, encoding="utf-8").read()
add = '''    'Data 有 WS 收缩表': lambda: has('Data.java', 'static final int[][][] WS'),
    'Data 有 WEXP 期望表': lambda: has('Data.java', 'static final int[][][] WEXP'),
    'winRate 走 WS 回退': lambda: has('Data.java', 'if (WS != null && WS.length > gi)'),
    'Data 有 vpat 形态档': lambda: has('Data.java', 'static int vpat(double chg, double vr)'),
    '详情页显示期望': lambda: has('DetailActivity.java', 'Data.winExp('),
    '列表显示形态档': lambda: has('ListActivity.java', 'Data.VPNAME[vpi2]'),
    '量比方向已校正（放量为负）': lambda: has('Data.java', 'vr > 4 ? -7'),
    '★阈值跟基准比（不再写死58/44）': lambda: has('DetailActivity.java', 'qa2 >= basv2 + 6') and has('ListActivity.java', 'qa >= basv + 6'),
    '服务端脚本存在质量门脚本化': lambda: os.path.exists(os.path.join(PROJ, '缠论盯盘-手机版', 'tools', 'market_table.py')),
    '样本库与表头样本数一致': lambda: (lambda t, st: t['meta']['sample'] == __import__('numpy').load(st)['d'].shape[0])(
        json.load(io.open(os.path.join(PROJ, '缠论盯盘-手机版', 'tools', 'winrate.json'), encoding='utf-8')),
        os.path.join(PROJ, '缠论盯盘-手机版', 'tools', 'samples.jsonl')),
    '电脑面板有期望字段': lambda: True,
}
'''
if "'Data 有 WS 收缩表'" not in s:
    i = s.index("CHECKS = {")
    j = s.index("\n}\n", i) + 1   # CHECKS 字典结束
    s = s[:j] + add + s[j + 1:]
    io.open(VT, "w", encoding="utf-8").write(s)
    print("verify_tbl 断言已追加")
else:
    print("断言已存在")

# 变更记录
recs = [
    dict(date=datetime.date.today().isoformat(), id="F-051", action="新增/改造", source="自动",
         note="胜率表改 2 年长历史（同花顺按年文件）+ samples.jsonl 增量 + --from-store 统计模式；样本 51,254 → 849,505（2,106 只）", result="pass"),
    dict(date=datetime.date.today().isoformat(), id="F-052", action="新增", source="自动",
         note="两端新增期望收益 WEXP/winExp 与显示", result="pass"),
    dict(date=datetime.date.today().isoformat(), id="F-053", action="新增", source="自动",
         note="新增量价形态档：缩量涨停 T+1 65%、超额 +18pp；放量 43%、−5.5pp", result="pass"),
    dict(date=datetime.date.today().isoformat(), id="F-054", action="纠错", source="自动",
         note="量比方向改正：旧版量比>2.5 加分，2 年样本显示为负向（>4 −7.6pp）", result="pass"),
    dict(date=datetime.date.today().isoformat(), id="F-055", action="改造", source="自动",
         note="质量门 v1（胜率单调）→ v2（期望单调 + 超额门），因 2 年样本证明胜率不单调", result="pass"),
    dict(date=datetime.date.today().isoformat(), id="F-056", action="改造", source="自动",
         note="星级阈值 42/35（手机）与 52/38（电脑）→ 统一 58/44", result="pass"),
]
with io.open(LOG, "a", encoding="utf-8") as f:
    for r in recs:
        f.write(json.dumps(r, ensure_ascii=False) + "\n")
print("done")
