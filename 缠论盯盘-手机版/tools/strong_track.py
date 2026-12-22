# -*- coding: utf-8 -*-
"""强势观察榜的「记账 + 结算」台账：记录每日上榜票，用本地日线回填后续表现。

为什么：强势榜已按回测达标因子分出 T1~T4 梯队，但离线回测之外，需要一份
**线上实盘样本**的留档，滚动验证各梯队实际命中率与收益区分度；没有这份台账，
梯队调参只能靠历史回测，看不到新样本上的表现。

口径（写死，避免自欺）：
  · 记账：读 assets/pullback.json / shouyin.json 当日 rows，同一天只记一次（重跑不覆盖，
    保留首次名单，避免事后改口）；同一票双族命中（pb+sy）合并为一条，pool 拼接不重复计样本。
  · 连续在榜 streak：按批次序列，前一批也在榜则 +1，缺席重置 1；跨日重复入榜各记一条批次记录，
    不合并样本，仅用 streak 标记连续天数。
  · 结算：复用 tools/cache/bars_nfq/<code>.json（前复权日线），找上榜日 d0 那根：
      - T+1：下一根日线的开/高/低/收；nx1 = 收盘/c0 - 1（毛收益，未扣成本）；
      - T+4：第 4 根日线收盘；nx4 = 收盘/c0 - 1；hi4 = 区间最高/c0 - 1；
        dd4 = 区间最低/c0 - 1（最大回撤口径，负值）。
  · 成妖标签对齐 strong_demon_backtest.py：nx4 ≥10 / ≥15 / ≥20%；T+4 根不存在记未到期。
  · 统计补强（T+4，仅在有到期样本时输出，取不到留空不补 0）：
      - winRate4 收盘收涨占比；avgWin4/avgLoss4 平均盈利/亏损；plRatio4 盈亏比；
      - fade4 区间冲高 ≥5% 但收跌占比；maxDd4 最深单票回撤；ddWorst10 回撤≤-10% 占比。
  · 监控 watch：记账/已结算/待回填计数，抽样缓存最新日期 cacheLatest、缺线 missing、
    stale（缓存最新早于上榜日即提示旧线）。
  · 只有进榜单的票才统计，不拿全市场做基准——这是对榜单自身的评价。
  · 样本 n4<40 标注 small，不参评结论；历史表现非预测，不构成买卖建议。

离线复用本地缓存，不联网；取不到数据留空，不补 0、不编造。

产出：assets/strong_track.json（days + settled + stat）。台账性质，不进 CDN 分发清单。

用法：
  python3 strong_track.py            # 记账 + 结算 + 统计
  python3 strong_track.py --dry      # 只算不写
  python3 strong_track.py --selftest # 注入已知历史记录，验证结算数学
"""
import json
import os
import sys
from datetime import datetime

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
A = os.path.join(ROOT, "assets")
CACHE = os.path.join(HERE, "cache", "bars_nfq")
TRACK = os.path.join(A, "strong_track.json")
OVERLAY = os.path.join(A, "strong_overlay.json")
BOARD = os.path.join(A, "board.json")

THRESH = (10, 15, 20)
SMALL_N = 40
# 六档阈值（沿用 strong_overlay_backtest 既有边界，不自造新档）：
# strong≥3% / hold 0~3% / flat -3~0% / down≤-3%；破 MA5：broken≤-7%，其余 weak。
T_STRONG, T_FLAT, T_BROKEN = 3.0, -3.0, -7.0
# 六档 → 端上五堆状态码映射（strong/hold/weak/bad/idle）。
BAND_STATUS = {"strong": "strong", "hold": "hold", "flat": "hold",
               "down": "weak", "weak": "bad", "broken": "bad"}
# 跟踪兜底（常量，依据 tools/calib_track_rules.py 历史样本校准，可随样本再调）：
# 单票最长跟踪交易日数；从跟踪期最高收盘回落超过该幅度视为走妖结束。
# 历史断板样本：走妖 T+4 回撤中位 -2.4%、掉队中位 -11.8%（75% 分位 -8.7%），
# 分界落在 -5%~-8%，故回落线取 8%（偏严早期走坏）；MAE 口径与“最高收盘回落”略有差，待逐票回放复核。
MAX_DAYS = 10
DROP_FROM_HIGH = 8.0


def load_json(path, default):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return default


def bars_of(code):
    p = os.path.join(CACHE, str(code) + ".json")
    return load_json(p, [])


