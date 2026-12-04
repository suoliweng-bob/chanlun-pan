# -*- coding: utf-8 -*-
"""单票 / 整池口径核对：与电脑面板（stock-panel）和手机版 APK 完全同一套算法。

用法：
    python3 check_stock.py 301013                 # 单只
    python3 check_stock.py 301013 301095 600406   # 多只
    python3 check_stock.py --pool                 # 整个自选池（读 watchlist.json，没有就用内置 10 只）
    python3 check_stock.py --pool --md out.md     # 整池并写成 markdown

口径（三端统一，不要另写一套）：
    日线中枢   6% 阈值 zigzag，取最后 4 个端点组成 3 段求重叠
               ZD = 各段低点里最高，ZG = 各段高点里最低；ZG <= ZD 记“笔延伸”
    支撑/压力  支撑 = 现价下方底点，降序取 2；压力 = 现价上方顶点，升序取 3
    加         站上 ZG（中枢上沿）才算加
    减         收盘失守 MA20 → 减半
    清         有效跌破 ZD → 清
    目标       ZG + (ZG - ZD)（中枢高度一倍的量度目标，不是上方压力位）
    短线失效   30 分 ZD；30 分中枢未成形时兜底用日线支撑第一档
    30 分      3% 阈值 + 至少隔 3 根的 zigzag，同样取最后 4 端点；MA20(30m) 只是强弱线
"""
import json, os, re, ssl, sys, urllib.request

UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36"
CTX = ssl._create_unverified_context()

POOL_DEFAULT = ["300118", "301095", "301013", "000893", "002979",
                "600406", "300855", "300047", "300613", "000796"]
HERE = os.path.dirname(os.path.abspath(__file__))


def get(url, referer=None, gbk=False, timeout=8):
    req = urllib.request.Request(url, headers={
        "User-Agent": UA, "Accept": "*/*", "Accept-Language": "zh-CN,zh;q=0.9",
        **({"Referer": referer} if referer else {})})
    raw = urllib.request.urlopen(req, timeout=timeout, context=CTX).read()
    return raw.decode("gbk" if gbk else "utf-8", "ignore")


def num(v, default=0.0):
    if v is None:
        return default
    if isinstance(v, (int, float)):
        return float(v)
    s = str(v).strip().replace(",", "")
    if not s or s in ("-", "--"):
        return default
    try:
        if s.endswith("万亿"):
            return float(s[:-2]) * 1e12
        if s.endswith("亿"):
            return float(s[:-1]) * 1e8
        if s.endswith("万"):
            return float(s[:-1]) * 1e4
        if s.endswith("%"):
            return float(s[:-1])
        return float(s)
    except Exception:
        return default


def quote(code):
    q = ("sh" if code[0] in "69" else "sz") + code
    t = get("https://qt.gtimg.cn/q=" + q, gbk=True)
    f = t.split("~")
    return dict(name=f[1], price=float(f[3] or 0), prev=float(f[4] or 0), high=float(f[33] or 0),
                low=float(f[34] or 0), amt=float(f[37] or 0) / 1e4, turn=float(f[38] or 0), t=f[30])


def daily(code):
    t = get("https://d.10jqka.com.cn/v6/line/hs_%s/01/last.js" % code,
            referer="https://stockpage.10jqka.com.cn/")
    m = re.search(r'"data":"([^"]+)"', t)
    if not m:
        return []
    rows = []
    for r in m.group(1).split(";"):
        if not r:
            continue
        f = r.split(",")
        rows.append(dict(d=f[0], o=float(f[1]), h=float(f[2]), l=float(f[3]), c=float(f[4])))
    return rows


def zigzag(rows, pct=0.06):
    if len(rows) < 10:
        return []
    out, mode, hi, lo = [], 0, 0, 0
    for i, r in enumerate(rows):
        if mode >= 0:
            if r["h"] >= rows[hi]["h"]:
                hi = i
            if rows[hi]["h"] > 0 and (rows[hi]["h"] - r["l"]) / rows[hi]["h"] >= pct:
                out.append((hi, 1, rows[hi]["h"]))
                mode, lo = -1, i
            else:
                mode = 1
        if mode < 0:
            if r["l"] <= rows[lo]["l"]:
                lo = i
            if rows[lo]["l"] > 0 and (r["h"] - rows[lo]["l"]) / rows[lo]["l"] >= pct:
                out.append((lo, 0, rows[lo]["l"]))
                mode, hi = 1, i
    if mode > 0 and out and out[-1][1] == 0:
        out.append((len(rows) - 1, 1, rows[-1]["h"]))
    elif mode < 0 and out and out[-1][1] == 1:
        out.append((len(rows) - 1, 0, rows[-1]["l"]))
    return out


