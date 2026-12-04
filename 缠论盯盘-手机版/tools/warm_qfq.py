#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""补齐 cache/bars（前复权 01 口径）里缺年份的票。

为什么要它：9.4.0 把净期望改成读 cache/bars 的前复权价，但**这个目录从 8.33.0 起就停更了**
（data_sources/bars_legacy.json 里 enabled=false，理由写的是「已被 bars_nfq 取代」）。
停更 + 按年拉取时失败静默，导致 38.7% 的票中间整年缺失——
000783 只有 383 根，20211231 直接跳到 20260506，中间 4 年全空。
净期望拿这种序列算 T+4，实际会跨好几年，比不复权口径还糟。

做法：只挑「断档 >30 自然日 或 行数 <1000」的票，整只重拉 2021..今年（不逐段补）。
整只重拉是为了保证一只票内部是同一复权基准——新旧混拼会在除权日造出一个假跳空。

用法：
  python3 warm_qfq.py --codes=000783,002269    # 指定
  python3 warm_qfq.py --limit=50               # 只跑前 50 只（验证用）
  python3 warm_qfq.py                          # 全量补齐
"""
import json
import os
import sys
import time
from concurrent.futures import ThreadPoolExecutor

import market_table as m

HERE = m.HERE
OUT = os.path.join(HERE, "cache", "bars")
Y1 = int(time.strftime("%Y"))
Y0 = 2021
GAPD = 30          # 断档超过这么多自然日就算缺
MINROWS = 1000     # 6 年该有约 1400 根，低于 1000 视为缺损


def ordi(s):
    s = str(s)
    try:
        import datetime as dt
        return dt.date(int(s[:4]), int(s[4:6]), int(s[6:8])).toordinal()
    except Exception:
        return 0


def need_fix(code):
    p = os.path.join(OUT, code + ".json")
    if not os.path.exists(p):
        return True, "缺文件"
    try:
        rows = json.load(open(p, encoding="utf-8"))
    except Exception:
        return True, "坏文件"
    if not isinstance(rows, list) or len(rows) < 10:
        return True, "行数不足"
    d = [ordi(r[0]) for r in rows]
    gaps = [d[i + 1] - d[i] for i in range(len(d) - 1)]
    mx = max(gaps) if gaps else 0
    if mx > GAPD:
        return True, "断档 %d 天" % mx
    if len(rows) < MINROWS:
        return True, "行数 %d" % len(rows)
    return False, ""


def fetch(code, yy):
    """同花顺 01 = 前复权（以当前价为基准），与 cache/bars 既有口径一致。"""
    url = "https://d.10jqka.com.cn/v6/line/hs_%s/01/%d.js" % (code, yy)
    for _ in range(4):
        try:
            t = m.get(url, m.REF_THS).decode("utf-8", "ignore")
            r = m._parse_ths(t)
            if r:
                return r
        except Exception:
            pass
        time.sleep(0.5)
    return []


def one(code):
    got = []
    for yy in range(Y0, Y1 + 1):
        got += fetch(code, yy)
    if len(got) < 200:
        return (code, 0, "拉空")
    d = {r[0]: r for r in got}
    rows = [list(d[k]) for k in sorted(d)]
    json.dump(rows, open(os.path.join(OUT, code + ".json"), "w"), ensure_ascii=False)
    return (code, len(rows), "")


def main():
    args = sys.argv[1:]
    codes = None
    limit = 0
    workers = 10
    for a in args:
        if a.startswith("--codes="):
            codes = [x.strip() for x in a.split("=", 1)[1].split(",") if x.strip()]
        elif a.startswith("--limit="):
            limit = int(a.split("=")[1])
        elif a.startswith("--workers="):
            workers = int(a.split("=")[1])

    if not codes:
        codes = []
        reasons = {}
        for f in sorted(os.listdir(OUT)):
            if not f.endswith(".json"):
                continue
            c = f[:-5]
            bad, why = need_fix(c)
            if bad:
                codes.append(c)
                reasons[why.split(" ")[0]] = reasons.get(why.split(" ")[0], 0) + 1
        print("待补 %d 只，原因分布 %s" % (len(codes), reasons), flush=True)
        if limit:
            codes = codes[:limit]

    t0 = time.time()
    done = [0]

    def wrap(c):
        r = one(c)
        done[0] += 1
        if done[0] % 100 == 0:
            print("  %d/%d  %.0fs  最近 %s %d 行 %s"
                  % (done[0], len(codes), time.time() - t0, r[0], r[1], r[2]), flush=True)
        return r

    with ThreadPoolExecutor(max_workers=workers) as ex:
        res = list(ex.map(wrap, codes))
    ok = sum(1 for _c, n, e in res if n >= 200)
    bad = [x for x in res if x[1] < 200]
    print("完成 ok %d / %d  %.0fs" % (ok, len(res), time.time() - t0), flush=True)
    if bad:
        print("失败 %d 只：%s" % (len(bad), bad[:20]), flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
