# -*- coding: utf-8 -*-
"""V2 前向记录（8.30.0）

为什么要它：8.25~8.29 的所有结论都在同一批历史样本上得出，任何"剔除某类票"
都能在样本内找到好结果。唯一能验真的办法是从某天起，每天把当日的判断原样
落盘、之后按真实行情回填结果，再拿新数据检验规则。

做法：
  snap  每天收盘后把当日全部候选（不只名单）连同决策快照落盘到 v2_fwd/<日期>.json
  fill  每次运行把已过 T+1~T+4 的记录回填真实收益与可成交标记
  eval  按规则切分，和「当日全部候选等权」做配对比较（按日聚合再检验）
  status 前向进度与到期情况
  backfill 把最近 n 个交易日补成起步样本（--n 40，非前向，只用来跑通链路）

口径（与产线锁定的用法一致）：
  买入 = 入选日收盘价（尾盘照价买）
  卖出 = T+k 日收盘价
  收益 = 卖出/买入 - 1，不扣成本（成本 0.15% 单列，比规则时两边都扣、差值不变）
  可成交 = 入选日不是涨停封死（买不进）；卖出日不是跌停封死（卖不出）
  限幅用未复权价判：300/301/688/689 为 20%，8/4 开头 30%，其余 10%
"""
import json
import os
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import track  # 复用行情读取（_bars_mm memmap，缺了退本地 JSON）

CAND = os.path.join(HERE, "_cand_zigzag.jsonl")
HIST = os.path.join(HERE, "pick_hist.jsonl")
OUTDIR = os.path.join(HERE, "v2_fwd")


def say(s):
    print(s, flush=True)


def _lim(code):
    c = str(code)
    if c[:3] in ("300", "301", "688", "689"):
        return 20.0
    if c[0] in ("8", "4"):
        return 30.0
    return 10.0


def _pct(a, b):
    return None if not b else round((float(a) / float(b) - 1) * 100, 3)


def _last_day():
    """最新交易日：从候选明细尾部取"""
    d = None
    with open(CAND, "r", encoding="utf-8", errors="ignore") as f:
        for l in f:
            l = l.strip()
            if l:
                d = int(l.split("\t")[0])
    return d


def _cand_files():
    """按优先级：产线每日现写（7 列，含 braw）> 历史回放档（6 列，压缩 b）"""
    # 后读的覆盖先读的：产线每日现写（7 列，含 braw）优先级最高
    fs = [CAND, os.path.join(HERE, "_cand_live.jsonl")]
    return [f for f in fs if os.path.exists(f)]


def _cand_of_day(day):
    """当日全部候选：code -> (t1, b, braw, ch, vr)"""
    out = {}
    for fp in _cand_files():
        with open(fp, "r", encoding="utf-8", errors="ignore") as f:
            for l in f:
                p = l.rstrip("\n").split("\t")
                if len(p) < 6:
                    continue
                try:
                    if int(p[0]) != day:
                        continue
                    if len(p) >= 7:
                        out[p[1]] = (int(p[2]), int(p[3]), int(p[4]), float(p[5]), float(p[6]))
                    else:
                        out[p[1]] = (int(p[2]), int(p[3]), int(p[3]), float(p[4]), float(p[5]))
                except Exception:
                    continue
    return out


def _pick_of_day(day):
    """当日名单与决策（pick_hist 里那一天）"""
    got = None
    with open(HIST, "r", encoding="utf-8", errors="ignore") as f:
        for l in f:
            l = l.strip()
            if not l:
                continue
            try:
                o = json.loads(l)
            except Exception:
                continue
            if int(o.get("day", 0)) == day:
                got = o
    return got


def _pickjson_of_day(day):
    """pick.json 里那天名单与观察（只在跑产线的当天有效，历史日取不到）"""
    fp = os.path.join(HERE, "pick.json")
    try:
        o = json.load(open(fp, encoding="utf-8"))
    except Exception:
        return {}
    if int(o.get("day", 0)) != int(day):
        return {}
    out = {}
    for r in (o.get("picks") or []) + (o.get("watch") or []):
        out[str(r.get("code"))] = r
    return out


