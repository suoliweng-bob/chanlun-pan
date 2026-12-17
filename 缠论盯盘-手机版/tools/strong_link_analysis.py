#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
跨批次关联盘点（研究留档，不进 manifest、不上线选型）。

回答两件事：
  1) 昨天一批强榜票和今天一批票之间有什么关联：同票复现 / 同板块接力 / 梯队高度对照；
  2) 昨天一批票今天(T+1)实际去向：涨跌、是否再涨停、是否再入榜，按承接档 ovt 分组看。

口径对齐 strong_track / strong_scan：
  - 日线 cache/bars_nfq/<code>.json：[date, open, high, low, close, volume]，00 不复权；
  - 涨停阈值：主板 9.5%、创业/科创 19.5%、北交所 29.5%（与扫描器一致，简化判定）；
  - 样本 n<40 标 small，只陈列不下结论；历史表现非预测，不构成买卖建议。
"""
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
A = os.path.join(ROOT, "assets")
CACHE = os.path.join(HERE, "cache", "bars_nfq")
TRACK = os.path.join(A, "strong_track.json")
BOARD = os.path.join(HERE, "cache", "board.json")


def load_json(path, default):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return default


def limit_thr(code):
    if code.startswith(("300", "301", "688", "689")):
        return 19.5
    if code.startswith(("8", "4", "920")):
        return 29.5
    return 9.5


def bars_of(code):
    return load_json(os.path.join(CACHE, code + ".json"), [])


def idx_of(bars, d):
    for i in range(len(bars) - 1, -1, -1):
        if str(bars[i][0]) == d:
            return i
        if str(bars[i][0]) < d:
            break
    return None


def t1_outcome(code, d0, d1):
    """返回 d1 相对 d0 收盘的 T+1 行情片段；取不到返回 None。"""
    b = bars_of(code)
    i0 = idx_of(b, d0)
    if i0 is None or i0 + 1 >= len(b):
        return None
    c0 = float(b[i0][4])
    r1 = b[i0 + 1]
    c1 = float(r1[4])
    chg = round((c1 / c0 - 1) * 100, 2)
    thr = limit_thr(code)
    lu1 = (c1 / c0 - 1) * 100 >= thr
    return {
        "d1": str(r1[0]), "c0": round(c0, 3), "c1": round(c1, 3),
        "nx1": chg,
        "h1": round((float(r1[2]) / c0 - 1) * 100, 2),
        "l1": round((float(r1[3]) / c0 - 1) * 100, 2),
        "lu1": bool(lu1),
    }


def main():
    track = load_json(TRACK, {"days": [], "settled": []})
    board = load_json(BOARD, {})
    days = {d["d"]: d["rows"] for d in track.get("days", [])}
    settled = {s["c"]: s for s in track.get("settled", [])}

    day_keys = sorted(days.keys())
    if len(day_keys) < 2:
        print("台账批次不足 2 批，无法跨批盘点。")
        return
    d_prev, d_cur = day_keys[-2], day_keys[-1]
    prev, cur = days[d_prev], days[d_cur]
    prev_codes = {r["c"] for r in prev}
    cur_codes = {r["c"] for r in cur}

    # 1) 同票复现
    repeat = sorted(prev_codes & cur_codes)

    # 2) 板块接力：昨日板块 -> 今日板块
    def bname(c):
        return board.get(c) or "未分类"
    prev_by_board, cur_by_board = {}, {}
    for r in prev:
        prev_by_board.setdefault(bname(r["c"]), []).append(r["c"])
    for r in cur:
        cur_by_board.setdefault(bname(r["c"]), []).append(r["c"])
    shared_boards = sorted(set(prev_by_board) & set(cur_by_board))
    relay = [
        {"board": b, "prev": prev_by_board[b], "cur": cur_by_board[b]}
        for b in shared_boards
    ]

    # 3) 昨日票 T+1 去向（今天）
    outcomes = []
    for r in prev:
        oc = t1_outcome(r["c"], d_prev, d_cur)
        ovt = settled.get(r["c"], {}).get("ovt", "")
        rec = {
            "c": r["c"], "nm": r["nm"], "pool": r["pool"],
            "prev_lu": r.get("prev_lu"), "ovt": ovt,
            "board": bname(r["c"]), "ch": r.get("ch"),
            "in_cur": r["c"] in cur_codes,
        }
        if oc:
            rec.update(oc)
        outcomes.append(rec)

    # 4) 按 ovt 汇总 T+1 去向（n<40 标 small）
    by_ovt = {}
    for o in outcomes:
        if "nx1" not in o:
            continue
        g = by_ovt.setdefault(o["ovt"] or "未分档", {"n": 0, "win": 0, "lu": 0, "vals": []})
        g["n"] += 1
        g["win"] += 1 if o["nx1"] > 0 else 0
        g["lu"] += 1 if o["lu1"] else 0
        g["vals"].append(o["nx1"])
    ovt_stat = {}
    for k, g in by_ovt.items():
        n = g["n"]
        ovt_stat[k] = {
            "n": n, "small": n < 40,
            "avg1": round(sum(g["vals"]) / n, 2),
            "win": round(g["win"] / n * 100, 1),
            "lu1": g["lu"],
        }

    # 4b) 跨批汇总率与梯队高度分布
    prev_boards = set(prev_by_board)
    relay_cur = [r for r in cur if bname(r["c"]) in prev_boards]

    def height_dist(rows):
        dist = {"1": 0, "2": 0, "3": 0, "≥4": 0}
        for r in rows:
            h = r.get("prev_lu") or 0
            if h >= 4:
                dist["≥4"] += 1
            else:
                dist[str(h)] += 1
        return dist

    summary = {
        "repeat_rate": round(len(repeat) / len(prev), 4),
        "relay_rate": round(len(relay_cur) / len(cur), 4),
        "relay_cur": [r["c"] for r in relay_cur],
        "height_prev": height_dist(prev),
        "height_cur": height_dist(cur),
    }

    # 5) 今日批梯队画像
    cur_profile = []
    for r in cur:
        cur_profile.append({
            "c": r["c"], "nm": r["nm"], "pool": r["pool"],
            "prev_lu": r.get("prev_lu"), "ch": r.get("ch"),
            "f5": r.get("f5"), "board": bname(r["c"]),
        })

    result = {
        "d_prev": d_prev, "d_cur": d_cur,
        "n_prev": len(prev), "n_cur": len(cur),
        "repeat": repeat,
        "relay": relay,
        "summary": summary,
        "outcomes": outcomes,
        "ovt_stat": ovt_stat,
        "cur_profile": cur_profile,
    }

    out_json = os.path.join(HERE, "strong_link.json")
    with open(out_json, "w", encoding="utf-8") as f:
        json.dump(result, f, ensure_ascii=False, indent=2)

    # 人类可读 md
    lines = []
    lines.append("# 跨批次关联盘点（研究留档）\n")
    lines.append(f"- 批次：{d_prev}（{len(prev)} 只）→ {d_cur}（{len(cur)} 只）")
    lines.append(f"- 同票复现：{len(repeat)} 只 {repeat if repeat else '（无）'}，复现率 {summary['repeat_rate']*100:.1f}%")
    lines.append(f"- 跨批同板块：{len(relay)} 组；接力率（今批属昨日已有板块）{summary['relay_rate']*100:.1f}%，接力票 {summary['relay_cur']}")
    for x in relay:
        lines.append(f"  - {x['board']}：昨 {x['prev']} → 今 {x['cur']}")
    lines.append(f"- 梯队高度分布（昨）：{summary['height_prev']}")
    lines.append(f"- 梯队高度分布（今）：{summary['height_cur']}")
    lines.append("\n## 昨日票 T+1 去向（按承接档 ovt）")
    lines.append("| 档 | n | small | 均幅% | 胜率% | 再涨停 |")
    lines.append("|---|---|---|---|---|---|")
    for k, g in sorted(ovt_stat.items()):
        lines.append(f"| {k} | {g['n']} | {'是' if g['small'] else '否'} | {g['avg1']} | {g['win']} | {g['lu1']} |")
    lines.append("\n## 昨日票明细（T+1）")
    lines.append("| 代码 | 名称 | 族 | 档 | 板块 | 昨涨幅 | T+1% | 高 | 低 | 再涨停 | 再入榜 |")
    lines.append("|---|---|---|---|---|---|---|---|---|---|---|")
    for o in outcomes:
        nx = o.get("nx1")
        lines.append("| {c} | {nm} | {pool} | {ovt} | {board} | {ch} | {nx} | {h1} | {l1} | {lu1} | {in_cur} |".format(
            c=o["c"], nm=o["nm"], pool=o["pool"], ovt=o["ovt"] or "-",
            board=o["board"], ch=o.get("ch"), nx=nx if nx is not None else "缺",
            h1=o.get("h1", "-"), l1=o.get("l1", "-"),
            lu1="是" if o.get("lu1") else "否", in_cur="是" if o["in_cur"] else "否"))
    lines.append("\n## 今日批画像")
    lines.append("| 代码 | 名称 | 族 | 昨连板 | 今涨幅 | 5日资金亿 | 板块 |")
    lines.append("|---|---|---|---|---|---|---|")
    for r in cur_profile:
        lines.append("| {c} | {nm} | {pool} | {prev_lu} | {ch} | {f5} | {board} |".format(**r))
    lines.append("\n> 样本 n<40 标 small 只陈列不下结论；历史表现非预测，不构成买卖建议。")

    out_md = os.path.join(HERE, "strong_link.md")
    with open(out_md, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")

    print("repeat:", repeat)
    print("relay:", [(x["board"], x["prev"], x["cur"]) for x in relay])
    print("ovt_stat:", json.dumps(ovt_stat, ensure_ascii=False))
    print("written:", out_json, out_md)


if __name__ == "__main__":
    main()
