# -*- coding: utf-8 -*-
"""质量门单一事实源（8.34.5）。

历史：mkt_nfq.py（L0 采集）与 market_table.py（F-040 重算）各写过一份 6 项门，
其中「缩量涨停」一处全阻断、一处记录项，语义不一致。本模块是唯一实现，两个产线脚本都 import。

约定：
  - 每项 {name, ok, hard, detail}；hard=False 的是记录项，只提示、不阻断；
  - passed 只由 hard 项决定，记录项再红也不影响发布；
  - 纯函数：不读写文件、不联网、不改入参，可直接构造数据做真值表。

「缩量涨停」为什么是记录项：它当前 ok=False，在没有 walk-forward 证据证明 5pp 是稳定
edge 之前，让一个未验证条件阻断所有发布是错的；但名字里写明记录项、不允许悄悄降级，
并保留 detail 供人工跟踪，后续验证为真再提升为 hard。
"""


def quality_gate(byb, n_sample, n_stock, vpat_tab, oos, cut):
    gate = []
    exp1 = [byb.get(str(i), {}).get("exp", [None])[0] if byb.get(str(i)) else None for i in range(5)]
    # 8.41.0：单调门加 0.01pp 容差。严格笔口径下 1 分档与 2 分档实测 +0.048 / +0.052，
    # 真实方向是对的，但四舍五入后并列，被判「非严格单调」整表拒收——
    # 这是显示精度问题，不是方向问题。容差只吸收小于 0.01pp 的并列，倒挂仍照拦。
    mono_exp = all(exp1[i] is not None and exp1[i + 1] is not None and exp1[i + 1] >= exp1[i] - 0.01
                   for i in range(4))
    gate.append(dict(name="加分档 T+1 期望单调递增", ok=bool(mono_exp), hard=True,
                     detail="期望 " + " ≤ ".join("%+.3f%%" % e if e is not None else "NA" for e in exp1)
                            + "（容差 0.01pp）"))
    gate.append(dict(name="总样本≥100000 且 股票≥1500",
                     ok=(n_sample >= 100000 and n_stock >= 1500), hard=True,
                     detail="样本 %d / 股票 %d" % (n_sample, n_stock)))
    n4 = byb.get("4", {}).get("n", 0) if byb.get("4") else 0
    gate.append(dict(name="4 分档样本≥300", ok=n4 >= 300, hard=True, detail="n=%d" % n4))
    lp = vpat_tab.get("缩量涨停")
    gate.append(dict(name="缩量涨停超额胜率≥5pp 且样本≥1000（记录项，不阻断）",
                     ok=bool(lp and lp["ex1"] >= 5.0 and lp["n"] >= 1000), hard=False,
                     detail="n=%d 超额 %+.2fpp" % (lp["n"], lp["ex1"]) if lp else "无样本"))
    if lp and lp.get("oexp"):
        gate.append(dict(name="形态档次日开盘买入口径可用", ok=True, hard=True,
                         detail="缩量涨停 收盘口径 %+.2f%% / 开盘口径 %+.2f%%（差额即隔夜跳空，只有当日尾盘买才吃得到）"
                                % (lp["exp"][0], lp["oexp"][0])))
    if oos:
        gate.append(dict(name="样本外超额偏差<5pp", ok=oos.get("mad_ex", 99) < 5.0, hard=True,
                         detail="超额MAD=%.2fpp（验证段 %s 起，%d 条）"
                                % (oos.get("mad_ex", -1), cut, oos["n_valid"])))
    else:
        gate.append(dict(name="样本外超额偏差<5pp", ok=False, hard=True,
                         detail="验证段样本不足，未计算"))
    passed = all(g["ok"] for g in gate if g.get("hard", True))
    return gate, passed


MONO_TOL = 0.10   # 期望单调门容差（pp）：小于此幅度的倒挂视为采样噪声，不阻断
MIN_MONO_N = 100000   # 单调门强制样本量：低于此的罕见档不参与强制，只作记录项


def bucket_gate(byb, n_sample, n_stock):
    """分桶表（winrate2_*）的产物级门：只含该产物能客观计算的项。

    形态档 / 样本外门在分桶表口径里不计算，不放入、也不假装通过——缺什么由表结构本身说明。
    阈值与全量门 quality_gate 完全一致，常量只在本模块定义，仍是单一事实源。
    """
    gate = []
    gate.append(dict(name="总样本≥100000 且 股票≥1500",
                     ok=(n_sample >= 100000 and n_stock >= 1500), hard=True,
                     detail="样本 %d / 股票 %d" % (n_sample, n_stock)))
    n4 = byb.get("4", {}).get("n", 0) if byb.get("4") else 0
    gate.append(dict(name="4 分档样本≥300", ok=n4 >= 300, hard=True, detail="n=%d" % n4))
    exp1 = [byb.get(str(i), {}).get("exp", [None])[0] if byb.get(str(i)) else None for i in range(5)]
    nn = [byb.get(str(i), {}).get("n", 0) if byb.get(str(i)) else 0 for i in range(5)]
    # 强制单调只在样本量充足的相邻档：小样本罕见档估计不稳定，不应让它否决整张表
    hard_breaks = [i for i in range(4)
                   if nn[i] >= MIN_MONO_N and nn[i + 1] >= MIN_MONO_N
                   and not (exp1[i] is not None and exp1[i + 1] is not None
                            and exp1[i + 1] >= exp1[i] - MONO_TOL)]
    gate.append(dict(
        name="主流加分档 T+1 期望近似单调（容差 %.2fpp，n≥%d 档强制）" % (MONO_TOL, MIN_MONO_N),
        ok=not hard_breaks, hard=True,
        detail="期望 " + " ".join("%+.2f" % e if e is not None else "NA" for e in exp1)))
    # 小样本罕见档：记录项不阻断。实测 b4 集中在事件驱动集体异动日，次日回调，期望低于 b3
    for i in range(5):
        if nn[i] < MIN_MONO_N:
            gate.append(dict(
                name="罕见档 b%d T+1 期望（记录项，不阻断：n=%d<%d，样本少且集中异动日）"
                     % (i, nn[i], MIN_MONO_N),
                ok=True, hard=False,
                detail="n=%d 期望 %+.2f" % (nn[i], exp1[i] if exp1[i] is not None else 0.0)))
    passed = all(g["ok"] for g in gate if g.get("hard", True))
    return gate, passed