def _histrows_of_day(day):
    ph = _pick_of_day(day) or {}
    return {str(r.get("code")): r for r in (ph.get("rows") or [])}


def cmd_snap(day=None):
    os.makedirs(OUTDIR, exist_ok=True)
    day = day or _last_day()
    cd = _cand_of_day(day)
    if not cd:
        say("!! %d 没有候选明细，先跑 pick.py" % day)
        return 1
    # 名单与决策：当天有 pick.json 就用它，历史日退回 pick_hist 的 rows（只有前 20 条）
    rows = _pickjson_of_day(day) or _histrows_of_day(day)
    out = []
    for code, (t1, b, braw, ch, vr) in cd.items():
        r = rows.get(code) or {}
        px = r.get("price")
        if not px:
            try:
                dt, op, hi, lo, cl, vo = track.bars(code)
                i = track._idx_of(dt, day)
                px = float(cl[i]) if i is not None else None
            except Exception:
                px = None
        out.append(dict(c=code, t1=t1, b=b, braw=braw, ch=round(ch, 2), vr=round(vr, 2),
                        px=px, ok=int(r.get("ok", 0)), cell=r.get("cell"),
                        hold=r.get("hold"), net=r.get("net"), rk=r.get("rk"),
                        vp=r.get("vp"), tag=r.get("tag")))
    fp = os.path.join(OUTDIR, "%d.json" % day)
    json.dump(dict(d=day, n=len(out), rows=out), open(fp, "w", encoding="utf-8"),
              ensure_ascii=False)
    nl = sum(1 for x in out if x["ok"] == 1)
    say("snap %d：候选 %d 只，其中入名单 %d 只 → %s" % (day, len(out), nl, os.path.basename(fp)))
    return 0


def cmd_backfill(n=40):
    """把最近 n 个交易日补成起步样本（不是前向，只用来把链路跑通、看格式）"""
    os.makedirs(OUTDIR, exist_ok=True)
    byd = {}
    for fp in _cand_files():
        with open(fp, "r", encoding="utf-8", errors="ignore") as f:
            for l in f:
                p = l.rstrip("\n").split("\t")
                if len(p) < 6:
                    continue
                try:
                    d = int(p[0])
                    if len(p) >= 7:
                        byd.setdefault(d, {})[p[1]] = (int(p[2]), int(p[3]), int(p[4]),
                                                       float(p[5]), float(p[6]))
                    else:
                        byd.setdefault(d, {})[p[1]] = (int(p[2]), int(p[3]), int(p[3]),
                                                       float(p[4]), float(p[5]))
                except Exception:
                    continue
    days = sorted(byd)[-n:]
    for day in days:
        rows = _histrows_of_day(day)
        out = []
        for code, tup in byd[day].items():
            t1, b, braw, ch, vr = tup
            r = rows.get(code) or {}
            out.append(dict(c=code, t1=t1, b=b, braw=braw, ch=round(ch, 2), vr=round(vr, 2),
                            px=r.get("price"), ok=int(r.get("ok", 0)), cell=r.get("cell"),
                            hold=r.get("hold"), net=r.get("net"), rk=r.get("rk"),
                            vp=r.get("vp"), tag=r.get("tag")))
        json.dump(dict(d=day, n=len(out), backfill=1, rows=out),
                  open(os.path.join(OUTDIR, "%d.json" % day), "w", encoding="utf-8"),
                  ensure_ascii=False)
    say("backfill：%d 个交易日（%d ~ %d）" % (len(days), days[0], days[-1]))
    return 0


