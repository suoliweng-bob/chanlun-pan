#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""次日候选的「记账 + 结算」：把每天的候选落盘，再用日线回填次日真实表现。

为什么：这个功能一直在给"最可能冲高"的排序，但从来没有验证过它到底准不准。
没有验证，调参就只能靠感觉。这个脚本每天做两件事：

  1) 记账：把当天（lhb.json 的 date）复算出的候选写进 assets/tomorrow_track.json；
  2) 结算：对历史上还没结算的候选，用 tools/cache/bars_nfq（5223 只全 A 日线）取
     「T 日收盘 → T+1 日开/高/收」，算出次日开盘幅度、最高涨幅、收盘涨幅，
     并统计上涨占比、涨停近似占比、各档位均涨幅。

口径写死（避免以后自己骗自己）：
  - c0 用 T 日收盘（前复权），c1 用 T 之后第一根日线的收盘；不是盘中最高价当收益；
  - 「涨停近似」按次日收盘涨幅 ≥9.5% 记，不区分 20cm 板；
  - 只有进榜单的票才统计，不拿全市场做基准 —— 这是对榜单自身的评价，不是超额收益。

产出：
  assets/tomorrow_track.json   完整记账（days + settled）
  assets/lhb.json 的 "trk"   汇总一行（手机/PC 已有这张表，不再新增表、不动 PULL_TOTAL）

用法：
  python3 tools/gen_tomorrow_track.py            # 记账 + 结算 + 回写 trk
  python3 tools/gen_tomorrow_track.py --dry      # 只算不写
  python3 tools/gen_tomorrow_track.py --selftest # 用已知历史造一条记录，验证结算数学
