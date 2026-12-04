import json, requests, sys, time

H = {"User-Agent": "Mozilla/5.0", "Referer": "https://quote.eastmoney.com/"}
S = requests.Session(); S.headers.update(H)
OUT = {}

def get(url, **kw):
    for i in range(3):
        try:
            r = S.get(url, timeout=12, **kw)
            return r.json()
        except Exception as e:
            time.sleep(0.6)
    return None

# 1. 指数K线
IDX = [("上证指数","1.000001"),("深证成指","0.399001"),("创业板指","0.399006"),("沪深300","1.000300"),("中证2000","1.000852")]
idx = {}
for name, secid in IDX:
    j = get(f"https://push2his.eastmoney.com/api/qt/stock/kline/get?secid={secid}&klt=101&fqt=1&beg=20260901&end=20261118&fields1=f1,f2,f3&fields2=f51,f52,f53,f54,f55,f56,f57,f58")
    ks = (j or {}).get("data",{}).get("klines",[])
    idx[name] = ks
OUT["idx"] = idx

# 2. 池
def pool(kind, size=400):
    u = f"https://push2ex.eastmoney.com/getTopic{kind}?ut=7eea3edcaed734bea9cbfc24409ed989&dpt=wz.ztzt&Pageindex=0&pagesize={size}&sort=zdp%3Adesc&date=20261117"
    j = get(u)
    return (j or {}).get("data",{}) or {}

zt = pool("ZTPool", 400)
dt = pool("DTPool", 400)
qs = pool("QSPool", 400)
OUT["zt"] = zt.get("pool", [])
OUT["zt_tc"] = zt.get("tc")
OUT["dt"] = dt.get("pool", [])
OUT["dt_tc"] = dt.get("tc")
OUT["qs"] = qs.get("pool", [])
OUT["qs_tc"] = qs.get("tc")

json.dump(OUT, open("_raw_mkt.json","w"), ensure_ascii=False)
print("idx dates:", len(idx["上证指数"]), " last:", idx["上证指数"][-1] if idx["上证指数"] else None)
print("zt", OUT["zt_tc"], len(OUT["zt"]), "| dt", OUT["dt_tc"], len(OUT["dt"]), "| qs", OUT["qs_tc"], len(OUT["qs"]))
