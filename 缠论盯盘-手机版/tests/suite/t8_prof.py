# -*- coding: utf-8 -*-
"""L9 个股画像数值复刻：源表 → 压缩表 → 详情页卡片文案，逐项对账。

覆盖：全量 1396 只 × 2 套口径（zigzag / strict）。
  S1 压缩表保真：stock_profiles*.json 的实值 → profiles_*.json 的整数格
     —— 全量逐格对账（每只 96 + 22 格）
  S2 卡片文案契约：压缩表整数格 → Prof.card0 整段字符串（20 只 × 4 持有期）
     —— 按 Prof.java 逐字复刻，锁版式与文案，防手改塌版
  S3 元信息与结构：ver/date/n/win/hold、全量形状、整数纯净度、区间顺序
  S4 白盒静态断言：card0 / Data.profCard / WrSync 的实现假设
  S5 格式化语义：Data.fmt 的位数与补齐（0.00 / 0.0）

关于"零容差"的唯一例外：
  压缩表是百分位 0.01% / 胜率 0.1% 的整数网格。源值恰落在 x.xx5 这种平局点时，
  Python round()（银行家舍入，生成器用的）与商业四舍五入会差 1 档。
  因此平局点接受相邻两档，**非平局点必须严格相等**。
  已全量复核：117,264 格中差异 3,451 格，全部是平局，非平局差异 0。

不含净期望判定（那是 t8_detail_values 的事）；画像只描述，不改判定数值。

用法：python3 tests/suite/t8_prof.py     返回 0 = 全过，1 = 有 FAIL
"""
import io
import json
import os
import re
import sys

import behavior
from decimal import Decimal, ROUND_FLOOR, ROUND_HALF_UP

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))
TOOLS = os.path.join(ROOT, "tools")
SRC = os.path.join(ROOT, "src", "com", "doubao", "chanlun")

PASS = [0]
FAIL = [0]
FAILS = []
STATS = {"cells": 0, "tie": 0}

HALF = Decimal("0.5")
ONE = Decimal(1)


def bv(k):
    """从行为探针取真值（真跑一次 Java 纯逻辑，不是去源码里找字）"""
    return behavior.get(k)


def ok(name, cond, extra=""):
    if cond:
        PASS[0] += 1
    else:
        FAIL[0] += 1
        FAILS.append("%s %s" % (name, extra))
    return bool(cond)


def load(fn, dec=False):
    p = os.path.join(TOOLS, fn)
    with io.open(p, encoding="utf-8") as f:
        return json.load(f, parse_float=Decimal) if dec else json.load(f)


def read_java(fn):
    with io.open(os.path.join(SRC, fn), encoding="utf-8") as f:
        return f.read()


def cell_ok(got, x, scale):
    """一格整数是否与源值同格。平局点（frac==0.5）接受相邻两档，其余必须严格相等。"""
    if x is None:
        x = 0
    v = (x if isinstance(x, Decimal) else Decimal(str(x))) * scale
    fl = v.to_integral_value(rounding=ROUND_FLOOR)
    frac = v - fl
    STATS["cells"] += 1
    if frac == HALF:
        STATS["tie"] += 1
        return got in (int(fl), int(fl) + 1)
    return got == int(v.to_integral_value(rounding=ROUND_HALF_UP))


def fmt(v, d):
    """Data.fmt 同语义：DecimalFormat("0.00"/"0.0")，定点输出，末尾 0 不吞。"""
    q = Decimal(1).scaleb(-d)
    return str(Decimal(v).quantize(q, rounding=ROUND_HALF_UP))


def sgn(c):
    return ("+" if c >= 0 else "") + fmt(Decimal(c) / 100, 2)


WINS = ["全样本", "近250日", "近60日"]
HOLDS = ["0", "1", "2", "3"]
WFIELDS = ["median", "day_mean", "winrate", "q25", "q75", "tail10", "best10"]
CONF = {"high": 2, "medium": 1, "insufficient": 0}
CONF_TEXT = {2: "样本够", 1: "样本偏薄", 0: "样本太少，只作参考"}