"""
import json
import os
import sys
from datetime import datetime

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
A = os.path.join(ROOT, "assets")
TRACK = os.path.join(A, "tomorrow_track.json")
BARS_META = os.path.join(HERE, "_bars_mm.json")
BARS_NPY = os.path.join(HERE, "_bars_mm.npy")

sys.path.insert(0, HERE)
import tomorrow_score  # noqa: E402


# ---------------- 日线访问 ------------------------
def _bars_reader():
    import numpy as np
    meta = json.load(open(BARS_META, encoding="utf-8"))
    codes, offs = meta["codes"], meta["offsets"]
    arr = np.load(BARS_NPY, mmap_mode="r")
    idx = {c: i for i, c in enumerate(codes)}

    def rows(code):
        i = idx.get(code)
        if i is None:
            return []
        return arr[offs[i]:offs[i + 1]]

    return rows


def _settle_one(rows, d0):
    """在单只票的日线里，找 d0 那根和它之后第一根，返回 (c0, d1, op, hi, c1)。"""
    n = len(rows)
    i0 = None
    for i in range(n - 1, -1, -1):
        dd = str(int(rows[i][0]))
        if dd == d0:
            i0 = i
            break
        if dd < d0:
            break
    if i0 is None or i0 + 1 >= n:
        return None
    c0 = float(rows[i0][4])
    r1 = rows[i0 + 1]
    d1 = str(int(r1[0]))
    return c0, d1, float(r1[1]), float(r1[2]), float(r1[4])


def _stats(settled):
    st = [s for s in settled if s.get("nx") is not None]
    if not st:
        return {"n": 0}
    n = len(st)
    up = sum(1 for s in st if s["nx"] > 0)
    lim = sum(1 for s in st if s["nx"] >= 9.5)
    big = sum(1 for s in st if s["nx"] >= 5)
    avg = sum(s["nx"] for s in st) / n
    avg_hi = sum(s["hx"] for s in st if s.get("hx") is not None) / n
    best = max(st, key=lambda s: s["nx"])
    g = {}
    for s in st:
        gg = s.get("g") or "?"
        a = g.setdefault(gg, {"n": 0, "nx": 0.0})
        a["n"] += 1
        a["nx"] += s["nx"]
    for k, a in g.items():
        a["avg"] = round(a["nx"] / a["n"], 2)
        del a["nx"]
    return {
        "n": n, "up": up, "upRate": round(up * 100.0 / n, 1),
        "lim": lim, "limRate": round(lim * 100.0 / n, 1),
        "big": big, "bigRate": round(big * 100.0 / n, 1),
        "avgNx": round(avg, 2), "avgHi": round(avg_hi, 2),
        "best": {"nm": best.get("nm"), "d": best.get("d"), "nx": round(best["nx"], 2)},
        "byGrade": g,
    }


def run(dry=False, selftest=False):
    today = datetime.now().strftime("%Y%m%d")
    sc = tomorrow_score.score()
    d0 = str(sc["date"] or "").replace("-", "")
    if len(d0) != 8:
        print("lhb date 异常：%r" % sc["date"])
        return 1

    track = {"ver": 1, "upd": today, "days": [], "settled": []}
    if os.path.exists(TRACK):
        track.update(json.load(open(TRACK, encoding="utf-8")))

    days = {x["d"]: x for x in track.get("days", [])}
    # 1) 记账：同一天只记一次（重跑不覆盖，保留第一次的名单，避免事后改口）
    if d0 not in days:
        days[d0] = {"d": d0, "ts": datetime.now().strftime("%Y-%m-%d %H:%M"),
                    "rows": [{"c": r["c"], "nm": r["nm"], "g": r["g"], "sc": r["sc"]}
                             for r in sc["rows"]]}
        print("记账 %s：%d 只" % (d0, len(days[d0]["rows"])))
    else:
        print("记账 %s：已存在（%d 只），跳过" % (d0, len(days[d0]["rows"])))

    if selftest:
        # 造一条 20261210 的假记录，验证「T+1 结算」这段数学是对的
        days["20261210"] = {"d": "20261210", "ts": "selftest", "rows": [
            {"c": "002696", "nm": "百洋股份", "g": "A", "sc": 68},
            {"c": "000030", "nm": "富奥股份", "g": "A", "sc": 63},
            {"c": "600682", "nm": "南京新百", "g": "B", "sc": 58},
        ]}
        print("selftest：注入 20261210 三条假记录")

    # 2) 结算
    rows_of = _bars_reader()
    settled = [s for s in track.get("settled", []) if s.get("d") != "20261210" or not selftest]
    done = {(s["d"], s["c"]) for s in settled if s.get("nx") is not None}
    for d in sorted(days):
        if d >= d0 and not selftest:
            continue
        for r in days[d]["rows"]:
            if (d, r["c"]) in done:
                continue
            got = _settle_one(rows_of(r["c"]), d)
            if got is None:
                continue
            c0, d1, op, hi, c1 = got
            o = {"d": d, "d1": d1, "c": r["c"], "nm": r["nm"], "g": r["g"], "sc": r["sc"],
                 "c0": round(c0, 2), "c1": round(c1, 2),
                 "nx": round((c1 / c0 - 1) * 100, 2),
                 "ox": round((op / c0 - 1) * 100, 2),
                 "hx": round((hi / c0 - 1) * 100, 2)}
            settled.append(o)

    track["days"] = [days[k] for k in sorted(days)]
    track["settled"] = settled
    st = _stats(settled)
    track["stat"] = st

    print("已结算 %d 条：上涨 %.1f%%、≥9.5%% %.1f%%、≥5%% %.1f%%、均涨 %.2f%%、次日最高均 %.2f%%"
          % (st.get("n", 0), st.get("upRate", 0), st.get("limRate", 0),
             st.get("bigRate", 0), st.get("avgNx", 0), st.get("avgHi", 0)))

    if dry:
        print("dry：不写文件")
        return 0

    with open(TRACK, "w", encoding="utf-8") as f:
        json.dump(track, f, ensure_ascii=False, indent=1)

    # 3) 回写 lhb.json 的 trk（手机/PC 都已有这张表，不新增表）
    p = os.path.join(A, "lhb.json")
    lhb = json.load(open(p, encoding="utf-8"))
    upd = track.get("upd") or today
    lhb["trk"] = {"upd": upd, "n": st.get("n", 0),
                  "upRate": st.get("upRate", 0), "limRate": st.get("limRate", 0),
                  "bigRate": st.get("bigRate", 0),
                  "avgNx": st.get("avgNx", 0), "avgHi": st.get("avgHi", 0),
                  "last": (track["days"][-1]["d"] if track.get("days") else "")}
    with open(p, "w", encoding="utf-8") as f:
        json.dump(lhb, f, ensure_ascii=False, separators=(",", ":"))
    print("已写 %s 与 lhb.json.trk" % os.path.relpath(TRACK, ROOT))
    return 0


if __name__ == "__main__":
    sys.exit(run(dry="--dry" in sys.argv, selftest="--selftest" in sys.argv))
