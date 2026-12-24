#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
逐日走妖观察对比表（端上只读陈列，不进首选、不出买卖点、不承诺收益）。

从强榜台账 strong_track.json 派生，回答两个问题：
  1) 每一批（交易日）入榜票各自处在什么梯队/承接/资金/角色位置；
  2) 相邻批次之间：同票复现、同板块接力、梯队高度对照、昨日票 T+1 承接档去向。

口径对齐 strong_track / strong_link_analysis：
  - 结算片段（nx1/ovt/nx4/y10/y15/y20）直接复用台账 settled，不再重算日线；
  - 走妖标记只在 T+4 到期后给出（y10/y15/y20），未到期留 null，不预判；
  - 量比/距 MA5/偏离/资金确认仅最新批可从当日候选表回填，旧批候选表已被覆盖，留空不造数；
  - 样本 n<40 在分组统计里标 small，只陈列不下结论；历史表现非预测。

用法：
  python3 strong_daily.py            # 生成 assets/strong_daily.json
  python3 strong_daily.py --check    # 校验现有产物与台账是否一致
"""
import argparse
import hashlib
import json
import os
import time

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
A = os.path.join(ROOT, "assets")
CACHE = os.path.join(HERE, "cache", "bars_nfq")
TRACK = os.path.join(A, "strong_track.json")
DEMON = os.path.join(A, "demon_pool.json")
BOARD = os.path.join(HERE, "cache", "board.json")
OUT = os.path.join(A, "strong_daily.json")

SMALL_N = 40
FAIL_OVT = {"down", "weak", "broken"}


def load_json(path, default):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return default


def tier_of(lu):
    if lu >= 4:
        return "龙头高标"
    if lu == 3:
        return "高标回踩"
    if lu == 2:
        return "中等承接"
    return "温和观察"


def demon_tag(s):
    """T+4 到期后才给走妖标签；未到期 null。优先级 ≥20 > ≥15 > ≥10。"""
    if not s.get("ok4"):
        return None
    if s.get("y20"):
        return ">=20%"
    if s.get("y15"):
        return ">=15%"
    if s.get("y10"):
        return ">=10%"
    return "<10%"


def candidate_lookup():
    """当日候选表回填：code -> {vr,ma5d,dd,hf,board}。仅最新批可得。"""
    out = {}
    for fn in ("pullback.json", "shouyin.json"):
        d = load_json(os.path.join(A, fn), {})
        for r in d.get("rows", []) or []:
            c = r.get("code", "")
            if not c:
                continue
            out[c] = {
                "vr": r.get("vr"),
                "ma5d": r.get("ma5d"),
                "dd": r.get("dd"),
                "hf": bool(r.get("hot_fund", False)),
                "board": r.get("bname", ""),
            }
    return out


def height_dist(rows):
    dist = {"0": 0, "1": 0, "2": 0, "3": 0, ">=4": 0}
    for r in rows:
        h = r.get("prev_lu") or 0
        dist[">=4" if h >= 4 else str(h)] += 1
    return dist


def build_rows(day, settled_by_code, cand, board, repeat_set, high_by_board):
    rows = []
    for r in day.get("rows", []):
        c = r["c"]
        s = settled_by_code.get(c, {})
        lu = r.get("prev_lu") or 0
        pool = r.get("pool", "")
        roles = [tier_of(lu)]
        # 角色拆分：tier_role 梯队背景档（位置维度），act_role 五角色（行为维度，可多枚）。
        # 老 role 数组保留脚本原名兼容；端上按拆分字段分别渲染，不混色不混排。
        act, tier_role = [], ""
        if lu >= 4:
            act.append("龙头")
        elif lu == 3:
            tier_role = "高标回踩"
        elif lu == 2:
            tier_role = "中等承接"
        else:
            tier_role = "温和观察"
        if (r.get("streak") or 1) == 1 and lu <= 1:
            roles.append("新面孔"); act.append("新面孔")
        if lu <= 2 and high_by_board.get(c) and high_by_board[c] >= 3:
            roles.append("板块补涨"); act.append("补涨")
        if c in repeat_set:
            roles.append("反包回归"); act.append("反包")
        ovt = s.get("ovt") or ""
        if ovt in FAIL_OVT:
            roles.append("承接掉队"); act.append("掉队")
        cl = cand.get(c, {})
        b = cl.get("board") or board.get(c) or "未分类"
        rec = {
            "c": c,
            "nm": r.get("nm", ""),
            "pool": pool,
            "lu": lu,
            "ch": r.get("ch"),
            "f5": r.get("f5"),
            "tier": r.get("tier"),
            "streak": r.get("streak") or 1,
            "board": b,
            "role": roles,
            "tier_role": tier_role,
            "act_role": act,
            "ovt": ovt,
            "nx1": s.get("nx1"),
            "nx4": s.get("nx4"),
            "demon": demon_tag(s),
        }
        # 仅最新批回填量能/偏离；旧批留空字段
        if cl:
            rec["vr"] = cl.get("vr")
            rec["ma5d"] = cl.get("ma5d")
            rec["dd"] = cl.get("dd")
            rec["hf"] = cl.get("hf")
        rows.append(rec)
    return rows


def build_links(days, settled_by_code, board):
    """相邻批次对：复现 / 同板接力 / 高度对照 / 承接档去向。"""
    links = []
    for i in range(1, len(days)):
        prev, cur = days[i - 1], days[i]
        prev_rows, cur_rows = prev["rows"], cur["rows"]
        prev_codes = {r["c"] for r in prev_rows}
        cur_codes = {r["c"] for r in cur_rows}
        repeat = sorted(prev_codes & cur_codes)

        def bname(c):
            return board.get(c) or "未分类"

        prev_b, cur_b = {}, {}
        for r in prev_rows:
            prev_b.setdefault(bname(r["c"]), []).append(r["c"])
        for r in cur_rows:
            cur_b.setdefault(bname(r["c"]), []).append(r["c"])
        relay = [{"board": b, "prev": prev_b[b], "cur": cur_b[b]}
                 for b in sorted(set(prev_b) & set(cur_b))]

        relay_cur = [r["c"] for r in cur_rows if bname(r["c"]) in prev_b]
        n_prev, n_cur = len(prev_rows), len(cur_rows)

        # 昨日票 T+1 去向，按承接档分组（复用台账 settled 的 nx1/ovt）
        ovt_stat = {}
        for r in prev_rows:
            s = settled_by_code.get(r["c"], {})
            nx1 = s.get("nx1")
            if nx1 is None:
                continue
            g = ovt_stat.setdefault(s.get("ovt") or "未分档",
                                    {"n": 0, "win": 0, "lu": 0, "vals": []})
            g["n"] += 1
            g["win"] += 1 if nx1 > 0 else 0
            g["vals"].append(nx1)
        ovt_out = {}
        for k, g in ovt_stat.items():
            n = g["n"]
            ovt_out[k] = {
                "n": n, "small": n < SMALL_N,
                "avg1": round(sum(g["vals"]) / n, 2),
                "win": round(g["win"] / n * 100.0, 1),
            }

        links.append({
            "dp": prev["d"], "dc": cur["d"],
            "n_prev": n_prev, "n_cur": n_cur,
            "repeat": repeat,
            "relay": relay,
            "repeat_rate": round(len(repeat) / n_prev, 4) if n_prev else 0,
            "relay_rate": round(len(relay_cur) / n_cur, 4) if n_cur else 0,
            "h_prev": height_dist(prev_rows),
            "h_cur": height_dist(cur_rows),
            "ovt_stat": ovt_out,
        })
    return links


# 链分级复用妖股池四态（active/strong/warn/archived），分档复用台账承接三档（ST_STRONG/ST_BAD/ST_IDLE）；
# 陈列标签，小样本不下结论。阈值 BREAK_CH 为建议初值，落地按样本回放复核并留痕。
BREAK_CH = -7.0
_EBB_OVT = {"weak", "broken"}
_DIVERGE_OVT = {"flat", "down"}
_CONTINUE_OVT = {"strong", "hold"}
_RELAY_ACT = {"新面孔", "补涨"}
_POS_ROLE = {"龙头", "反包", "补涨", "新面孔"}


def _act_roles(n):
    return n.get("act_role") or []


def _chain_metrics(nodes, latest_codes, demon_by_code):
    """派生在榜集合、四态 stage、三档 grade 与陈列 state；缺档留空，不补 0、不造数。"""
    alive = [n for n in nodes if n["c"] in latest_codes]
    n_alive = len(alive)
    single = len(nodes) == 1 and not any(n.get("edge") for n in nodes)

    def weak_hit(n):
        return n.get("ovt") in FAIL_OVT or (
            n.get("ch") is not None and n.get("ch") <= BREAK_CH)

    if n_alive == 0:
        stage = "archived"
    elif any(weak_hit(n) for n in alive):
        stage = "warn"
    elif any(n.get("ovt") in _CONTINUE_OVT for n in alive):
        stage = "strong"
    else:
        stage = "active"

    bad = any(n.get("ovt") in FAIL_OVT for n in alive)
    pos = any(n.get("ovt") in _CONTINUE_OVT for n in alive)
    grade = "ST_BAD" if (bad and not pos) else ("ST_STRONG" if (pos and not bad) else "ST_IDLE")

    state = _chain_state_v2(nodes, alive, stage, grade, single)
    return alive, n_alive, single, stage, grade, state


def _chain_state_v2(nodes, alive, stage, grade, single):
    """旧枚举 state 供双端分桶；单节点无关联链清状态，不挂延续/接力。"""
    if single:
        return ""
    last_d = nodes[-1]["d"]
    last = [n for n in nodes if n["d"] == last_d]
    distinct_d = sorted({n["d"] for n in nodes if n["d"]})
    multi_batch = len(distinct_d) >= 2
    has_reversal = any(n.get("edge") == "L1" for n in nodes)
    has_relay = any(a in _RELAY_ACT for n in last for a in _act_roles(n))
    has_pos = any(a in _POS_ROLE for n in alive for a in _act_roles(n))

    if stage == "archived":
        return "ebb"
    if stage == "warn" or grade == "ST_BAD":
        return "ebb" if not has_pos else "diverge"
    if stage == "strong" or grade == "ST_STRONG":
        if has_reversal:
            return "reversal"
        if multi_batch and has_relay:
            return "relay"
        return "continue"
    return ""


def build_chains(out_days, latest_codes, demon_by_code):
    """按板块跨批归并题材链：节点按日串联，连边标 L1 同票 / L2 同板接力。

    节点字段与逐日批次行同源；prev_node 指向昨批同链节点，edge 标关联类型。
    概念簇归并留后续，当前按申万级板块归并；跨板块相邻簇只观察不成链。
    """
    NODE_KEYS = ["d", "c", "nm", "pool", "lu", "tier", "streak", "board",
                 "tier_role", "act_role", "ovt", "ch", "f5",
                 "vr", "ma5d", "dd", "nx1", "nx4", "demon"]
    chains = {}
    prev_by_board = {}
    for day in out_days:
        cur_by_board = {}
        for r in day["rows"]:
            b = r.get("board") or "未分类"
            cur_by_board.setdefault(b, []).append(r)
            ch = chains.setdefault(b, {"chain_id": b, "board": b, "nodes": [], "edges": []})
            prev_codes = prev_by_board.get(b, [])
            prev_node, edge = "", ""
            if r["c"] in prev_codes:
                prev_node, edge = r["c"], "L1"
            elif prev_codes:
                prev_node, edge = prev_codes[0], "L2"
            node = {k: r.get(k) for k in NODE_KEYS}
            node["d"] = day["d"]
            node["prev_node"] = prev_node
            node["edge"] = edge
            node["alive"] = r["c"] in latest_codes
            if r["c"] in demon_by_code:
                node["stage"] = demon_by_code[r["c"]].get("stage", "")
            ch["nodes"].append(node)
            if prev_node:
                ch["edges"].append({"type": edge, "from": prev_node, "to": r["c"], "board": b})
        prev_by_board = {b: [x["c"] for x in rs] for b, rs in cur_by_board.items()}
    out = []
    for b, ch in chains.items():
        alive, n_alive, single, stage, grade, state = _chain_metrics(
            ch["nodes"], latest_codes, demon_by_code)
        ch["n_alive"] = n_alive
        ch["single"] = single
        ch["stage"] = stage
        ch["grade"] = grade
        ch["state"] = state
        out.append(ch)
    return out


def build():
    track = load_json(TRACK, {"days": [], "settled": []})
    board = load_json(BOARD, {})
    demon = load_json(DEMON, {"items": []})
    days = track.get("days", []) or []
    settled = track.get("settled", []) or []
    settled_by_code = {}
    for s in settled:
        settled_by_code.setdefault(s["c"], s)
    demon_by_code = {}
    for it in demon.get("items", []) or []:
        if it.get("c"):
            demon_by_code[it["c"]] = it

    cand = candidate_lookup()
    board_by_code = {}
    for r in cand.values():
        pass

    out_days = []
    for i, day in enumerate(days):
        rows = day.get("rows", [])
        # 板块内最高梯队高度（补涨判定用）
        max_lu = {}
        for r in rows:
            b = cand.get(r["c"], {}).get("board") or board.get(r["c"]) or "未分类"
            max_lu[b] = max(max_lu.get(b, 0), r.get("prev_lu") or 0)
        high_by_board = {r["c"]: max_lu.get(
            cand.get(r["c"], {}).get("board") or board.get(r["c"]) or "未分类")
            for r in rows}
        repeat_set = set()
        if i >= 1:
            prev_codes = {r["c"] for r in days[i - 1]["rows"]}
            repeat_set = {r["c"] for r in rows} & prev_codes
        # 仅最新批回填候选明细；旧批 cand 查不到自然留空
        row_recs = build_rows(day, settled_by_code, cand, board,
                              repeat_set, high_by_board)
        pb = sum(1 for r in rows if "pb" in r.get("pool", ""))
        sy = sum(1 for r in rows if "sy" in r.get("pool", ""))
        out_days.append({
            "d": day["d"], "n": len(rows), "pb": pb, "sy": sy,
            "rows": row_recs,
        })

    links = build_links(days, settled_by_code, board)
    latest_codes = {r["c"] for r in out_days[-1]["rows"]} if out_days else set()
    chains = build_chains(out_days, latest_codes, demon_by_code)

    result = {
        "ver": "1.1",
        "gen": time.strftime("%Y-%m-%d %H:%M:%S", time.localtime()),
        "asof": days[-1]["d"] if days else "",
        "note": "强榜逐日观察对比：只做形态陈列，不进首选、不出买卖点、不承诺收益；"
                "走妖标记仅 T+4 到期后给出，未到期留空；分组 n<40 标 small 不下结论；"
                "历史表现非预测。",
        "days": out_days,
        "links": links,
        "chains": chains,
    }
    return result


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true")
    a = ap.parse_args()

    if a.check:
        cur = load_json(OUT, None)
        if cur is None:
            print("缺产物 %s" % OUT)
            return 2
        fresh = build()
        if cur.get("asof") != fresh.get("asof"):
            print("asof 不一致：产物 %s / 台账 %s" % (cur.get("asof"), fresh.get("asof")))
            return 1

        def _node_set(chs):
            return {(n["d"], n["c"]) for ch in chs for n in ch.get("nodes", [])}

        fresh_rows = {(day["d"], r["c"]) for day in fresh["days"] for r in day["rows"]}
        if _node_set(fresh.get("chains", [])) != fresh_rows:
            print("chains 节点与批次行不同源")
            return 1
        if _node_set(cur.get("chains", [])) != _node_set(fresh.get("chains", [])):
            print("chains 集合与产物不一致")
            return 1
        print("一致（asof=%s，批次 %d，跨批 %d，链卡 %d）" %
              (cur.get("asof"), len(cur.get("days", [])), len(cur.get("links", [])),
               len(cur.get("chains", []))))
        return 0

    result = build()
    with open(OUT, "w", encoding="utf-8") as f:
        json.dump(result, f, ensure_ascii=False, indent=1)
    h = hashlib.md5(open(OUT, "rb").read()).hexdigest()
    print("written %s（asof=%s，批次 %d，跨批 %d，md5=%s）" %
          (OUT, result["asof"], len(result["days"]), len(result["links"]), h[:8]))
    for d in result["days"]:
        demons = [x["c"] for x in d["rows"] if x["demon"]]
        print("  %s  %d 只（回踩 %d / 首阴 %d） 走妖到期 %d" %
              (d["d"], d["n"], d["pb"], d["sy"], len(demons)))
    for lk in result["links"]:
        print("  链路 %s→%s 复现 %d 接力 %d 组 复现率 %.1f%% 接力率 %.1f%%" %
              (lk["dp"], lk["dc"], len(lk["repeat"]), len(lk["relay"]),
               lk["repeat_rate"] * 100, lk["relay_rate"] * 100))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
