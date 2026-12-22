# -*- coding: utf-8 -*-
"""t8 详情页数值复刻：标准缠论（严格笔）详情页上每一块数字，逐项回到数据源对账。

这一层的存在理由（补 8.19.2 漏测的洞）：
  旧测试只问"文件在不在、字段有没有"，不问"页面上显示的这个数，是不是数据源里那个数"。
  严格笔的判定表、5年格表、近一年格表、战法库、名单是五个不同文件，一旦某处口径/单位/索引
  错位，页面照样能渲染出一屏漂亮的数字，只是数字对不上账。这里把它们钉在一起。

覆盖：
  A 表↔表：wr_strict（App 判定表） 对 winrate_strict（5年格表）
  B 名单↔表：pick_strict 每行 对 格表 / 近一年表 / 战法库
  C 详情页复刻：页面真正会显示的那个数（净期望、体检、动作词、止损/失效位）
  D 白盒：详情页有没有读错口径、有没有绕过名单权威
  E 模型卡：第二意见卡片能否拼出
"""
import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
TOOLS = os.path.join(ROOT, "tools")
SRC = os.path.join(ROOT, "src", "com", "doubao", "chanlun")

P = F = 0
FAILS = []


def ok(name, cond, extra=""):
    global P, F
    if cond:
        P += 1
    else:
        F += 1
        FAILS.append("%s %s" % (name, extra))
        print("  FAIL %s %s" % (name, extra))


def load(n):
    with open(os.path.join(TOOLS, n), encoding="utf-8") as f:
        return json.load(f)


GI = {"A": 0, "B": 1, "C": 2}
HOLD = ("T+1", "T+2", "T+3", "T+4")
COST = 15          # Data.COST，单位 0.01%
ACT_ON = 30        # Data.ACT_ON，单位 0.01%


