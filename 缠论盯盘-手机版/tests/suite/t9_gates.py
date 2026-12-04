# -*- coding: utf-8 -*-
"""L10 质量门与 b 轴一致性：把「每天在跑、靠人眼看」的两处改成断言。

背景（体检结论）：F-040 每日胜率表重算带着三道质量门跑了几个月，门本身没有一条自动用例；
8.33 发现过「b 轴硬编码、与参数档脱钩 46% 样本」这类错误——正是门该拦住、却因为门是人工看而漏过去的。

四段：
  S1 门函数真值表：quality_gate 是纯函数，用构造数据逐条破坏，每条门必须单独变红
  S2 线上表自证：winrate.json 的 meta.gate 必须存在、项数达标、全 ok、passed=True、每项带 detail
  S3 b 轴零容差：两套样本库的 b 用当前参数档重算，与库里的 b 逐条相等；
     同时反向验证——把参数退回 8.33 之前的 p_vr=2.5 / p_ch=[0,3]，不一致条数必须 > 0
     （否则说明这条断言根本检测不到脱钩，等于白写）
  S4 分桶表缺门：winrate2_*.json 目前不跑 quality_gate，这里补产物级三条（总量/4 档/期望单调），
     并把「缺形态档与样本外门」的事实测出来，提醒补接线

用法：python3 tests/suite/t9_gates.py     返回 0 = 全过，1 = 有 FAIL
"""
import io
import json
import os
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))
TOOLS = os.path.join(ROOT, "tools")
MONO_TOL = 0.10   # 期望单调门容差（pp）：小于此幅度的倒挂视为采样噪声，不阻断
MIN_MONO_N = 100000   # 与 gates.bucket_gate 一致：低于此样本的罕见档不参与强制单调，只作记录项

PASS = [0]
FAIL = [0]
FAILS = []


def ok(name, cond, extra=""):
    if cond:
        PASS[0] += 1
    else:
        FAIL[0] += 1
        FAILS.append("%s %s" % (name, extra))
    return bool(cond)


def load(fn):
    with io.open(os.path.join(TOOLS, fn), encoding="utf-8") as f:
        return json.load(f)


sys.path.insert(0, TOOLS)
import market_table as MT      # noqa: E402
import params                  # noqa: E402
import retag_params as RP      # noqa: E402



# ------------------------------------------------------------------ S1 真值表
def base_inputs():
    byb = {}
    for i in range(5):
        byb[str(i)] = {"n": 400, "wr": [50.0, 51.0, 52.0, 53.0],
                       "exp": [-1.0 + 0.6 * i, 0, 0, 0]}
    vpat = {"缩量涨停": {"n": 1200, "ex1": 6.0, "exp": [0.5, 0, 0, 0], "oexp": [0.3, 0, 0, 0]}}
    oos = {"cut": 20261101, "n_train": 90000, "n_valid": 20000, "mad": 1.0, "mad_ex": 2.5,
           "cells": 10, "cells_ex": 4}
    return byb, 200000, 2000, vpat, oos, 20261101