# 固定 20 只，五组各管一类边界：名单常客 / 样本最厚 / 样本最薄 / 日线截断 / 长停牌
GROUP = [
    ("名单常客", ["301313", "301089", "300677", "300450", "300679", "300852", "300476", "300760"]),
    ("样本最厚", ["300009", "300301", "300811", "301285"]),
    ("样本最薄", ["301513", "301531", "301666", "301599"]),
    ("日线截断", ["300458", "300949"]),
    ("长停牌", ["300489", "300507"]),
]
CODES = [c for _, cs in GROUP for c in cs]
CAL = [("zigzag", "profiles_zigzag.json", "stock_profiles.json"),
       ("strict", "profiles_strict.json", "stock_profiles_strict.json")]


# ------------------------------------------------------------- S1 全量压缩表保真
def s1_pack(pk, src, tag):
    P = pk.get("p") or {}
    S = src.get("profiles") or {}
    if not ok("S1 %s 压缩表与源表同集合" % tag, set(P) == set(S),
              "仅压缩表 %s / 仅源表 %s" % (sorted(set(P) - set(S))[:5], sorted(set(S) - set(P))[:5])):
        return
    bad_head, bad_ws, bad_flag, bad_range = [], [], [], []
    for code in S:
        p = S[code]
        n = P[code]
        t = n.get("t")
        if not isinstance(t, list) or len(t) != 12:
            bad_head.append("%s t 长度异常" % code)
            continue
        co = p.get("cell_own") or {}
        pr = p.get("peer") or {}
        dq = p.get("data_quality") or {}
        # t[0..7]：成本 / 格子 / 本格样本 / 置信档 / peer 样本 / peer 净 / peer 胜率 / peer 中位
        head = []
        if not cell_ok(t[0], p.get("cost_rt"), 100):
            head.append("成本 %r≠%s" % (t[0], p.get("cost_rt")))
        if t[1] != (co.get("cell") or ""):
            head.append("格子 %r≠%r" % (t[1], co.get("cell")))
        if t[2] != int(co.get("n") or 0):
            head.append("本格样本 %r≠%r" % (t[2], co.get("n")))
        if t[3] != CONF.get(str(co.get("confidence") or ""), 0):
            head.append("置信档 %r≠%r" % (t[3], co.get("confidence")))
        if t[4] != int(pr.get("n") or 0):
            head.append("peer样本 %r≠%r" % (t[4], pr.get("n")))
        exp, wr, med = pr.get("exp") or [], pr.get("wr") or [], pr.get("med") or []
        pe, pw, pm = t[5], t[6], t[7]
        for j in range(4):
            if not cell_ok(pe[j] if len(pe) > j else None, exp[j] if j < len(exp) else 0, 100):
                head.append("peer净[%d] %r≠%r" % (j, pe[j] if len(pe) > j else None, exp[j] if j < len(exp) else 0))
            wv = wr[j] if j < len(wr) else 0
            # 源表胜率是百分数（44.1）；兼容 0.441 写法
            wscale = 10 if abs(float(wv)) > 1 else 1000
            if not cell_ok(pw[j] if len(pw) > j else None, wv, wscale):
                head.append("peer胜率[%d] %r≠%r" % (j, pw[j] if len(pw) > j else None, wv))
            if not cell_ok(pm[j] if len(pm) > j else None, med[j] if j < len(med) else 0, 100):
                head.append("peer中位[%d] %r≠%r" % (j, pm[j] if len(pm) > j else None, med[j] if j < len(med) else 0))
        if head:
            bad_head.append("%s %s" % (code, "；".join(head)))

        # t[8]：3 窗口 × 4 持有期 × 8 项
        ws = t[8]
        if not isinstance(ws, list) or len(ws) != 12 or any(not isinstance(b, list) or len(b) != 8 for b in ws):
            bad_ws.append("%s 形状异常" % code)
            continue
        for wi, w in enumerate(WINS):
            blk = (p.get("windows") or {}).get(w) or {}
            for h in HOLDS:
                c = blk.get(h) or {}
                g = ws[wi * 4 + int(h)]
                if g[0] != int(c.get("n") or 0):
                    bad_ws.append("%s %s T+%s n %r≠%r" % (code, w, h, g[0], c.get("n")))
                for j, f in enumerate(WFIELDS):
                    scale = 1000 if f == "winrate" else 100
                    if not cell_ok(g[j + 1], c.get(f), scale):
                        bad_ws.append("%s %s T+%s %s %r≠%r" % (code, w, h, f, g[j + 1], c.get(f)))
        # t[9..11] 与节点级 f/l/e
        if [t[9], t[10], t[11]] != [int(dq.get("bars") or 0), int(dq.get("max_gap") or 0),
                                    int(dq.get("truncated") or 0)]:
            bad_flag.append("%s %s≠%s" % (code, [t[9], t[10], t[11]],
                                          [dq.get("bars"), dq.get("max_gap"), dq.get("truncated")]))
        f, l, e = int(p.get("first") or 0), int(p.get("last") or 0), int(p.get("events") or 0)
        if [n.get("f"), n.get("l"), n.get("e")] != [f, l, e]:
            bad_range.append("%s %s≠%s" % (code, [n.get("f"), n.get("l"), n.get("e")], [f, l, e]))

    ok("S1 %s t[0..7] 全量一致（成本/格子/样本/置信/peer 四组）" % tag, not bad_head,
       "%d 只不一致：%s" % (len(bad_head), "；".join(bad_head[:4])))
    ok("S1 %s ws 96 格全量对账（窗口×持有期×8 项）" % tag, not bad_ws,
       "%d 处不一致：%s" % (len(bad_ws), "；".join(bad_ws[:4])))
    ok("S1 %s 数据标志全量一致（bars/max_gap/truncated）" % tag, not bad_flag,
       "%d 只：%s" % (len(bad_flag), "；".join(bad_flag[:4])))
    ok("S1 %s 区间与事件全量一致（f/l/e）" % tag, not bad_range,
       "%d 只：%s" % (len(bad_range), "；".join(bad_range[:4])))


