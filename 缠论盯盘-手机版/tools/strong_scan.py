# -*- coding: utf-8 -*-
"""强势观察榜扫描器（断板承接 / 高标回踩 / 首阴回调族）。

定位：在现有反追高、净期望稳健名单之外，并列的一套进攻型**观察**口径。
两张榜物理隔离，不混入现有 pick 首选；端上只读陈列，不出买卖点、不承诺收益。

口径由来（依据 strong_backtest.py 对 nfq_samples 2021–2026 事件样本的实测，
非经验拍脑袋）：历史有正 edge 且日级 t 显著的集中在「断板温和承接」「高标回踩」
「首阴回调」，而当日追涨停 / 放量追强在 T+1 口径为负或不显著，故本扫描器
**不**追当日涨停，只取上一阶段走强后回踩 / 断板 / 首阴的票。

达标族（三年 24/25/26 分年均为正、优先入选）：
  · 1 板温和承接：昨首板、今日未封板，涨 0~3% 或跌 -2~0%；
  · ≥3 板高标断板 / 回踩：prev_lu≥3、今日未封板、回调 -6%~+6%；
  · 首阴回调：连板≥2 后首根大跌 ≤-4%，≥4 板与跌 4~9% 档优先，跌超 9% 降权。
分年偏弱的 2/3 板承接、首阴跌超 9% 档暂不纳入主榜（留档，待更多样本复核）。

数据口径（全部复用产线本地缓存，不新增联网源、不在线拉取）：
  · 日线 cache/bars_nfq/<code>.json：[date, open, high, low, close, volume]
  · 资金 cache/flow/<code>.json：{yyyymmdd: 主力净额(元)}
  · 名称 cache/names.json：{code: name}；板块 cache/board.json：{code: 板块}

取不到数据留 —，不补 0、不编造。
用法：python3 strong_scan.py            # 离线读本地缓存，写出 pullback.json / shouyin.json
      python3 strong_scan.py --json -   # 额外打印摘要到 stdout
"""
import json, os, sys, time, re
from concurrent.futures import ThreadPoolExecutor

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
ASSETS = os.path.join(ROOT, "assets")
CACHE = os.path.join(HERE, "cache")

# ---------------- 阈值（保守档，对齐回测达标分组） ----------------
CFG = {
    "min_bars": 60,        # 少于 60 根日线视为次新/数据不足，剔除
    "min_amt": 0.5,        # 20 日均额下限（亿），流动性不足剔除
    "top_n": 10,           # 每榜条数上限
    "pb_ch_lo": -6.0,      # 高标断板/回踩 涨幅下限（%）
    "pb_ch_hi": 6.0,       # 高标断板/回踩 涨幅上限（%）
    "pb1_ch_lo": -2.0,     # 1 板温和承接 涨幅下限
    "pb1_ch_hi": 3.0,      # 1 板温和承接 涨幅上限（涨 3~6% 档分年不稳，剔除）
    "sy_ch_max": -4.0,     # 首阴跌幅上限（%）：今日收盘 ≤ -4%
    "sy_deep": -9.0,       # 首阴深跌档：≤ -9% 分年偏弱，降权排后
}

# 涨停涨幅阈值（%）：创业/科创 20cm，主板 10cm；北交所 30cm（本池已无北交所，保留判断）
def limit_thr(code):
    if code[:3] in ("300", "301", "688", "689"):
        return 19.5
    if code[0] in ("8", "4") or code.startswith("92"):
        return 29.5
    return 9.5


def load_json(path, default):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return default


def is_st(name):
    return bool(re.search(r"ST|退", name or ""))


def lu_state(closes, thr):
    """返回 (今日是否涨停, 截至昨日的连续涨停高度)。"""
    n = len(closes)
    def g(i):
        if i < 1 or closes[i - 1] <= 0:
            return None
        return (closes[i] / closes[i - 1] - 1) * 100
    gi = g(n - 1)
    lu = gi is not None and gi >= thr
    prev = 0
    for i in range(n - 2, -1, -1):
        gi = g(i)
        if gi is not None and gi >= thr:
            prev += 1
        else:
            break
    return lu, prev


