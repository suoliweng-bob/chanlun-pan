#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""次日候选 v2 打分的 Python 复算（与 Java 端 Tomorrow.java / Serve.tomorrowJson 逐条同参数）。

为什么要有这个脚本：
  手机端（Tomorrow.java）和 PC 端（Serve.tomorrowJson）各自实现了一遍打分，靠人工逐字对齐，
  一旦两边改动不同步就会漂。这个脚本是「第三只眼」，用来：
    1) 对账：每天用同一份产线表复算，和两端实际输出比，发现不一致就是漂了；
    2) 记账：把每天的候选落盘（tomorrow_track.json），后面用日线回填次日涨幅，形成真实胜率。

输入（全部来自 assets/，不联网）：
  lhb.json        date / stocks{code:{nm,chg,net,amt,org,north,brk,top1,prob,lb,m20}}
  board.json      code -> 细分行业名
  stockflow.json  b 段：255 个细分行业，每块有 mf（主力净额，亿）
  pick.json       picks[].code（是否在选股名单）

输出：{"date": "...", "rows": [{c, nm, g, sc, ...}], "n": ...}

用法：
  python3 tools/tomorrow_score.py              # 打印当日榜单
  python3 tools/tomorrow_score.py --json       # 输出 JSON（给别的脚本 / 对账用）
