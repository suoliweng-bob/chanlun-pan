# -*- coding: utf-8 -*-
"""板块热度产线 → assets/boardhot.json（11.9.0）。

口径（全部可核对，不做黑箱）：
  板块/主题涨幅 = 成分股当日涨幅的**中位数**（不是成交额加权，避免一只大票带偏整组）
  成交额       = Σ(收盘 × 成交量) —— 日线没有成交额字段，这是近似值，只用于排序
  额环比       = 当日成交额 / 前 5 日均额（不含当日）
  上涨占比     = 成分中当日上涨只数 / 有行情的只数
  涨停家数     = 涨幅达到该票涨停幅度 −0.3pct 的只数（30/68 开头 20%，8/4 开头 30%，其余 10%）
  热度分 0-100 = 四项横截面百分位加权：涨幅中位 30 / 额环比 30 / 上涨占比 25 / 涨停家数 15
  「近 5 日」= 5 日累计涨幅中位数；「在榜」= 最近 5 个交易日里进入涨幅中位前 10 的天数

成分 < 8 只的板块不参与板块排名（397 个里有 208 个不足 8 只），但其成分仍计入所属主题。

用法：python3 gen_boardhot.py [YYYYMMDD]
产物：assets/boardhot.json
"""
import glob
import io
import json
import os
import statistics
import time

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
BARS = os.path.join(HERE, "cache", "bars_nfq")
THR = 8
TOP = 10


def lim_pct(code):
    if code[:2] in ("30", "68"):
        return 20.0
    if code[:1] in ("8", "4"):
        return 30.0
    return 10.0


def load():
    """返回 {code: (days[], closes[], amts[])}，只保留最近 40 根"""
    out = {}
    for fp in glob.glob(os.path.join(BARS, "*.json")):
        code = os.path.basename(fp)[:-5]
        try:
            rows = json.load(io.open(fp, encoding="utf-8"))
        except Exception:
            continue
        if len(rows) < 7:
            continue
        rows = rows[-40:]
        d = [int(r[0]) for r in rows]
        c = [float(r[4]) for r in rows]
        a = [float(r[4]) * float(r[5]) for r in rows]      # 收盘 × 成交量 ≈ 成交额
        out[code] = (d, c, a)
    return out


def pct_rank(vals):
    """横截面百分位（0-100），用于把四项不同量纲压成同一把尺"""
    idx = sorted(range(len(vals)), key=lambda i: vals[i])
    n = len(vals)
    out = [0.0] * n
    i = 0
    while i < n:
        j = i
        while j + 1 < n and vals[idx[j + 1]] == vals[idx[i]]:
            j += 1
        r = (i + j) / 2.0 / max(n - 1, 1) * 100.0
        for k in range(i, j + 1):
            out[idx[k]] = r
        i = j + 1
    return out


def agg(items):
    """items: [(r1, m5, up, amt, amtR, zt)]"""
    if not items:
        return None
    n = len(items)
    return dict(
        n=n,
        m1=round(statistics.median([x[0] for x in items]) * 100, 2),
        m5=round(statistics.median([x[1] for x in items]) * 100, 2),
        up=round(sum(1 for x in items if x[2]) / float(n) * 100, 1),
        amt=round(sum(x[3] for x in items), 1),
        amtR=round(statistics.median([x[4] for x in items if x[4] is not None]) if any(
            x[4] is not None for x in items) else 1.0, 2),
        zt=sum(x[5] for x in items),
    )


def score_of(rows):
    """四项百分位加权 → 0-100，返回 (score, 明细)"""
    if not rows:
        return
    p1 = pct_rank([r["m1"] for r in rows])
    pa = pct_rank([r["amtR"] for r in rows])
    pu = pct_rank([r["up"] for r in rows])
    pz = pct_rank([float(r["zt"]) for r in rows])
    for i, r in enumerate(rows):
        s = p1[i] * 0.30 + pa[i] * 0.30 + pu[i] * 0.25 + pz[i] * 0.15
        r["score"] = round(s, 1)
        r["comp"] = [["涨幅中位", r["m1"], round(p1[i], 1)],
                     ["额环比", r["amtR"], round(pa[i], 1)],
                     ["上涨占比", r["up"], round(pu[i], 1)],
                     ["涨停家数", r["zt"], round(pz[i], 1)]]
    rows.sort(key=lambda r: -r["score"])
    for i, r in enumerate(rows):
        r["rank"] = i + 1


