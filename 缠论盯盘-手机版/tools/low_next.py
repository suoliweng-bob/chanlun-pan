# -*- coding: utf-8 -*-
"""2~4 元低价专项观察扫描器（价格区间圈定 + 严格风险剔除 + 资金/公告/题材事实标注）。

定位：独立于强榜（断板承接/首阴回调）、妖股池、创业板次日池的一套**低价区间前瞻观察**口径——
只取现价落在 2.00~4.00 元的沪深 A 股，经 ST/退市、流动性、公告硬事件、深跌破位、贴新低
等严格剔除后，按资金回流线索 / 板块热度 / 位置排序出观察名单；盘前 7 点前随 L6 跑，
次日（第二天）起观察跟踪；不追已涨高的新上榜高标。

口径由来（保守观察档，未经过 T+1/T+4 回测 edge 固化；低价不等于低估，不暗示安全边际）：
  · 基本过滤：bars≥60、20 日均额≥0.5 亿、非 ST/退；前缀 00/60/300/301/688/689，不纳北交所；
  · 价格区间：2.00 ≤ 现价 ≤ 4.00，区间外不进池；
  · 严格剔除（命中即不进名单，不单列风险区）：公告 hard（减持/解禁/预亏/问询/停牌/退市风险）、
    距 20 高 dd≤-15%（深度破位下跌中继）、贴 20 日新低 ≤2%（破位边缘）；
  · 不做高位连板过滤：低价反弹常伴放量，当日涨幅不作为硬门槛，仅参与排序参照；
  · 资金线索：f5（近 5 日主力净额，亿）>0 参与排序，不作硬门槛；
  · 公告软事件（增持/回购/预增/订单）列正面标签，只列类别与日期，不写叙事；
  · 题材面：个股板块名 join boardhot.boards 取热度 score/rank/zt，作风口参照，不设门槛；
  · 席位标签：只认当日 lhb（org/north/brk 净额>0），未上榜留空；主力标签只认 flow 的 f5。

数据口径（复用产线本地缓存，不新增联网源、不在线拉取）：
  · 日线 cache/bars_nfq/<code>.json：[date, open, high, low, close, volume]
  · 资金 cache/flow/<code>.json：{yyyymmdd: 主力净额(元)}
  · 名称 cache/names.json：{code: name}；板块 cache/board.json：{code: 板块}
  · 公告 cache/ann/<code>.json：{hard:[{cat,t,d}], soft:[{cat,t,d}]}
  · 题材 assets/boardhot.json；席位 assets/lhb.json

取不到数据留 —，不补 0、不编造。
用法：python3 low_next.py            # 离线读本地缓存，写出 low_next.json
      python3 low_next.py --json -  # 额外打印摘要到 stdout
"""
import json, os, sys, re, time
from concurrent.futures import ThreadPoolExecutor

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
ASSETS = os.path.join(ROOT, "assets")
CACHE = os.path.join(HERE, "cache")

# ---------------- 阈值（20261222 离线样本体检；形态保守档，未经 T+1/T+4 回测 edge） ----------------
# 样本：2~4 元族 490 只；严格剔除后保留候选 154 只（流动性<0.5亿 155、ST/退 59、贴新低 75、
# 深跌 44、公告 hard 3，有重叠）。阈值按流动性/位置切，不代表胜率。
CFG = {
    "min_bars": 60,        # 少于 60 根日线视为次新/数据不足，剔除
    "min_amt": 0.5,        # 20 日均额下限（亿），流动性不足剔除
    "top_n": 15,           # 观察条数上限
    "price_lo": 2.00,      # 现价下限（元，含边界）
    "price_hi": 4.00,      # 现价上限（元，含边界）
    "dd_hi": 15.0,         # 距 20 高回撤绝对值上限（%），dd≤-15% 深度破位下跌中继，剔除
    "near_low": 2.0,       # 贴 20 日新低（%）以内，破位边缘，剔除
}

# 沪深 A 股：深主板 000/001/002、沪主板 600/601/603/605、创业 300/301、科创 688/689；
# 北交所（8/4/920）不纳入本池。
def in_universe(code):
    return code[:2] in ("00", "60") or code[:3] in ("300", "301", "688", "689")


def load_json(path, default):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return default


def is_st(name):
    return bool(re.search(r"ST|退", name or ""))


def ann_of(code):
    """读公告缓存；无缓存=未查，不阻断（返回 None，标签留空）。"""
    fp = os.path.join(CACHE, "ann", str(code) + ".json")
    if not os.path.exists(fp):
        return None
    try:
        return json.load(open(fp, encoding="utf-8"))
    except Exception:
        return None


def load_hot():
    """boardhot 板块热度索引：板块名 -> 热度记录；主题 id -> 主题记录。"""
    d = load_json(os.path.join(ASSETS, "boardhot.json"), {})
    boards = {}
    for b in d.get("boards", []) or []:
        nm = b.get("name", "")
        if nm:
            boards[nm] = b
    themes = {t.get("id", ""): t for t in d.get("themes", []) or []}
    return boards, themes


