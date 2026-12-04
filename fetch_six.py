import subprocess, json, re, time

stocks = [("sz","000893","亚钾国际","深证成指","399001"),
          ("sz","002979","雷赛智能","深证成指","399001"),
          ("sz","300855","图南股份","创业板指","399006"),
          ("sz","300047","天源迪科","创业板指","399006"),
          ("sh","600406","国电南瑞","上证指数","000001"),
          ("sz","301095","广立微","创业板指","399006")]

def get(url, hdr=None):
    for _ in range(3):
        r = subprocess.run(["curl","-s","-m","12"] + (hdr or []) + [url], capture_output=True)
        if len(r.stdout) > 200:
            return r.stdout
        time.sleep(2)
    return b""

out = {}
for m, c, name, iname, icode in stocks:
    q = {}
    t = get("https://qt.gtimg.cn/q=" + m + c).decode("gbk", "ignore")
    f = t.split("~")
    q.update(code=c, name=name, price=float(f[3]), pre=float(f[4]), open=float(f[5]),
             high=float(f[33]), low=float(f[34]), vol=float(f[36])*100, amt=float(f[37])*1e4,
             turn=float(f[38]), chg=float(f[32]), chgp=float(f[33]), amp=float(f[43]))
    # daily
    hdr = ["--compressed","-H","Referer: https://stockpage.10jqka.com.cn/","-H","User-Agent: Mozilla/5.0 (Windows NT 10.0; Win64; x64)"]
    js = get("https://d.10jqka.com.cn/v6/line/hs_" + c + "/01/last.js", hdr).decode("utf-8", "ignore")
    mm = re.search(r'"data":"([^"]+)"', js)
    bars = []
    if mm:
        for r in mm.group(1).split(";"):
            if not r:
                continue
            ff = r.split(",")
            def fl(x, d=0.0):
                try:
                    return float(x)
                except Exception:
                    return d
            bars.append(dict(d=ff[0], o=fl(ff[1]), h=fl(ff[2]), l=fl(ff[3]), c=fl(ff[4]),
                             a=fl(ff[6] if len(ff) > 6 else 0), tr=fl(ff[7] if len(ff) > 7 else 0)))
    if bars and bars[-1]['d'] == "20261123":
        bars[-1].update(o=q['open'], h=q['high'], l=q['low'], c=q['price'], a=q['amt'], tr=q['turn'])
    elif bars:
        bars.append(dict(d="20261123", o=q['open'], h=q['high'], l=q['low'], c=q['price'], a=q['amt'], tr=q['turn']))
    cs = [b['c'] for b in bars]
    q['bars'] = [(b['d'], round(b['c'], 2), round(b['tr'], 1), round(b['a']/1e8, 2)) for b in bars[-12:]]
    q['ma5'] = sum(cs[-5:])/5; q['ma10'] = sum(cs[-10:])/10; q['ma20'] = sum(cs[-20:])/20
    q['ma60'] = sum(cs[-60:])/60; q['ma120'] = sum(cs[-120:])/120
    q['r20l'] = min(b['l'] for b in bars[-20:]); q['r20h'] = max(b['h'] for b in bars[-20:])
    q['r60l'] = min(b['l'] for b in bars[-60:]); q['r60h'] = max(b['h'] for b in bars[-60:])
    q['r120h'] = max(b['h'] for b in bars[-120:])
    q['pos20'] = (q['price']-q['r20l'])/(q['r20h']-q['r20l'])*100
    q['pos60'] = (q['price']-q['r60l'])/(q['r60h']-q['r60l'])*100
    q['prev_amt'] = bars[-2]['a']; q['amt_ratio'] = q['amt']/bars[-2]['a']
    def ema(x, n):
        k = 2/(n+1); r = [x[0]]
        for v in x[1:]:
            r.append(r[-1] + k*(v-r[-1]))
        return r
    dif = [a-b for a, b in zip(ema(cs,12), ema(cs,26))]; dea = ema(dif,9)
    q['dif'] = dif[-1]; q['dea'] = dea[-1]; q['hist'] = dif[-1]-dea[-1]
    q['prev_hist'] = dif[-2]-dea[-2]
    q['c5'] = (q['price']/cs[-6]-1)*100
    q['c10'] = (q['price']/cs[-11]-1)*100
    # index
    ti = get("https://qt.gtimg.cn/q=" + ("sh" if icode == "000001" else "sz") + icode).decode("gbk", "ignore").split("~")
    idx_i = next(i for i, x in enumerate(ti) if re.match(r"^2026\d{4}\d{6}$", x))
    q['idx_name'] = iname
    q['idx_chg'] = float(ti[idx_i+2])
    idxjs = get("https://d.10jqka.com.cn/v6/line/hs_" + icode + "/01/last.js", hdr).decode("utf-8", "ignore")
    mm2 = re.search(r'"data":"([^"]+)"', idxjs)
    ib = {}
    if mm2:
        for r in mm2.group(1).split(";"):
            if not r:
                continue
            ff = r.split(",")
            ib[ff[0]] = float(ff[4])
    ks = sorted(ib.keys())
    base5 = ib[ks[-6]] if len(ks) >= 6 else None
    base10 = ib[ks[-11]] if len(ks) >= 11 else None
    idxnow = float(ti[3])
    q['idx_c5'] = (idxnow/base5-1)*100 if base5 else 0
    q['idx_c10'] = (idxnow/base10-1)*100 if base10 else 0
    # minute
    q['seg'] = []
    for host in ["https://ifzq.gtimg.cn/appstock/app/minute/query?code=", "https://web.ifzq.gtimg.cn/appstock/app/minute/query?code="]:
        r = get(host + m + c)
        try:
            qd = json.loads(r.decode("utf-8", "ignore"))
            mm3 = qd['data'][m+c]['data']['data']
            break
        except Exception:
            mm3 = None
    if mm3:
        tt = [s.split(" ")[0] for s in mm3]; pp = [float(s.split(" ")[1]) for s in mm3]
        aa = [float(s.split(" ")[3]) for s in mm3]; vv = [float(s.split(" ")[2]) for s in mm3]
        q['vwap'] = aa[-1]/(vv[-1]*100)
        def ai(k):
            return tt.index(k) if k in tt else len(tt)-1
        segs = [("09:30–10:00",0,ai('1000')),("10:00–11:30",ai('1000'),ai('1130')),
                ("13:00–14:30",ai('1300'),ai('1430')),("14:30–15:00",ai('1430'),len(tt)-1)]
        for nm, s1, e2 in segs:
            q['seg'].append((nm, (aa[e2]-aa[s1])/1e8, (aa[e2]-aa[s1])/aa[-1]*100,
                             max(pp[s1:e2+1]), min(pp[s1:e2+1])))
        q['hi_t'] = tt[max(range(len(pp)), key=lambda i: pp[i])]
        q['lo_t'] = tt[min(range(len(pp)), key=lambda i: pp[i])]
        q['hi_m'] = max(pp); q['lo_m'] = min(pp)
    out[c] = q
    time.sleep(0.5)

json.dump(out, open("_six.json", "w"), ensure_ascii=False, indent=1)
for k, q in out.items():
    print(k, q['name'], q['price'], q['chgp'], "VWAP", round(q.get('vwap', 0), 2),
          "dev", round((q['price']/q.get('vwap', q['price'])-1)*100, 2) if q.get('vwap') else None,
          "hist", round(q['prev_hist'], 2), "->", round(q['hist'], 2),
          "pos", round(q['pos20']), round(q['pos60']), "rel", round(q['chg']-q['idx_chg'], 2))