def evaluate(code, name, bars, flow, board):
    """返回单票因子 dict；不满足基本条件返回 None。"""
    if not bars or len(bars) < CFG["min_bars"]:
        return None
    if is_st(name):
        return None

    closes = [float(r[4]) for r in bars]
    highs = [float(r[2]) for r in bars]
    vols = [float(r[5]) for r in bars]
    n = len(closes)
    last_date = str(bars[-1][0])
    price = closes[-1]
    prev = closes[-2] if n >= 2 and closes[-2] > 0 else 0.0
    if price <= 0 or prev <= 0:
        return None

    ch = (price / prev - 1) * 100
    v5 = sum(vols[-6:-1]) / 5.0 if n >= 6 else 0.0
    vr = (vols[-1] / v5) if v5 > 0 else 0.0
    win = range(max(0, n - 20), n)
    amt20 = sum(closes[i] * vols[i] for i in win) / len(list(win)) / 1e8 if n >= 20 else 0.0
    if amt20 < CFG["min_amt"]:
        return None

    days = [str(r[0]) for r in bars[-5:]]
    f5 = sum(flow.get(d, 0.0) for d in days) / 1e8

    ma5 = sum(closes[-5:]) / 5.0
    ma5d = (price / ma5 - 1) * 100 if ma5 > 0 else 0.0
    hh20 = max(highs[-20:]) if n >= 20 else 0.0
    dd = (price / hh20 - 1) * 100 if hh20 > 0 else 0.0

    thr = limit_thr(code)
    lu, prev_lu = lu_state(closes, thr)

    return dict(
        code=code, name=name, bname=board or "未分类", d=last_date,
        price=round(price, 3), ch=round(ch, 2), vr=round(vr, 2),
        amt=round(amt20, 2), f5=round(f5, 3),
        ma5d=round(ma5d, 2), dd=round(dd, 1),
        prev_lu=prev_lu, lu=lu,
    )


# ---------- 入选判定 ----------
def pullback_pass(c):
    """断板承接 + 高标回踩：昨日走强、今日未封板、回踩/温和整理。"""
    if c["lu"] or c["prev_lu"] < 1:
        return False
    # 高标断板/回踩：prev_lu≥3，回调可控
    if c["prev_lu"] >= 3:
        return CFG["pb_ch_lo"] <= c["ch"] <= CFG["pb_ch_hi"]
    # 1 板温和承接：prev_lu==1，小涨小跌（剔除跌≤-4% 弱断板、涨 3~6% 不稳档）
    if c["prev_lu"] == 1:
        return CFG["pb1_ch_lo"] <= c["ch"] <= CFG["pb1_ch_hi"]
    # 2 板承接分年偏弱，主榜暂不纳入
    return False


def shouyin_pass(c):
    """首阴回调：连板≥2 后今日首根大跌 ≤ -4%。"""
    if c["lu"] or c["prev_lu"] < 2:
        return False
    return c["ch"] <= CFG["sy_ch_max"]


# ---------- 标签 ----------
def _height_tag(prev_lu):
    if prev_lu == 1:
        return "1板承接"
    if prev_lu == 2:
        return "2板承接"
    if prev_lu == 3:
        return "3板断板"
    return "高标断板"


def tag_pullback(c):
    tags = [_height_tag(c["prev_lu"])]
    if -3.0 <= c["ma5d"] <= 2.0:
        tags.append("回踩MA5")
    if c["ch"] < 0:
        tags.append("缩量回踩" if c["vr"] < 1.0 else "回踩整理")
    if c["f5"] > 0:
        tags.append("资金流入")
    return tags


def tag_shouyin(c):
    if c["prev_lu"] >= 4:
        tags = ["高标首阴"]
    elif c["prev_lu"] == 3:
        tags = ["3板首阴"]
    else:
        tags = ["2板首阴"]
    if c["ch"] > -6:
        tags.append("跌4~6%")
    elif c["ch"] > CFG["sy_deep"]:
        tags.append("跌6~9%")
    else:
        tags.append("跌超9%")
    if c["f5"] > 0:
        tags.append("资金流入")
    return tags


# ---------- 关注梯队（依据 strong_demon_backtest.py 回测达标两因子） ----------
# 回测：昨连板高度是主信号（≥4板 > 3板 > 2板 > 1板，三切点、分年一致）；
# 5日净额为辅助信号（前 25% 记资金确认，独立 edge 较弱，不另设档）。
# 梯队是相对关注度分档，不是成妖概率；端上只读展示，不出买卖点。
# A1：T1 高标档按回测差距再拆——≥4板（回踩 16.6%）单列 T1，3板（7.6%）降为 T2。
def tier_of(prev_lu):
    if prev_lu >= 4:
        return 1
    if prev_lu == 3:
        return 2
    if prev_lu == 2:
        return 3
    return 4


