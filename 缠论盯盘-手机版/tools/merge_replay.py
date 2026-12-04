#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 561 天回放产物合并进线上存档。

规则（保守）：
  1. 线上存档里已有的日期视为权威（那是当日实盘跑的），回放同日一律丢弃；
  2. 回放只补线上缺的日期，按 day 升序插入；
  3. 合并前把原文件备份成 <name>.bak_<时间戳>；
  4. 只处理两套各自的文件，不串口径。

用法：python3 merge_replay.py            # 先预演（只打印）
     python3 merge_replay.py --do      # 真正写入
"""
import json
import os
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
PAIRS = [("pick_hist.jsonl", "_replay_zigzag.jsonl", "zigzag"),
         ("pick_hist_strict.jsonl", "_replay_strict.jsonl", "strict")]


def load(path):
    out = []
    if not os.path.exists(path):
        return out
    for ln in open(path, encoding="utf-8"):
        ln = ln.strip()
        if not ln:
            continue
        try:
            out.append(json.loads(ln))
        except Exception:
            pass
    return out


def main():
    do = "--do" in sys.argv
    ts = time.strftime("%Y%m%d_%H%M%S")
    for live_name, rep_name, bi in PAIRS:
        live_p = os.path.join(HERE, live_name)
        rep_p = os.path.join(HERE, rep_name)
        live = load(live_p)
        rep = load(rep_p)
        if not rep:
            print("%-24s 回放文件不存在或为空，跳过" % live_name)
            continue
        have = set(str(int(x["day"])) for x in live if x.get("day"))
        add = [x for x in rep if str(int(x["day"])) not in have]
        bad = [x for x in rep if (x.get("bi") or "zigzag") != bi]
        if bad:
            print("%-24s 警告：回放里有 %d 条口径不符，已剔除" % (live_name, len(bad)))
        add = [x for x in add if (x.get("bi") or "zigzag") == bi]
        merged = live + add
        merged.sort(key=lambda x: (int(x["day"]), x.get("batch") or ""))
        days = sorted(set(int(x["day"]) for x in merged))
        span = "%d ~ %d" % (days[0], days[-1]) if days else "-"
        print("%-24s 线上 %3d 天 + 回放补 %3d 天 = %3d 天（%s）"
              % (live_name, len(live), len(add), len(merged), span))
        if do:
            if os.path.exists(live_p):
                os.rename(live_p, live_p + ".bak_" + ts)
            with open(live_p, "w", encoding="utf-8") as f:
                for x in merged:
                    f.write(json.dumps(x, ensure_ascii=False) + "\n")
            print("    已写入 %s（原文件备份 .bak_%s）" % (live_name, ts))
    if not do:
        print("\n预演完成。确认无误后加 --do 执行。")


if __name__ == "__main__":
    main()
