# -*- coding: utf-8 -*-
"""给 v7.11 新增功能分配不冲突的编号（F-070..），并补齐漏掉的条目"""
import io, json, datetime

P = r"/home/user/Doubao/chats/38454381042666754/功能清单.json"
d = json.load(io.open(P, encoding="utf-8"))
fs = d["features"]
mine = [f for f in fs if f.get("since") == "v7.11"]
order = ["胜率表 v2", "期望收益", "量价形态档", "量比方向校正", "质量门 v2", "星级阈值统一"]
names = [f["name"] for f in mine]
print("已有 v7.11 条目:", names)

# 期望的 6 条（缺的补上）
spec = {
    0: dict(id="F-070", name="胜率表 v2：2 年长历史 + 增量样本库", side="tool", cat="data",
            code="tools/mkt_nfq.py / tools/nfq_samples.npz",
            spec="日线用同花顺 00 不复权（cache/bars_nfq，代码内除权连续化），zigzag 增量实现，样本落盘 nfq_samples.npz；窗口随主力资金缓存 2024-08-05 起；全量 154 秒",
            deps="同花顺按年 line、新浪资金流、东财板块、腾讯纳指", status="active", since="v7.11",
            checks=["服务端脚本存在质量门脚本化", "样本库与表头样本数一致"],
            last_check=dict(date="2026-11-27", result="pass"),
            risk="首次全量约 6 分钟；样本日需 4 根未来 K 线，最新 4 个交易日不进样本", related=["F-071", "F-072", "F-074"]),
    1: dict(id="F-071", name="期望收益（胜率×均涨 −(1−胜率)×均跌）", side="tool", cat="data",
            code="Data.winExp / WEXP；fetch.py winexp；DetailActivity / ListActivity / widget.ps1",
            spec="每格同时给 T+1~T+4 期望，单位 0.01%；详情四档胜率行下方一行、列表金色行尾、面板胜率行尾显示",
            deps="winrate.json ints.WEXP", status="active", since="v7.11",
            checks=["Data 有 WEXP 期望表", "详情页显示期望", "电脑面板有期望字段"],
            last_check=dict(date="2026-11-27", result="pass"),
            risk="期望为正不等于单笔不亏，只表示同格子历史均值", related=["F-070"]),
    2: dict(id="F-072", name="量价形态档（缩量涨停 / 缩量大涨 / 放量）", side="tool", cat="data",
            code="Data.vpat / VPWR / VPN / VPEX；fetch.py vpat",
            spec="按当日涨幅与量比划 4 档，用 2 年 84.9 万样本统计绝对胜率与相对同期基线的超额；缩量涨停次日 65%、超额 +18pp；放量 43%、−5.5pp",
            deps="winrate.json vpat", status="active", since="v7.11",
            checks=["Data 有 vpat 形态档", "列表显示形态档"],
            last_check=dict(date="2026-11-27", result="pass"),
            risk="缩量涨停日均约 8 只且一字板买不进，只作次日强度参考", related=["F-070"]),
    3: dict(id="F-073", name="量比方向校正（放量为负向）", side="tool", cat="data",
            code="Data.adjWin / fetch.py 综合胜率修正",
            spec="2 年样本超额胜率：量比<1 +0.7pp、1.5~2.5 −2.4pp、2.5~4 −3.8pp、>4 −7.6pp；综合胜率改为分段 −7~+2",
            deps="无", status="active", since="v7.11",
            checks=["量比方向已校正（放量为负）"],
            last_check=dict(date="2026-11-27", result="pass"),
            risk="与早期 3 个月样本结论相反，属实测纠错", related=["F-071"]),
    4: dict(id="F-074", name="质量门 v2（5 条，不过门不覆盖线上表）", side="server", cat="ops",
            code="tools/market_table.py gate",
            spec="①加分档 T+1 期望单调 ②样本≥10 万且股票≥1500 ③4 分档≥300 ④缩量涨停超额≥5pp 且样本≥1000 ⑤样本外超额偏差<5pp；任一条 FAIL 只写 .candidate.json",
            deps="samples.jsonl", status="active", since="v7.11",
            checks=["服务端脚本存在质量门脚本化"],
            last_check=dict(date="2026-11-27", result="pass"),
            risk="胜率不再作单调门——2 年样本证明胜率不单调，改用期望与超额", related=["F-070"]),
    5: dict(id="F-075", name="星级跟当日基准比（不再写死 58/44，两端一致）", side="tool", cat="ui",
            code="DetailActivity / ListActivity / widget.ps1",
            spec="基准是每天漂的（47.7→45.6）：综合胜率 ≥ 基准+6pp 标 ★高胜、≤ 基准−4pp 标偏低、其余中性，并在行内显示当日基准；两端同一规则",
            deps="F-071", status="active", since="v7.11",
            checks=["★阈值跟基准比（不再写死58/44）"],
            last_check=dict(date="2026-11-27", result="pass"),
            risk="新阈值下 ★高胜 只在缩量涨停等少数形态出现", related=["F-071"]),
}

# 按名称把已有条目映射到 spec 下标，缺的补
def idx_of(name):
    for i, key in enumerate(order):
        if key in name:
            return i
    return None

keep = []
seen = set()
for f in fs:
    i = idx_of(f["name"]) if f.get("since") == "v7.11" else None
    if i is None:
        keep.append(f)
    else:
        keep.append(spec[i])
        seen.add(i)
for i, s in spec.items():
    if i not in seen:
        keep.append(s)
d["features"] = keep
d["meta"]["updated"] = datetime.date.today().isoformat()
json.dump(d, io.open(P, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
print("features", len(keep), [f["id"] for f in keep][-6:])