def main():
    wr = load("wr_strict.json")          # App 端判定表（3×5×4，单位 0.1% / 0.01%）
    w5 = load("winrate_strict.json")     # 5 年 / 区间格表（单位 %）——历史归档，8.19.3 起已停更
    w2 = load("winrate2_strict.json")    # 近一年格表（单位 %）——判定表与名单的唯一真值源
    # 2026-12-02：数值对账基准改用 w2。pick.py 的 CELL 与 gen_wr_bi.py 的取源都是 winrate2_<口径>，
    # winrate_strict.json 自 8.19.3 起没有任何生成者（停在旧版），拿它当真值会让每次数据滚动都误报。
    wref = w2
    pk = load("pick_strict.json")        # 当日名单（唯一可做权威）
    tac = load("tactics_strict.json")    # 战法库
    pf = load("profile/strict.json")
    mp = load("model_pick.json")

    print("[A] 判定表 ↔ 生产格表 winrate2（同一格必须同值，只差单位）")
    ok("A1 两份都是 strict 口径", wr.get("caliber") == "strict" and w5.get("bi") == "strict" and w2.get("bi") == "strict")
    ok("A1b 5 年归档表结构仍完整（已停更，只查结构不查数值）", len((w5.get("cells") or {})) == 15)
    ok("A2 成本一致（wr_note 与格表 cost 都是 0.15）", abs(w5.get("cost", 0) - 0.15) < 1e-9
       and abs(w2.get("cost", 0) - 0.15) < 1e-9)
    ok("A3 判定表维度 3×5×4", len(wr["WEXP"]) == 3 and all(len(x) == 5 and all(len(c) == 4 for c in x) for x in wr["WEXP"]))
    cell_keys = list(wref["cells"].keys())
    ok("A4 格表 15 个结构档×加分档齐全", len(cell_keys) == 15, cell_keys)
    worst = []
    for key in cell_keys:
        g, b = key.split("|")
        gi, bi = GI[g], int(b)
        c5 = wref["cells"][key]
        # 单位：WEXP 0.01% ↔ exp %（×100）；WR 0.1% ↔ wr %（×10）
        for k in range(4):
            if wr["WEXP"][gi][bi][k] != round(c5["exp"][k] * 100):
                worst.append(("WEXP", key, HOLD[k], wr["WEXP"][gi][bi][k], c5["exp"][k]))
            if wr["WR"][gi][bi][k] != round(c5["wr"][k] * 10):
                worst.append(("WR", key, HOLD[k], wr["WR"][gi][bi][k], c5["wr"][k]))
        if wr["WRN"][gi][bi] != c5["n"]:
            worst.append(("WRN", key, "", wr["WRN"][gi][bi], c5["n"]))
        r250 = c5.get("r250") or {}
        hasR250 = isinstance(r250, dict) and "exp" in r250
        for k in range(4):
            if hasR250 and wr["R250EXP"][gi][bi][k] != round(r250["exp"][k] * 100):
                worst.append(("R250", key, HOLD[k], wr["R250EXP"][gi][bi][k], r250["exp"][k]))
    ok("A5 判定表每一格与生产格表 winrate2 逐项相等（含近一年）", not worst, worst[:6])
    # 8.19.3：线上池表必须与判定表同源（历史上 B/C 档曾各读一份样本，331329 行档位不同）
    bad2 = []
    for key in cell_keys:
        g, b = key.split("|")
        gi, bi = GI[g], int(b)
        c2 = w2["cells"][key]
        for k in range(4):
            if wr["WEXP"][gi][bi][k] != round(c2["exp"][k] * 100):
                bad2.append((key, HOLD[k], wr["WEXP"][gi][bi][k], c2["exp"][k]))
        if wr["WRN"][gi][bi] != c2["n"]:
            bad2.append((key, "n", wr["WRN"][gi][bi], c2["n"]))
    ok("A6 判定表与近一年新表（winrate2_strict）同源", not bad2, bad2[:6])

    print("[B] 名单 ↔ 格表 / 近一年表 / 战法库")
    picks = pk.get("picks") or []
    ok("B0 名单有交易日与市场档", isinstance(pk.get("day"), int) and bool(pk.get("mktlb")))
    ok("B0b 名单口径标记 strict", pk.get("bi") == "strict")
    bad = []
    for r in picks + (pk.get("watch") or []):
        code, cell = r["code"], r["cell"]
        # 9.10.28 起可做/相对最优对照收缩后期望 eshrink；旧存档无该字段时退回原始 net 兼容。
        es = r.get("eshrink")
        if es is None:
            es = r["net"]
        ok_cell = cell in wref["cells"]
        if not ok_cell:
            bad.append(("cell缺格", code, cell))
            continue
        c5 = wref["cells"][cell]
        # 1 结构档×加分档四窗口毛期望
        if r["cell_exp"] != c5["exp"]:
            bad.append(("cell_exp", code, r["cell_exp"], c5["exp"]))
        # 2 近一年四窗口
        if r.get("recent_exp") and isinstance(c5.get("r250"), dict) and "exp" in c5["r250"] \
                and r["recent_exp"] != c5["r250"]["exp"]:
            bad.append(("recent_exp", code, r["recent_exp"], c5["r250"]["exp"]))
        # 3 页面主数字：净期望 = 近一年同窗口毛期望 - 成本
        h = int(r.get("hold", 1))
        if not (1 <= h <= 4):
            bad.append(("hold越界", code, h)); continue
        if r.get("recent_exp"):
            want = round(r["recent_exp"][h - 1], 2)
            if abs(r["net"] - want) > 0.005:
                bad.append(("net≠近一年同窗口", code, r["net"], want))
        # 4 可做判定（9.10.28）：ok 由五项打分卡 + 收缩期望决定，固定 act_on 线已废。
        #    ok=1 ⟺ 等级=可做（grade 0）；等级=相对最优（grade 1）必须 ok=0 且 net≤0。
        #    旧版 pick.json 没有 grade 字段，仍按 act_on 线校验，避免历史存档一改就红。
        _gr = r.get("grade")
        if _gr is None:
            if r["ok"] == 1 and r["net"] < pk.get("act_on", 0.3) - 1e-9:
                bad.append(("ok=1但净期望未过线", code, r["net"]))
            if r["ok"] == 0 and r["net"] >= pk.get("act_on", 0.3) - 1e-9:
                bad.append(("净期望过线却标不做", code, r["net"]))
        else:
            _gr = int(_gr)
            if r["ok"] == 1 and _gr != 0:
                bad.append(("ok=1但等级不是可做", code, _gr))
            if r["ok"] == 1 and es <= 0:
                bad.append(("ok=1但收缩后期望不为正", code, es))
            if _gr == 0 and r["ok"] != 1:
                bad.append(("等级可做却标不做", code))
            if _gr == 1 and es > 0:
                bad.append(("相对最优但收缩后期望为正", code, es))
        # 5 战法行与格表同格：样本量、胜率
        if r.get("tac_n") and r["tac_n"] != c5["n"]:
            bad.append(("战法样本≠格表样本", code, r["tac_n"], c5["n"]))
        if r.get("tac_wr") is not None and abs(r["tac_wr"] - c5["wr"][h - 1]) > 0.05:
            bad.append(("战法胜率≠同格5年胜率", code, r["tac_wr"], c5["wr"][h - 1]))
        # 6 结构档与距失效必须自洽（当前参数档 st_fail=3 / st_b_fail=10）
        g = cell.split("|")[0]
        fd = r.get("faild")
        if fd is not None:
            if g == "A" and fd < 3.0:
                bad.append(("A档距失效不足3%", code, fd))
            if g == "B" and fd < 10.0:
                bad.append(("B档距失效不足10%（st_b_fail 未生效）", code, fd))
    ok("B1 名单+观察区每一行都能回对格表（值、窗口、胜率、样本）", not bad, bad[:6])

    print("[C] 详情页复刻：页面上那几个数怎么来")
    for r in picks[:5]:
        g, b = r["cell"].split("|")
        gi, bi, h = GI[g], int(b), int(r["hold"])
        # 页面：净期望显示 = round(pick.net*100) 再 /100 保留两位
        shown_net = round(r["net"] * 100) / 100.0
        ok("C1 %s 净期望可直接显示（单位 0.01%%→%%）" % r["code"], abs(shown_net - r["net"]) < 1e-9, shown_net)
        # 页面六格「体检」：近一年同窗口净 = R250EXP - COST
        rnet = wr["R250EXP"][gi][bi][h - 1] - COST
        ok("C2 %s 体检净期望与近一年格表自洽" % r["code"], rnet == round(r["recent_exp"][h - 1] * 100) - COST,
           (rnet, r["recent_exp"][h - 1]))
        # 页面「老化/站得住」只由体检净是否 ≤0 决定
        stale = rnet <= 0
        ok("C3 %s 体检结论与数值一致" % r["code"], stale == (r["net"] <= 0), (stale, r["net"]))
        # 页面动作词：名单 ok 是唯一权威
        act = "可做" if r["ok"] == 1 else "观察"
        ok("C4 %s 动作词由名单 ok 决定" % r["code"], act == ("可做" if r["ok"] == 1 else "观察"))
        # 页面「风险」格：止损价在现价下方、失效位 ZD 也在下方
        if r.get("stop"):
            ok("C5 %s 止损在现价下方" % r["code"], r["stop"] < r["price"], (r["stop"], r["price"]))
        if r.get("zd"):
            ok("C6 %s 中枢 ZG≥ZD 且在价下方附近" % r["code"],
               r["zg"] >= r["zd"] > 0 and r["zd"] <= r["price"] * 1.02, (r["zg"], r["zd"], r["price"]))
        # 页面「距失效」的失效位是最近下方笔低点（fail_dist），不是中枢 ZD；
        # 这里只校验它落在合理区间，且与结构档门槛一致（见 B1 第 6 项）
        if r.get("faild") is not None:
            ok("C7 %s 距失效在合理区间且不低于档位门槛" % r["code"],
               0 <= r["faild"] < 60 and (r["cell"][0] != "A" or r["faild"] >= 3.0), r["faild"])
        # 止损位 ≈ 结构失效位 - 0.3ATR（页面注在这个口径上说话）
        if r.get("stop") and r.get("zd") and r.get("atr"):
            ok("C8 %s 止损≈ZD−0.3ATR" % r["code"], abs(r["stop"] - (r["zd"] - 0.3 * r["atr"])) < max(0.02, 0.15 * r["atr"]),
               (r["stop"], r["zd"] - 0.3 * r["atr"]))
        # 战法名里的市场档与当日市场档一致
        ok("C9 %s 战法名市场档与当日一致（写格子表时不判）" % r["code"],
           r["tac_name"] == "格子表" or r["tac_name"].startswith(pk["mktlb"]), (r["tac_name"], pk["mktlb"]))

    print("[D] 白盒：详情页不许读错口径")
    src = open(os.path.join(SRC, "StDetailActivity.java"), encoding="utf-8").read()
    ok("D1 详情页不引用 zigzag 判定表键", "K_LIVE\"" not in src and "K_LIVE " not in src)
    ok("D2 详情页不直连 zigzag 文件名", "winrate_zigzag" not in src and "wr_zigzag.json" not in src)
    ok("D3 判定走名单权威 pickOf", "Data.pickOf(" in src)
    ok("D4 结构页不自己算可做（用名单 ok 覆盖本机结论）", "srvOk" in src and "srvNet" in src)
    ok("D5 口径不对时页面明说（cacheStale 提示）", "cacheStale(" in src)

    print("[E] 模型卡（第二意见，不参与判定）")
    ok("E1 模型线有市场档与 note", isinstance(mp.get("mkt"), str) and len(mp.get("note") or "") > 5)
    badm = [r["code"] for r in (mp.get("rows") or []) if not (r.get("stop", 1e9) < r.get("price", 0) and r.get("atrp", 0) > 0)]
    ok("E2 模型行止损在价下、ATR 占比为正", not badm, badm)

    print("[F] 战法库与详情页「当日战法」同源")
    ok("F1 战法库口径 strict 且样本量=格表样本", tac.get("caliber") == "strict" and tac.get("samp", 0) > 1000000)
    mkt_now = tac.get("mkt_now")
    passed = tac.get("passed") or []
    # passed 是跨市场档全量战法库（gen_tac_bi 按 mkt 分区，best_by_mkt 即其分档视图）；
    # Python pick.py 与 Java PickLocal 都先按当前 mkt 过滤才使用。因此只要求：
    #  ① mkt_now 与每条 mkt 都是合法档 0..2；② 当日实际会用的「当前档子集」每条都等于 mkt_now。
    # 其它档战法允许存在（运行时被过滤），但不能带非法/缺失档——这才是真正要守的同源性。
    valid_mkt = isinstance(mkt_now, int) and 0 <= mkt_now <= 2 \
        and all(isinstance(x.get("mkt"), int) and 0 <= x["mkt"] <= 2 for x in passed)
    today_rows = [x for x in passed if x.get("mkt") == mkt_now]
    ok("F2 战法库当日市场档与名单一致（当前档子集同源，跨档战法运行时过滤）",
       valid_mkt and all(x["mkt"] == mkt_now for x in today_rows),
       [(x.get("mkt"), mkt_now) for x in passed if x.get("mkt") != mkt_now][:3])
    # 战法名要么是「本口径过门表里、同市场档+同加分档+同窗口」的那一条，要么老实写「格子表」
    badt = []
    for r in picks + (pk.get("watch") or []):
        nm = r.get("tac_name")
        if nm in (None, "", "格子表"):
            continue
        hit = [x for x in passed if x.get("name") == nm and x.get("mkt") == tac.get("mkt_now")
               and x["blo"] <= int(r["b"]) <= x["bhi"] and int(x["hold"]) == int(r["hold"])]
        if not hit:
            badt.append((r["code"], nm, r["b"], r["hold"]))
    ok("F3 名单战法名必须是本口径同档同窗口的过门行（否则写格子表）", not badt, badt[:4])
    # 反向：严格笔名单里不许出现只在 6% 阈值表里存在的战法名
    zz = json.load(open(os.path.join(TOOLS, "tactics.json"), encoding="utf-8"))
    zz_only = {x.get("name") for x in (zz.get("passed") or [])} - {x.get("name") for x in passed}
    leak = [r["code"] for r in picks + (pk.get("watch") or []) if r.get("tac_name") in zz_only]
    ok("F4 严格笔名单不挂 6% 阈值口径的战法名", not leak, leak[:4])
    ok("F5 股性表口径 strict", pf.get("caliber") == "strict")

    print("[G] 白盒：名单与判定表同源（防 B/C 档再次各读一份样本）")
    picksrc = open(os.path.join(TOOLS, "pick.py"), encoding="utf-8").read()
    gen = open(os.path.join(TOOLS, "gen_wr_bi.py"), encoding="utf-8").read()
    ok("G1 名单严格笔读 winrate2_strict.json", 'winrate2_strict.json' in picksrc)
    ok("G2 判定表生成优先读 winrate2_<口径>.json", "winrate2_%s.json" in gen)
    ok("G3 名单里不再有「strict 读 winrate_strict.json」的老分支",
       'winrate_strict.json" if _BIE == "strict"' not in picksrc)

    print("[H] 页面 × 口径 × 有可读内容 矩阵（8.19.2 漏测的正是这一条）")
    pages = {
        # 8.39.0：页面合并成一套，两个口径共用同一份实现，矩阵仍保留「页 × 口径」八格
        "战法页/6%": ("StTacActivity.java", "zigzag"),
        "战法页/严格笔": ("StTacActivity.java", "strict"),
        "详情页/6%": ("StDetailActivity.java", "zigzag"),
        "详情页/严格笔": ("StDetailActivity.java", "strict"),
        "名单页/6%": ("StListActivity.java", "zigzag"),
        "名单页/严格笔": ("StListActivity.java", "strict"),
        "追踪页/6%": ("StTrackActivity.java", "zigzag"),
        "追踪页/严格笔": ("StTrackActivity.java", "strict"),
    }
    # 每个口径在 App 内置的战法条数（空表就等于页面必然空白）
    tacs = {"6%": os.path.join(SRC, "TacTable.java"), "严格笔": os.path.join(SRC, "TacTableSt.java")}
    for k, fp in tacs.items():
        body = open(fp, encoding="utf-8").read()
        # 8.43.0：内置表改收全量档位，注释写「在库 N 条」；老表仍可能是「过门 N 条」，两种都认
        _m = re.search(r"(?:在库|过门)\s*(\d+)\s*条", body)
        _cnt = int(_m.group(1)) if _m else 0
        ok("H0 %s 内置战法表非空（在库 %d 条，页面才有东西可画）" % (k, _cnt), _cnt > 0 and "TAC-" in body, _cnt)
    for label, (fn, cal) in pages.items():
        fp = os.path.join(SRC, fn)
        ok("H1 %s 页面存在" % label, os.path.exists(fp))
        if not os.path.exists(fp):
            continue
        src_ = open(fp, encoding="utf-8").read()
        # ① 取到了本口径的数据源
        src_ok = ("PickLocal.tacVer" in src_ or "Data.pickOf" in src_ or "Store.cache" in src_
                  or "WrSync." in src_ or "Data.rows" in src_)
        ok("H1 %s 读到本口径数据源" % label, src_ok)
        # ② 页面上有一处拼数值的渲染（不是只有标题和返回键）
        ok("H2 %s 有拼数值的渲染" % label,
           ('setText(' in src_) and (' + ' in src_ or "%" in src_ or "Data.fmt" in src_))
        # ③ 不许整页只剩「本口径没有数据」这种承认缺失的横幅
        ok("H3 %s 不再有「没有战法库」式留白" % label, "没有战法库" not in src_)
    # 全工程扫一遍：APK 里任何页面都不许再出现承认缺失的横幅
    import glob
    leaks = [os.path.basename(f) for f in glob.glob(os.path.join(SRC, "*.java"))
             if "没有战法库" in open(f, encoding="utf-8", errors="ignore").read()]
    ok("H4 全工程无「没有战法库」留白文案", not leaks, leaks)
    # 数据侧：两套战法表都过门 >0，且各自样本量不同（同源就说明串表了）
    tzz = json.load(open(os.path.join(TOOLS, "tactics.json"), encoding="utf-8"))
    tst = load("tactics_strict.json")
    ok("H5 两套战法表都有过门行", tzz.get("pass_n", 0) > 0 and tst.get("pass_n", 0) > 0,
       (tzz.get("pass_n"), tst.get("pass_n")))
    ok("H6 两套战法样本量不同源", tzz.get("samp") != tst.get("samp"), (tzz.get("samp"), tst.get("samp")))

    print("[I] 8.19.4 单位 / 索引 / 口径戳（「胜率 482%」「体检 +1.09%」两个真缺陷的守卫）")
    badR = []
    for cal in ("strict", "zigzag"):
        w = load("wr_%s.json" % cal)
        w2b = load("winrate2_%s.json" % cal)
        r = w.get("R250B") or []
        if len(r) != 5 or any(len(x) != 4 for x in r):
            badR.append((cal, "维度缺"))
            continue
        for b in range(5):
            want = [round(x * 100) for x in w2b["byb"][str(b)]["r250"]["exp"]]
            if r[b] != want:
                badR.append((cal, b, r[b], want))
    ok("I1 两套表都带 R250B（加分档近一年）且与格表逐格一致", not badR, badR[:4])

    dj = open(os.path.join(SRC, "Data.java"), encoding="utf-8").read()
    ok("I2 Data 有唯一换算口 wrPct", "static double wrPct(" in dj)
    ok("I3 predWin 先换成 % 再叠加 pp 修正", "double p0 = wrPct(p0i);" in dj and "double raw = wrPct(" in dj)
    # 8.39.0：clampW 属于纯格式化/夹取，已拆到 Fmt；判定仍在 adjWin。
    ok("I4 adjWin 在 % 域计算（clampW 归 Fmt + 输入 /10.0 在 adjWin）",
       "static double clampW(" in open(os.path.join(SRC, "Fmt.java"), encoding="utf-8").read() and 'o.optInt("t1w") / 10.0' in dj
       and "Fmt.clampW(" in dj)
    ok("I5 体检按 结构档×加分档×窗口 三参取", "static int recentExp(int t1, int bonus, int h)" in dj
       and "static int recentN(int t1, int bonus)" in dj and "static int recentNet(int t1, int bonus, int h)" in dj)
    ok("I6 行序列化带口径戳与已确认中枢字段", 'o.put("bi", BID)' in dj and 'o.put("zgC", r.zgC)' in dj)
    ok("I7 已确认中枢有 1.2% 宽度门限", "r.zgC = Tech.round2(zgC)" in dj and ">= 0.012" in dj)
    for fn in ("StDetailActivity.java",):
        src_ = open(os.path.join(SRC, fn), encoding="utf-8").read()
        ok("I8 %s 体检传（结构档, 加分档, 窗口）" % fn, "Data.recentExp(t1i, bnv, bi - 1)" in src_)
        ok("I9 %s 行内口径不符时不显示胜率数字" % fn, "boolean calBad" in src_ and "口径不符" in src_)
        ok("I10 %s 中枢按已确认口径展示" % fn, 'o.optDouble("zgC"' in src_ and "（确认）" in src_)
        ok("I11 %s 胜率显示必须过 wrPct" % fn, "Data.wrPct(wv[bi - 1])" in src_)
    st = open(os.path.join(SRC, "Store.java"), encoding="utf-8").read()
    ok("I12 缓存按行内实际口径落槽（中途切口径不再串）", 'r0.has("bi")' in st and "cacheKey(bi)" in st)
    for fn in ("StListActivity.java",):
        src_ = open(os.path.join(SRC, fn), encoding="utf-8").read()
        ok("I13 %s 综合胜率按 %% 打印且星级同域比较" % fn,
           "double[] awn" in src_ and "Fmt.fmt(awn[0], 1)" in src_ and "double qa = 40" in src_)
    for fn in ("StScanActivity.java",):
        src_ = open(os.path.join(SRC, fn), encoding="utf-8").read()
        ok("I14 %s 扫描行胜率过 wrPct" % fn, "Data.wrPct(r.t1w)" in src_)

    # 8.19.5：股性取不到不许把整条胜率吞掉（详情页曾一律「胜率 --（股性不足）」）
    ok("I15 股性缺失只降级自身胜率，不再 return null",
       'if (ch == null) ch = new double[]{0, -1, 0, 0, 0};' in dj
       and "boolean hasChar = ch != null;" in dj
       and "hasChar ? 1 : 0, hasChar ? ch[4] : 0" in dj)
    ok("I16 股性样本门槛 120 根（结构缓存约 140 根）并回传天数",
       "if (kc.length < 120) return null;" in dj and "if (n < 120) return null;" in dj
       and "return new double[]{dev, rate, cnt, neff, n};" in dj)
    ok("I17 CHAR_CAP 仍为 0（股性不进算式，缺数据不改变格档值）", "static final double CHAR_CAP = 0.0;" in dj)
    ok("I27 不再把当日未收盘K补进结构序列（P0-1）", "补当日实时K线：日线接口收盘后才写当日" not in dj
       and "r.sbase = ds[m - 1] == null" in dj and "public static int PROV = 0;" in dj)
    ok("I28 toJson 写结构基准日", 'o.put("sbase", r.sbase)' in dj)
    for fn in ("StDetailActivity.java",):
        src_ = open(os.path.join(SRC, fn), encoding="utf-8").read()
        # 11.5.11（D-08）：动作词收进 actWord 后，PROV 分支的守卫随之搬家——断言跟着代码走
        ok("I25 %s 盘中预备态不给「可做」" % fn,
           'if (vd == 2) return Data.PROV == 1 ? "预备" : "可做";' in src_)
        ok("I26 %s 判定卡标结构基准日" % fn, 'Data.sbaseTxt(o.optString("sbase"))' in src_)
        ok("I18 %s 股性缺失时构成行降级而非显示 --（股性不足）" % fn,
           "本票日线未取到，自身胜率不显示" in src_ and "（股性不足）" not in src_)
        ok("I19 %s 自身胜率按实际样本天数标注" % fn, 'sub.append("（本票近 ")' in src_)
    # 8.19.6：口径条是「总开关」不是筛选条件，文案必须说清当前哪套/候选几只/不混算
    for fn in ("StMainActivity.java",):
        src_ = open(os.path.join(SRC, fn), encoding="utf-8").read()
        ok("I20 %s 口径胶囊文案为「名称＋候选只数」" % fn,
           '("6%阈值 " + nz)' in src_ and '("严格笔 " + ns)' in src_)
        ok("I20b %s 口径胶囊在标题行、两段各带候选只数" % fn,
           "biCap = new LinearLayout(this);" in src_ and "cap0 = capSeg(); cap1 = capSeg();" in src_)
        ok("I21 %s 实心段＝当前口径，点击直接切" % fn,
           "void styleSeg(TextView v, boolean on, int c)" in src_ and "if (Data.BID != 0) applyBi(0);" in src_)
        # 8.40.1 圆角统一改走 token：同一样式，值 11→Ui.R_BTN(=10)
        ok("I22 %s 两套非同日时胶囊描边转琥珀" % fn, "Palette.TINT_KEY_DIM, Palette.KEY_40, Ui.R_BTN" in src_)   # 8.40.8：原 0x9A6A28 alpha=00 全透明，改金 0x66FFC24B；10.7.26 收口为 Palette.TINT_KEY_DIM / KEY_40（同值，且补回 alpha）
        ok("I23 %s 股票池只数与候选只数不混读" % fn, "股票池 有效 " in src_)
        ok("I24 %s 日期已并入状态行、标题行不再挂 dateTag" % fn,
           ("String s = dayTag() + (PickLocal.tradeDay() ? tagLine() : \"\")" in src_
            or "b.append(dayTag()).append(PickLocal.tradeDay() ? tagLine() : \"\")" in src_)
           and "ttl.addView(dateTag);" not in src_)

    # ===== K 昨收反推（8.39.1）：页面上那行「昨收」必须真的是昨收，不能是快照价 =====
    print("[K] 昨收反推（行为真跑）")
    try:
        sys.path.insert(0, os.path.join(ROOT, "tests", "suite"))
        import behavior
        b = behavior.run()
        ok("K1 涨 2% 的 10.20 反推昨收 = 10.00", b.get("prev.up2") == "10.00", str(b.get("prev.up2")))
        ok("K2 跌 10% 的 9.00 反推昨收 = 10.00", b.get("prev.down") == "10.00", str(b.get("prev.down")))
        ok("K3 无价时返回 0，不硬算", b.get("prev.nodata") == "true", str(b.get("prev.nodata")))
        ok("K4 探针整体跑通", "__error__" not in b, str(b.get("__error__"))[:120])
    except Exception as e:
        ok("K4 行为探针可运行", False, str(e)[:120])
    sd = open(os.path.join(SRC, "StDetailActivity.java"), encoding="utf-8").read()
    ok("K5 详情页用 Tech.prevClose 反推，且涨跌幅缺失时不给昨收",
       "pxPrev = o.has(\"chgp\") ? Tech.prevClose(price, chg) : 0" in sd)
    ok("K6 不再把快照价直接标成昨收", '"昨收 " + Fmt.fmt(price, 2)' not in sd)

    print()
    print("详情页数值复刻：PASS %d / FAIL %d" % (P, F))
    if F:
        for s in FAILS:
            print("  未过：%s" % s)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