def board_map():
    """code → 板块名映射（board.json）；缺表返回空 dict，反查不到留空不造数。"""
    return load_json(BOARD, {}) or {}


def _ma5(closes, i):
    """第 i 根前 5 根（含当日）收盘均值；不足 5 根用可得根数。"""
    lo = max(0, i - 4)
    seg = closes[lo:i + 1]
    return sum(seg) / len(seg) if seg else None


def _volr(bars, i):
    """当日量 / 前 5 根（不含当日）均量；前 5 根不足或均量为 0 留 None。"""
    lo = max(0, i - 5)
    seg = [float(x[5]) for x in bars[lo:i]]
    if not seg:
        return None
    avg = sum(seg) / len(seg)
    v = float(bars[i][5])
    return round(v / avg, 2) if avg > 0 else None


def classify_band(ch, close, ma5):
    """按当日涨跌与 MA5 补判六档（沿用 overlay 既有边界）；缺 MA5 记 idle。"""
    if ma5 is None:
        return "idle"
    if close < ma5:
        return "broken" if ch <= T_BROKEN else "weak"
    if ch >= T_STRONG:
        return "strong"
    if ch >= 0:
        return "hold"
    if ch > T_FLAT:
        return "flat"
    return "down"


def band_status(band):
    return BAND_STATUS.get(band, "idle")


def load_overlay():
    """读强榜三档对照快照，返回 {入榜日 d0: {code: ovTier}}。

    只取 close 档（早盘/午盘为盘中暂态，后端不贴结论）；overlay.d0 是入榜日，
    date 是对照日，两者不可混用。文件缺失/解析失败/缺档一律返回空，取不到留空不补 0。
    """
    ov = load_json(OVERLAY, {})
    d0 = str(ov.get("d0") or "").replace("-", "")
    rows = ((ov.get("slots") or {}).get("close") or {}).get("rows") or {}
    out = {}
    if d0 and isinstance(rows, dict):
        out[d0] = {c: (v.get("ovTier") if isinstance(v, dict) else None)
                   for c, v in rows.items()}
    return out


def settle_one(bars, d0):
    """在单票日线里定位 d0，回填 T+1 起逐日 traj；定位不到返回 None。

    兼容旧字段：c0/d1/o1/h1/l1/c1/nx1，以及 T+4 汇总 nx4/hi4/dd4/ok4/y10/15/20。
    traj 逐日项：d/ch/close/vsMa5/vsHigh/volR/band/status；未到期不补空对象。
    """
    n = len(bars)
    i0 = None
    for i in range(n - 1, -1, -1):
        dd = str(bars[i][0])
        if dd == d0:
            i0 = i
            break
        if dd < d0:
            break
    if i0 is None:
        return None
    closes = [float(x[4]) for x in bars]
    c0 = closes[i0]
    out = {"c0": round(c0, 3)}

    # T+1 必须存在；次日都未到期，整条不计入 settled
    if i0 + 1 >= n:
        return None
    r1 = bars[i0 + 1]
    c1 = closes[i0 + 1]
    out["d1"] = str(r1[0])
    out["o1"] = round((float(r1[1]) / c0 - 1) * 100, 2)
    out["h1"] = round((float(r1[2]) / c0 - 1) * 100, 2)
    out["l1"] = round((float(r1[3]) / c0 - 1) * 100, 2)
    out["c1"] = round(c1, 3)
    out["nx1"] = round((c1 / c0 - 1) * 100, 2)

    # 逐日轨迹：T+1 起，最多 MAX_DAYS 根，或到线末
    traj = []
    hi_close = c0
    last = min(i0 + MAX_DAYS, n - 1)
    for k in range(1, last - i0 + 1):
        bk = bars[i0 + k]
        ck = closes[i0 + k]
        prev = closes[i0 + k - 1]
        chk = round((ck / prev - 1) * 100, 2) if prev > 0 else None
        ma5 = _ma5(closes, i0 + k)
        hi_close = max(hi_close, ck)
        vs_ma5 = round((ck / ma5 - 1) * 100, 2) if ma5 else None
        vs_high = round((ck / hi_close - 1) * 100, 2) if hi_close > 0 else None
        volr = _volr(bars, i0 + k)
        band = classify_band(chk if chk is not None else 0, ck, ma5)
        traj.append({"d": str(bk[0]), "ch": chk, "close": round(ck, 3),
                     "vsMa5": vs_ma5, "vsHigh": vs_high, "volR": volr,
                     "band": band, "status": band_status(band)})
    out["traj"] = traj

    # T+4 汇总（兼容旧口径：T+1..T+4 四根区间）
    if i0 + 4 < n:
        win = bars[i0 + 1:i0 + 5]
        hi = max(float(x[2]) for x in win)
        lo = min(float(x[3]) for x in win)
        r4 = bars[i0 + 4]
        c4 = closes[i0 + 4]
        ret4 = c4 / c0 - 1
        out["d4"] = str(r4[0])
        out["c4"] = round(c4, 3)
        out["nx4"] = round(ret4 * 100, 2)
        out["hi4"] = round((hi / c0 - 1) * 100, 2)
        out["dd4"] = round((lo / c0 - 1) * 100, 2)
        out["ok4"] = True
        for th in THRESH:
            out["y%d" % th] = bool(ret4 >= th / 100.0)
    else:
        out["ok4"] = False
        out["nx4"] = None
        out["hi4"] = None
        out["dd4"] = None
        for th in THRESH:
            out["y%d" % th] = None
    return out