def zigzag_g(rows, pct=0.03, gap=3):
    out, n = [], len(rows)
    if n < 10:
        return out
    mode, hi, lo, last = 0, 0, 0, -999
    for i, r in enumerate(rows):
        if mode >= 0:
            if r["h"] >= rows[hi]["h"]:
                hi = i
            if rows[hi]["h"] > 0 and (rows[hi]["h"] - r["l"]) / rows[hi]["h"] >= pct and i - last >= gap:
                out.append((hi, 1, rows[hi]["h"]))
                mode, lo, last = -1, i, i
            else:
                mode = 1
        if mode < 0:
            if r["l"] <= rows[lo]["l"]:
                lo = i
            if rows[lo]["l"] > 0 and (r["h"] - rows[lo]["l"]) / rows[lo]["l"] >= pct and i - last >= gap:
                out.append((lo, 0, rows[lo]["l"]))
                mode, hi, last = 1, i, i
    if mode > 0 and out and out[-1][1] == 0:
        out.append((n - 1, 1, rows[-1]["h"]))
    elif mode < 0 and out and out[-1][1] == 1:
        out.append((n - 1, 0, rows[-1]["l"]))
    return out


def zone(pts):
    if len(pts) < 4:
        return None, None
    l4 = pts[-4:]
    segs = [(min(l4[i][2], l4[i + 1][2]), max(l4[i][2], l4[i + 1][2])) for i in range(3)]
    return min(s[1] for s in segs), max(s[0] for s in segs)


def macd(cl, n1=12, n2=26, n9=9):
    def ema(x, n):
        k = 2 / (n + 1)
        out = [x[0]]
        for v in x[1:]:
            out.append(v * k + out[-1] * (1 - k))
        return out
    dif = [a - b for a, b in zip(ema(cl, n1), ema(cl, n2))]
    dea = ema(dif, n9)
    return dif, [2 * (a - b) for a, b in zip(dif, dea)]


def k30(code):
    mk = ("sh" if code[0] in "69" else "sz") + code
    t = get("https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData"
            "?symbol=%s&scale=30&ma=no&datalen=100" % mk, referer="https://finance.sina.com.cn/")
    arr = json.loads(t)
    return [dict(d=a["day"], o=float(a["open"]), h=float(a["high"]),
                 l=float(a["low"]), c=float(a["close"])) for a in arr]


def board(code):
    """东财板块：返回第一个板块（行业）名称/涨跌/主力净额(亿)"""
    secid = ("1." if code[0] in "69" else "0.") + code
    u = ("https://push2.eastmoney.com/api/qt/slist/get?spt=3&fltt=2&invt=2&fields=f14,f3,f62"
         "&secid=%s&pn=1&pz=10&po=1&np=1&ut=bd1d9ddb04089700cf9c27f6f7426281" % secid)
    try:
        j = json.loads(get(u, referer="https://quote.eastmoney.com/"))
        d = (j.get("data") or {}).get("diff") or []
        if d:
            return d[0].get("f14"), num(d[0].get("f3")), num(d[0].get("f62")) / 1e8
    except Exception:
        return None, None, None
    return None, None, None


def flow(code):
    """新浪个股资金：主力净额(亿) / 净占比(%) / 数据日期"""
    mk = ("sh" if code[0] in "69" else "sz") + code
    u = ("https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php/"
         "MoneyFlow.ssl_qsfx_zjlrqs?page=1&num=1&sort=opendate&asc=0&daima=%s" % mk)
    try:
        arr = json.loads(get(u))
        a = arr[0]
        return float(a["netamount"]) / 1e8, float(a["ratioamount"]) * 100, a["opendate"]
    except Exception:
        return None, None, None


def _tgt(res, zg, zd, price):
    base = max(zg, price) if zg else price
    for v in (res or []):
        if v > base + 0.001:
            return v
    return (zg + (zg - zd)) if (zg and zd) else None