def cmd_fill():
    if not os.path.isdir(OUTDIR):
        say("还没有任何前向记录（先跑 snap）")
        return 0
    files = sorted(os.listdir(OUTDIR))
    nfill = 0
    for fn in files:
        if not fn.endswith(".json"):
            continue
        fp = os.path.join(OUTDIR, fn)
        o = json.load(open(fp, encoding="utf-8"))
        day = int(o["d"])
        rows = o["rows"]
        todo = [x for x in rows if x.get("done") != 1]
        if not todo:
            continue
        filled = 0
        for x in todo:
            code = x["c"]
            try:
                dt, op, hi, lo, cl, vol = track.bars(code)
            except Exception:
                continue
            i = track._idx_of(dt, day)
            if i is None:
                continue
            base = float(cl[i])
            if not base:
                continue
            # 历史日的候选没有落过价，用同一份未复权日线补齐；已落价的以记录为准
            if not x.get("px"):
                x["px"] = round(base, 3)
            pre = float(cl[i - 1]) if i >= 1 else 0.0
            lim = _lim(code)
            # 买不进：当日涨幅达限幅且收在最高附近
            chd = (base / pre - 1) * 100 if pre > 0 else 0.0
            x["buy_ok"] = 0 if (chd >= lim - 0.35 and base >= float(hi[i]) * 0.999) else 1
            have = 0
            for k in (1, 2, 3, 4):
                j = i + k
                if j < len(dt):
                    x["r%d" % k] = _pct(cl[j], base)
                    prek = float(cl[j - 1]) if j >= 1 else 0.0
                    chk = (float(cl[j]) / prek - 1) * 100 if prek > 0 else 0.0
                    lowseal = (chk <= -(lim - 0.35) and float(cl[j]) <= float(lo[j]) * 1.001)
                    x["s%d" % k] = 0 if lowseal else 1
                    have = k
                else:
                    break
            x["bars"] = have
            if have >= 1:
                filled += 1
            if have >= 4:
                x["done"] = 1
        if filled:
            json.dump(o, open(fp, "w", encoding="utf-8"), ensure_ascii=False)
            nfill += 1
            say("fill %d：回填 %d 笔（已到期 %d）" % (day, filled,
                                              sum(1 for x in rows if x.get("done") == 1)))
    if not nfill:
        say("fill：没有需要回填的记录")
    return 0


def cmd_status():
    if not os.path.isdir(OUTDIR):
        say("V2 尚未开始：没有 v2_fwd 目录")
        return 0
    fs = sorted(f for f in os.listdir(OUTDIR) if f.endswith(".json"))
    nd = len(fs)
    ndone = 0
    nrow = nlist = nfill = 0
    for f in fs:
        o = json.load(open(os.path.join(OUTDIR, f), encoding="utf-8"))
        rows = o["rows"]
        nrow += len(rows)
        nlist += sum(1 for x in rows if x.get("ok") == 1)
        filled = sum(1 for x in rows if x.get("r1") is not None)
        nfill += filled
        if filled == len(rows):
            ndone += 1
    say("V2 前向记录：%d 个交易日（%s ~ %s）" % (nd, fs[0][:8] if fs else "-",
                                          fs[-1][:8] if fs else "-"))
    say("  记录 %d 笔候选，入名单 %d 笔，已回填 %d 笔" % (nrow, nlist, nfill))
    say("  已到期（T+4 可算）交易日 %d 个；目标 20~40 个" % ndone)
    return 0


def _day_agg(rows, key):
    """按交易日聚合成等权日收益（k 固定为 1..4 分别算）"""
    d = {}
    for x in rows:
        v = x.get(key)
        if v is None:
            continue
        d.setdefault(x["_d"], []).append(v)
    return {k: (sum(v) / len(v)) for k, v in d.items()}


def _parse_rule(s):
    """极简规则解析：逗号分隔的 cond，支持 <= >= < > == != ，字段 t1/b/ch/vr/ok"""
    conds = []
    for part in s.replace("；", ",").split(","):
        p = part.strip()
        if not p:
            continue
        for op in ("<=", ">=", "==", "!=", "<", ">"):
            if op in p:
                k, v = p.split(op, 1)
                conds.append((k.strip(), op, float(v)))
                break
        else:
            raise SystemExit("规则看不懂：%s" % p)
    return conds