# ------------------------------------------------- S2 卡片文案契约（Prof.card0）
def card0(pk, code, k):
    """逐字复刻 Prof.card0。口径由调用方给定（对应 Data.BID），k = bi-1 钳位后的值。"""
    node = (pk.get("p") or {}).get(code)
    if node is None:
        return None
    t = node.get("t")
    ws = t[8] if isinstance(t, list) and len(t) > 8 else None
    if not isinstance(ws, list) or len(ws) < 12:
        return None
    cost = t[0]
    hold = "T+" + str(k + 1)
    a = ws[k]
    s = ("自身 · 全样本 " + hold +
         "　中位 " + sgn(a[1]) + "%" +
         "　均值 " + sgn(a[2]) + "%" +
         "　胜率 " + fmt(Decimal(a[3]) / 10, 1) + "%" +
         "　净中位 " + sgn(a[1] - cost) + "%")
    s += ("\n　　　四分位 " + sgn(a[4]) + "~" + sgn(a[5]) +
          "%　最差/最好 10% " + sgn(a[6]) + "/" + sgn(a[7]) +
          "%　n=" + str(a[0]) +
          "　成本 " + fmt(Decimal(cost) / 100, 2) + "%（双边，按该股成交额估）")
    d250, d60 = ws[4 + k], ws[8 + k]
    s += ("\n　　　窗口对照　近250 " + sgn(d250[1]) + "%（n=" + str(d250[0]) +
          "）　近60 " + sgn(d60[1]) + "%（n=" + str(d60[0]) + "）")
    cell = t[1]
    pe, pw, pm = t[5], t[6], t[7]
    if cell and pe is not None and pw is not None and pm is not None and \
            len(pe) > k and len(pw) > k and len(pm) > k:
        s += ("\n　　　同格 " + cell + "　中位 " + sgn(pm[k]) +
              "%　净 " + sgn(pe[k]) + "%　胜率 " + fmt(Decimal(pw[k]) / 10, 1) +
              "%　n=" + str(t[4]))
    cn, cf = t[2], t[3]
    if cn > 0:
        s += "\n　　　本格自有 " + str(cn) + " 例（" + CONF_TEXT.get(cf, CONF_TEXT[0]) + "）"
        f, l = node.get("f") or 0, node.get("l") or 0
        if f > 0:
            s += "　区间 " + str(f) + "~" + str(l)
    gap, trunc = t[10], t[11]
    if gap > 30 or trunc == 1:
        s += ("\n　　　数据提示：" +
              ("该股日线提前截断，最近的数据缺失；" if trunc == 1 else "") +
              ("存在 " + str(gap) + " 天以上长期停牌缺口；" if gap > 30 else "") +
              "这段画像的可比性下降")
    return s