def _agg(records):
    """records 为已结算记录；返回分组统计。"""
    n1 = [r for r in records if r.get("nx1") is not None]
    n4 = [r for r in records if r.get("ok4")]
    res = {"n1": len(n1), "n4": len(n4), "small": len(n4) < SMALL_N}
    if n1:
        res["avgNx1"] = round(sum(r["nx1"] for r in n1) / len(n1), 2)
        res["upRate1"] = round(sum(1 for r in n1 if r["nx1"] > 0) * 100.0 / len(n1), 1)
    if n4:
        n4x = [r["nx4"] for r in n4]
        wins = [x for x in n4x if x > 0]
        losses = [x for x in n4x if x < 0]
        res["avgNx4"] = round(sum(n4x) / len(n4x), 2)
        # T+4 胜率：收盘相对上榜日收涨占比
        res["winRate4"] = round(sum(1 for x in n4x if x > 0) * 100.0 / len(n4x), 1)
        res["avgWin4"] = round(sum(wins) / len(wins), 2) if wins else None
        res["avgLoss4"] = round(sum(losses) / len(losses), 2) if losses else None
        # 盈亏比 = 平均盈利 / |平均亏损|；无盈利或无亏损记 None
        if wins and losses:
            res["plRatio4"] = round(res["avgWin4"] / abs(res["avgLoss4"]), 2)
        else:
            res["plRatio4"] = None
        res["avgHi4"] = round(sum(r["hi4"] for r in n4) / len(n4), 2)
        res["avgDd4"] = round(sum(r["dd4"] for r in n4) / len(n4), 2)
        # 最深单票回撤（负值）；回撤超 10% 占比
        res["maxDd4"] = round(min(r["dd4"] for r in n4), 2)
        res["ddWorst10"] = round(sum(1 for r in n4 if r["dd4"] <= -10) * 100.0 / len(n4), 1)
        # 冲高回落：区间曾冲高 ≥5% 但 T+4 收盘收跌占比
        res["fade4"] = round(sum(1 for r in n4 if r["hi4"] >= 5 and r["nx4"] < 0) * 100.0 / len(n4), 1)
        for th in THRESH:
            k = "y%d" % th
            res["rate%d" % th] = round(
                sum(1 for r in n4 if r[k]) * 100.0 / len(n4), 1)
    return res


def _group(records, key):
    groups = {}
    for r in records:
        groups.setdefault(str(r.get(key)), []).append(r)
    return {k: _agg(v) for k, v in sorted(groups.items())}


def dedup_days(days):
    """同批同 code 双族命中合并：pool 拼接、其余字段取首条；幂等，不改入选成员。"""
    for d in days:
        seen = {}
        rows = []
        for r in days[d]["rows"]:
            c = r["c"]
            if c in seen:
                seen[c]["pool"] = "+".join(sorted({seen[c]["pool"], r["pool"]}))
                continue
            seen[c] = r
            rows.append(r)
        days[d]["rows"] = rows


def compute_streaks(days):
    """按批次序列算「连续在榜天数」：前一批也在榜则 +1，否则重置 1。

    批次按交易日序列判断相邻（台账只记出票日，不按自然日）；同批同 code 去重。
    缺席批次的计数清零，避免隔批回归误连；streak 写回各批 rows。
    """
    prev = set()
    streak = {}
    for d in sorted(days):
        cur = set()
        for r in days[d]["rows"]:
            c = r["c"]
            if c in cur:
                continue
            cur.add(c)
            streak[c] = streak.get(c, 0) + 1 if c in prev else 1
            r["streak"] = streak[c]
        for c in list(streak):
            if c not in cur:
                del streak[c]
        prev = cur


