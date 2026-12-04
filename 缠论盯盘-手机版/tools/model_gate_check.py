#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""上屏准入闸门（模型线 whether 允许以「证据层」出现在 App 里）

两条判断：
A. 上屏准入（当前能不能挂到 App 当第二意见）
B. 退役闸门（这条线还要不要继续算）—— 连续 2 个季度「近 12 个月净为负且 t<1」即 retire=true
   retire 不做交易动作，只让 pick_model.py 停止出票并在 note 写明原因；恢复须人工把历史清掉。

三条准入同时满足才算「可做」，任一不过只能是「观察」：
  1) 分档超额：涨/平/跌三档里至少 2 档同日配对超额 > 0（跌市赚的是 beta，不算）
  2) 近 12 个月：最后样本日往前 365 天，净期望（已扣 0.15% 单边成本口径）不得为负
  3) t 值：同日配对超额 t >= 2

输入（都由 model_lab.py 产出，无需联网）：
  _model_lab.json      每模型 n / t2 / wr2 / excess / t / h1 / h2
  _model_lab_days.json 每模型逐日 [day, 毛均值, 笔数]
  _model_lab_pool.json 池子逐日毛均值（算同日配对超额）
  model_stats.json     当前上屏身份 trust（用于一致性检查）

输出：终端表格 + model_gate.json（gate.json 的 trust 以本脚本结果为准）
用法：python3 model_gate_check.py [--json model_gate.json]
"""
import argparse
import json
import os

HERE = os.path.dirname(os.path.abspath(__file__))
COST = 0.15          # 与 model_lab.py / pick_model.py 同口径：单边成本，净值 = 毛值 − COST
MIN_T = 2.0
MIN_BUCKETS = 2
YEAR_DAYS = 365
BUCKETS = ("涨>+2%", "平-2~+2%", "跌<-2%")


def load(name, default=None):
    p = os.path.join(HERE, name)
    if not os.path.exists(p):
        return default
    with open(p, encoding="utf-8") as f:
        return json.load(f)


def regimes():
    """沪深300 20 日涨跌 → 三档，分法与 App 的 rg 档一致"""
    hs = load(os.path.join("cache", "hs300.json"))
    if not hs:
        return {}
    hd = {int(r["day"].replace("-", "")): float(r["close"]) for r in hs}
    hk = sorted(hd)
    pos = {d: i for i, d in enumerate(hk)}
    out = {}
    for d in hk:
        i = pos[d]
        if i < 20:
            continue
        m20 = (hd[d] / hd[hk[i - 20]] - 1) * 100
        out[d] = "跌<-2%" if m20 < -2 else ("涨>+2%" if m20 > 2 else "平-2~+2%")
    return out


def check_one(name, lab, days, pool, reg):
    rows = [(int(d), float(m)) for d, m, _n in days.get(name, []) if m is not None]
    rows = [(d, m) for d, m in rows if d in pool]
    if len(rows) < 60:
        return None
    # 分档超额
    seg = {}
    for d, m in rows:
        r = reg.get(d)
        if not r:
            continue
        seg.setdefault(r, []).append(m - pool[d])
    # 分档净期望（判「这一档到底能不能做」，超额只说明比池子好）
    segn = {}
    for d, m in rows:
        r = reg.get(d)
        if not r:
            continue
        segn.setdefault(r, []).append(m - COST)
    ok_buckets = sum(1 for r in BUCKETS if seg.get(r) and sum(seg[r]) / len(seg[r]) > 0)
    # 近 12 个月
    last = max(d for d, _ in rows)
    win = [(d, m) for d, m in rows if d >= _minus_year(last)]
    net12 = sum(m - COST for _d, m in win) / len(win) if win else 0.0
    t = float(lab.get(name, {}).get("t", 0.0))
    verdict = "可做" if (ok_buckets >= MIN_BUCKETS and net12 >= 0 and t >= MIN_T) else "观察"
    fails = []
    if ok_buckets < MIN_BUCKETS:
        fails.append("分档超额仅 %d/3 为正" % ok_buckets)
    if net12 < 0:
        fails.append("近 12 个月净 %+.2f%%" % net12)
    if t < MIN_T:
        fails.append("t=%.1f<2" % t)
    return dict(
        n=len(rows), t=round(t, 2), buckets=ok_buckets, net12=round(net12, 3),
        n12=len(win), verdict=verdict, fails=fails,
        seg={r: dict(n=len(seg[r]), ex=round(sum(seg[r]) / len(seg[r]), 3),
                     net=round(sum(segn[r]) / len(segn[r]), 3)) for r in BUCKETS if seg.get(r)},
    )


def _minus_year(day):
    y, m, d = day // 10000, day // 100 % 100, day % 100
    try:
        return int("%04d%02d%02d" % (y - 1, m, d))
    except Exception:
        return day - 10000


def quarter(day):
    return "%04dQ%d" % (day // 10000, (day // 100 % 100 - 1) // 3 + 1)


def _hist_append(recs, cur):
    """按 (季度, 模型) 去重，同季度只留最后一次判定"""
    key = (cur["q"], cur["model"])
    recs = [r for r in recs if (r.get("q"), r.get("model")) != key]
    recs.append(cur)
    recs.sort(key=lambda r: (r["q"], r["model"]))
    return recs


def _retire(recs, model, q_now, need=2):
    """连续 need 个季度都满足 net12<0 且 t<1 → 建议退役；历史不足返回 (False, 说明)"""
    qs = sorted({r["q"] for r in recs if r.get("model") == model})
    if len(qs) < need:
        return False, "历史不足（已有 %d 个季度，需 %d 个）" % (len(qs), need)
    tail = qs[-need:]
    last = {r["q"]: r for r in recs if r.get("model") == model}
    for q in tail:
        r = last.get(q)
        if not r or not (r["net12"] < 0 and r["t"] < 1):
            return False, "近 %d 季度未连续触发（%s 不满足）" % (need, q)
    return True, "连续 %d 个季度近 12 个月净为负且 t<1（%s）" % (need, "/".join(tail))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--json", default="model_gate.json")
    a = ap.parse_args()

    lab = load("_model_lab.json", {}) or {}
    days = load("_model_lab_days.json", {}) or {}
    pool = {int(k): float(v) for k, v in (load("_model_lab_pool.json", {}) or {}).items()}
    stats = load("model_stats.json", {}) or {}
    reg = regimes()
    if not lab or not days or not pool:
        print("缺输入：先跑 python3 model_lab.py（需产出 _model_lab*.json）")
        return 1
    if not reg:
        print("缺 cache/hs300.json，分档无法判定")
        return 1

    print("%-24s %5s %6s %6s %9s %6s  %s" % ("模型", "笔数", "分档", "t值", "近12月净", "判定", "未过项"))
    out, warn = {}, []
    for name in lab:
        r = check_one(name, lab, days, pool, reg)
        if not r:
            print("%-24s 样本不足" % name)
            continue
        out[name] = r
        print("%-24s %5d %4d/3 %6.1f %+8.2f%% %6s  %s" % (
            name, r["n"], r["buckets"], r["t"], r["net12"], r["verdict"], "；".join(r["fails"]) or "—"))
        tr = (stats.get(name.replace(" ", "_")) or {}).get("trust") or (stats.get(name) or {}).get("trust")
        if tr and tr != r["verdict"]:
            warn.append("%s：统计卡写 %s，闸门判 %s" % (name, tr, r["verdict"]))

    # 退役闸门：按样本日季度落盘，按季度去重
    sample_day = max((int(d) for v in days.values() for d, _m, _n in v), default=0)
    q = quarter(sample_day) if sample_day else "?"
    hist_p = os.path.join(HERE, "model_gate_hist.json")
    hist = load("model_gate_hist.json", []) or []
    for name, r in out.items():
        hist = _hist_append(hist, dict(q=q, model=name, day=sample_day, verdict=r["verdict"],
                                       net12=r["net12"], t=r["t"], buckets=r["buckets"]))
    with open(hist_p, "w", encoding="utf-8") as f:
        json.dump(hist, f, ensure_ascii=False, indent=1)

    print("\n退役闸门（连续 2 个季度 net12<0 且 t<1 → 停止出票）：")
    retire = {}
    for name, r in out.items():
        flag, why = _retire(hist, name, q)
        retire[name] = dict(retire=flag, why=why)
        if name.startswith("J "):
            print("  %s：%s —— %s" % (name, "建议退役" if flag else "继续观察", why))

    print("\n判据：分档超额≥2 档为正 + 近 12 个月净≥0 + t≥2，三条全过才「可做」，否则只能「观察」")
    print("注：分档超额为同日配对（模型当日均值 − 池子当日均值），跌市的高净期望来自反弹 beta，不算 alpha。")
    if warn:
        print("\n⚠ 一致性告警：")
        for w in warn:
            print("  " + w)
    else:
        print("\n一致性：统计卡 trust 与闸门结论全部相符。")

    p = os.path.join(HERE, a.json)
    with open(p, "w", encoding="utf-8") as f:
        json.dump(dict(cost=COST, min_t=MIN_T, min_buckets=MIN_BUCKETS, quarter=q,
                       sample_day=sample_day, models=out, retire=retire, warn=warn),
                  f, ensure_ascii=False, indent=1)
    print("写出 %s" % a.json)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
