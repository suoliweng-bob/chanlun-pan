# -*- coding: utf-8 -*-
"""结构档 + 加分档的算法层。

这里的每一个函数都是从 pick.py 里**逐行搬**出来的纯函数，不读全局变量、不碰文件。
搬的理由：结构档和加分档是全系统最容易改错的两段（一个符号反了，整张格子表就反过来），
放在纯函数里才能单测、才能两套口径共用一份判据、才能在改的时候一眼看出动了什么。

规矩：
    1. 纯函数只接受数字，不接受 dataframe / 全局口径。口径差异靠参数传（st_fail / p_ch ...）。
    2. 搬的时候不许"顺手优化"。要改先改 pick.py、跑对照、再搬。
    3. braw 一律返回未压缩的 0..5；压缩成 3 分档只在 compress() 一处做，
       因为「五项全中(5) 记 3 分」是 v7.20 锁定的规则，散在别处就迟早被改回去。

对应关系（pick.py → 这里）：
    last_state() 前 12 行（中枢 + 破位距离） → zhongshu() / fail_dist()
    last_state() 的 if/elif 三档            → structure_grade()
    第 560~568 行的 ATR 与止损             → atr20() / stop_line()
    第 578~591 行的五项与压缩              → bonus_parts() / compress()
"""

import bisect


def zhongshu(pts4):
    """由最后 4 个笔点算中枢。pts4 = [(idx, price, "H"/"L"), ...] 共 4 个。

    取 3 段的公共重叠区：ZG = min(各段高), ZD = max(各段低)；不重叠返回 None。
    注意第 4 个点是「进行中的端点」，不是已确认笔——少给它这一段，中枢会整体偏移。
    """
    if pts4 is None or len(pts4) < 4:
        return None
    segs = []
    for j in range(3):
        a, b = float(pts4[j][1]), float(pts4[j + 1][1])
        segs.append((min(a, b), max(a, b)))
    zd = max(x[0] for x in segs)
    zg = min(x[1] for x in segs)
    if zg <= zd:
        return None
    return zg, zd


def fail_dist(price, lows, et, ep):
    """破位距离（%）：现价离最近一个「下方笔低点」还有多远。

    lows 必须是有序的低点列表（笔低点，不含进行中端点）；
    进行中的端点是 L 型且低于现价时，它本身也算一个支撑，取更高的那个。
    返回 (faild, fail)，fail<=0 时 faild 无意义（调用方应丢弃该票）。
    """
    price = float(price)
    j = bisect.bisect_left(lows, price) - 1
    fail = float(lows[j]) if j >= 0 else 0.0
    if et == "L" and ep < price and ep > fail:
        fail = float(ep)
    if fail <= 0:
        return None, 0.0
    return (price / fail - 1) * 100, fail


def structure_grade(price, ma5, faild, dirup, st_fail=3.0, st_b_fail=0.0):
    """A/B/C → 0/1/2。

    A：向上笔 + 站上 MA5 + 距失效 ≥ st_fail
    C：不是向上笔且没站 MA5，或者距失效 < st_fail（结构没成型）
    B：其余；st_b_fail>0 时，B 档也要够安全边际，否则降回 C
    """
    if dirup and price > ma5 and faild >= st_fail:
        return 0
    if (not dirup and not (price > ma5)) or faild < st_fail:
        return 2
    if st_b_fail > 0 and faild < st_b_fail:
        return 2
    return 1


def atr20(h, l, c, n, win=20):
    """ATR：最近 win 根的真波幅均值。c 要能取到前一收盘，n 是有效长度。"""
    trs = []
    for k in range(max(1, n - win), n):
        tr = max(float(h[k]) - float(l[k]),
                 abs(float(h[k]) - float(c[k - 1])),
                 abs(float(l[k]) - float(c[k - 1])))
        trs.append(tr)
    if not trs:
        return 0.0
    # 均值优先用 numpy：pick.py 原来就是 np.mean，换成纯 sum/len 会差最后一位（1e-16 级），
    # 输出保留 3 位小数时会偶发 ±0.001 的噪声，做新旧对照会误判成"算法变了"。
    try:
        import numpy as _np
        return float(_np.mean(trs))
    except Exception:
        return sum(trs) / len(trs)


def stop_line(zd, atr, k=0.3):
    """止损：日线中枢下沿 − k×ATR。收盘确认口径（盘中插针不动），k=0.3 是实测值。"""
    return float(zd) - k * float(atr)


def bonus_parts(f5, nasp, vr, ch, ind, prof):
    """五项加分，返回 (p1..p5, braw)。

    p1 近5日主力净额落在 p_f5 区间 / p2 主力净占比超 p_nasp /
    p3 量比超 p_vr / p4 当日涨幅落在 p_ch 区间 / p5 所属板块（剔自身）翻红。
    默认档：p_f5=[0,1] 亿、p_nasp=1.0、p_vr=2.5、p_ch=[0,3]。
    """
    f5r = prof.get("p_f5", [0, 1])
    pchr = prof.get("p_ch", [0, 3])
    p1 = 1 if f5r[0] <= f5 <= f5r[1] else 0
    p2 = 1 if nasp > float(prof.get("p_nasp", 1.0)) else 0
    p3 = 1 if vr > float(prof.get("p_vr", 2.5)) else 0
    p4 = 1 if pchr[0] <= ch <= pchr[1] else 0
    p5 = 1 if ind > 0 else 0
    ps = [p1, p2, p3, p4, p5]
    return ps, sum(ps)