def _q3(rows):
    """池内 5 日净额上四分位；样本不足 4 只取最高值兜底。"""
    if not rows:
        return None
    f5s = sorted(r["f5"] for r in rows)
    return f5s[int(len(f5s) * 0.75)] if len(f5s) >= 4 else f5s[-1]


def attach_tier(rows, q3_fallback, small_n=10):
    """补 tier 与 hot_fund。A2：单榜池样本 < small_n 时，用两池合并净额上四分位兜底，
    避免小池分位噪声过大；样本充足仍按本池内部分位。"""
    if not rows:
        return rows
    q3 = _q3(rows) if len(rows) >= small_n else q3_fallback
    if q3 is None:
        q3 = sorted(r["f5"] for r in rows)[-1]
    for r in rows:
        r["tier"] = tier_of(r["prev_lu"])
        r["hot_fund"] = bool(r["f5"] >= q3)
    return rows


def main():
    t0 = time.time()
    names = load_json(os.path.join(CACHE, "names.json"), {})
    board = load_json(os.path.join(CACHE, "board.json"), {})
    if not names:
        print("[strong_scan] 本地 names.json 为空，退出（不联网拉取）", flush=True)
        return

    def one(item):
        code, name = item
        bp = os.path.join(CACHE, "bars_nfq", code + ".json")
        fp = os.path.join(CACHE, "flow", code + ".json")
        bars = load_json(bp, [])
        flow = load_json(fp, {})
        return evaluate(code, name, bars, flow, board.get(code, ""))

    rows = []
    with ThreadPoolExecutor(max_workers=14) as ex:
        for c in ex.map(one, list(names.items())):
            if c:
                rows.append(c)

    today = max((r["d"] for r in rows), default="")

    pb = [dict(c, tags=tag_pullback(c)) for c in rows if pullback_pass(c)]
    sy = [dict(c, tags=tag_shouyin(c)) for c in rows if shouyin_pass(c)]

    # 全量候选内算净额四分位与梯队，再排序、截取 top_n
    q3_global = _q3(pb + sy)
    pb = attach_tier(pb, q3_global)
    sy = attach_tier(sy, q3_global)

    # 梯队优先（T1 高标在前）；同档按高度、5 日资金、成交额
    pb.sort(key=lambda x: (x["tier"], -x["prev_lu"], -x["f5"], -x["amt"]))
    # 首阴：跌超 9% 降权排后；再按梯队、高度、资金、成交额
    sy.sort(key=lambda x: (x["ch"] <= CFG["sy_deep"], x["tier"], -x["prev_lu"], -x["f5"], -x["amt"]))
    pb, sy = pb[:CFG["top_n"]], sy[:CFG["top_n"]]

    meta = dict(
        note="仅形态观察，不构成投资建议；短线交易风险大，不指导实盘买卖。",
        basis="断板承接/高标回踩/首阴回调族，历史 T+1 回测达标；追涨停口径历史为负，未纳入。",
        tier="梯队为相对关注度分档：T1 高标龙头(≥4板) / T2 高标回踩(3板) / T3 中等(2板) / T4 观察(1板)，依据昨连板高度+5日净额回测，非成妖概率。",
        thr=CFG, source="strong_scan.py",
    )
    common = dict(ver="STRONG-%s" % today, day=today, ts=int(time.time()),
                  src="strong_scan.py", meta=meta)

    out_pb = dict(common, kind="pullback", n=len(pb), rows=pb)
    out_sy = dict(common, kind="shouyin", n=len(sy), rows=sy)

    json.dump(out_pb, open(os.path.join(ASSETS, "pullback.json"), "w", encoding="utf-8"),
              ensure_ascii=False, indent=1)
    json.dump(out_sy, open(os.path.join(ASSETS, "shouyin.json"), "w", encoding="utf-8"),
              ensure_ascii=False, indent=1)

    print("[strong_scan] 扫描 %d 只｜回踩承接 %d｜首阴回调 %d｜%.0fs"
          % (len(rows), len(pb), len(sy), time.time() - t0), flush=True)
    if "--json" in sys.argv:
        print(json.dumps({"pullback": pb, "shouyin": sy}, ensure_ascii=False, indent=1))


if __name__ == "__main__":
    main()