def analyze(code):
    q = quote(code)
    bars = daily(code)
    today = q["t"][:8]
    tfmt = "%s-%s-%s" % (today[:4], today[4:6], today[6:8])
    if bars and bars[-1]["d"] != tfmt:
        bars.append(dict(d=tfmt, o=q["price"], h=q["high"], l=q["low"], c=q["price"]))
    cl = [b["c"] for b in bars]
    ma5 = sum(cl[-5:]) / min(5, len(cl))
    ma10 = sum(cl[-10:]) / min(10, len(cl))
    ma20 = sum(cl[-20:]) / min(20, len(cl))
    pts = zigzag(bars)
    zg, zd = zone(pts)
    extend = zg is not None and zg <= zd
    direction = "向下笔" if (pts and pts[-1][1] == 1) else ("向上笔" if pts else "笔未成形")
    _, hist = macd(cl)
    price = q["price"]
    low20 = min(b["l"] for b in bars[-20:])
    hist_rise = hist[-1] > hist[-2]
    oversold = (price / low20 - 1) < 0.12 if low20 else False
    # 9.4.1：与 App Data.calcKline 同一口径——三买要回抽不进中枢，二买要底部抬高，
    # 不够条件的只给描述名（中枢上方/回升/超跌反弹），不再冒用缠论买点名
    lows = [v for i, t, v in pts if t == 0 and v > 0]
    low_last = lows[-1] if lows else 0
    low_prev = lows[-2] if len(lows) > 1 else 0
    pb_in = bool(zg and low_last and low_last <= zg * 1.02 and low_last >= zd * 0.995)
    low_rise = low_prev > 0 and low_last > low_prev * 1.005
    if zg and price > zg and price > ma20 and hist[-1] > 0 and pb_in:
        buy = "三买"
    elif zg and price > zg and price > ma20 and hist[-1] > 0:
        buy = "中枢上方"
    elif direction == "向下笔" and hist_rise and price > cl[-3] and oversold:
        buy = "超跌反弹"
    elif direction == "向上笔" and hist_rise and price > ma20 and low_rise:
        buy = "二买"
    elif direction == "向上笔" and hist_rise and price > ma20:
        buy = "回升"
    elif not hist_rise and price < cl[-2]:
        buy = "背驰预警"
    else:
        buy = "无"
    sup = sorted({round(v, 2) for i, t, v in pts if t == 0 and v < price}, reverse=True)[:2]
    res = sorted({round(v, 2) for i, t, v in pts if t == 1 and v > price})[:3]
    bars30 = k30(code)
    ma30 = sum(b["c"] for b in bars30[-20:]) / 20 if len(bars30) >= 20 else None
    zg30, zd30 = zone(zigzag_g(bars30))
    if zg30 is not None and zg30 <= zd30:
        zg30, zd30 = None, None
    fail = round(zd30, 2) if zd30 else (sup[0] if sup else None)
    bname, bchg, bflow = board(code)
    fmain, fratio, fdate = flow(code)
    return dict(code=code, name=q["name"], price=price, chgp=(price / q["prev"] - 1) * 100,
                turn=q["turn"], amt=q["amt"], ma5=ma5, ma10=ma10, ma20=ma20,
                dir=direction, zg=zg, zd=zd, extend=extend, buy=buy,
                support=sup, resist=res, add=zg, cut=ma5, out=zd,
                target=_tgt(res, zg, zd, q["price"]), fail=fail,
                zg30=zg30, zd30=zd30, ma30=ma30,
                bname=bname, bchg=bchg, bflow=bflow,
                fmain=fmain, fratio=fratio, fdate=fdate, day=tfmt)


def line_txt(r):
    zs = "--" if r["zg"] is None else "ZG %.2f / ZD %.2f%s" % (r["zg"], r["zd"], " 笔延伸" if r["extend"] else "")
    print("=" * 76)
    print("%s %s   现价 %.2f  %+.2f%%   换手 %.2f%%   成交 %.2f亿" %
          (r["code"], r["name"], r["price"], r["chgp"], r["turn"], r["amt"]))
    print("日线  %s ｜ %s ｜ 买点 %s ｜ MA5 %.2f / MA10 %.2f / MA20 %.2f" %
          (r["dir"], zs, r["buy"], r["ma5"], r["ma10"], r["ma20"]))
    print("点位  支撑 %s ｜ 压力 %s" % ("/".join("%.2f" % v for v in r["support"]) or "--",
                                    "/".join("%.2f" % v for v in r["resist"]) or "--"))
    print("操作  加 %s ｜ 减 %.2f ｜ 清 %s ｜ 目标 %s" % (
        "%.2f" % r["add"] if r["add"] else "--", r["cut"],
        "%.2f" % r["out"] if r["out"] else "--",
        "%.2f" % r["target"] if r["target"] else "--"))
    t30 = "30分  " + ("中枢 ZG %.2f / ZD %.2f" % (r["zg30"], r["zd30"]) if r["zg30"] else "中枢未成形")
    if r["ma30"]:
        t30 += " ｜ MA20(30m) %.2f（价在%s）" % (r["ma30"], "上" if r["price"] > r["ma30"] else "下")
    print(t30)
    if r["fail"]:
        if r["fail"] >= r["price"]:
            print("短线失效 %.2f（已跌破，失效位在现价上方 %+.2f%%）" % (r["fail"], (r["fail"] / r["price"] - 1) * 100))
        else:
            print("短线失效 %.2f（距现价 %+.2f%%）" % (r["fail"], (r["fail"] / r["price"] - 1) * 100))
    if r["bname"]:
        print("板块  %s %+.2f%%" % (r["bname"], r["bchg"]) + (" ｜ 板块主力 %+.2f亿" % r["bflow"] if r["bflow"] is not None else ""))
    if r["fmain"] is not None:
        print("资金  主力 %+.2f亿（占成交 %+.1f%%）%s" % (r["fmain"], r["fratio"], r["fdate"] or ""))


