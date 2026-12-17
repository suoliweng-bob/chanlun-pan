# -*- coding: utf-8 -*-
"""探索性离线扫描：缺口未补 + 超跌反转（震荡·高波环境观察口径）。

【边界 / 纪律】
- 本脚本为离线形态探索，尚未做 T+N edge 回测；产物不进 pipeline、不进 manifest/CDN 分发。
- 仅做形态观察陈列，不进首选名单、不出买卖点、不承诺收益；取不到字段留 —，不补 0、不编造。
- 口径依据本地缓存 bars_nfq，不新增联网源。

形态定义（保守阈值，未回测，待样本复核）：
  A 缺口未补：D0 最低价 > D-1 最高价（向上跳空缺口未回补），缺口 0.3%~6%；
              不追新高（收盘 < 近20日最高 ×0.985）；当日涨幅 <7%；不破口缩量。
  B 超跌反转：近20日回撤 ≤ -15%；D0 收阳或长下影止跌；贴/在 MA5 下方；温和放量；
              剔除前一日连续大跌（接飞刀）。
"""
import json, os, re, glob

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
CACHE = os.path.join(HERE, "cache")

CFG = {
    "min_bars": 60,
    "min_amt_yi": 0.5,   # 20 日均额下限（亿）
    "gap_min": 0.3,      # 缺口幅度下限 %
    "gap_max": 6.0,      # 缺口幅度上限 %
    "ch_max": 7.0,       # 当日涨幅上限 %（不追涨）
    "new_high_k": 0.985, # 不追新高：收盘 < 20 日最高 ×k
    "dd20_max": -15.0,   # 超跌：距 20 日最高回撤 ≤ 该值 %
    "ma5_above": 1.02,   # 不追趋势：收盘 ≤ MA5 ×k
}

def load_json(path, default):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return default

names = load_json(os.path.join(CACHE, "names.json"), {})
board = load_json(os.path.join(CACHE, "board.json"), {})
flow = load_json(os.path.join(CACHE, "flow.json"), {})

def is_st(name):
    return bool(re.search(r"ST|退", name or ""))

def analyze(code, bars):
    if len(bars) < CFG["min_bars"]:
        return None
    # 行: [date, open, high, low, close, volume]
    try:
        o0, h0, l0, c0, v0 = bars[-1][1], bars[-1][2], bars[-1][3], bars[-1][4], bars[-1][5]
        o1, h1, l1, c1, v1 = bars[-2][1], bars[-2][2], bars[-2][3], bars[-2][4], bars[-2][5]
    except Exception:
        return None
    if min(c0, c1, h0, h1, l0, l1) <= 0:
        return None
    closes = [b[4] for b in bars]
    ma5 = sum(closes[-5:]) / 5
    high20 = max(b[2] for b in bars[-20:])
    amt20 = sum((b[2] + b[4]) / 2 * b[5] for b in bars[-20:]) / 20 / 1e8  # 粗估额（亿）
    if amt20 < CFG["min_amt_yi"]:
        return None
    ch0 = (c0 / c1 - 1) * 100
    dd20 = (c0 / high20 - 1) * 100
    ma5d = (c0 / ma5 - 1) * 100
    v5avg = sum(b[5] for b in bars[-6:-1]) / 5
    vr = v0 / v5avg if v5avg > 0 else 0
    # 前一日是否连续大跌
    ch1 = (c1 / closes[-3] - 1) * 100 if len(closes) >= 3 and closes[-3] > 0 else 0
    body = c0 - o0
    lower_shadow = min(o0, c0) - l0
    yang = c0 > o0  # 收阳确认
    base = dict(code=code, name=names.get(code, code), bname=board.get(code, ""),
                ch0=round(ch0, 2), dd20=round(dd20, 1), ma5d=round(ma5d, 1),
                vr=round(vr, 2), amt20=round(amt20, 2), date=bars[-1][0],
                sig="收阳" if yang else "长下影试探")

    # A 缺口未补
    gap = (l0 / h1 - 1) * 100 if h1 > 0 else 0
    if (l0 > h1 and CFG["gap_min"] <= gap <= CFG["gap_max"]
            and c0 < high20 * CFG["new_high_k"] and ch0 < CFG["ch_max"]
            and v0 >= v1 * 0.8 and c0 >= h1):
        base["gap"] = round(gap, 2)
        # 偏强标记：已在 MA5 上方较多或当日涨幅偏热
        base["flag"] = "偏强" if (ma5d > 8 or ch0 > 5) else "中性"
        return base, "gap"

    # B 超跌反转：仅保留收阳确认；长下影试探单列，不进主观察
    if (dd20 <= CFG["dd20_max"] and yang
            and c0 <= ma5 * CFG["ma5_above"] and v0 >= v5avg * 1.1 and ch1 > -9.0):
        return base, "rebound"
    return None

def main():
    gap, reb = [], []
    for p in glob.glob(os.path.join(CACHE, "bars_nfq", "*.json")):
        code = os.path.splitext(os.path.basename(p))[0]
        bars = load_json(p, [])
        if not isinstance(bars, list) or len(bars) < CFG["min_bars"]:
            continue
        if is_st(names.get(code, "")):
            continue
        r = analyze(code, bars)
        if not r:
            continue
        rec, kind = r
        (gap if kind == "gap" else reb).append(rec)
    gap.sort(key=lambda x: (-abs(x["gap"] - 2.0), -x["vr"]))
    reb.sort(key=lambda x: (x["dd20"], -x["vr"]))
    out = dict(date=bars[-1][0] if bars else None,
               note="探索性离线形态，未回测 edge；仅观察陈列，非买卖建议",
               gap=gap[:15], rebound=reb[:15])
    print(json.dumps(out, ensure_ascii=False, indent=2))
    print(f"\n[汇总] 缺口未补 {len(gap)} 只；超跌反转 {len(reb)} 只（样本日 {out['date']}）", file=__import__("sys").stderr)

if __name__ == "__main__":
    main()
