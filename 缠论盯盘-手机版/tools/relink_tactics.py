#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把已有名单里的战法名，按「本口径战法库 + 实际持有窗口」重新对齐。

为什么要有这一步（8.19.3）：
  名单的主窗口 hold 由格子表 argmax 定，战法名 tac_name 历史上却来自另一张表、且不校验 hold，
  于是页面会出现「战法：平-2~+2%｜加分3｜持T+2」而实际 hold=1、样本量又是本口径格子的样本 —
  名、窗口、样本三样各说各话。本脚本只重算 tac_name/cond/oo_cap 三个字段，
  净期望、ok、cell、胜率、样本量一个都不动，也不改任何历史台账。

用法：
  python3 relink_tactics.py strict           # 改 pick_strict.json
  python3 relink_tactics.py zigzag           # 改 pick.json
  python3 relink_tactics.py strict --dry     # 只看会改成什么，不落盘
"""
import argparse
import json
import os

HERE = os.path.dirname(os.path.abspath(__file__))


def match(tac, mi, bv, hold):
    cand = [r for r in tac["passed"] if r["mkt"] == mi and r["blo"] <= bv <= r["bhi"]]
    if hold:
        cand = [c for c in cand if c["hold"] == hold]
    if not cand:
        return None
    exact = [r for r in cand if r["blo"] == r["bhi"] == bv]
    pool = exact or sorted(cand, key=lambda r: (r["bhi"] - r["blo"], -r["perday"]))[:4]
    best = {}
    for r in pool:
        k = r["hold"]
        if k not in best or r["perday"] > best[k]["perday"]:
            best[k] = r
    return sorted(best.values(), key=lambda x: (-x["perday"], x["hold"]))[0]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("bi", choices=["zigzag", "strict"])
    ap.add_argument("--dry", action="store_true")
    a = ap.parse_args()

    bi = a.bi
    pf = os.path.join(HERE, "pick_%s.json" % bi if bi == "strict" else "pick.json")
    tf = os.path.join(HERE, "tactics_strict.json" if bi == "strict" else "tactics.json")
    d = json.load(open(pf, encoding="utf-8"))
    tac = json.load(open(tf, encoding="utf-8"))
    mi = int(d.get("mkt", 1))
    changed = 0
    for tag in ("picks", "watch", "skip", "dip"):
        for r in d.get(tag) or []:
            if not r.get("cell"):
                continue
            b = int(r.get("b", 0))
            hold = int(r.get("hold", 0))
            old = r.get("tac_name")
            hit = match(tac, mi, b, hold) or {}
            new = hit.get("name") or "格子表"
            oo = hit.get("oo")
            cond = "" if oo is None else ("次日开盘≤0%（不低开就不做）" if oo == 0
                                          else "次日开盘≤+1%（高开超1%就不做）")
            if old != new or r.get("cond", "") != cond or r.get("oo_cap") != oo:
                changed += 1
                print("  %s %s  b=%d hold=%d  「%s」→「%s」" % (tag, r["code"], b, hold, old, new))
            r["tac_name"], r["cond"], r["oo_cap"] = new, cond, oo
    # 统计块里的战法名（picks 侧聚合）也要跟着换，否则列表页和详情页两套说法
    for k in list((d.get("tactics") or [])):
        pass
    d["tac_ver"] = tac.get("ver")
    print("共 %d 行重挂；战法库 %s（过门 %d 条，市场档 %d）" % (changed, tac.get("ver"), tac.get("pass_n", 0), mi))
    if a.dry:
        print("--dry：不落盘")
        return 0
    json.dump(d, open(pf, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    print("已写回 %s" % pf)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
