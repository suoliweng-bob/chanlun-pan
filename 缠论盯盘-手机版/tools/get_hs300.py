import urllib.request, json, time, sys

URLS = [
    "https://web.ifzq.gtimg.cn/appstock/app/fqkline/get?param=sh000300,day,,,1200,qfq",
    "https://web.ifzq.gtimg.cn/appstock/app/kline/kline?param=sh000300,day,,,1200",
]
hs = None
for i in range(12):
    u = URLS[i % 2]
    try:
        r = urllib.request.Request(u, headers={"User-Agent": "Mozilla/5.0"})
        t = urllib.request.urlopen(r, timeout=25).read().decode("utf-8", "ignore")
        j = json.loads(t[t.index("{"):])
        d = j["data"]["sh000300"]
        a = d.get("qfqday") or d.get("day") or []
        if len(a) > 300:
            hs = {}
            prev = None
            for row in a:
                dt = row[0].replace("-", ""); c = float(row[2])
                if prev:
                    hs[dt] = (c / prev - 1) * 100
                prev = c
            break
    except Exception as e:
        print("try", i, str(e)[:40], flush=True)
    time.sleep(4)
if hs:
    json.dump(hs, open("cache/hs300_ret.json", "w"))
    print("saved", len(hs), min(hs), max(hs))
else:
    print("FAILED")