def main(argv):
    t0 = time.time()
    bars = load()
    if not bars:
        print("无日线缓存，boardhot 不更新")
        return 1
    days = sorted({d for (ds, _, _) in bars.values() for d in ds[-6:]})
    D = int(argv[1]) if len(argv) > 1 else max(days)

    recs = {}      # code -> per-day dict
    for code, (ds, cs, as_) in bars.items():
        if not ds or ds[-1] != D:
            continue
        i = len(ds) - 1
        if i < 6:
            continue
        r1 = cs[i] / cs[i - 1] - 1.0
        m5 = cs[i] / cs[i - 6] - 1.0
        base = [as_[k] for k in range(max(0, i - 5), i)]
        amtR = (as_[i] / (sum(base) / len(base))) if base and sum(base) > 0 else None
        recs[code] = dict(r1=r1, m5=m5, amt=as_[i] / 1e8,
                          amtR=(round(amtR, 3) if amtR else None),
                          zt=1 if r1 * 100 >= lim_pct(code) - 0.3 else 0)

    board_of = json.load(io.open(os.path.join(ROOT, "assets", "board.json"), encoding="utf-8"))
    tm = json.load(io.open(os.path.join(HERE, "theme_map.json"), encoding="utf-8"))
    tmap = tm["map"]

    # 板块
    bd = {}
    for code, r in recs.items():
        b = board_of.get(code)
        if not b:
            continue
        bd.setdefault(b, []).append(r)
    boards = []
    for b, rs in bd.items():
        a = agg([(r["r1"], r["m5"], r["r1"] > 0, r["amt"], r["amtR"], r["zt"]) for r in rs])
        a["name"] = b
        a["theme"] = tmap.get(b, "fin")
        a["ranked"] = len(rs) >= THR
        boards.append(a)

    # 主题
    th = {}
    for code, r in recs.items():
        b = board_of.get(code)
        t = tmap.get(b, "fin") if b else None
        if not t:
            continue
        th.setdefault(t, []).append(r)
    themes = []
    for tid, name in [(t["id"], t["name"]) for t in tm["themes"]]:
        rs = th.get(tid, [])
        if not rs:
            continue
        a = agg([(r["r1"], r["m5"], r["r1"] > 0, r["amt"], r["amtR"], r["zt"]) for r in rs])
        a["id"] = tid
        a["name"] = name
        a["nb"] = sum(1 for x in boards if x["theme"] == tid and x["ranked"])
        themes.append(a)

    score_of([t for t in themes])
    ranked_boards = [b for b in boards if b["ranked"]]
    score_of(ranked_boards)

    # 在榜天数：最近 5 个交易日里，各主题/板块进涨幅中位前 10 的次数
    hist = sorted(days)[-5:]
    onb_t, onb_b = {}, {}
    for d in hist:
        tv, bv = [], {}
        for code, (ds, cs, as_) in bars.items():
            if not ds or ds[-1] < d:
                continue
            try:
                i = ds.index(d)
            except ValueError:
                continue
            if i < 1:
                continue
            r1 = cs[i] / cs[i - 1] - 1.0
            b = board_of.get(code)
            t = tmap.get(b, "fin") if b else None
            rec = (r1, r1, r1 > 0, 0.0, None, 0)
            if t:
                tv.append((t, r1))
            if b:
                bv.setdefault(b, []).append(r1)
        for t, _ in [(k, 0) for k in onb_t]:
            pass
        tmed = {}
        for t, r1 in tv:
            tmed.setdefault(t, []).append(r1)
        top = sorted(tmed.items(), key=lambda kv: -statistics.median(kv[1]))[:TOP]
        for t, _ in top:
            onb_t[t] = onb_t.get(t, 0) + 1
        bmed = {b: statistics.median(v) for b, v in bv.items() if len(v) >= THR}
        for b, _ in sorted(bmed.items(), key=lambda kv: -kv[1])[:TOP]:
            onb_b[b] = onb_b.get(b, 0) + 1

    for t in themes:
        t["onb"] = onb_t.get(t["id"], 0)
    for b in boards:
        b["onb"] = onb_b.get(b["name"], 0)

    out = dict(
        ver="BOARDHOT-%d" % D, date=str(D), ts=time.strftime("%Y-%m-%d %H:%M:%S"),
        thr=THR, stocks=len(recs), nb=len(ranked_boards),
        themes=themes,
        boards=sorted(ranked_boards, key=lambda x: -x["score"]),
        dropped=[b["name"] for b in boards if not b["ranked"]],
    )
    fp = os.path.join(ROOT, "assets", "boardhot.json")
    io.open(fp, "w", encoding="utf-8").write(json.dumps(out, ensure_ascii=False, separators=(",", ":")))
    print("boardhot: %s 股票 %d 板块 %d(参评 %d) 主题 %d  %.1fs → %s" % (
        D, len(recs), len(boards), len(ranked_boards), len(themes), time.time() - t0, fp))
    for t in themes[:6]:
        print("  %-12s 分 %5.1f 涨幅中位 %+6.2f%% 5日 %+6.2f%% 上涨 %4.1f%% 额 %7.1f亿 环比 %.2f 涨停 %3d 在榜 %d" % (
            t["name"], t["score"], t["m1"], t["m5"], t["up"], t["amt"], t["amtR"], t["zt"], t["onb"]))
    return 0


if __name__ == "__main__":
    import sys
    raise SystemExit(main(sys.argv))
