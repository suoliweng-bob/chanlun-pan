#!/usr/bin/env python3
"""panel.json 的瘦身与打包：build_demo.py 和 serve.py 共用这一份，避免两处口径漂移。"""
import json
import os
from datetime import datetime

ROOT = os.path.dirname(os.path.abspath(__file__))
PANEL = os.path.join(ROOT, "data", "panel.json")
PICK = os.path.join(ROOT, "data", "pick.json")
TPL = os.path.join(ROOT, "web", "template.html")

# 前端用得到的字段（其余丢掉，单行 130 字段砍到 50 个）
KEEP = [
    "code", "name", "price", "prev", "chgp", "high", "low", "amt", "turn",
    "dir", "zs", "buy", "sell", "zg", "zd", "target", "stop", "atr", "hold",
    "support", "resist", "zg30", "zd30", "ma30", "vr", "volrt",
    "t1", "tier", "score", "score_det", "t1w", "t2w", "t3w", "t4w",
    "main", "mainr", "bchg", "bflow", "pe", "pb", "mcap",
    "ind", "con", "reg", "lhb", "lb", "gap", "emo", "emo_det", "err", "errMsg",
]


def slim(row):
    return {k: row.get(k) for k in KEEP if k in row}


PICK_KEEP = [
    "day", "ts", "ver", "tac_ver", "st", "state", "banner", "note", "concl",
    "n_cand", "n_pick", "n_skip", "n_far", "n_broke", "act_on", "pos_cap",
    "freeze", "zt", "maxlb", "mkt", "mktlb", "batch", "src", "skip_stat",
    "tactics", "picks",
]


def load_pick(pick_path=None):
    """读 data/pick.json（Runner 落的当天选股结果），没有就返回 None。"""
    p = pick_path or PICK
    if not os.path.exists(p):
        return None
    try:
        d = json.load(open(p, encoding="utf-8"))
    except Exception:
        return None
    return {k: d.get(k) for k in PICK_KEEP if k in d}


def pack(panel_path=None, cost_ms=None):
    """读 panel.json，返回给前端的最小对象。"""
    p = panel_path or PANEL
    d = json.load(open(p, encoding="utf-8"))
    return {
        "date": (d.get("market") or {}).get("date") or datetime.now().strftime("%Y-%m-%d"),
        "quote_time": d.get("quote_time", ""),
        "temp": d.get("temp", ""),
        "market": d.get("market") or {},
        "idx": d.get("idx") or [],
        "rows": [slim(r) for r in (d.get("rows") or [])],
        "cost_ms": cost_ms if cost_ms is not None else "",
        "ver": d.get("ver", ""),
        "tblver": d.get("tblver", ""),
        "pick": load_pick(),
    }


def render(data, boot_data=None):
    """把数据灌进模板。boot_data 为空表示让页面自己去 /api/panel 拉。"""
    html = open(TPL, encoding="utf-8").read()
    js = json.dumps(boot_data if boot_data is not None else data,
                    ensure_ascii=False, separators=(",", ":"))
    html = html.replace("%%DATA%%", js)
    if "%%HIST%%" in html:
        html = html.replace("%%HIST%%", hist_js())
    return html


def hist_js(keep=20):
    """与 Runner.histJs 同口径：最近 keep 天快照 + 全量索引。"""
    d = os.path.join(ROOT, "data", "hist")
    idxf = os.path.join(d, "index.json")
    if not os.path.exists(idxf):
        return '{"map":{},"idx":[]}'
    try:
        idx = json.load(open(idxf, encoding="utf-8"))
    except Exception:
        idx = []
    mp = {}
    for o in idx[:keep]:
        day = (o or {}).get("d")
        f = os.path.join(d, str(day) + ".json")
        if not day or not os.path.exists(f):
            continue
        try:
            mp[day] = json.load(open(f, encoding="utf-8"))
        except Exception:
            pass
    return json.dumps({"map": mp, "idx": idx}, ensure_ascii=False, separators=(",", ":")).replace("</", "<\\/")
