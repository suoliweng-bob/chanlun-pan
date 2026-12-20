#!/usr/bin/env python3
"""把手机端产线的台账压成 PC 端回测工坊能用的 assets/track_bt.json。
只留 do（入选）/ dip 的行；watch（观察区）每天几百行，对结论没增量，丢掉。

源口径：默认读 track.json（zigzag 实时台账，由 track.py 每日从 pick_hist.jsonl 重算，
连续到最近交易日）。早期曾用 track_full.json（11-29 全量合并的冻结副本），那份之后
不再回灌，会让 PC 台账停在 20261127，故已切到 track.json。strict 口径 PC 台账未用，不动。
用法：python3 tools/gen_bt.py [源文件]
"""
import json, os, sys

SRC = sys.argv[1] if len(sys.argv) > 1 else \
    "/home/user/Doubao/chats/38454381042666754/缠论盯盘-手机版/tools/track.json"
DST = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "assets", "track_bt.json")

d = json.load(open(SRC, encoding="utf-8"))
days = d["days"]

def num(v):
    return None if v is None else round(float(v), 2)

out_days = []
for x in days:
    o = {
        "d": str(x.get("day")),
        "mkt": x.get("mktlb") or "",
        "pool": x.get("n_pool"),
        "qual": x.get("n_qual"),
        "pick": x.get("n_pick"),
        "backup": x.get("n_backup"),
    }
    for k, sk in (("bench", "b"), ("qual", "q")):
        g = x.get(k) or {}
        o[sk + "2"] = num(g.get("t2"))
        o[sk + "4"] = num(g.get("t4"))
        o[sk + "w"] = num(g.get("win2"))
    dp = x.get("dip")
    if dp:
        o["dp"] = {"n": dp.get("n"), "t2": num(dp.get("t2")), "w": num(dp.get("win2"))}
    rs = []
    for r in (x.get("rows") or []):
        if r.get("tag") not in ("do", "dip", "backup"):
            continue
        rs.append({
            "c": r.get("code"), "n": r.get("name"), "t": r.get("tag"),
            "p": num(r.get("price")), "t2": num(r.get("t2")), "t1": num(r.get("t1")),
            "s": r.get("status") or "", "y": r.get("why") or r.get("why_no") or "",
            "w": r.get("win_exp"),
        })
    if rs:
        o["rows"] = rs
    out_days.append(o)

out = {
    "ts": d.get("ts"), "n_days": d.get("n_days"), "bi": d.get("bi"),
    "caliber": d.get("caliber"), "all": d.get("all"),
    "from": out_days[0]["d"], "to": out_days[-1]["d"], "days": out_days,
}
js = json.dumps(out, ensure_ascii=False, separators=(",", ":"))
open(DST, "w", encoding="utf-8").write(js)
print("days", len(out_days), "rows", sum(len(x.get("rows") or []) for x in out_days),
      "KB", round(len(js.encode()) / 1024, 1), "->", DST)