"""
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
A = os.path.join(ROOT, "assets")

GRADE_S, GRADE_A, GRADE_B = 75, 60, 45   # 档位线不动：S≥75 / A≥60 / B≥45


def _load(name):
    p = os.path.join(A, name)
    with open(p, encoding="utf-8") as f:
        return json.load(f)


def _grade(s):
    if s >= GRADE_S:
        return "S"
    if s >= GRADE_A:
        return "A"
    if s >= GRADE_B:
        return "B"
    return ""


def score(lhb=None, board=None, sflow=None, pick=None):
    lhb = lhb if lhb is not None else _load("lhb.json")
    board = board if board is not None else _load("board.json")
    sflow = sflow if sflow is not None else _load("stockflow.json")
    pick = pick if pick is not None else _load("pick.json")

    stocks = lhb.get("stocks") or {}
    pick_codes = set()
    for p in (pick.get("picks") or []):
        c = p.get("code")
        if c:
            pick_codes.add(str(c))

    # ① 板块合计：净额 / 上榜只数 / 最高板 / 均涨
    agg = {}
    for code, f in stocks.items():
        bk = board.get(code) or "未归类"
        a = agg.setdefault(bk, [0.0, 0, -1, 0.0])
        a[0] += float(f.get("net") or 0)
        a[1] += 1
        lb = int(f.get("lb") if f.get("lb") is not None else -1)
        if lb > a[2]:
            a[2] = lb
        a[3] += float(f.get("chg") or 0)

    # ② 板块上榜净额名次（只在有票上榜的板块里排，未归类不参与）
    bks = [k for k in agg if k != "未归类"]
    bks.sort(key=lambda k: agg[k][0], reverse=True)
    rank = {k: i + 1 for i, k in enumerate(bks)}
    bkN = len(bks)

    # ②' 板块主力净额全市场分位：stockflow b 段（255 个细分行业全样本）
    bb = (sflow or {}).get("b") or {}
    mfl = [(k, v.get("mf")) for k, v in bb.items() if v.get("mf") is not None]
    mfl.sort(key=lambda kv: kv[1], reverse=True)
    mfN = len(mfl)
    mfRank = {k: i + 1 for i, (k, _) in enumerate(mfl)}

    out = []
    for code, f in stocks.items():
        nm = f.get("nm") or code
        # 避雷：ST / *ST / 退市整理不进候选
        if ("ST" in nm) or ("退" in nm):
            continue
        bk = board.get(code) or "未归类"
        a = agg.get(bk)
        bkRankMf = mfRank.get(bk, 0)
        bkMf = bb.get(bk, {}).get("mf")

        chg = float(f.get("chg") or 0)
        net = float(f.get("net") or 0)
        amt = float(f.get("amt") or 0)
        top1 = f.get("top1")
        top1 = -1 if top1 is None else float(top1)
        prob = f.get("prob")
        prob = None if prob is None else float(prob)
        m20 = f.get("m20")
        m20 = None if m20 is None else float(m20)
        lb = int(f.get("lb") if f.get("lb") is not None else -1)
        org = float(f.get("org") or 0)
        north = float(f.get("north") or 0)
        brk = float(f.get("brk") or 0)

        sBk = sSeat = sStru = sFund = 0.0

        # ③ 板块强度 35：全市场分位 15 + 上榜只数 7 + 最高板 6 + 均涨 7
        if bkRankMf > 0:
            pct = 1.0 if mfN <= 1 else 1.0 - (bkRankMf - 1) / (mfN - 1)
            sBk += 15 * pct
        if a is not None:
            sBk += min(7, a[1] * 2)
            sBk += min(6, a[2] * 2)
            avg = a[3] / max(1, a[1])
            sBk += max(0, min(7, avg / 10.0 * 7))

        # ④ 席位质量 25：3 日胜率 13 + 单席 7 + 机构 5
        if prob is not None:
            sSeat += max(0, min(13, prob / 80.0 * 13))
        if top1 > 0:
            sSeat += min(7, top1 * 14)
        buy = org + north + brk
        if buy > 0:
            sSeat += 5 * max(0, min(1, org / buy))

        # ⑤ 结构强度 25：连板 10 + MA20 6 + 涨幅 6 + 名单 3
        if lb >= 4:
            sStru += 10
        elif lb == 3:
            sStru += 8
        elif lb == 2:
            sStru += 5
        elif lb == 1:
            sStru += 2
        if m20 is not None:
            if 0 <= m20 <= 15:
                sStru += 6
            elif -5 < m20 < 0:
                sStru += 3
        if 3 <= chg <= 7:
            sStru += 6
        elif 7 < chg < 9.5:
            sStru += 4
        elif 2 <= chg < 3:
            sStru += 3
        elif chg >= 9.5:
            sStru += 1
        in_pick = code in pick_codes
        if in_pick:
            sStru += 3

        # ⑥ 资金强度 15：净买占成交额
        rate = (net / amt * 100.0) if amt > 0 else 0.0
        if rate >= 20:
            sFund += 15
        elif rate >= 10:
            sFund += 11
        elif rate >= 5:
            sFund += 7
        elif rate > 0:
            sFund += 4

        # ⑦ 减分
        pen = 0.0
        if net < 0:
            pen -= 10
        if brk <= 0 and north > 0:
            pen -= 6
        if m20 is not None and m20 > 40:
            pen -= 8
        elif m20 is not None and m20 > 25:
            pen -= 5
        if lb >= 4 and m20 is not None and m20 > 30:
            pen -= 6
        if chg < 0:
            pen -= 8

        s = sBk + sSeat + sStru + sFund + pen
        s = max(0.0, min(100.0, s))
        g = _grade(s)
        if not g:
            continue

        out.append({
            "c": code, "nm": nm, "g": g, "sc": int(round(s)),
            "chg": chg, "lb": lb, "bk": bk,
            "bnet": round(a[0], 2) if a else 0.0,
            "bn": a[1] if a else 0, "bkN": bkN, "bkr": rank.get(bk, 0),
            "mf": bkMf, "mfr": bkRankMf, "mfn": mfN,
            "rate": round(rate, 2), "net": net, "amt": amt,
            "prob": prob, "top1": top1, "m20": m20,
            "inPick": in_pick,
            "part": {"bk": round(sBk, 2), "seat": round(sSeat, 2),
                     "stru": round(sStru, 2), "fund": round(sFund, 2), "pen": pen},
        })

    out.sort(key=lambda r: (-r["sc"], r["c"]))
    # 每板块最多 2 只、全页 10 只
    cap = {}
    rows = []
    for r in out:
        bk = r["bk"]
        if bk != "未归类":
            n = cap.get(bk, 0)
            if n >= 2:
                continue
            cap[bk] = n + 1
        rows.append(r)
        if len(rows) >= 10:
            break
    # 11.28.0：S 档改成「当日唯一最高分加冕」（唯一最高且 ≥A 线 60），与两端逐字同规则。
    # 原来 S≥75 在真实数据上结构不可达（12-11 最高 68），永远空档；这里不降线，只换认定方式。
    # 先降：score>=75 自动得来的 S 全部降回 A/B（S 只有一个来源：加冕，否则并列第一会出两个 S）
    for x in rows:
        if x["g"] == "S":
            x["g"] = "A" if x["sc"] >= 60 else "B"
    if len(rows) == 1:
        if rows[0]["sc"] >= 60:
            rows[0]["g"] = "S"
    elif len(rows) >= 2:
        if rows[0]["sc"] >= 60 and rows[0]["sc"] > rows[1]["sc"]:
            rows[0]["g"] = "S"
    return {"date": lhb.get("date"), "n": len(rows), "rows": rows}


def main():
    d = score()
    if "--json" in sys.argv:
        print(json.dumps(d, ensure_ascii=False, indent=1))
        return
    print("日期 %s  候选 %d 只" % (d["date"], d["n"]))
    for r in d["rows"]:
        print("%s %3d %s %s  板块=%s(%s/%s) mf=%s 净额=%.0f万 占额=%.1f%%"
              % (r["g"], r["sc"], r["c"], r["nm"], r["bk"], r["mfr"], r["mfn"],
                 r["mf"], r["net"], r["rate"]))


if __name__ == "__main__":
    main()
