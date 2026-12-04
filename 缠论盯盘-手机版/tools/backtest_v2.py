# -*- coding: utf-8 -*-
"""多因子 T+1~T+3 回溯：结构 + 情绪 + 资金 + 板块/可比股 + 外围。

每个交易日收盘后可得因子：
  结构  距失效%、是否向上笔、站上 MA5、T+1 档位（A/B/C）
  情绪  当日涨幅、换手、量比(额/前5日均额)、上影线、距 MA5 缺口
  资金  当日主力净占比、前5日主力净额合计
  板块  同行业其他票当日涨幅均值、自身在同行业中的涨幅分位
  可比  同行业里 T+1 档 A 的只数
  外围  隔夜纳斯达克涨跌（前一美股交易日）

输出：每个因子分档的 T+1 / T+3 胜率；再做一张“加分制”分层的单调性检验。
"""
import json, os, sys, statistics

sys.path.insert(0, ".")
import check_stock as C

HERE = os.path.dirname(os.path.abspath(__file__))


def load(p, d=None):
    try:
        return json.load(open(p))
    except Exception:
        return d if d is not None else {}


def fmt(d):
    d = str(d)
    return "%s-%s-%s" % (d[:4], d[4:6], d[6:8]) if len(d) == 8 and d.isdigit() else d