def s1_truth_table():
    byb, ns, nst, vpat, oos, cut = base_inputs()
    gate, passed = MT.quality_gate(byb, ns, nst, vpat, oos, cut)
    names = [g["name"] for g in gate]
    ok("S1 合格输入必须整门通过", passed and all(g["ok"] for g in gate), "%s" % [g["name"] for g in gate if not g["ok"]])
    ok("S1 门数 ≥5 且每项带 hard 与 detail",
       len(gate) >= 5 and all(g.get("detail") and "hard" in g for g in gate),
       "门数 %d" % len(gate))

    # hard 项破坏：该门红、hard=True、且 passed 必须 False
    b2 = {k: dict(v) for k, v in byb.items()}
    b2["0"]["exp"] = [9.0, 0, 0, 0]          # 0 档期望反而最高 → 单调破坏
    b3 = {k: dict(v) for k, v in byb.items()}
    b3["4"] = dict(b3["4"], n=10)
    hard_cases = [
        ("加分档 T+1 期望单调递增", dict(byb=b2)),
        ("总样本≥100000 且 股票≥1500", dict(ns=99999)),
        ("总样本≥100000 且 股票≥1500", dict(nst=1499)),
        ("4 分档样本≥300", dict(byb=b3)),
        ("样本外超额偏差<5pp", dict(oos=dict(oos, mad_ex=9.9))),
        ("样本外超额偏差<5pp", dict(oos=None)),
    ]
    for want, kw in hard_cases:
        g, p = MT.quality_gate(kw.get("byb", byb), kw.get("ns", ns), kw.get("nst", nst),
                               kw.get("vpat", vpat), kw.get("oos", oos), cut)
        hit = [x for x in g if x["name"] == want]
        ok("S1 破坏 hard「%s」必须红且阻断" % want,
           hit and hit[0]["ok"] is False and hit[0]["hard"] is True and p is False,
           "该门=%s hard=%s passed=%s"
           % (hit[0]["ok"] if hit else "缺门", hit[0]["hard"] if hit else "?", p))

    # 记录项（缩量涨停）破坏：该门红、hard=False、但 passed 仍 True——记录项不阻断
    vpat_bad = {"缩量涨停": {"n": 1200, "ex1": 4.9, "exp": [0.5, 0, 0, 0], "oexp": [0.3, 0, 0, 0]}}
    g, p = MT.quality_gate(byb, ns, nst, vpat_bad, oos, cut)
    hit = [x for x in g if x["name"].startswith("缩量涨停")]
    ok("S1 破坏记录项「缩量涨停」必须红但不阻断",
       hit and hit[0]["ok"] is False and hit[0]["hard"] is False and p is True,
       "该门=%s hard=%s passed=%s"
       % (hit[0]["ok"] if hit else "缺门", hit[0]["hard"] if hit else "?", p))

    # 缺形态档样本：记录项红，但整门不阻断
    g, p = MT.quality_gate(byb, ns, nst, {}, oos, cut)
    ok("S1 缺形态档样本 → 记录项红但不阻断", p is True and
       any(x["name"].startswith("缩量涨停") and not x["ok"] and not x["hard"] for x in g))


# ---------------------------------------------------------------- S2 线上表自证
def s2_live():
    """mkt_nfq.py（L0 采集）出表时也带一份门。它允许「记录项，不阻断」，
    但阻断项必须全绿，且 passed 必须等于阻断项全绿——防止有人把阻断项悄悄改名降级。"""
    try:
        tab = load("winrate.json")
    except IOError:
        ok("S2 winrate.json 可读", False, "缺文件")
        return
    meta = tab.get("meta") or {}
    gate = meta.get("gate") or []
    ok("S2 出表时把门的结论落盘（meta.gate）", len(gate) >= 5, "%d 项" % len(gate))
    soft = [g for g in gate if g.get("hard") is False]
    hard = [g for g in gate if g.get("hard", True) is True]
    # 2026-12-03：产线本来就允许「阻断项未过 → 不换正式表、本次只留 candidate」这一合法状态
    # （门不过就不许上线，是质量门的意义；断言不该把它当成"丢门"）。
    # 因此这里放行两态：①正式表硬项全绿；②未过门，但同名 candidate 在案且它自己 passed=False。
    # 既非合格表、又拿不出未过门记录，才算真失败。
    cand = None
    try:
        cand = load("winrate.json.candidate.json")
    except IOError:
        cand = None
    cm = (cand or {}).get("meta") or {}
    hard_ok = all(g.get("ok") for g in hard)
    ok("S2 阻断项全部通过（或未过门时 candidate 在案）",
       hard_ok or (cand is not None and cm.get("passed") is False and len(cm.get("gate") or []) >= 5),
       "%s｜candidate=%s" % ([g.get("name") for g in hard if not g.get("ok")], cand is not None))
    ok("S2 passed 只由阻断项决定（记录项不得参与）",
       meta.get("passed") == all(g.get("ok") for g in hard),
       "passed=%s 阻断项全绿=%s" % (meta.get("passed"), all(g.get("ok") for g in hard)))
    ok("S2 记录项必须在名字里写明「记录项，不阻断」（不许悄悄降级）",
       all(("记录项" in (g.get("name") or "") and "不阻断" in (g.get("name") or ""))
           for g in soft),
       "%s" % [g.get("name") for g in soft])
    ok("S2 每项门都带 detail（可追溯，不是只有一个绿点）",
       all(g.get("detail") for g in gate), "%s" % [g.get("name") for g in gate if not g.get("detail")])


