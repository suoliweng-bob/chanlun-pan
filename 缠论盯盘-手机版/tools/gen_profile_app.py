#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把个股画像压成 App 能装进口袋的一份表：profiles_app.json。

为什么不在手机上直接读 stock_profiles.json：
  那是给产线看的全量件，两套口径加起来 8.4MB，字段名还长（net_day_mean 这种）。
  APK 内置一份 8MB 的 JSON，装的时候慢、解析的时候更慢，而详情页一次只看一只票。
  所以这里只留页面真正要印的数：三窗口 × 四持有期 × 8 个数，加同格对照与数据层标志。

单位统一成整数，别在手机上做浮点：
  收益类（median/mean/q25/q75/tail10/best10）→ 0.01%，即 −0.03% 存成 −3
  胜率 → 0.1%，即 48.92% 存成 489
  成本 cost_rt（%）→ 0.01%，0.134% 存成 13
  这样净收益在页面里就是 median − cost，整数相减，不会出现 0.30000000000000004。

用法：
  python3 gen_profile_app.py            # 两套口径各写一份
  python3 gen_profile_app.py zigzag     # 只出 zigzag（调试用）
产物：tools/profiles_zigzag.json、tools/profiles_strict.json
      两份分开是因为合计 1.5MB，一份塞不下还让两套口径互相拖累解析；手机只解析当前那一套。
"""
import io
import json
import os
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
OUTS = {"zigzag": os.path.join(HERE, "profiles_zigzag.json"),
        "strict": os.path.join(HERE, "profiles_strict.json")}
FILES = {"zigzag": "stock_profiles.json", "strict": "stock_profiles_strict.json"}
# 画像的 date 要说「数据覆盖到哪一天」，不是「最后一个已结算事件是哪一天」。
# 事件要 T+4 收盘才算关闭，所以事件日天然比数据日滞后 4 个交易日；
# 用事件日当 date 会让表看起来永远比当日名单旧 4 天，实际数据是新的。
SAMPLES = {"zigzag": "nfq_samples.npz", "strict": "nfq_samples_strict.npz"}
WINS = ["全样本", "近250日", "近60日"]
HOLDS = ["0", "1", "2", "3"]
CONF = {"high": 2, "medium": 1, "insufficient": 0}


def c2(x):
    """% → 0.01% 整数"""
    return int(round(float(x) * 100))


def c1(x):
    """比率 → 0.1% 整数（胜率用）"""
    return int(round(float(x) * 1000))


def pack(p):
    """单只票 → [cost, cell, cn, cf, pn, pe4, pw4, pm4, w12x8, bars, gap, trunc]"""
    cost = c2(p.get("cost_rt", 0))
    co = p.get("cell_own") or {}
    cell = co.get("cell") or ""
    cn = int(co.get("n") or 0)
    cf = CONF.get(str(co.get("confidence") or ""), 0)
    pr = p.get("peer") or {}
    pn = int(pr.get("n") or 0)
    pe = [c2(x) for x in (pr.get("exp") or [0, 0, 0, 0])][:4]
    pw = [c1(x / 100.0) if abs(x) > 1 else c1(x) for x in (pr.get("wr") or [0, 0, 0, 0])][:4]
    pm = [c2(x) for x in (pr.get("med") or [0, 0, 0, 0])][:4]
    while len(pe) < 4:
        pe.append(0)
        pw.append(0)
        pm.append(0)
    ws = []
    for w in WINS:
        block = (p.get("windows") or {}).get(w) or {}
        for h in HOLDS:
            c = block.get(h) or {}
            ws.append([int(c.get("n") or 0), c2(c.get("median") or 0), c2(c.get("day_mean") or 0),
                       c1(c.get("winrate") or 0), c2(c.get("q25") or 0), c2(c.get("q75") or 0),
                       c2(c.get("tail10") or 0), c2(c.get("best10") or 0)])
    dq = p.get("data_quality") or {}
    return {"t": [cost, cell, cn, cf, pn, pe, pw, pm, ws,
                  int(dq.get("bars") or 0), int(dq.get("max_gap") or 0), int(dq.get("truncated") or 0)],
            "f": int(p.get("first") or 0), "l": int(p.get("last") or 0), "e": int(p.get("events") or 0)}


def main():
    which = sys.argv[1] if len(sys.argv) > 1 else ""
    rc = 0
    for bi, fn in FILES.items():
        if which and bi != which:
            continue
        path = os.path.join(HERE, fn)
        if not os.path.exists(path):
            print("缺 %s，跳过 %s" % (fn, bi))
            continue
        d = json.load(io.open(path, encoding="utf-8"))
        prof = d.get("profiles") or {}
        sday = 0
        sp = os.path.join(HERE, SAMPLES[bi])
        if os.path.exists(sp):
            sday = int(np.load(sp, allow_pickle=True)["day"].max())
        cal = {}
        last = 0
        for code, p in prof.items():
            cal[code] = pack(p)
            if p.get("last"):
                last = max(last, int(p["last"]))
        day = sday or last
        out = {"ver": "PROFILES-%d-%d" % (day, len(cal)), "bi": bi, "date": day,
               "evlast": last,
               "win": WINS, "hold": ["T+1", "T+2", "T+3", "T+4"], "n": len(cal), "p": cal}
        tmp = OUTS[bi] + ".tmp"
        with io.open(tmp, "w", encoding="utf-8") as fp:
            fp.write(json.dumps(out, ensure_ascii=False, separators=(",", ":")))
        os.replace(tmp, OUTS[bi])
        print("%-6s %d 只 -> %s  %s  %.0f KB" % (bi, len(cal), os.path.basename(OUTS[bi]),
                                                 out["ver"], os.path.getsize(OUTS[bi]) / 1024.0))
        chk = "300001"
        if chk in cal:
            t = cal[chk]["t"]
            w = t[8][0]
            print("  自检 %s：成本 %.2f%% 全样本T+1 中位 %.2f%% 净中位 %.2f%% 胜率 %.1f%% n=%d"
                  % (chk, t[0] / 100.0, w[1] / 100.0, (w[1] - t[0]) / 100.0, w[3] / 10.0, w[0]))
        else:
            print("  警告：样本票 %s 不在表里，没法自检" % chk)
            rc = 1
    return rc


if __name__ == "__main__":
    sys.exit(main())
