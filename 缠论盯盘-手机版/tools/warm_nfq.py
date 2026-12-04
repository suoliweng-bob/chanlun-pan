# -*- coding: utf-8 -*-
"""全量重建不复权日线缓存（cache/bars_nfq）。同花顺 00=不复权，避免 01 前复权把低价段涨跌幅放大失真。

日常更新请用 update_all.py（按 tools/data_sources 声明统一调度，产线 L0 的入口）；
本脚本只在怀疑数据损坏 / 改口径需全量重拉时使用，也可 python3 update_all.py --only bars_nfq --full。

用法：python3 warm_nfq.py [years] [workers] [start_year]
  years：拉几年（默认 6），不传 start_year 时起始年=当前年-years+1（已修复旧版 years 死参数）
"""
import sys, os, json, time
from concurrent.futures import ThreadPoolExecutor
import market_table as m

HERE = m.HERE
OUT = os.path.join(HERE, "cache", "bars_nfq")
os.makedirs(OUT, exist_ok=True)

years = int(sys.argv[1]) if len(sys.argv) > 1 else 6
workers = int(sys.argv[2]) if len(sys.argv) > 2 else 14
Y1 = int(time.strftime("%Y"))
Y0 = int(sys.argv[3]) if len(sys.argv) > 3 else Y1 - years + 1


def fetch(code, yy):
    url = "https://d.10jqka.com.cn/v6/line/hs_%s/00/%d.js" % (code, yy)
    for _ in range(4):
        try:
            t = m.get(url, m.REF_THS).decode("utf-8", "ignore")
            r = m._parse_ths(t)
            if r:
                return r
        except Exception:
            pass
        time.sleep(0.6)
    return []


def one(item):
    code = item[0]
    got = []
    for yy in range(Y0, Y1 + 1):
        got += fetch(code, yy)
    if not got:
        return (code, 0)
    d = {r[0]: r for r in got}
    rows = [list(d[k]) for k in sorted(d)]
    json.dump(rows, open(os.path.join(OUT, code + ".json"), "w"))
    return (code, len(rows))


uni = [x for x in m.universe(56) if not x[0].startswith(("92", "8", "4", "900", "200"))]
print("pool %d  years %d-%d" % (len(uni), Y0, Y1), flush=True)
t0 = time.time()
done = [0]


def wrap(it):
    r = one(it)
    done[0] += 1
    if done[0] % 200 == 0:
        print("  %d/%d  %.0fs  last=%s n=%d" % (done[0], len(uni), time.time() - t0, r[0], r[1]), flush=True)
    return r


with ThreadPoolExecutor(max_workers=workers) as ex:
    res = list(ex.map(wrap, uni))
ok = sum(1 for c, n in res if n >= 200)
print("done ok=%d/%d  %.0fs" % (ok, len(res), time.time() - t0))
print("空数据 %d 只: %s" % (len(res) - ok, [c for c, n in res if n < 200][:20]))