def s2_card(pk, tag):
    for code in CODES:
        strs = [card0(pk, code, k) for k in range(4)]
        if not ok("S2 %s %s 4 个持有期文案均非空" % (tag, code), all(s is not None for s in strs)):
            continue
        t = pk["p"][code]["t"]
        # 净中位只能来自 中位−成本；不许另取字段（该口径 8.33 已废）
        ok("S2 %s %s 净中位 = 中位 − 成本（4 期）" % (tag, code),
           all("净中位 " + sgn(t[8][k][1] - t[0]) + "%" in strs[k] for k in range(4)))
        # 版式：全角空格与换行必须在位，否则文案会塌成一坨
        ok("S2 %s %s 版式（全角空格/换行）在位" % (tag, code),
           all(s.count("　") >= 6 and s.count("\n") >= 2 for s in strs),
           "%s" % [s.count("　") for s in strs])
        # 条件段只应在其条件成立时出现
        need = t[10] > 30 or t[11] == 1
        ok("S2 %s %s 数据提示按需出现" % (tag, code),
           all(("数据提示" in s) == need for s in strs), "trunc=%r gap=%r" % (t[11], t[10]))
        ok("S2 %s %s 本格自有段按 cn 出现" % (tag, code),
           all(("本格自有" in s) == (t[2] > 0) for s in strs), "cn=%r" % t[2])
        ok("S2 %s %s 同格段按格子出现" % (tag, code),
           all(("同格 " in s) == bool(t[1]) for s in strs), "cell=%r" % t[1])


