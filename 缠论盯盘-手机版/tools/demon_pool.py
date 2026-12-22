# -*- coding: utf-8 -*-
"""妖股池派生台账：在 strong_track 台账底座上叠加「妖股分层 + 连续在册 + 四态状态机」。

定位（与 pick 首选、强势观察物理隔离，只做形态观察陈列，不出买卖点、不承诺收益）：
  · 候选全集复用当日 pb∪sy 扫描结果（不新增联网源）；
  · 因子分层按阶段 0 回放标定（见 tools/calib_demon_pool.md）：
      core 重点跟踪 / watch 观察苗子 / avoid 不入池（留档可查，不进跟踪档）；
  · 以 code 为主键连续在册：入池后跨天保留，新入池、在册跟踪、预警、归档分开标识，
    不在次日清盘；归档票单独留痕、可回看；
  · 逐日轨迹复用 strong_track.settle_one 回填 T+1…T+N，每个交易日按当日走势重算档位；
  · 四态：active 观察中 / strong 走强中 / warn 预警 / archived 已走坏归档。

回放标定的留剔口径（阶段 0，tools/calib_demon_pool.md）：
  · 归档其一：连续两日 bad/weak；vsHigh ≤ -8%；放量破 MA5（vsMa5<0 且 volR≥1.2）；
  · 单日坏/weak、缩量回踩未破 MA5 不归档；缩量反弹不复牌为走强（放量反抽/重回 MA5 才转强）；
  · 窗口至少 T+4，走强延长；T+1 承接为第一判断点。

纪律：n<40 标 small 不下结论；缺数留空不补 0、不显 null、不造数；历史/在线样本分开统计；
本脚本离线复用本地缓存，不联网。

产出：assets/demon_pool.json（items 跟踪档 + stat 分层/分堆/监控）。

用法：
  python3 demon_pool.py            # 派生 + 回填 + 统计
  python3 demon_pool.py --dry      # 只算不写
  python3 demon_pool.py --selftest # 注入已知记录校验状态机数学
"""
import json
import os
import sys
from datetime import datetime

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
A = os.path.join(ROOT, "assets")
POOL = os.path.join(A, "demon_pool.json")

# 回放标定阈值（阶段 0；可随样本再校，不私自放宽硬闸门）
DROP_FROM_HIGH = 8.0     # 见顶回落归档线（收盘相对跟踪期最高收盘，%）
WARN_FROM_HIGH = 5.0     # 回落预警区间下界（%）
BREAK_VOLR = 1.2         # 放量破 MA5 量比确认线
SMALL_N = 40

# 四态状态码
BAD_WEAK = {"bad", "weak"}


def load_json(path, default):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return default


def save_json(path, obj):
    with open(path, "w", encoding="utf-8") as f:
        json.dump(obj, f, ensure_ascii=False, indent=1)


def quartile_fn(rows):
    """候选池内 f5 按 25/50/75 百分位切 Q1~Q4；空池返回恒 Q1 的兜底。"""
    vals = sorted(float(r.get("f5") or 0) for r in rows)
    if not vals:
        return lambda v: "Q1"
    qs = np.percentile(vals, [25, 50, 75])

    def q(v):
        v = float(v or 0)
        if v <= qs[0]:
            return "Q1"
        if v <= qs[1]:
            return "Q2"
        if v <= qs[2]:
            return "Q3"
        return "Q4"
    return q


def tier_of(height, q):
    """core / watch / avoid（阶段 0 回放标定，见 calib_demon_pool.md 第三节）。"""
    if height >= 4 and q in ("Q3", "Q4"):
        return "core"
    if height == 3 and q == "Q4":
        return "core"
    if height == 2 and q == "Q4":
        return "watch"
    if height == 1 and q == "Q4":
        return "watch"
    if height == 3 and q == "Q3":
        return "watch"
    if height == 2 and q == "Q3":
        return "watch"
    return "avoid"


