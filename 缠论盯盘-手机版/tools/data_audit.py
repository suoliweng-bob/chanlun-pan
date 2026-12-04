# -*- coding: utf-8 -*-
"""数据层：逐股原始数据覆盖与质量清单（不做任何参数判断）。

对 cache/bars_nfq 每个文件输出：
  first/last  首末交易日
  bars        K 线根数
  max_gap     相邻交易日最大间隔(自然日)
  long_gaps   间隔>10 个自然日的次数（长期停牌线索）
  truncated   末根是否早于样本结束 120 天（退市/停牌截断线索）
  board       板块前缀（00/30/60/68）
  survivorship 源是否为现存快照（统一标记，供下游披露）
"""
import os
import json
import glob
from datetime import datetime

HERE = os.path.dirname(os.path.abspath(__file__))
# 样本结束日不再写死：写死的日期会让 truncated 判定在几十天后整片失真
# （8.34.6 之前就是硬编码 20261127）。缺省走独立交易日历，取不到才退回最近一根 K 线。
try:
    import trade_calendar as _cal
    SAMPLE_END = _cal.latest_trade_day(probe=False)["latest"]
except Exception:
    SAMPLE_END = 0
LONG_GAP_DAYS = 30          # 常规春节等假期约11天，>30 天才判为长期停牌


def ymd(s):
    return datetime.strptime(str(s), "%Y%m%d")


def audit(fp):
    rows = json.load(open(fp, encoding="utf-8"))
    dates = [int(r[0]) for r in rows]
    gaps = [(ymd(dates[i]) - ymd(dates[i - 1])).days for i in range(1, len(dates))]
    max_gap = max(gaps) if gaps else 0
    long_gaps = sum(1 for g in gaps if g > LONG_GAP_DAYS)
    code = os.path.basename(fp)[:-5]
    return dict(
        code=code,
        first=dates[0],
        last=dates[-1],
        bars=len(dates),
        max_gap=max_gap,
        long_gaps=long_gaps,
        truncated=int(SAMPLE_END - dates[-1] > 120),
        board=code[:2],
        survivorship="现存快照(源不含已退市股)",
    )


def main():
    global SAMPLE_END
    res = []
    for fp in sorted(glob.glob(os.path.join(HERE, "cache", "bars_nfq", "*.json"))):
        res.append(audit(fp))
    if not SAMPLE_END:
        # 日历不可用时退到「全库最后一根 K 线」，至少不会用过期日期判截断
        SAMPLE_END = max((r["last"] for r in res), default=0)
    out = os.path.join(HERE, "data_manifest.json")
    json.dump(dict(sample_end=SAMPLE_END, n=len(res), stocks=res),
              open(out, "w", encoding="utf-8"), ensure_ascii=False)
    trunc = [r for r in res if r["truncated"]]
    susp = [r for r in res if r["long_gaps"] > 0]
    print("共 %d 只 ｜ 提前截断 %d 只 ｜ 有长期停牌缺口 %d 只" % (len(res), len(trunc), len(susp)))
    print("截断清单(前10):", [(r["code"], r["last"]) for r in trunc[:10]])
    print("长期停牌缺口最长(前10):", sorted(
        [(r["code"], r["max_gap"]) for r in susp], key=lambda x: -x[1])[:10])
    print("已写出 data_manifest.json")


if __name__ == "__main__":
    main()