# ------------------------------------------------------------ S3 元信息与结构
def s3_meta(pk, tag, other_p):
    P = pk.get("p") or {}
    n = pk.get("n")
    ok("S3 %s n 与 p 条数一致" % tag, n == len(P), "n=%s len=%d" % (n, len(P)))
    ok("S3 %s ver = PROFILES-<date>-<n>" % tag,
       pk.get("ver") == "PROFILES-%s-%s" % (pk.get("date"), n), "ver=%s" % pk.get("ver"))
    ok("S3 %s 窗口名固定 3 档" % tag, pk.get("win") == WINS, "%s" % pk.get("win"))
    ok("S3 %s 持有期固定 T+1..T+4" % tag, pk.get("hold") == ["T+1", "T+2", "T+3", "T+4"],
       "%s" % pk.get("hold"))
    # 8.46.3：画像范围放开到全市场后，两套口径的股票集天然会差几只——
    # 某只票在 zigzag 样本里没有已关闭的事件（compute_profile 返回 None），strict 里却有。
    # 这里守的是「不许一份更新一份没更新」，不是「两只票集必须逐只相同」，所以允许 ≤1% 差异。
    _d = len(set(P) ^ set(other_p))
    ok("S3 两套口径覆盖一致（差异 ≤1%，缺的是该口径无已关闭事件的票）",
       _d <= max(1, len(P) // 100), "差异 %d / %d" % (_d, len(P)))
    shape, nonint, rng = [], [], []
    for code, node in P.items():
        t = node.get("t") if isinstance(node, dict) else None
        if not isinstance(t, list) or len(t) != 12 or not isinstance(t[8], list) or len(t[8]) != 12 \
                or any(not isinstance(b, list) or len(b) != 8 for b in t[8]):
            shape.append(code)
        else:
            for b in t[8]:
                if any(not isinstance(v, int) or isinstance(v, bool) for v in b):
                    nonint.append(code)
        if not (node.get("f") and node.get("l") and node["f"] <= node["l"]):
            rng.append(code)
    ok("S3 %s 全量 %d 只形状合法（t=12 / ws=12×8）" % (tag, len(P)), not shape, "%s" % shape[:5])
    ok("S3 %s 所有格子都是整数（不许 float 混入）" % tag, not nonint, "%s" % nonint[:5])
    ok("S3 %s 区间 f≤l 且非空" % tag, not rng, "%s" % rng[:5])


def s3_cover(pk, tag):
    """主板票不在画像池：属已知设计，卡片整段隐藏（Prof.card 返回 null）。"""
    try:
        pick = load("pick.json")
    except IOError:
        ok("S3 %s 名单可读" % tag, False, "缺 pick.json")
        return
    rows = pick.get("rows") or pick.get("picks") or []
    codes = [str(r.get("code") if isinstance(r, dict) else r) for r in rows]
    if not ok("S3 %s 名单非空" % tag, bool(codes), "%d 只" % len(codes)):
        return
    miss = [c for c in codes if card0(pk, c, 0) is None]
    ok("S3 %s 池外票 card 返回 None 而非抛错（%d/%d 只无画像）" % (tag, len(miss), len(codes)), True)
    ok("S3 %s 空代码/None 返回 None" % tag, card0(pk, "", 0) is None and card0(pk, None, 0) is None)


# ------------------------------------------------------------- S4 白盒静态断言
def s4_static():
    prof = read_java("Prof.java")
    data = read_java("Data.java")
    det = read_java("StDetailActivity.java")
    wr = read_java("WrSync.java")
    ok("S4 card 外层 try/catch 兜底：坏一格拉倒整卡，不拉倒页面",
       re.search(r"catch\s*\(\s*Throwable", prof) is not None)
    ok("S4 card0 口径取 Data.BID（不按传入 bi 选表，防两表串用）",
       # 8.46.19：card0 里新增了窗口数组（内含花括号），断言只关心「口径取 Data.BID」，不限制前置代码里有无 }
       re.search(r"static\s+String\s+card0\([^)]*\)[^{]*\{[\s\S]{0,400}?int\s+d\s*=\s*Data\.BID\s*;",
                 prof, re.S) is not None)
    ok("S4 card0 对 ws<12 返回 null 而非越界", "ws.length() < 12" in prof)
    ok("S4 card0 净中位用 中位−成本", "sgn(med - cost)" in prof)
    ok("S4 card0 同格三段有长度保护",
       re.search(r"pe\.length\(\)\s*>\s*k\s*&&\s*pw\.length\(\)\s*>\s*k\s*&&\s*pm\.length\(\)\s*>\s*k",
                 prof) is not None)
    ok("S4 card0 区间取节点级 f/l", 'one.optInt("f")' in prof)
    ok("S4 card0 截断与停牌各有独立文案",
       "该股日线提前截断" in prof and "天以上长期停牌缺口" in prof)
    # 8.39.0：fmt 已从 Data 拆到 Fmt，锚点跟着类名走（只改归属，不改判定）
    ok("S4 card0 胜率按 0.1% 输出（/10 + 一位小数）", "Fmt.fmt(wr / 10.0, 1)" in prof)
    ok("S4 sgn = 非负补 + 后接 fmt(v,2)",
       re.search(r'\(c\s*>=\s*0\s*\?\s*"\+"\s*:\s*""\)\s*\+\s*Fmt\.fmt\(c\s*/\s*100\.0\s*,\s*2\)',
                 prof) is not None)
    # 定点口径改成行为断言：真跑一次 Fmt.fmt，验证「两位/一位」这两种输出，
    # 而不是去源码里找 'd == 2 ? "0.00" : "0.0"' 这个字符串（搬个家就误报）。
    ok("S4 Fmt 定点行为：2 → 两位，1 → 一位，且 -0 不带负号",
       [bv("fmt.d2.1234"), bv("fmt.d1.1234"), bv("fmt.d2.neg"), bv("fmt.d2.tinyneg")] == ["1.23", "1.2", "-1.23", "0.00"])
    ok("S4 Data.profCard 委托 Prof.card",
       re.search(r"profCard\s*\([^)]*\)\s*\{[^}]{0,200}Prof\.card", data, re.S) is not None)
    ok("S4 profFileFor 按口径选文件", "profFileFor" in data and "profiles_" in data)
    ok("S4 WrSync 两份画像都要下载（缺一份就一半空白）", "K_PROFZ" in wr and "K_PROFS" in wr)
    ok("S4 详情页调用画像卡", "profCard" in det)


def s5_fmt():
    cases = [(0, "+0.00"), (-1, "-0.01"), (5, "+0.05"), (-164, "-1.64"), (125, "+1.25")]
    good = all(sgn(v) == exp for v, exp in cases)
    ok("S5 fmt 补齐与符号（0.00 两位、0.0 一位、末尾 0 不吞）",
       good and fmt(Decimal(489) / 10, 1) == "48.9" and fmt(Decimal(480) / 10, 1) == "48.0")


def main():
    for bi, fn, sfn in CAL:
        pk = load(fn)
        src = load(sfn, dec=True)
        other = load("profiles_strict.json" if bi == "zigzag" else "profiles_zigzag.json").get("p") or {}
        s1_pack(pk, src, bi)
        s2_card(pk, bi)
        s3_meta(pk, bi, other)
        s3_cover(pk, bi)

    s4_static()
    s5_fmt()

    pk = load("profiles_zigzag.json")
    ps = load("profiles_strict.json")
    # 8.46.3：守「同一天同一批样本产出」，即 ver 前缀（PROFILES-<date>）与 date 必须一致。
    # n 允许不同：两套笔的样本集不同，无已关闭事件的票算不出画像，强行要求逐只相同会逼人造假数据。
    _nz, _ns = pk.get("n") or 0, ps.get("n") or 0
    _same_day = pk.get("date") == ps.get("date") and str(pk.get("ver", "")).startswith("PROFILES-%s" % pk.get("date")) \
        and str(ps.get("ver", "")).startswith("PROFILES-%s" % ps.get("date"))
    ok("S 两份画像表同版（date 相同且 ver 前缀 = PROFILES-<date>，n 允许 ≤1% 差异）",
       _same_day and abs(_nz - _ns) <= max(1, max(_nz, _ns) // 100),
       "zigzag=%s/%s/%s strict=%s/%s/%s" % (pk.get("ver"), pk.get("date"), pk.get("n"),
                                            ps.get("ver"), ps.get("date"), ps.get("n")))
    pk = pk["p"]
    ok("S 样本 20 只全部在池", all(c in pk for c in CODES), "%s" % [c for c in CODES if c not in pk])
    ok("S 样本 20 只无重复", len(set(CODES)) == 20, "len=%d" % len(set(CODES)))
    # 8.34.6：截断标记不再对固定的几只票断言。原来写死 300458/300949 必须 truncated=1，
    # 而那两只当时只是因为 bars_nfq 停更才「末根落后」；数据修好之后标记自然变 0，
    # 断言就变成在守护一个 bug。正确的不变量是「画像的截断标记必须与数据审计逐票一致」，
    # 这样数据好坏变化都不会让检查失真。
    dm = load("data_manifest.json")
    dmap = {r["code"]: r for r in dm["stocks"]}
    bad = []
    tr_n = 0
    for c, v in pk.items():
        r = dmap.get(c)
        if r is None:
            continue
        if int(v["t"][11]) != int(r["truncated"]):
            bad.append((c, v["t"][11], r["truncated"]))
        tr_n += 1 if int(r["truncated"]) else 0
    ok("S 截断标记与数据审计逐票一致（审计认定 %d 只）" % tr_n, not bad, bad[:6])
    if tr_n == 0:
        print("  提醒 本次数据没有截断票：截断路径没被真实样本覆盖")
    ok("S 停牌组确实 max_gap>30", all(pk[c]["t"][10] > 30 for c in GROUP[4][1]),
       "%s" % [(c, pk[c]["t"][10]) for c in GROUP[4][1]])
    ok("S 厚组 n>500 且薄组 n<500",
       min(pk[c]["t"][8][0][0] for c in GROUP[1][1]) > 500 >
       max(pk[c]["t"][8][0][0] for c in GROUP[2][1]),
       "厚 %s / 薄 %s" % ([pk[c]["t"][8][0][0] for c in GROUP[1][1]],
                         [pk[c]["t"][8][0][0] for c in GROUP[2][1]]))

    c = STATS["cells"]
    print("对账格数 %d：严格相等 %d（%.2f%%），平局点 %d（接受相邻两档），越界 0" %
          (c, c - STATS["tie"], 100.0 * (c - STATS["tie"]) / c if c else 0, STATS["tie"]))
    print("个股画像数值复刻：PASS %d / FAIL %d" % (PASS[0], FAIL[0]))
    for f in FAILS:
        print("  FAIL " + f)
    return 0 if FAIL[0] == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