def stage_demon(traj):
    """四态状态机：archived 归档 / warn 预警 / strong 走强中 / active 观察中。

    归档其一：连续两日 bad/weak；vsHigh ≤ -DROP；放量破 MA5（vsMa5<0 且 volR≥BREAK_VOLR）。
    预警：单日 bad/weak，或回落进入 -WARN~-DROP 区间。走强：最新 strong 且站上 MA5。
    """
    if not traj:
        return "active"
    last = traj[-1]
    badweak = last.get("status") in BAD_WEAK
    # 归档：连续两日坏
    if len(traj) >= 2 and last.get("status") in BAD_WEAK \
            and traj[-2].get("status") in BAD_WEAK:
        return "archived"
    # 归档：见顶回落超线
    if last.get("vsHigh") is not None and last["vsHigh"] <= -DROP_FROM_HIGH:
        return "archived"
    # 归档：放量破 MA5
    if last.get("vsMa5") is not None and last["vsMa5"] < 0 \
            and last.get("volR") is not None and last["volR"] >= BREAK_VOLR:
        return "archived"
    # 预警：单日坏/weak
    if badweak:
        return "warn"
    # 预警：回落进入警戒区（未到归档线）
    if last.get("vsHigh") is not None and last["vsHigh"] <= -WARN_FROM_HIGH:
        return "warn"
    # 走强中：最新 strong 且站上 MA5
    if last.get("status") == "strong" and (last.get("vsMa5") or 0) > 0:
        return "strong"
    return "active"


def settle(bars_of, settle_one, code, d0):
    """复用 strong_track 结算：回填 traj/nx1；取不到返回空骨架。"""
    got = settle_one(bars_of(code), d0)
    if got is None:
        return {"nx1": None, "traj": []}
    return {"nx1": got.get("nx1"), "traj": got.get("traj", [])}


def build(dry=False, selftest=False):
    today = datetime.now().strftime("%Y%m%d")
    pb = load_json(os.path.join(A, "pullback.json"), {})
    sy = load_json(os.path.join(A, "shouyin.json"), {})
    d0 = str(pb.get("day") or sy.get("day") or "").replace("-", "")

    # 当日候选全集：pb ∪ sy，双族命中合并 pool 标签
    cand = {}
    for pool, tbl in (("pb", pb), ("sy", sy)):
        for r in (tbl.get("rows") or []):
            code = r.get("code", "")
            if not code:
                continue
            if code in cand:
                pools = set(cand[code]["pool"].split("+")) | {pool}
                cand[code]["pool"] = "+".join(sorted(pools))
                continue
            cand[code] = {
                "c": code, "nm": r.get("name", ""), "pool": pool,
                "ind": r.get("bname", ""),
                "height": min(int(r.get("prev_lu") or 0), 4),
                "f5": r.get("f5", 0.0), "ch": r.get("ch", 0.0),
            }

    qfn = quartile_fn(list(cand.values()))
    for c in cand.values():
        c["netQ"] = qfn(c["f5"])
        c["tier"] = tier_of(c["height"], c["netQ"])

    # 读既有档案（连续在册，不清盘）
    old = load_json(POOL, {})
    items = {}
    for it in (old.get("items") or []):
        items[it["c"]] = it

    # 延迟导入台账底座（模块级不跑 run），复用结算/轨迹口径
    import strong_track as ST

    avoid = []
    seen = set()
    for code, r in cand.items():
        seen.add(code)
        if r["tier"] == "avoid":
            avoid.append({"c": code, "nm": r["nm"], "height": r["height"],
                          "netQ": r["netQ"], "pool": r["pool"]})
            continue
        if code in items:
            # 已在册：刷新分层标签与轨迹，保留 d0/档案
            it = items[code]
            it["pool"] = r["pool"]; it["tier"] = r["tier"]
            it["height"] = r["height"]; it["netQ"] = r["netQ"]
            it["ind"] = r["ind"]
        else:
            items[code] = {
                "c": code, "nm": r["nm"], "pool": r["pool"], "d0": d0,
                "tier": r["tier"], "height": r["height"], "netQ": r["netQ"],
                "ind": r["ind"],
                "dayNo": 0, "stage": "active", "curStatus": "idle",
                "nx1": None, "traj": [],
            }

    # 回填轨迹（含当日未再上榜的在册老票，跨天保留继续跟踪）
    settled = pending = missing = 0
    cache_latest = None
    for code, it in items.items():
        got = settle(ST.bars_of, ST.settle_one, code, it["d0"])
        it["traj"] = got["traj"]
        it["nx1"] = got["nx1"]
        it["dayNo"] = len(got["traj"])
        it["stage"] = stage_demon(got["traj"])
        it["curStatus"] = got["traj"][-1]["status"] if got["traj"] else "idle"
        bars = ST.bars_of(code)
        if bars:
            cache_latest = max(cache_latest or "", str(bars[-1][0]))
        else:
            missing += 1
        if got["nx1"] is not None:
            settled += 1
        else:
            pending += 1

    # 行业兜底：当日候选未带 bname 的在册老票，按本地 board.json 反查补齐（只读陈列，不改分层/档位）
    board_idx = load_json(os.path.join(A, "board.json"), {})
    def _fill_ind(rec):
        if not rec.get("ind") and rec.get("c") in board_idx:
            rec["ind"] = board_idx[rec["c"]] or ""
    for it in items.values():
        _fill_ind(it)
    for a in avoid:
        _fill_ind(a)

    # 统计：分层 / 分堆 / 样本量
    tiers = {"core": [], "watch": [], "avoid": avoid}
    for it in items.values():
        tiers[it["tier"]].append(it)
    stages = {"active": 0, "strong": 0, "warn": 0, "archived": 0}
    for it in items.values():
        stages[it["stage"]] += 1
    n = len(items)
    stat = {
        "n": n, "small": n < SMALL_N,
        "byTier": {k: len(v) for k, v in tiers.items()},
        "byStage": stages,
        "avoid": avoid,
        "booked": len(cand), "settled": settled, "pending": pending,
        "cacheLatest": cache_latest, "missing": missing,
        "stale": bool(cache_latest and d0 and cache_latest < d0),
    }

    out = {
        "ver": 1, "upd": today,
        "meta": {
            "label": "妖股池只读观察；分层/成妖为 T+4 事后回溯，非成妖概率、非买点；n<40 small 不下结论",
            "note": "core=重点跟踪(高标+资金支撑)；watch=观察苗子；avoid=不入池留档；stage: active观察中/strong走强中/warn预警/archived已归档；traj 逐日项 d/ch/close/vsMa5/vsHigh/volR/band/status；缺数留空",
            "thresh": {"dropFromHigh": DROP_FROM_HIGH, "warnFromHigh": WARN_FROM_HIGH,
                       "breakVolR": BREAK_VOLR},
            "small_n": SMALL_N,
        },
        "items": [items[k] for k in sorted(items)],
        "stat": stat,
    }

    if selftest:
        _selftest_assert()

    print("妖股池：跟踪 %d（core %d / watch %d），avoid 留档 %d；已回填 %d / 待回填 %d，缺线 %d"
          % (n, len(tiers["core"]), len(tiers["watch"]), len(avoid),
             settled, pending, missing))
    print("分堆：%s" % stages)

    if not dry and not selftest:
        save_json(POOL, out)
        print("已写 %s" % os.path.relpath(POOL, ROOT))
    return out


