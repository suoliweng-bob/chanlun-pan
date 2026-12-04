# -*- coding: utf-8 -*-
"""Python 单元测试：产线/闸门/清单三个工具模块的纯函数。

不跑行情全量，只测可判定的逻辑边界与口径常量；全量链路在 t4/t5 里测。
"""
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))          # 手机工程目录
TOOLS = os.path.join(ROOT, "tools")
sys.path.insert(0, TOOLS)

import pick_model as PM          # noqa: E402
import model_gate_check as MG    # noqa: E402
import manifest as MF            # noqa: E402

P = F = 0
FAILS = []


def ok(name, cond, extra=""):
    global P, F
    if cond:
        P += 1
        print("PASS %s" % name)
    else:
        F += 1
        FAILS.append(name)
        print("FAIL %s %s" % (name, extra))


def main():
    # ---------- pick_model：口径常量（锁定值，改了必须走人工） ----------
    ok("成本口径 0.15%", PM.COST == 0.15, PM.COST)
    ok("五日跌幅门槛 -3.0%", PM.DECLINE == -3.0)
    ok("ATR 止损倍数 1.0（用户锁定）", PM.ATR_MULT == 1.0)
    ok("涨停排除线 9.5%", PM.MAX_CH == 9.5)
    ok("成交额下限 0.5 亿", PM.MIN_AMT == 0.5)
    ok("每日上限 10 只", PM.TOP == 10)

    # ---------- pick_model：市场档判定 ----------
    m20, tag = PM.mkt_state(20250916)
    ok("涨市日判定为涨市", tag == "涨>+2%" and m20 > 2, (m20, tag))
    ok("市场档标签属于三档之一", tag in ("涨>+2%", "平-2~+2%", "跌<-2%"))
    ok("市场档与阈值一致", (m20 > 2) == (tag == "涨>+2%"))

    # ---------- model_gate_check：季度、年份回退、去重 ----------
    ok("季度键 20261127 → 2026Q4", MG.quarter(20261127) == "2026Q4", MG.quarter(20261127))
    ok("季度键 20260101 → 2026Q1", MG.quarter(20260101) == "2026Q1")
    ok("季度键 20250331 → 2025Q1", MG.quarter(20250331) == "2025Q1")
    ok("近 12 个月回退一年", MG._minus_year(20261127) == 20251127, MG._minus_year(20261127))
    ok("闰日回退不崩", isinstance(MG._minus_year(20240229), int))

    recs = []
    r1 = dict(q="2026Q1", model="M", day=20260330, verdict="观察", net12=-0.2, t=0.5, buckets=2)
    recs = MG._hist_append(recs, r1)
    ok("历史写入 1 条", len(recs) == 1)
    r1b = dict(q="2026Q1", model="M", day=20260331, verdict="观察", net12=-0.3, t=0.4, buckets=2)
    recs = MG._hist_append(recs, r1b)
    ok("同季度去重（保留最后一次）", len(recs) == 1 and recs[0]["net12"] == -0.3, recs)
    flag, why = MG._retire(recs, "M", "2026Q1")
    ok("单季度不触发退役", flag is False and "历史不足" in why, why)

    recs = MG._hist_append(recs, dict(q="2026Q2", model="M", day=20260630,
                                      verdict="观察", net12=-0.1, t=0.9, buckets=2))
    flag, _ = MG._retire(recs, "M", "2026Q2")
    ok("连续两季度负且 t<1 → 退役", flag is True)

    recs2 = MG._hist_append(list(recs), dict(q="2026Q2", model="N", day=20260630,
                                             verdict="可做", net12=0.3, t=2.4, buckets=3))
    flag, _ = MG._retire(recs2, "N", "2026Q2")
    ok("正期望不触发退役", flag is False)

    good = [dict(q="2026Q1", model="X", day=1, net12=-0.2, t=0.5, verdict="观察", buckets=2),
            dict(q="2026Q2", model="X", day=2, net12=-0.1, t=1.6, verdict="观察", buckets=2)]
    flag, why = MG._retire(good, "X", "2026Q2")
    ok("t≥1 时不算触发", flag is False and "不满足" in why, why)

    # ---------- 闸门判据的算术 ----------
    ok("闸门最少档数 2", MG.MIN_BUCKETS == 2)
    ok("闸门 t 门槛 2", MG.MIN_T == 2.0)
    ok("闸门成本与产线同口径", MG.COST == PM.COST)

    # ---------- manifest：md5/大小 ----------
    p = os.path.join(TOOLS, "model_pick.json")
    ok("md5 与 hashlib 一致", MF.md5_of(p) == __import__("hashlib").md5(open(p, "rb").read()).hexdigest())
    ok("md5 会随内容变化（改一个字节即不同）",
       MF.md5_of(p) != __import__("hashlib").md5(open(p, "rb").read() + b"x").hexdigest())

    # ---------- model_stats.json：结构完整 ----------
    st = json.load(open(os.path.join(TOOLS, "model_stats.json"), encoding="utf-8"))
    J = st.get("J_反转+低波动")
    ok("统计卡含 J", isinstance(J, dict))
    ok("J 的关键字段齐全", all(k in J for k in ("n", "t2", "wr2", "ex", "t", "up_n", "up_net", "y", "trust")))
    ok("J 分年数据三年齐全", set(J["y"]) == {"2024", "2025", "2026"}, list(J["y"]))
    ok("J 身份为观察（闸门结论）", J["trust"] == "观察", J["trust"])

    print()
    print("Python 单元测试：PASS %d / FAIL %d" % (P, F))
    if F:
        for s in FAILS:
            print("  未过：%s" % s)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