def stage_of(traj):
    """跟踪阶段：active 跟踪中 / warn 预警 / archived 归档。

    归档（终态）满足其一：满 MAX_DAYS 日、见顶回落超 DROP_FROM_HIGH、连续两日 bad。
    单日 bad/weak 记 warn，不归档；回到 strong/hold 撤销预警。
    """
    if not traj:
        return "active"
    day_no = len(traj)
    last = traj[-1]
    if day_no >= MAX_DAYS:
        return "archived"
    if last.get("vsHigh") is not None and last["vsHigh"] <= -DROP_FROM_HIGH:
        return "archived"
    if len(traj) >= 2 and traj[-1]["status"] == "bad" and traj[-2]["status"] == "bad":
        return "archived"
    if last["status"] in ("bad", "weak"):
        return "warn"
    return "active"


def build_watch(days, settled, d0):
    """监控计数 + 逐票跟踪清单 items：stage/curStatus/dayNo/traj。"""
    booked = [(d, r["c"]) for d, v in days.items() for r in v["rows"]]
    done = {(s["d"], s["c"]) for s in settled}
    pending = len(booked) - len(done & set(booked))
    sidx = {(s["d"], s["c"]): s for s in settled}
    latest = None
    missing = 0
    for _, code in booked:
        b = bars_of(code)
        if b:
            latest = max(latest or "", str(b[-1][0]))
        else:
            missing += 1
    items = []
    for d in sorted(days):
        for r in days[d]["rows"]:
            s = sidx.get((d, r["c"]))
            traj = (s or {}).get("traj", [])
            stage = stage_of(traj)
            last = traj[-1] if traj else {}
            items.append({
                "c": r["c"], "nm": r.get("nm", ""), "pool": r.get("pool", ""),
                "board": r.get("board", ""),
                "d0": d, "dayNo": len(traj), "stage": stage,
                "curStatus": last.get("status", "idle"),
                "nx1": (s or {}).get("nx1"), "traj": traj,
            })
    return {
        "booked": len(booked), "settled": len(settled), "pending": pending,
        "cacheLatest": latest, "missing": missing,
        "stale": bool(latest and latest < d0), "items": items,
    }


