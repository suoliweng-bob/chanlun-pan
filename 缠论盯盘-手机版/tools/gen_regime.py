# -*- coding: utf-8 -*-
"""弱市闸门：市场宽度 → regime.json。

规则（8.32.0，经 nfq 样本验证后锁定）：
  宽度 = 当日全市场「收盘价站上自身 MA20」的股票比例（只统计有 ≥20 根历史的票）。
  宽度 < 40% 判为弱市：pick.py 把全部候选的 ok 降为 0（只观察不下手）。
验证（20240805~20261127，日等权）：
  弱市日 T+1~T+4 净均值 −0.02/−0.12/−0.23/−0.33，无一为正；
  强市日 +0.15/+0.34/+0.53/+0.75，T+2 起显著；
  两组差异 t = −1.10/−2.13/−2.92/−3.59。阈值 35%~50% 方向一致，40% 不是刀尖取值。

用法：python3 gen_regime.py
产物：regime.json（同一文件，两套口径共用；数据缺失时 weak 字段写 false，闸门默认放行）
"""
import os
import glob
import json
import time

HERE = os.path.dirname(os.path.abspath(__file__))
BARS = os.path.join(HERE, "cache", "bars_nfq")
THRESHOLD = 0.40


def say(m):
    print("[%s] %s" % (time.strftime("%H:%M:%S"), m), flush=True)


def main():
    t0 = time.time()
    above = total = 0
    last_day = None
    for fp in glob.glob(os.path.join(BARS, "*.json")):
        try:
            rows = json.load(open(fp))
        except Exception:
            continue
        rows.sort(key=lambda r: r[0])
        if len(rows) < 20:
            continue
        closes = [float(r[4]) for r in rows]
        d = [int(r[0]) for r in rows]
        c = closes[-1]
        ma = sum(closes[-20:]) / 20.0
        total += 1
        if c > ma:
            above += 1
        if last_day is None or d[-1] > last_day:
            last_day = d[-1]
    if total == 0:
        say("无可用行情，regime 不更新（闸门默认放行）")
        return 1
    breadth = above / float(total)
    weak = bool(breadth < THRESHOLD)
    out = dict(
        version="REGIME-%d" % last_day,
        date=str(last_day),
        breadth=round(breadth, 4),
        threshold=THRESHOLD,
        weak=int(weak),
        stocks=total,
        ts=time.strftime("%Y-%m-%d %H:%M:%S"),
    )
    json.dump(out, open(os.path.join(HERE, "regime.json"), "w", encoding="utf-8"),
              ensure_ascii=False, indent=1)
    say("regime: date %s breadth %.1f%% threshold %d%% weak %s (%.0fs)" % (
        last_day, breadth * 100, THRESHOLD * 100, weak, time.time() - t0))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
