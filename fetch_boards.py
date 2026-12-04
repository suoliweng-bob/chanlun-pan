import json, requests, time
H={"User-Agent":"Mozilla/5.0","Referer":"https://quote.eastmoney.com/"}
S=requests.Session(); S.headers.update(H)

def jget(u):
    for _ in range(2):
        try: return S.get(u,timeout=12).json()
        except Exception: time.sleep(0.5)
    return None

boards=[]
for t in (2,3):
    j=jget(f"https://push2.eastmoney.com/api/qt/clist/get?pn=1&pz=300&po=1&np=1&fltt=2&invt=2&fid=f3&fs=m:90+t:{t}&fields=f12,f14")
    if j and j.get("data"):
        for x in j["data"]["diff"]:
            boards.append({"code":x["f12"],"name":x["f14"],"t":t})
print("boards",len(boards))

res=[]
for b in boards:
    j=jget(f"https://push2his.eastmoney.com/api/qt/stock/kline/get?secid=90.{b['code']}&klt=101&fqt=1&beg=20261010&end=20261118&fields1=f1,f2,f3&fields2=f51,f52,f53,f54,f55,f56,f57,f58")
    ks=(j or {}).get("data",{}).get("klines",[])
    if len(ks)<25: continue
    rows=[k.split(",") for k in ks]
    c=[float(r[2]) for r in rows]; amt=[float(r[6]) for r in rows]
    if rows[-1][0]!="2026-11-17": continue
    def pct(n): return (c[-1]/c[-1-n]-1)*100
    res.append({**b,"c":c[-1],"chg":(c[-1]/c[-2]-1)*100,"p5":pct(5),"p20":pct(20),
                "amt":amt[-1]/1e8,"amt5":sum(amt[-5:])/5/1e8,"vol_ratio":amt[-1]/(sum(amt[-6:-1])/5)})

json.dump(res,open("_boards.json","w"),ensure_ascii=False)
res.sort(key=lambda r:-r["chg"])
print("\n昨日涨幅前15(行业t2优先):")
for r in [x for x in res if x["t"]==2][:15]:
    print(f"{r['code']} {r['name']:<10} 昨{r['chg']:+5.2f}% 5日{r['p5']:+6.2f}% 20日{r['p20']:+7.2f}% 额{r['amt']:.0f}亿 量比{r['vol_ratio']:.2f}")
print("\n概念昨日涨幅前10:")
for r in [x for x in res if x["t"]==3][:10]:
    print(f"{r['code']} {r['name']:<10} 昨{r['chg']:+5.2f}% 5日{r['p5']:+6.2f}% 额{r['amt']:.0f}亿 量比{r['vol_ratio']:.2f}")