def run(dry=False, selftest=False):
    today = datetime.now().strftime("%Y%m%d")

    pb = load_json(os.path.join(A, "pullback.json"), {})
    sy = load_json(os.path.join(A, "shouyin.json"), {})
    cyb = load_json(os.path.join(A, "cyb_next.json"), {})
    low = load_json(os.path.join(A, "low_next.json"), {})
    BOARD_MAP = board_map()
    d0 = str(pb.get("day") or sy.get("day") or cyb.get("day") or low.get("day") or "").replace("-", "")
    if len(d0) != 8:
        print("强榜日期异常：%r" % d0)
        return 1

    track = {"ver": 1, "upd": today, "meta": {
        "label": "T+4 收盘相对上榜日涨幅；主切点 ≥15%，辅助 ≥10/≥20；T+1 为收盘毛收益（未扣成本）",
        "note": "台账留档，验证梯队区分度；n4<40 标注 small 不参评；ovt=收盘档承接分层(strong/hold/flat/down/weak/broken)，缺档留空；streak=连续在榜批次天数；byOvTier 仅含有分层记录；历史表现非预测，不构成买卖建议",
        "thresh": list(THRESH), "small_n": SMALL_N}}
    if os.path.exists(TRACK):
        track.update(load_json(TRACK, {}))

    days = {x["d"]: x for x in track.get("days", [])}

    # 1) 记账：当天候选落盘（pool: pb 回踩承接 / sy 首阴回调 / cyb 创业板次日观察 / low 低价专项观察）。
    # 幂等：已有批次不覆盖历史字段，只按 code 合并补入新池成员与 pool 标签；风险区票不入台账。
    existing = {r["c"]: r for r in days.get(d0, {}).get("rows", [])}
    rows = []
    seen = {}
    for pool, tbl in (("pb", pb), ("sy", sy), ("cyb", cyb), ("low", low)):
        for r in (tbl.get("rows") or []):
            code = r.get("code", "")
            if code in existing:
                # 历史已入账：补 pool 标签，不回改其档位/收益等字段
                old = existing[code]
                parts = set(old["pool"].split("+"))
                parts.add(pool)
                old["pool"] = "+".join(sorted(parts))
                if code not in seen:
                    seen[code] = old
                    rows.append(old)
                continue
            if code in seen:
                # 同一票多源命中（断板回踩 + 首阴 + 创业板观察）：合并 pool 标签，不重复计样本
                parts = set(seen[code]["pool"].split("+"))
                parts.add(pool)
                seen[code]["pool"] = "+".join(sorted(parts))
                continue
            rec = {"c": code, "nm": r.get("name", ""), "pool": pool,
                   "tier": r.get("tier", 4), "prev_lu": r.get("prev_lu", 0),
                   "f5": r.get("f5", 0.0), "ch": r.get("ch", 0.0),
                   "board": r.get("bname", "") or BOARD_MAP.get(code, "")}
            seen[code] = rec
            rows.append(rec)
    days[d0] = {"d": d0, "ts": datetime.now().strftime("%Y-%m-%d %H:%M"), "rows": rows}
    print("记账 %s：%d 只（含历史入账合并）" % (d0, len(rows)))

    if selftest:
        # 注入 20261211 三条已知记录，验证 T+1/T+4 结算数学
        days["20261211"] = {"d": "20261211", "ts": "selftest", "rows": [
            {"c": "002696", "nm": "百洋股份", "pool": "pb", "tier": 4, "prev_lu": 1, "f5": 0.0, "ch": 1.0},
            {"c": "000030", "nm": "富奥股份", "pool": "sy", "tier": 3, "prev_lu": 2, "f5": 0.0, "ch": -5.0},
        ]}
        print("selftest：注入 20261211 两条假记录")

    # 1.5) 同批双族合并去重（幂等，纠正历史批次重复行）；连续在榜标记
    dedup_days(days)
    compute_streaks(days)

    # 历史批次板块名兜底：旧记录缺 board 时按 board.json 反查；查不到留空不造数。
    for d in days:
        for r in days[d]["rows"]:
            if not r.get("board"):
                r["board"] = BOARD_MAP.get(r["c"], "")

    # 2) 结算：未到期/未结算的逐条回填
    settled = [s for s in track.get("settled", []) if s.get("d") != "20261211" or not selftest]
    done = {(s["d"], s["c"]) for s in settled if s.get("nx1") is not None}
    rows_by_d = {d: {r["c"]: r for r in days[d]["rows"]} for d in days}
    for d in sorted(days):
        if d >= d0 and not selftest:
            continue
        for r in days[d]["rows"]:
            if (d, r["c"]) in done:
                continue
            got = settle_one(bars_of(r["c"]), d)
            if got is None:
                continue
            rec = {"d": d, "c": r["c"], "nm": r["nm"], "pool": r["pool"],
                   "tier": r["tier"], "prev_lu": r["prev_lu"], "f5": r["f5"],
                   "ch": r["ch"], "streak": r.get("streak"),
                   "board": r.get("board", "")}
            rec.update(got)
            settled.append(rec)

    # 历史已结算记录对齐 streak / board（从对应批次 rows 回填，缺失留空不造数）
    for s in settled:
        if "streak" not in s:
            s["streak"] = rows_by_d.get(s["d"], {}).get(s["c"], {}).get("streak")
        if not s.get("board"):
            s["board"] = rows_by_d.get(s["d"], {}).get(s["c"], {}).get("board", "") \
                or BOARD_MAP.get(s["c"], "")

    # 旧记录补跑逐日轨迹：兼容字段已有不覆盖，仅补 traj（供跟踪清单与状态判定）
    for s in settled:
        if "traj" in s:
            continue
        got = settle_one(bars_of(s["c"]), s["d"])
        if got and got.get("traj"):
            s["traj"] = got["traj"]

    # 2.5) 补挂收盘档承接分层 ovt：按入榜日 d 匹配 overlay.d0；overlay 有值才覆盖，
    # 缺档保留已有固化值（新对照不含旧批时不清空），取不到留空不补 0、不编造。
    ovt_by_d = load_overlay()
    for s in settled:
        ov = ovt_by_d.get(s["d"], {}).get(s["c"])
        if ov is not None:
            s["ovt"] = ov
            # T+1 优先复用收盘承接档，覆盖当日补判；T+2 起沿用逐日走势档位
            traj = s.get("traj")
            if traj:
                traj[0]["band"] = ov
                traj[0]["status"] = band_status(ov)

    track["days"] = [days[k] for k in sorted(days)]
    track["settled"] = settled

    # 3) 统计：整体 / 按梯队 / 按榜别 / 按收盘承接分层
    track["stat"] = {
        "overall": _agg(settled),
        "byTier": _group(settled, "tier"),
        "byPool": _group(settled, "pool"),
        "byOvTier": _group([s for s in settled if s.get("ovt")], "ovt"),
    }
    track["stat"]["overall"]["ovtN"] = sum(1 for s in settled if s.get("ovt"))
    track["watch"] = build_watch(days, settled, d0)
    ov = track["stat"]["overall"]
    w = track["watch"]
    print("已结算 %d 条（T+4 到期 %d）：T+1 均收 %.2f%%，T+4 均收 %.2f%%，≥15%% %s"
          % (ov.get("n1", 0), ov.get("n4", 0), ov.get("avgNx1", 0),
             ov.get("avgNx4", 0), ov.get("rate15", "—")))
    print("监控：记账 %d / 已结算 %d / 待回填 %d，缓存最新 %s，缺线 %d，stale=%s"
          % (w["booked"], w["settled"], w["pending"], w["cacheLatest"],
             w["missing"], w["stale"]))

    if selftest:
        _selftest_assert()

    if dry or selftest:
        print("dry/selftest：不写文件")
        return 0

    with open(TRACK, "w", encoding="utf-8") as f:
        json.dump(track, f, ensure_ascii=False, indent=1)
    print("已写 %s" % os.path.relpath(TRACK, ROOT))
    return 0


