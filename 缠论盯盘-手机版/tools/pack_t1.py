# -*- coding: utf-8 -*-
"""给指定票补算：5日主力净额 / 量比 / 隔夜纳指 / 板块 → 加分、可做度、建议窗口、历史胜率"""
import json, sys, urllib.request, ssl, re
import check_stock as C

UA = C.UA; CTX = C.CTX
def get(u, ref=None, gbk=False):
    return C.get(u, ref, gbk)

def flow5(code):
    mk = ("sh" if code[0] in "69" else "sz") + code
    u = ("https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php/"
         "MoneyFlow.ssl_qsfx_zjlrqs?page=1&num=6&sort=opendate&asc=0&daima=%s" % mk)
    try:
        arr = json.loads(get(u))
        return sum(float(a["netamount"]) for a in arr[:5]) / 1e8
    except Exception:
        return None

def bars_vol(code):
    t = get("https://d.10jqka.com.cn/v6/line/hs_%s/01/last.js" % code,
            ref="https://stockpage.10jqka.com.cn/")
    m = re.search(r'"data":"([^"]+)"', t)
    if not m:
        return []
    out = []
    for r in m.group(1).split(";"):
        if not r: continue
        f = r.split(",")
        out.append([f[0], float(f[1]), float(f[2]), float(f[3]), float(f[4]), float(f[5] or 0)])
    return out

def nas():
    try:
        o = json.loads(get("https://web.ifzq.gtimg.cn/appstock/app/usfqkline/get?param=usIXIC,day,,,3,qfq"))
        d = o["data"]["usIXIC"]["day"]
        return (float(d[-1][2]) / float(d[-2][2]) - 1) * 100
    except Exception:
        return 0.0

WR = json.load(open("winrate.json"))
def rate(g, b):
    bi = max(0, min(4, b))
    c = WR["cells"].get("%s|%d" % (g, bi))
    if c and c["n"] >= 200:
        return [c[str(h)] for h in (1, 2, 3, 4)]
    b2 = WR["byb"][str(bi)]
    return [b2[str(h)] for h in (1, 2, 3, 4)]

nq = nas()
print("隔夜纳指 %+.2f%%" % nq)
rows = []
for code in sys.argv[1:]:
    r = C.analyze(code)
    bv = bars_vol(code)
    volr = None
    if len(bv) >= 6:
        avg5 = sum(x[5] for x in bv[-6:-1]) / 5.0
        if avg5 > 0:
            volr = bv[-1][5] / avg5
    f5 = flow5(code)
    b = 0; det = []
    if f5 is not None and 0 <= f5 <= 1: b += 1; det.append("5日主力%.2f亿" % f5)
    if nq > 1: b += 1; det.append("纳指%+.1f%%" % nq)
    if volr and volr > 2.5: b += 1; det.append("量比%.1f" % volr)
    if r["chgp"] > 6: b += 1; det.append("涨幅%.1f%%" % r["chgp"])
    if r["bchg"] is not None and r["bchg"] > 0: b += 1; det.append("板块%+.1f%%" % r["bchg"])
    fail = r["fail"]
    fd = (r["price"] / fail - 1) * 100 if fail else None
    up = r["dir"] == "向上笔"; above = r["price"] > r["ma5"]
    g = "A" if (up and above and fd is not None and fd >= 3) else ("C" if ((not up and not above) or (fd is not None and fd < 3)) else "B")
    # 8.45.1：与手机端 Data.grade() 对齐——b>=2 都是 A、b=1 是 B、b=0 是 C「低分」，
    # 持有窗口统一按 T+1 标（真实窗口由格子表 bestHold 定，不再由加分档推）。
    # 原来这里 b=0 直接写 hold="不做"，手机端那几处「0分不做」就是被这个字符串带出来的。
    act = "A" if b >= 2 else ("B" if b == 1 else "C")
    hold = "T+1"
    wr = rate(g, b)
    rows.append(dict(code=code, name=r["name"], price=r["price"], chgp=r["chgp"], g=g, b=b, det=det,
                     f5=f5, volr=volr, fd=fd, act=act, hold=hold, wr=wr))
    print("\n%s %s  %.2f (%+.2f%%)  结构档 %s / 加分 %d → 可做 %s / %s" %
          (code, r["name"], r["price"], r["chgp"], g, b, act, hold))
    print("  加分项：%s" % ("、".join(det) if det else "全不满足"))
    print("  5日主力 %s ｜ 量比 %s ｜ 距失效 %s%%" % (
        ("%.2f亿" % f5) if f5 is not None else "--",
        ("%.1f" % volr) if volr else "--", ("%.1f" % fd) if fd is not None else "--"))
    print("  胜率 T+1 %.1f / T+2 %.1f / T+3 %.1f / T+4 %.1f" % tuple(wr))