def md_block(r):
    zs = "--" if r["zg"] is None else "ZG %.2f / ZD %.2f%s" % (r["zg"], r["zd"], " 笔延伸" if r["extend"] else "")
    out = []
    out.append("### %s %s　%.2f　%+.2f%%" % (r["code"], r["name"], r["price"], r["chgp"]))
    out.append("")
    out.append("- 日线：%s，%s，买点 %s；MA5 %.2f / MA10 %.2f / MA20 %.2f" %
               (r["dir"], zs, r["buy"], r["ma5"], r["ma10"], r["ma20"]))
    out.append("- 点位：支撑 %s ｜ 压力 %s" % ("/".join("%.2f" % v for v in r["support"]) or "--",
                                          "/".join("%.2f" % v for v in r["resist"]) or "--"))
    out.append("- 操作：加 %s ｜ 减 %.2f（MA5）｜ 清 %s ｜ 目标 %s" % (
        "%.2f" % r["add"] if r["add"] else "--", r["cut"],
        "%.2f" % r["out"] if r["out"] else "--",
        "%.2f" % r["target"] if r["target"] else "--"))
    t30 = "3 0分".replace(" ", "")
    t30 = "%s：%s" % (t30, ("中枢 ZG %.2f / ZD %.2f" % (r["zg30"], r["zd30"])) if r["zg30"] else "中枢未成形")
    if r["ma30"]:
        t30 += "，MA20(30m) %.2f（价在%s）" % (r["ma30"], "上" if r["price"] > r["ma30"] else "下")
    if r["fail"]:
        if r["fail"] >= r["price"]:
            t30 += "；**短线失效 %.2f（已跌破，失效位在现价上方 %+.2f%%）**" % (r["fail"], (r["fail"] / r["price"] - 1) * 100)
        else:
            t30 += "；**短线失效 %.2f（距 %+.2f%%）**" % (r["fail"], (r["fail"] / r["price"] - 1) * 100)
    out.append("- " + t30)
    extra = []
    if r["bname"]:
        extra.append("板块 %s %+.2f%%" % (r["bname"], r["bchg"]))
    if r["bflow"] is not None:
        extra.append("板块主力 %+.2f亿" % r["bflow"])
    if r["fmain"] is not None:
        extra.append("个股主力 %+.2f亿（%+.1f%%）" % (r["fmain"], r["fratio"]))
    if extra:
        out.append("- " + " ｜ ".join(extra))
    out.append("")
    return "\n".join(out)


def pool_codes():
    for p in (os.path.join(HERE, "watchlist.json"),
              os.path.join(HERE, "..", "watchlist.json")):
        try:
            j = json.load(open(p, encoding="utf-8"))
            codes = [s["code"] for s in j.get("stocks", [])]
            if codes:
                return codes
        except Exception:
            continue
    return POOL_DEFAULT


if __name__ == "__main__":
    args = sys.argv[1:]
    md_out = None
    if "--md" in args:
        i = args.index("--md")
        if i + 1 < len(args):
            md_out = args[i + 1]
            args = args[:i] + args[i + 2:]
    use_pool = "--pool" in args
    if use_pool:
        args = [a for a in args if a != "--pool"]
    codes = pool_codes() if use_pool else (args or ["301013"])
    results = []
    for c in codes:
        try:
            results.append(analyze(c))
        except Exception as e:
            print("%s 取数失败：%s %s" % (c, e.__class__.__name__, e))
    if md_out:
        head = "# 自选池统一口径（%s）\n\n" % results[0].get("day", "") if results else "# 自选池统一口径\n\n"
        head += "口径：日线 6% zigzag 取最后 4 端点 3 段重叠；加=ZG，减=MA5，清=ZD，目标=上方第一压力，短线失效=30分 ZD（未成形兜底日线支撑一档）。\n\n"
        rs2 = sorted([r for r in results if r.get("fail")],
                     key=lambda r: (r["fail"] / r["price"] - 1), reverse=True)
        head += "## 先看危险度（按离短线失效的距离排，已跌破的在最前）\n\n"
        for r in rs2:
            d = (r["fail"] / r["price"] - 1) * 100
            tag = "**已跌破 %.2f**（现价 %.2f，失效位在上方 %.2f%%）" % (r["fail"], r["price"], d) \
                if r["fail"] >= r["price"] else "距 %.2f%%（%.2f）" % (-d, r["fail"])
            head += "- %s %s：%s\n" % (r["code"], r["name"], tag)
        head += "\n"
        body = "\n".join(md_block(r) for r in results)
        open(md_out, "w", encoding="utf-8").write(head + body)
        print("写入 %s（%d 只）" % (md_out, len(results)))
    else:
        for r in results:
            line_txt(r)