def _hit(x, conds):
    for k, op, v in conds:
        a = x.get(k)
        if a is None:
            return False
        a = float(a)
        if op == "<=" and not a <= v:
            return False
        if op == ">=" and not a >= v:
            return False
        if op == "<" and not a < v:
            return False
        if op == ">" and not a > v:
            return False
        if op == "==" and not a == v:
            return False
        if op == "!=" and not a == v:
            return False
    return True


def cmd_eval(rule=None, hold=1, base="pool"):
    if not os.path.isdir(OUTDIR):
        say("V2 尚未开始：没有 v2_fwd 目录")
        return 0
    rows = []
    for f in sorted(os.listdir(OUTDIR)):
        if not f.endswith(".json"):
            continue
        o = json.load(open(os.path.join(OUTDIR, f), encoding="utf-8"))
        for x in o["rows"]:
            x["_d"] = int(o["d"])
            rows.append(x)
    key = "r%d" % hold
    have = [x for x in rows if x.get(key) is not None]
    if not have:
        say("eval：还没有可算的 %s 收益（回填 0 天）" % key)
        return 0
    days = sorted({x["_d"] for x in have})
    say("eval：%d 个交易日、%d 笔有 %s 收益" % (len(days), len(have), key))

    def stat(sub, label):
        if not sub:
            say("  " + label + "：样本 0")
            return None
        per_day = {}
        for x in sub:
            per_day.setdefault(x["_d"], []).append(x[key])
        dmean = {d: sum(v) / len(v) for d, v in per_day.items()}
        dv = list(dmean.values())
        allv = [x[key] for x in sub]
        m = sum(allv) / len(allv)
        sd = (sum((a - m) ** 2 for a in allv) / (len(allv) - 1)) ** 0.5 if len(allv) > 1 else 0.0
        t = (m / (sd / len(allv) ** 0.5)) if sd > 0 else 0.0
        win = sum(1 for a in allv if a > 0) / len(allv) * 100
        say("  {:<20s} n={:<7d} 日均{:+.3f}%  笔均{:+.3f}%  胜率{:.1f}%  t={:.2f}  天数{}"
            .format(label, len(allv), sum(dv) / len(dv), m, win, t, len(dv)))
        return dict(dmean=dmean, m=m, dv=dv)

    b = stat(have, "全候选（同池基准）")
    picks = [x for x in have if x.get("ok") == 1]
    stat(picks, "实际名单")
    if rule:
        conds = _parse_rule(rule)
        sel = [x for x in have if _hit(x, conds)]
        s = stat(sel, "规则[" + rule + "]")
        if s and b:
            dif = [s["dmean"][d] - b["dmean"][d] for d in s["dmean"] if d in b["dmean"]]
            if len(dif) > 1:
                mm = sum(dif) / len(dif)
                sd = (sum((a - mm) ** 2 for a in dif) / (len(dif) - 1)) ** 0.5
                tt = mm / (sd / len(dif) ** 0.5) if sd > 0 else 0.0
                say("  {:<20s} 配对差 {:+.3f}%/日（t={:.2f}，{} 天）"
                    .format("vs 同池", mm, tt, len(dif)))
    other = [x for x in have if x.get("ok") != 1]
    stat(other, "未入名单（含不合格）")
    return 0


def main():
    a = sys.argv[1:]
    if not a or a[0] in ("-h", "--help"):
        print(__doc__)
        return 0
    cmd = a[0]
    kv = {}
    i = 1
    while i < len(a):
        if a[i].startswith("--"):
            k = a[i][2:]
            v = a[i + 1] if i + 1 < len(a) and not a[i + 1].startswith("--") else "1"
            kv[k] = v
            i += 2
        else:
            i += 1
    if cmd == "snap":
        return cmd_snap(int(kv["day"]) if kv.get("day") else None)
    if cmd == "backfill":
        return cmd_backfill(int(kv.get("n", 40)))
    if cmd == "fill":
        return cmd_fill()
    if cmd == "status":
        return cmd_status()
    if cmd == "eval":
        return cmd_eval(kv.get("rule"), int(kv.get("hold", 1)))
    print("未知命令：%s" % cmd)
    return 2


if __name__ == "__main__":
    sys.exit(main())