def main():
    bars = load(os.path.join(HERE, "_v2_bars.json"))
    flow = load(os.path.join(HERE, "_v2_flow.json"))
    ind = load(os.path.join(HERE, "_v2_ind.json"))
    us = load(os.path.join(HERE, "_v2_us.json"))
    nas = us.get("ixic", {})
    print("样本票 %d 只" % len(bars))

    # 日期 → 代码 → 当日涨幅（用于同行业/同池均值）
    daymap = {}
    for code, b in bars.items():
        for i in range(1, len(b)):
            daymap.setdefault(fmt(b[i][0]), {})[code] = (b[i][4] / b[i - 1][4] - 1) * 100

    rows = []
    for code, b in bars.items():
        n = len(b)
        if n < 70:
            continue
        ind_name = ind.get(code, "")
        fl = flow.get(code, {})
        db = [dict(d=x[0], o=x[1], h=x[2], l=x[3], c=x[4], tr=x[5], a=x[6]) for x in b]
        for i in range(60, n - 3):
            bs = db[: i + 1]
            pts = C.zigzag(bs)
            if not pts:
                continue
            zg, zd = C.zone(pts)
            c, h, l, o = db[i]["c"], db[i]["h"], db[i]["l"], db[i]["o"]
            turn = db[i]["tr"]
            amt = db[i]["a"]
            cl = [x["c"] for x in bs]
            ma5 = sum(cl[-5:]) / 5.0
            sup = sorted({round(v, 2) for _, t, v in pts if t == 0 and v < c}, reverse=True)[:2]
            fail = sup[0] if sup else None
            faildist = (c / fail - 1) * 100 if fail else 99
            up = pts[-1][1] == 1
            above = c > ma5
            if up and above and faildist >= 3:
                g = "A"
            elif ((not up) and (not above)) or faildist < 3:
                g = "C"
            else:
                g = "B"

            prev_c = db[i - 1]["c"]
            chg = (c / prev_c - 1) * 100
            avg5amt = sum(x["a"] for x in db[i - 5:i]) / 5.0
            vr = amt / avg5amt if avg5amt else 1
            upper = (h - max(o, c)) / c * 100
            ma5gap = (c / ma5 - 1) * 100

            date = fmt(db[i]["d"])
            f = fl.get(date) or [0, 0]
            f5 = 0
            for j2 in range(1, 6):
                if i - j2 >= 0:
                    dd = fmt(db[i - j2]["d"])
                    f5 += (fl.get(dd) or [0, 0])[0]

            peers = [v for k, v in (daymap.get(date) or {}).items() if k != code and ind.get(k) == ind_name]
            ind_chg = sum(peers) / len(peers) if peers else 0
            rank = 100.0 * sum(1 for v in peers if v < chg) / len(peers) if peers else 50

            seg1 = db[i + 1]
            r1 = (seg1["c"] / c - 1) * 100
            h1 = (seg1["h"] / c - 1) * 100
            seg3 = db[i + 1:i + 4]
            r3 = (seg3[-1]["c"] / c - 1) * 100
            h3 = (max(x["h"] for x in seg3) / c - 1) * 100
            d3 = (min(x["l"] for x in seg3) / c - 1) * 100
            p2 = 1 if h3 >= 2 else 0

            # 隔夜纳指：A 股 T 日开盘前用的是美股前一交易日
            prev_days = sorted([d for d in nas if d < date])
            nasv = nas[prev_days[-1]] if prev_days else 0

            rows.append(dict(code=code, date=date, g=g, faildist=faildist, up=up, above=above,
                             chg=chg, turn=turn, vr=vr, upper=upper, ma5gap=ma5gap,
                             fr=f[1], f5=f5, ind=ind_chg, rank=rank, nas=nasv,
                             r1=r1, h1=h1, r3=r3, h3=h3, d3=d3, p2=p2))
    print("样本 %d 条\n" % len(rows))

    def st(sub, col="r1"):
        if not sub:
            return None
        win = sum(1 for x in sub if x[col] > 0) / len(sub) * 100
        return (len(sub), win, sum(x[col] for x in sub) / len(sub), sum(x["h3"] for x in sub) / len(sub))

    def table(title, key, cuts):
        print("== %s ==" % title)
        print("%-16s %6s %7s %8s %8s %8s" % ("档", "样本", "T+1胜率", "T+1收益", "T+3胜率", "T+3收益"))
        for lab, lo, hi in cuts:
            sub = [x for x in rows if lo <= x[key] < hi]
            a, b3 = st(sub, "r1"), st(sub, "r3")
            if a and b3:
                print("%-16s %6d %6.1f%% %+7.2f%% %6.1f%% %+7.2f%%"
                      % (lab, a[0], a[1], a[2], b3[1], b3[2]))
        print("")

    base = st(rows, "r1"), st(rows, "r3")
    print("基线：T+1 胜率 %.1f%%（%+.2f%%）｜T+3 胜率 %.1f%%（%+.2f%%）\n"
          % (base[0][1], base[0][2], base[1][1], base[1][2]))

    for g in ("A", "B", "C"):
        sub = [x for x in rows if x["g"] == g]
        a, b3 = st(sub, "r1"), st(sub, "r3")
        if a:
            print("%-16s %6d %6.1f%% %+7.2f%% %6.1f%% %+7.2f%%" % (g + " 档", a[0], a[1], a[2], b3[1], b3[2]))
    print("")

    table("情绪·当日涨幅", "chg", [("<0%", -99, 0), ("0~3%", 0, 3), ("3~6%", 3, 6), (">6%", 6, 99)])
    table("情绪·换手率", "turn", [("<3%", -99, 3), ("3~8%", 3, 8), ("8~15%", 8, 15), (">15%", 15, 99)])
    table("情绪·量比", "vr", [("<0.8", -99, 0.8), ("0.8~1.5", 0.8, 1.5), ("1.5~2.5", 1.5, 2.5), (">2.5", 2.5, 99)])
    table("情绪·上影线", "upper", [("<0.5%", -99, 0.5), ("0.5~1.5%", 0.5, 1.5), (">1.5%", 1.5, 99)])
    table("资金·当日主力净占比", "fr", [("<-5%", -99, -5), ("-5~0%", -5, 0), ("0~5%", 0, 5), (">5%", 5, 99)])
    table("资金·5日主力净额(亿)", "f5", [("<-1", -99, -1), ("-1~0", -1, 0), ("0~1", 0, 1), (">1", 1, 99)])
    table("板块·同行均值涨幅", "ind", [("<0%", -99, 0), ("0~1%", 0, 1), (">1%", 1, 99)])
    table("可比·同行涨幅分位", "rank", [("<30%", -99, 30), ("30~70%", 30, 70), (">70%", 70, 101)])
    table("外围·隔夜纳指", "nas", [("<0%", -99, 0), ("0~1%", 0, 1), (">1%", 1, 99)])

    # 加分制（每个维度 1 分，先验方向，不做拟合）
    def sc(x):
        s = 0
        s += 1 if x["fr"] > 0 else 0
        s += 1 if x["f5"] > 0 else 0
        s += 1 if x["ind"] > 0 else 0
        s += 1 if x["rank"] >= 50 else 0
        s += 1 if x["nas"] > 0 else 0
        s += 1 if 2 <= x["turn"] <= 15 else 0
        s += 1 if x["vr"] >= 1 else 0
        s += 1 if x["upper"] < 1.5 else 0
        s += 2 if x["g"] == "A" else 0
        return s

    print("== 加分制（结构A档2分 + 资金2 板块2 外围1 情绪3 = 0~8 分） ==")
    print("%-10s %6s %8s %8s %8s %8s" % ("总分", "样本", "T+1胜率", "T+1收益", "T+3胜率", "T+3收益"))
    for lab, lo, hi in [("0~2", 0, 3), ("3~4", 3, 5), ("5~6", 5, 7), ("7~8", 7, 99)]:
        sub = [x for x in rows if lo <= sc(x) < hi]
        a, b3 = st(sub, "r1"), st(sub, "r3")
        if a:
            print("%-10s %6d %7.1f%% %+7.2f%% %7.1f%% %+7.2f%%" % (lab, a[0], a[1], a[2], b3[1], b3[2]))

    json.dump(rows, open(os.path.join(HERE, "_v2_rows.json"), "w"))


if __name__ == "__main__":
    main()
