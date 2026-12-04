import subprocess, json, re, time

codes = [("sz","301013","利和兴"),("sz","000893","亚钾国际"),("sz","002979","雷赛智能"),("sz","300118","东方日升"),
         ("sz","300855","图南股份"),("sz","300047","天源迪科"),("sh","600406","国电南瑞"),("sz","301095","广立微")]
idx = [("sh","000001","上证指数"),("sz","399001","深证成指"),("sz","399006","创业板指")]

def get(url, hdr=None):
    for _ in range(3):
        r = subprocess.run(["curl","-s","-m","12"] + (hdr or []) + [url], capture_output=True)
        if len(r.stdout) > 200:
            return r.stdout
        time.sleep(2)
    return b""

out = {}
txt = get("https://qt.gtimg.cn/q=" + ",".join([m + c for m, c, n in codes])).decode("gbk", "ignore")
for part in txt.split(";"):
    if "~" not in part:
        continue
    f = part.split("~")
    out[f[2]] = dict(name=f[1], price=float(f[3]), pre=float(f[4]), open=float(f[5]),
                     high=float(f[33]), low=float(f[34]), amt=float(f[37])*1e4, vol=float(f[36])*100,
                     turn=float(f[38]), vr=float(f[50]), avg=float(f[52] or 0), chg=float(f[32]))

for m, c, n in idx:
    t = get("https://qt.gtimg.cn/q=" + m + c).decode("gbk", "ignore")
    f = t.split("~")
    ti = next(i for i, x in enumerate(f) if re.match(r"^2026\d{4}\d{6}$", x))
    out[c] = dict(name=n, price=float(f[3]), pre=float(f[4]), chg=float(f[ti + 1]),
                  chgp=float(f[ti + 2]), high=float(f[ti + 3]), low=float(f[ti + 4]), amt=0.0)

for m, c, n in codes:
    hdr = ["--compressed","-H","Referer: https://stockpage.10jqka.com.cn/","-H","User-Agent: Mozilla/5.0 (Windows NT 10.0; Win64; x64)"]
    js = get("https://d.10jqka.com.cn/v6/line/hs_" + c + "/01/last.js", hdr).decode("utf-8", "ignore")
    mm = re.search(r'"data":"([^"]+)"', js)
    if not mm:
        print("daily miss", c)
        continue
    bars = []
    for r in mm.group(1).split(";"):
        if not r:
            continue
        ff = r.split(",")
        def fl(x, dflt=0.0):
            try:
                return float(x)
            except Exception:
                return dflt
        bars.append(dict(d=ff[0], o=fl(ff[1]), h=fl(ff[2]), l=fl(ff[3]),
                         c=fl(ff[4]), a=fl(ff[6] if len(ff) > 6 else 0), tr=fl(ff[7] if len(ff) > 7 else 0)))
    q = out[c]
    if bars[-1]['d'] == "20261123":
        bars[-1].update(o=q['open'], h=q['high'], l=q['low'], c=q['price'], a=q['amt'], tr=q['turn'])
    else:
        bars.append(dict(d="20261123", o=q['open'], h=q['high'], l=q['low'], c=q['price'], a=q['amt'], tr=q['turn']))
    cs = [b['c'] for b in bars]
    q['ma5'] = sum(cs[-5:]) / 5
    q['ma10'] = sum(cs[-10:]) / 10
    q['ma20'] = sum(cs[-20:]) / 20
    q['ma60'] = sum(cs[-60:]) / 60
    q['r20l'] = min(b['l'] for b in bars[-20:])
    q['r20h'] = max(b['h'] for b in bars[-20:])
    q['r60l'] = min(b['l'] for b in bars[-60:])
    q['r60h'] = max(b['h'] for b in bars[-60:])
    q['c5'] = (q['price'] / cs[-6] - 1) * 100
    q['c15'] = (q['price'] / cs[-16] - 1) * 100
    q['pos20'] = (q['price'] - q['r20l']) / (q['r20h'] - q['r20l']) * 100
    q['pos60'] = (q['price'] - q['r60l']) / (q['r60h'] - q['r60l']) * 100
    q['prev_amt'] = bars[-2]['a']
    q['prev_tr'] = bars[-2]['tr']
    q['vwap_dev'] = (q['price'] / q['avg'] - 1) * 100 if q.get('avg') else 0
    q['amt_ratio'] = q['amt'] / q['prev_amt'] if q['prev_amt'] else 0
    time.sleep(0.5)

json.dump(out, open("_board.json", "w"), ensure_ascii=False, indent=1)
print("code     name      price   chg    amt    ratio  turn    dev     MA5    MA20   MA60 pos20 pos60   5d    15d")
for m, c, n in codes:
    q = out.get(c)
    if not q:
        continue
    print("%-8s %-7s %7.2f %6.2f %6.2f %6.2f %6.2f %7.2f %7.2f %7.2f %7.2f %5.0f %5.0f %6.1f %6.1f" % (
        c, q['name'], q['price'], q['chg'], q['amt']/1e8, q['amt_ratio'], q['turn'], q['vwap_dev'],
        q['ma5'], q['ma20'], q['ma60'], q['pos20'], q['pos60'], q['c5'], q['c15']))
for m, c, n in idx:
    q = out[c]
    print(c, q['name'], round(q['price'], 2), q['chgp'], "%")