def evaluate(code, name, bars, flow, board, ann, lhb, hot, themes):
    """返回单票观察行 dict；不满足基本/价格/严格剔除条件返回 None。
    公告硬事件命中即剔除，不单列风险区。"""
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

    # 价格区间（含边界），区间外不进池
    if price < CFG["price_lo"] or price > CFG["price_hi"]:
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
    ll20 = min(closes[-20:]) if n >= 20 else 0.0

    # 严格剔除：深度破位下跌中继、贴 20 日新低破位边缘
    if dd <= -CFG["dd_hi"]:
        return None
    if ll20 > 0 and price / ll20 - 1 < CFG["near_low"] / 100:
        return None

    # 公告硬事件命中即剔除（不单列风险区）；软事件作事实标签；同类当日去重保序
    hard = list(dict.fromkeys(x.get("cat") for x in (ann.get("hard") or []))) if ann else []
    if hard:
        return None
    soft = list(dict.fromkeys(x.get("cat") for x in (ann.get("soft") or []))) if ann else []

    # 题材热度参照
    b = hot.get(board) if board else None
    theme = b.get("theme", "") if b else ""
    theme_name = (themes.get(theme) or {}).get("name", "") if theme else ""
    hot_score = b.get("score") if b else None
    hot_rank = b.get("rank") if b else None
    zt = b.get("zt") if b else None

    # 席位标签（只认当日 lhb；未上榜留空）
    org = bool(lhb and lhb.get("org", 0) > 0)
    north = bool(lhb and lhb.get("north", 0) > 0)
    brk = bool(lhb and lhb.get("brk", 0) > 0)
    main = f5 > 0  # 主力：资金流口径，非席位

    return dict(
        code=code, name=name, bname=board or "未分类", d=last_date,
        price=round(price, 3), ch=round(ch, 2), vr=round(vr, 2),
        amt=round(amt20, 2), f5=round(f5, 3),
        ma5d=round(ma5d, 2), dd=round(dd, 1), prev_lu=0,
        youzi=brk, main=main, org=org, north=north,
        risk=False, hard=[],
        soft=soft, theme=theme, theme_name=theme_name,
        hot_score=hot_score, hot_rank=hot_rank, zt=zt,
    )


def main():
    t0 = time.time()
    names = load_json(os.path.join(CACHE, "names.json"), {})
    board = load_json(os.path.join(CACHE, "board.json"), {})
    if not names:
        print("[low_next] 本地 names.json 为空，退出（不联网拉取）", flush=True)
        return

    hot, themes = load_hot()
    lhb_doc = load_json(os.path.join(ASSETS, "lhb.json"), {})
    lhb_stocks = lhb_doc.get("stocks", {}) if isinstance(lhb_doc, dict) else {}

    pool = [(c, n) for c, n in names.items() if in_universe(c)]

    def one(item):
        code, name = item
        bars = load_json(os.path.join(CACHE, "bars_nfq", code + ".json"), [])
        flow = load_json(os.path.join(CACHE, "flow", code + ".json"), {})
        ann = ann_of(code)
        lhb = lhb_stocks.get(code)
        return evaluate(code, name, bars, flow, board.get(code, ""), ann, lhb, hot, themes)

    rows = []
    with ThreadPoolExecutor(max_workers=14) as ex:
        for c in ex.map(one, pool):
            if c is None:
                continue
            rows.append(c)

    today = max((r["d"] for r in rows), default="")

    # 综合排序：f5 回流强度为主，题材热度 rank 次之，位置 dd 再次；不单押资金
    def sk(x):
        return (
            -(x["f5"] or 0),
            x["hot_rank"] if x["hot_rank"] is not None else 999,
            -(x["dd"] or 0),
        )
    rows.sort(key=sk)
    rows = rows[:CFG["top_n"]]

    meta = dict(
        note="仅低价区间与资金事实观察，不构成投资建议；短线交易风险大，不指导实盘买卖。低价不等于低估，不暗示安全边际。",
        basis="2.00~4.00 元价格区间 + 严格风险剔除观察族；未经 T+1/T+4 回测 edge 固化，阈值为保守档，非成妖/反弹概率。",
        thr=CFG, source="low_next.py",
    )
    out = dict(ver="LOW-%s" % today, day=today, ts=int(time.time()),
               src="low_next.py", meta=meta, n=len(rows), rows=rows)

    json.dump(out, open(os.path.join(ASSETS, "low_next.json"), "w", encoding="utf-8"),
              ensure_ascii=False, indent=1)

    print("[low_next] 沪深 A 股候选 %d 只｜观察名单 %d｜%.0fs"
          % (len(pool), len(rows), time.time() - t0), flush=True)
    if "--json" in sys.argv:
        print(json.dumps({"low_next": rows}, ensure_ascii=False, indent=1))


if __name__ == "__main__":
    main()
