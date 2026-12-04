import json, requests, time
from concurrent.futures import ThreadPoolExecutor
H={"User-Agent":"Mozilla/5.0","Referer":"https://quote.eastmoney.com/"}
S=requests.Session(); S.headers.update(H)
S.mount("https://", requests.adapters.HTTPAdapter(pool_connections=20, pool_maxsize=20))

def jget(u):
    for _ in range(2):
        try: return S.get(u,timeout=12).json()
        except Exception: time.sleep(0.4)
    return None

BOARDS={"BK1329":"集成电路制造","BK1326":"半导体设备","BK1753":"光刻胶","BK1457":"厨房小家电","BK1239":"白色家电","BK1434":"钾肥","BK1328":"集成电路封测"}

def constituents(code):
    j=jget(f"https://push2.eastmoney.com/api/qt/clist/get?pn=1&pz=300&po=1&np=1&fltt=2&invt=2&fid=f3&fs=b:{code}&fields=f12,f14,f20,f21,f3")
    return (j or {}).get("data",{}).get("diff",[]) if j and j.get("data") else []

pool={}
for bc,bn in BOARDS.items():
    for x in constituents(bc):
        c=str(x["f12"])
        if c.startswith(("688","8","4","92","83","87")): continue
        if "ST" in x["f14"] or "退" in x["f14"]: continue
        lt=(x.get("f21") or 0)/1e8; tot=(x.get("f20") or 0)/1e8
        if lt<25 or lt>250: continue
        pool.setdefault(c,{"name":x["f14"],"lt":lt,"tot":tot,"boards":[]})["boards"].append(bn)

print("池",len(pool))

def metrics(c):
    sec = ("1." if c.startswith("6") else "0.")+c
    j=jget(f"https://push2his.eastmoney.com/api/qt/stock/kline/get?secid={sec}&klt=101&fqt=1&beg=20260801&end=20261118&fields1=f1,f2,f3&fields2=f51,f52,f53,f54,f55,f56,f57,f58")
    ks=(j or {}).get("data",{}).get("klines",[])
    rows=[k.split(",") for k in ks]
    if len(rows)<40 or rows[-1][0]!="2026-11-17": return None
    o=[float(r[1]) for r in rows]; cl=[float(r[2]) for r in rows]; hi=[float(r[3]) for r in rows]; lo=[float(r[4]) for r in rows]
    amt=[float(r[6]) for r in rows]; vol=[float(r[5]) for r in rows]
    prev=cl[-2]
    chg=(cl[-1]/prev-1)*100
    p5=(cl[-1]/cl[-6]-1)*100; p15=(cl[-1]/cl[-16]-1)*100; p20=(cl[-1]/cl[-21]-1)*100
    hh=max(hi[-40:]); ll=min(lo[-40:]); pos=(cl[-1]-ll)/(hh-ll)*100 if hh>ll else 50
    ma=lambda n: sum(cl[-n:])/n
    ma5,ma10,ma20,ma60=ma(5),ma(10),ma(20),ma(min(60,len(cl)))
    amt5_before=sum(amt[-6:-1])/5
    vr=amt[-1]/amt5_before if amt5_before else 0
    return {"code":c,"name":pool[c]["name"],"close":cl[-1],"chg":chg,"p5":p5,"p15":p15,"p20":p20,
            "pos":pos,"ma5":ma5,"ma10":ma10,"ma20":ma20,"ma60":ma60,"amt":amt[-1]/1e8,
            "vr":vr,"lt":pool[c]["lt"],"boards":pool[c]["boards"],
            "limit_up": chg>=9.7,"hi40":hh,"low40":ll}

with ThreadPoolExecutor(max_workers=10) as ex:
    res=[r for r in ex.map(metrics,list(pool)) if r]
json.dump(res,open("_cand_metrics.json","w"),ensure_ascii=False)
print("算完",len(res))

# 硬过滤
def keep(r):
    if r["limit_up"]: return False              # 不追涨停
    if not (2.0<=r["chg"]<=9.5): return False   # 强势但未板
    if r["amt"]<5: return False                 # 流动性
    if not (1.0<=r["vr"]<=2.6): return False    # 温和放量，排除暴量/缩量
    if r["pos"]>88: return False                # 不追区间高位
    if r["p5"]>22: return False                 # 近5日过热
    if r["close"]<r["ma20"]: return False       # 站上20日线
    return True

sel=[r for r in res if keep(r)]
sel.sort(key=lambda r:-(r["p5"]-(-2.16)) + 0)  # 相对强度粗排
sel.sort(key=lambda r:-((r["p5"])*1.0 + r["p20"]*0.4))
print("\n通过硬过滤:",len(sel))
for r in sel[:15]:
    print(f"{r['code']} {r['name']:<6} 收{r['close']:.2f} 昨{r['chg']:+5.2f}% 5日{r['p5']:+6.2f}% 15日{r['p15']:+6.2f}% 20日{r['p20']:+7.2f}% 区间位{r['pos']:.0f}% 额{r['amt']:.1f}亿 量能{r['vr']:.2f} 流通{r['lt']:.0f}亿 {','.join(r['boards'])}")