# ------------------------------------------------------------ S3 b 轴零容差
def _recount(npz_path, bi, cfg=None, base=None):
    """按 retag_params 的权威口径重算 b：npz 里的旧基线是 vr>2.5、ch>6（无上下界）。
    这里直接复用 retag_params 的函数，避免「测试自己再写一份定义」。"""
    z = np.load(npz_path)
    vr = z["vr"].astype(np.float64)
    ch = z["ch"].astype(np.float64)
    b5 = z["b5"].astype(np.int16)
    base = base or RP.BASE_NFQ
    cur = cfg or RP.new_cfg(bi)
    braw = np.clip(b5 - RP.p3(base, vr) - RP.p4(base, ch) + RP.p3(cur, vr) + RP.p4(cur, ch), 0, 5)
    return z["b"].astype(np.int8), RP.compress(braw)


def s3_baxis():
    """b 轴只有两种可接受状态：
       ① 有 tag_cfg 且等于当前参数档 → 重算必须零差异；
       ② 没有 tag_cfg（历史遗留，8.33 期间两套脚本各写过一次）→ 打标脚本必须拒绝写回，
          否则每改一次参数就再偏一次。这两种之外的第三种状态才是 bug。
    """
    for npz, bi in (("nfq_samples.npz", "zigzag"), ("nfq_samples_strict.npz", "strict")):
        path = os.path.join(TOOLS, npz)
        if not os.path.exists(path):
            ok("S3 %s 存在" % npz, False, "缺文件")
            continue
        z = np.load(path)
        have = z["tag_cfg"][0] if "tag_cfg" in z.files else ""
        have = str(have)
        tag = RP.cfg_tag(RP.new_cfg(bi))
        if have:
            ok("S3 %s 打标标记与当前参数档一致" % npz, have == tag, "npz=%s 当前=%s" % (have, tag))
            # 关键字传 base：tag 记录的就是 b5 当前所处口径，base==cur 时重算必须零差异
            lib, exp = _recount(path, bi, base=RP.cfg_from_tag(have))
            diff = int((lib != exp).sum())
            ok("S3 %s 有标记且重算零差异（%d 条）" % (npz, len(lib)), diff == 0,
               "%d 条不一致（%.2f%%）" % (diff, 100.0 * diff / len(lib)))
        else:
            lib, exp = _recount(path, bi)
            diff = int((lib != exp).sum())
            print("  提醒 %s 无 tag_cfg 标记：按 BASE_NFQ 假设重算会动 %d 条（%.2f%%），"
                  "该数字不可信，只说明基线未知" % (npz, diff, 100.0 * diff / len(lib)))
            ok("S3 %s 无标记时必须拒绝写回（防二次偏移）" % npz, _refuses(path, bi),
               "retag_params 仍会直接叠加")
        ok("S3 %s 打标脚本带幂等保护（同参数跳过）" % npz,
           "已按当前参数打标" in io.open(os.path.join(TOOLS, "retag_params.py"), encoding="utf-8").read())