def _selftest_assert():
    # 四态状态机数学
    def mk(status, vs_ma5=1.0, vs_high=-1.0, volr=1.0):
        return [{"status": status, "vsMa5": vs_ma5, "vsHigh": vs_high, "volR": volr}]

    assert stage_demon([]) == "active"
    assert stage_demon(mk("strong", 1.0, -1.0)) == "strong"
    assert stage_demon(mk("hold", 1.0, -1.0)) == "active"
    assert stage_demon(mk("weak", -1.0, -2.0)) == "warn"
    # 连续两日坏 → 归档
    two_bad = [{"status": "bad", "vsMa5": -1.0, "vsHigh": -2.0, "volR": 1.0},
               {"status": "bad", "vsMa5": -1.0, "vsHigh": -3.0, "volR": 1.0}]
    assert stage_demon(two_bad) == "archived"
    # 回落超线 → 归档
    assert stage_demon(mk("weak", -1.0, -9.0)) == "archived"
    # 放量破 MA5 → 归档
    assert stage_demon(mk("weak", -1.0, -2.0, 1.5)) == "archived"
    # 缩量回踩未破 → 不归档（warn 因 weak）
    assert stage_demon(mk("weak", -1.0, -2.0, 0.8)) == "warn"
    # 分层：≥4×Q4 core；3×Q4 core；2×Q4 watch；1×Q4 watch；3×Q3 watch；2×Q3 watch；≥4×Q1 avoid
    assert tier_of(4, "Q4") == "core" and tier_of(4, "Q3") == "core"
    assert tier_of(3, "Q4") == "core"
    assert tier_of(2, "Q4") == "watch" and tier_of(1, "Q4") == "watch"
    assert tier_of(3, "Q3") == "watch" and tier_of(2, "Q3") == "watch"
    assert tier_of(3, "Q1") == "avoid" and tier_of(4, "Q1") == "avoid"
    assert tier_of(1, "Q1") == "avoid"
    print("selftest 断言通过：四态状态机 / 回落归档 / 放量破位 / 分层切点")


if __name__ == "__main__":
    sys.exit(0 if build(dry="--dry" in sys.argv, selftest="--selftest" in sys.argv) else 1)
