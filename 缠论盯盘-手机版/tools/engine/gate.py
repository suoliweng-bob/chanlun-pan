# -*- coding: utf-8 -*-
"""可做线（闸门）的接口层。

两套口径共用同一份「可做线」逻辑，但门槛值各自在自己的参数档里，互不继承。
目前线上是绝对阈值（act_on，净期望 ≥ x% 才算可做）。分位阈值已实现但默认不开，
原因：分位要当日候选的期望分布，这个分布得先落盘，否则盘中现算会把名单拖慢。

开启分位档的步骤（三步，缺一不可）：
  1. pick.py 落盘当日候选的 exp 分布（cand_exp 字段）；
  2. 本文件 percentile 走 p["gate_pct"]（默认 80，即只有前 20% 算可做）；
  3. 用同一份历史回放对比两种门槛下「可做数 × 可做票实际收益」，再决定是否切。
"""


def act_on(values, profile):
    """返回该口径当日的可做线（净期望，%）。

    values: 当日全部候选的净期望列表；分位模式下必须有值，绝对模式可传 []。
    """
    mode = (profile.get("gate_mode") or "absolute").lower()
    if mode == "percentile":
        vals = [v for v in (values or []) if v is not None]
        if len(vals) < 30:
            # 样本不足退回绝对阈值，宁可少做也不乱做
            return float(profile.get("act_on", 0.30))
        vals.sort()
        q = float(profile.get("gate_pct", 80)) / 100.0
        idx = min(len(vals) - 1, max(0, int(round(q * (len(vals) - 1)))))
        return float(vals[idx])
    return float(profile.get("act_on", 0.30))


def decide(exp, line):
    """单票判决。返回 (可做?, 理由)。价位、仓位不在这里算。"""
    if exp is None:
        return False, "无净期望，不做判断"
    if exp >= line:
        return True, "净期望 %.2f%% ≥ 门槛 %.2f%%" % (exp, line)
    return False, "净期望 %.2f%% < 门槛 %.2f%%" % (exp, line)


def selftest():
    from params import load
    for bi in ("zigzag", "strict"):
        p = load(bi)
        line = act_on([0.1, 0.2, 0.3], p)
        ok, why = decide(line + 0.01, line)
        ok2, why2 = decide(line - 0.01, line)
        assert ok and not ok2, (ok, ok2)
        print("%-7s 门槛 %.2f%%（%s）｜%s｜%s"
              % (bi, line, p.get("gate_mode"), why, why2))
    # 分位模式单测：不依赖数据，纯算术
    p = dict(gate_mode="percentile", gate_pct=80, act_on=0.30)
    line = act_on([float(i) for i in range(100)], p)
    assert abs(line - 79.0) < 0.6, line
    print("分位模式自检：0~99 取 80 分位 → %.1f（预期 ≈79）" % line)


if __name__ == "__main__":
    import os
    import sys
    sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    selftest()