def _selftest_assert():
    """用构造记录校验统计数学；用真实票缓存校验 T+1 结算。"""
    recs = [
        {"nx1": 2.0, "ok4": True, "nx4": 12.0, "hi4": 13.0, "dd4": -2.0,
         "y10": True, "y15": False, "y20": False},
        {"nx1": -1.0, "ok4": True, "nx4": -4.0, "hi4": 6.0, "dd4": -11.0,
         "y10": False, "y15": False, "y20": False},
        {"nx1": 0.5, "ok4": True, "nx4": 3.0, "hi4": 4.0, "dd4": -3.0,
         "y10": False, "y15": False, "y20": False},
    ]
    a = _agg(recs)
    assert a["n4"] == 3
    assert a["winRate4"] == round(2 / 3 * 100, 1)
    assert a["avgWin4"] == round((12 + 3) / 2, 2)
    assert a["avgLoss4"] == -4.0
    assert a["plRatio4"] == round(a["avgWin4"] / 4.0, 2)
    assert a["fade4"] == round(1 / 3 * 100, 1)      # 第 2 条：冲高≥5% 收跌
    assert a["ddWorst10"] == round(1 / 3 * 100, 1)  # 第 2 条：回撤≤-10%
    assert a["maxDd4"] == -11.0
    got = settle_one(bars_of("002696"), "20261211")
    assert got is not None and abs(got["nx1"] - (-3.09)) < 0.01, got
    # 连续在榜：A 三批连续=3，B 仅首批=1，C 第二批回归=1
    days = {
        "20261211": {"rows": [{"c": "A"}, {"c": "B"}]},
        "20261212": {"rows": [{"c": "A"}, {"c": "C"}]},
        "20261213": {"rows": [{"c": "A"}]},
    }
    dedup_days(days)
    compute_streaks(days)
    s = {(d, r["c"]): r["streak"] for d in days for r in days[d]["rows"]}
    assert s[("20261211", "A")] == 1 and s[("20261212", "A")] == 2 and s[("20261213", "A")] == 3
    assert s[("20261211", "B")] == 1 and s[("20261212", "C")] == 1
    # 同批双族合并去重
    d1 = {"20261211": {"rows": [{"c": "X", "pool": "pb"}, {"c": "X", "pool": "sy"}]}}
    dedup_days(d1)
    assert len(d1["20261211"]["rows"]) == 1
    assert d1["20261211"]["rows"][0]["pool"] == "pb+sy"
    # byOvTier 分组：仅含有分层记录
    recs = [{"ovt": "strong", "nx1": 2.0, "ok4": False},
            {"ovt": "broken", "nx1": -3.0, "ok4": False},
            {"ovt": None, "nx1": 1.0, "ok4": False}]
    g = _group([r for r in recs if r.get("ovt")], "ovt")
    assert set(g.keys()) == {"strong", "broken"} and g["strong"]["n1"] == 1
    print("selftest 断言通过：胜率/盈亏比/回落/回撤分布/结算数学/streak/去重/分档分组")


if __name__ == "__main__":
    sys.exit(run(dry="--dry" in sys.argv, selftest="--selftest" in sys.argv))
