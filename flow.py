import json, requests
H = {"User-Agent": "Mozilla/5.0", "Referer": "https://quote.eastmoney.com/"}
S = requests.Session(); S.headers.update(H)
codes = ["301583", "300236", "301717", "300824", "002242", "300576", "000859", "301209",
         "301013", "000893", "002979", "300118", "300855"]
names = {"301583": "托伦斯", "300236": "上海新阳", "301717": "超纯应材", "300824": "北鼎股份",
         "002242": "九阳股份", "300576": "容大感光", "000859": "国风新材", "301209": "联合化学",
         "301013": "利和兴", "000893": "亚钾国际", "002979": "雷赛智能", "300118": "东方日升", "300855": "图南股份"}
for c in codes:
    sec = ("1." if c.startswith("6") else "0.") + c
    try:
        j = S.get("https://push2his.eastmoney.com/api/qt/stock/fflow/daykline/get?secid=%s&klt=101&lmt=6&fields1=f1,f2,f3,f7&fields2=f51,f52,f53,f54,f55,f56,f57,f58" % sec, timeout=12).json()
        ks = j["data"]["klines"]
        main = [round(float(k.split(",")[1]) / 1e8, 2) for k in ks]
        print(c, names[c], "近6日主力净流入(亿):", main)
    except Exception as e:
        print(c, "FFLOW_FAIL", e)

print()
q = S.get("https://qt.gtimg.cn/q=" + ",".join(("sz" + c if not c.startswith("6") else "sh" + c) for c in codes), timeout=10)
q.encoding = "gbk"
for line in q.text.strip().split("\n"):
    f = line.split("~")
    if len(f) > 45:
        print(f[2], f[1], "现", f[3], "昨收", f[4], "涨", f[32], "% 开", f[5], "量", f[36], "额万", f[37], "换手", f[38], "% 量比", f[49] if len(f) > 49 else "-", "高", f[33], "低", f[34])
