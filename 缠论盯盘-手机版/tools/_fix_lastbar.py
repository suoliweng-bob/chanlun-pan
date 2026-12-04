# -*- coding: utf-8 -*-
"""把 cache/bars_nfq 的最后一根换成真实收盘（原缓存是 11-27 盘中抓的，收盘价失真）
做法：新浪批量快照（300 只/请求，周六取到的就是周五收盘），仅替换/追加日期匹配的那根。
"""
import json
import os
import time
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "cache", "bars_nfq")
HDR = {"User-Agent": "Mozilla/5.0", "Referer": "https://finance.sina.com.cn"}

codes = [f[:-5] for f in sorted(os.listdir(OUT)) if f.endswith(".json")]
print("cache files %d" % len(codes))

q = {}
for i in range(0, len(codes), 300):
    part = codes[i:i + 300]
    url = "https://hq.sinajs.cn/list=" + ",".join(("sh" if c[0] in "569" else "sz") + c for c in part)
    t = None
    for att in range(3):
        try:
            t = urllib.request.urlopen(urllib.request.Request(url, headers=HDR), timeout=25) \
                .read().decode("gbk", "ignore")
            break
        except Exception as e:
            print("batch %d fail %s" % (i, e))
            time.sleep(1.5)
    if not t:
        continue
    for line in t.split(";"):
        if "hq_str_" not in line:
            continue
        key = line.split("hq_str_")[1].split("=")[0][2:]
        body = line.split('"')
        if len(body) < 3 or not body[1]:
            continue
        f = body[1].split(",")
        if len(f) < 33:
            continue
        try:
            q[key] = dict(o=float(f[1]), h=float(f[4]), l=float(f[5]), c=float(f[3]),
                          v=float(f[8]), d=f[30])
        except Exception:
            pass
    time.sleep(0.25)
print("quote %d" % len(q))

n_rep = n_add = n_skip = 0
dates = {}
for code, x in q.items():
    d0 = x["d"].replace("-", "")
    dates[d0] = dates.get(d0, 0) + 1
    if x["c"] <= 0:
        n_skip += 1
        continue
    p = os.path.join(OUT, code + ".json")
    try:
        rows = json.load(open(p))
    except Exception:
        continue
    rows.sort(key=lambda r: r[0])
    if not rows:
        continue
    last = str(rows[-1][0])
    newrow = [d0, x["o"], x["h"], x["l"], x["c"], x["v"]]
    if last == d0:
        rows[-1] = newrow
        n_rep += 1
    elif d0 > last:
        rows.append(newrow)
        n_add += 1
    else:
        n_skip += 1
        continue
    json.dump(rows, open(p, "w"))

print("replace %d / append %d / skip %d" % (n_rep, n_add, n_skip))
print("quote dates: %s" % sorted(dates.items(), key=lambda z: -z[1])[:3])