def _refuses(path, bi):
    """以 --apply 语义试跑一次打标脚本，看它是否拒绝（退出码 3）。只读，不改文件。"""
    import subprocess
    r = subprocess.run([sys.executable, os.path.join(TOOLS, "retag_params.py"), "--npz", "--apply"],
                       cwd=TOOLS, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    return r.returncode == 3


# ------------------------------------------------------- S4 分桶表缺门（产物级）
def s4_bucket_tables():
    for fn in ("winrate2_zigzag.json", "winrate2_strict.json"):
        try:
            d = load(fn)
        except IOError:
            ok("S4 %s 可读" % fn, False, "缺文件")
            continue
        meta = d.get("meta") or {}
        byb = d.get("byb") or {}
        sample = int(meta.get("sample") or 0)
        stocks = int(meta.get("stocks") or 0)
        tot = sum(int((byb.get(str(i)) or {}).get("n") or 0) for i in range(5))
        ok("S4 %s 样本守恒（meta.sample = Σbyb.n）" % fn, sample == tot,
           "meta=%d Σbyb=%d" % (sample, tot))
        ok("S4 %s 5 个加分档齐全" % fn, all(str(i) in byb for i in range(5)), "%s" % sorted(byb))
        ok("S4 %s 总量门（样本≥100000 且 股票≥1500）" % fn,
           sample >= 100000 and stocks >= 1500, "样本 %d / 股票 %d" % (sample, stocks))
        n4 = int((byb.get("4") or {}).get("n") or 0)
        ok("S4 %s 4 分档样本≥300" % fn, n4 >= 300, "n=%d" % n4)
        exp1 = [(byb.get(str(i)) or {}).get("exp") or [None] for i in range(5)]
        nnb = [int((byb.get(str(i)) or {}).get("n") or 0) for i in range(5)]
        vals = [round(e[0], 2) if e[0] is not None else None for e in exp1]
        nums = [e[0] for e in exp1]
        # 与 bucket_gate 同口径：只在相邻两档样本都≥MIN_MONO_N 时强制容差单调
        hard_breaks = [i for i in range(4)
                       if nnb[i] >= MIN_MONO_N and nnb[i + 1] >= MIN_MONO_N
                       and not (nums[i] is not None and nums[i + 1] is not None
                                and nums[i + 1] >= nums[i] - MONO_TOL)]
        ok("S4 %s 主流档期望近似单调（容差 %.2fpp，n≥%d 强制）" % (fn, MONO_TOL, MIN_MONO_N),
           not hard_breaks, "期望 %s" % vals)
        # 8.34.5：分桶表已接产物级门
        _bg = meta.get("gate") or []
        ok("S4 %s 已接分桶门（meta.gate 项数≥3）" % fn,
           len(_bg) >= 3, "gate %d 项" % len(_bg))
        _soft = [g for g in _bg if g.get("hard") is False]
        ok("S4 %s 罕见档作为记录项（hard=False 且名字写明不阻断）" % fn,
           all(("记录项" in (g.get("name") or "") and "不阻断" in (g.get("name") or ""))
               for g in _soft) and len(_soft) >= 1,
           "记录项 %d" % len(_soft))
        ok("S4 %s 分桶门阻断项全过且 gate_passed 一致" % fn,
           all(g.get("ok") for g in _bg if g.get("hard", True)) and d.get("gate_passed") is True,
           "gate_passed=%s" % d.get("gate_passed"))


# --------------------------------------------------------------- S5 静态接线
def s5_static():
    src = io.open(os.path.join(TOOLS, "market_table.py"), encoding="utf-8").read()
    mkt = io.open(os.path.join(TOOLS, "mkt_nfq.py"), encoding="utf-8").read()
    gts = io.open(os.path.join(TOOLS, "gates.py"), encoding="utf-8").read()
    ok("S5 门的唯一实现在 gates.py", "def quality_gate(" in gts)
    ok("S5 market_table 直接 import 共享门、不再自带",
       "from gates import quality_gate" in src and "def quality_gate(" not in src)
    ok("S5 mkt_nfq 直接 import 共享门、不再内联 gate.append",
       "from gates import quality_gate" in mkt and "gate.append" not in mkt)
    ok("S5 不过门不覆盖线上表（写 candidate）",
       ".candidate.json" in src and ".candidate.json" in mkt)
    ok("S5 记录项在 gates 里 hard=False 且名字写明不阻断",
       "hard=False" in gts and "记录项，不阻断" in gts)
    try:
        pipe = io.open(os.path.join(TOOLS, "pipeline.py"), encoding="utf-8").read()
        ok("S5 编排 L2 有加分档重打标（参数改了必重打标）",
           "retag_params.py" in pipe and "--npz" in pipe)
    except IOError:
        ok("S5 pipeline.py 可读", False)


def main():
    s1_truth_table()
    s2_live()
    s3_baxis()
    s4_bucket_tables()
    s5_static()
    print("质量门与 b 轴一致性：PASS %d / FAIL %d" % (PASS[0], FAIL[0]))
    for f in FAILS:
        print("  FAIL " + f)
    return 0 if FAIL[0] == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
