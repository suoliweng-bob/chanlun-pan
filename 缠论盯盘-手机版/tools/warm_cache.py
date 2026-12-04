# -*- coding: utf-8 -*-
"""只预热日线缓存（不统计），把全市场 5,580 只的 6 年日线抓到本地。
用法：python3 warm_cache.py [years] [bars] [workers]
"""
import sys, time, market_table as m
from concurrent.futures import ThreadPoolExecutor

years = int(sys.argv[1]) if len(sys.argv) > 1 else 6
bars = int(sys.argv[2]) if len(sys.argv) > 2 else 1800
workers = int(sys.argv[3]) if len(sys.argv) > 3 else 14
m.YEARS = years

uni = m.universe(56)
print("pool %d years=%d bars=%d" % (len(uni), years, bars), flush=True)
t0 = time.time()
done = [0]


def one(item):
    code = item[0]
    try:
        r = m.bars_cached(code, keep=bars)
        n = len(r)
    except Exception:
        n = 0
    done[0] += 1
    if done[0] % 200 == 0:
        print("  %d/%d  %.0fs" % (done[0], len(uni), time.time() - t0), flush=True)
    return n


with ThreadPoolExecutor(max_workers=workers) as ex:
    ns = list(ex.map(one, uni))
ok = sum(1 for n in ns if n >= 200)
print("done %d/%d 有数据  %.0fs" % (len(ns), ok, time.time() - t0), flush=True)
short = [uni[i][0] for i, n in enumerate(ns) if n < 200]
print("样本不足(<200根) %d 只: %s" % (len(short), short[:20]), flush=True)