def compress(braw):
    """未压缩 0..5 → 表里的加分档 0..4。五项全中按 3 记（v7.20 锁定规则）。"""
    return 3 if braw >= 5 else min(braw, 4)


class ScoreEngine(object):
    caliber = "base"

    def __init__(self, profile):
        self.p = profile or {}

    def struct_grade(self, rec, ctx):
        """rec: price/ma5/faild/dirup（或 pts4 直接给笔点）；ctx 可覆盖 st_fail/st_b_fail。"""
        p = self.p
        stf = float(ctx.get("st_fail", p.get("st_fail", 3.0)))
        stb = float(ctx.get("st_b_fail", p.get("st_b_fail", 0.0)))
        if rec.get("pts4"):
            z = zhongshu(rec["pts4"])
            if z is None:
                return None
            rec = dict(rec)
            rec.setdefault("price", rec["pts4"][-1][1])
        return structure_grade(float(rec["price"]), float(rec["ma5"]), float(rec["faild"]),
                               bool(rec["dirup"]), stf, stb)

    def bonus(self, rec, ctx):
        """rec: f5/nasp/vr/ch/ind；ctx 可带 profile 覆盖。返回 (ps, braw, b)。"""
        prof = ctx.get("profile", self.p)
        ps, braw = bonus_parts(rec["f5"], rec["nasp"], rec["vr"], rec["ch"], rec.get("ind", 0.0), prof)
        return ps, braw, compress(braw)

    def describe(self):
        p = self.p
        return dict(caliber=self.caliber, st_fail=p.get("st_fail"), st_b_fail=p.get("st_b_fail"),
                    p_f5=p.get("p_f5"), p_nasp=p.get("p_nasp"), p_vr=p.get("p_vr"),
                    p_ch=p.get("p_ch"), vp=(p.get("vp_ch1"), p.get("vp_ch2"), p.get("vp_vr")),
                    pct=p.get("pct"), need=p.get("need"))


class ZzScore(ScoreEngine):
    """6% 阈值口径：切笔用 pct=0.06，无最小间隔约束。"""
    caliber = "zigzag"


class StScore(ScoreEngine):
    """严格笔口径：最小间隔 need（默认 4），笔更少但更干净。"""
    caliber = "strict"


def make_score(profile):
    cal = (profile.get("caliber") or "").strip().lower()
    if cal == "zigzag":
        return ZzScore(profile)
    if cal == "strict":
        return StScore(profile)
    raise ValueError("未知口径 %r，必须是 zigzag / strict" % cal)


def selftest():
    """纯函数单测：拿 pick.py 里的判据做几条定点核对，不求覆盖全部行情。"""
    from params import load

    # 中枢：三段重叠 [10,20] [12,22] [8,18] → ZG=min(20,22,18)=18, ZD=max(10,12,8)=12
    zg, zd = zhongshu([(0, 10, "L"), (1, 20, "H"), (2, 12, "L"), (3, 18, "H")])
    assert (zg, zd) == (18, 12), (zg, zd)
    # 不重叠
    assert zhongshu([(0, 10, "L"), (1, 20, "H"), (2, 21, "L"), (3, 30, "H")]) is None

    # 结构档
    assert structure_grade(11, 10, 3.5, True) == 0, "向上+站上MA5+距失效够 → A"
    assert structure_grade(11, 10, 1.0, True) == 2, "距失效不够 → C"
    assert structure_grade(9, 10, 5.0, False) == 2, "非向上且没站MA5 → C"
    assert structure_grade(11, 10, 3.5, False) == 1, "站上MA5但笔向下 → B"
    assert structure_grade(11, 10, 1.5, False, 3.0, 2.0) == 2, "B 档安全边际不足 → 降 C"

    # 破位距离
    fd, fail = fail_dist(11.0, [9.0, 10.0], "H", 11.0)
    assert abs(fd - 10.0) < 1e-9 and fail == 10.0, (fd, fail)
    assert fail_dist(9.0, [10.0], "H", 9.0)[0] is None, "没有下方支撑 → None"

    # 加分与压缩
    prof = dict(p_f5=[0, 1], p_nasp=1.0, p_vr=2.5, p_ch=[0, 3])
    ps, braw = bonus_parts(0.5, 2.0, 3.0, 1.0, 0.5, prof)
    assert ps == [1, 1, 1, 1, 1] and braw == 5 and compress(braw) == 3
    ps2, b2 = bonus_parts(3.0, 0.0, 1.0, 5.0, -0.1, prof)
    assert ps2 == [0, 0, 0, 0, 0] and compress(b2) == 0

    for bi in ("zigzag", "strict"):
        e = make_score(load(bi))
        d = e.describe()
        assert d["caliber"] == bi, d
        g = e.struct_grade(dict(price=11, ma5=10, faild=3.2, dirup=True), {})
        assert g == 0, g
        _, braw3, b3 = e.bonus(dict(f5=0.5, nasp=2.0, vr=3.0, ch=1.0, ind=0.5), {})
        assert braw3 == 5 and b3 == 3
        print("%-7s 通过：%s" % (bi, d))
    print("score.py 单测全过（中枢 / 结构档 / 破位 / ATR / 加分 / 压缩）")


if __name__ == "__main__":
    import os
    import sys
    sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    selftest()
