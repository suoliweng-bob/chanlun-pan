# -*- coding: utf-8 -*-
"""全市场历史回溯重算 T+1~T+4 胜率查表（服务端每日 23:30 定时跑）。

口径与 App / 电脑面板完全一致：
  日线中枢 = 6% zigzag 取最后 4 端点 3 段重叠；ZG=min(各段高)，ZD=max(各段低)
  结构档 A/B/C：向上笔 + 价>MA5 + 距失效>=3% → A；非向上且不站 MA5，或距失效<3% → C；其余 B
  加分 5 项：5日主力净额 0~1 亿、隔夜纳指>1%、量比>2.5、当日涨幅>6%、板块翻红
  胜率 = 同格子样本里 T+k 收盘价高于样本日收盘价的比例

用法：
  python3 market_table.py --limit 1500          # 取成交额/涨幅榜前 1500 只
  python3 market_table.py --pages 60            # 全市场（每页 100，最多 60 页）
  python3 market_table.py --limit 80 --out /tmp/t.json   # 小样验证
"""
import json, os, re, sys, time, math, argparse
from concurrent.futures import ThreadPoolExecutor

HERE = os.path.dirname(os.path.abspath(__file__))
UA = ("Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
REF_SINA = "https://finance.sina.com.cn/"
REF_EM = "https://quote.eastmoney.com/"


def get(u, ref=REF_SINA, to=10):
    import urllib.request
    h = {"User-Agent": UA, "Accept": "*/*", "Accept-Language": "zh-CN,zh;q=0.9"}
    if ref:
        h["Referer"] = ref
    return urllib.request.urlopen(urllib.request.Request(u, headers=h), timeout=to).read()


def universe(pages=15):
    out = []
    for p in range(1, pages + 1):
        try:
            t = get("https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php/"
                    "Market_Center.getHQNodeData?page=%d&num=100&sort=changepercent&asc=0&node=hs_a&symbol=&_s_r_a=page" % p,
                    REF_SINA).decode("utf-8", "ignore")
            arr = json.loads(t)
        except Exception:
            break
        for o in arr:
            c = str(o.get("code", ""))
            if len(c) == 6 and not c.startswith(("900", "200")):
                out.append((c, str(o.get("name", ""))))
        time.sleep(0.05)
    return out


def bars(code):
    """同花顺日线：[(yyyymmdd, open, high, low, close, volume)]"""
    try:
        t = get("https://d.10jqka.com.cn/v6/line/hs_%s/01/last.js" % code,
                "https://stockpage.10jqka.com.cn/").decode("utf-8", "ignore")
        m = re.search(r'"data":"([^"]+)"', t)
        if not m:
            return []
        out = []
        for r in m.group(1).split(";"):
            f = r.split(",")
            if len(f) < 6:
                continue
            try:
                out.append((f[0], float(f[1]), float(f[2]), float(f[3]), float(f[4]), float(f[5])))
            except Exception:
                continue
        return out
    except Exception:
        return []


def flow5(code):
    """新浪资金流：{yyyymmdd: 主力净额(元)}"""
    mkt = "sh" if code[0] in ("6", "9", "5") else "sz"
    try:
        t = get("https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php/"
                "MoneyFlow.ssl_qsfx_zjlrqs?page=1&num=40&sort=opendate&asc=0&daima=%s%s" % (mkt, code),
                REF_SINA).decode("utf-8", "ignore")
        arr = json.loads(t)
        out = {}
        for r in arr:
            d = str(r.get("opendate", "")).replace("-", "")
            try:
                out[d] = float(r.get("r0_net", 0))
            except Exception:
                continue
        return out
    except Exception:
        return {}


def board(code):
    """东财板块归属：返回板块名，失败返回 ''"""
    mkt = 1 if code[0] in ("6", "9", "5") else 0
    try:
        t = get("https://push2.eastmoney.com/api/qt/slist/get?spt=3&fltt=2&invt=2&fields=f14,f3&secid=%d.%s"
                "&pn=1&pz=40&po=1&np=1&ut=bd1d9ddb04089700cf9c27f6f7426281" % (mkt, code), REF_EM).decode("utf-8", "ignore")
        j = json.loads(t[t.index("{"):t.rindex("}") + 1])
        d = (j.get("data") or {}).get("diff") or []
        return d[0].get("f14", "") if d else ""
    except Exception:
        return ""


def nas_hist():
    """纳斯达克日线涨幅序列 {yyyymmdd: 涨幅%}"""
    try:
        t = get("https://web.ifzq.gtimg.cn/appstock/app/usfqkline/get?_var=kline_dayqfq&param=usIXIC,day,,,600,qfq",
                None).decode("utf-8", "ignore")
        j = json.loads(t[t.index("{"):])
        d = j["data"]["usIXIC"]
        arr = d.get("qfqday") or d.get("day") or []
        out, prev = {}, None
        for r in arr:
            dt = str(r[0]).replace("-", "")
            c = float(r[2])
            if prev:
                out[dt] = (c / prev - 1) * 100
            prev = c
        return out
    except Exception:
        return {}


def zig(h, l, pct):
    """6% 阈值 zigzag：返回端点 [(idx, price, 'H'/'L')]"""
    zs = []
    if not h:
        return zs
    trend = 0
    e = (0, h[0], "H")
    for i in range(1, len(h)):
        if trend >= 0:
            if h[i] > e[1]:
                e = (i, h[i], "H")
            elif l[i] < e[1] * (1 - pct):
                zs.append(e)
                trend = -1
                e = (i, l[i], "L")
        if trend <= 0:
            if l[i] < e[1]:
                e = (i, l[i], "L")
            elif h[i] > e[1] * (1 + pct):
                zs.append(e)
                trend = 1
                e = (i, h[i], "H")
    zs.append(e)
    return zs


def zgzd(zs):
    if len(zs) < 4:
        return 0, 0
    last = zs[-4:]
    segs = []
    for k in range(3):
        a, b = last[k], last[k + 1]
        segs.append((min(a[1], b[1]), max(a[1], b[1])))
    zd = max(s[0] for s in segs)
    zg = min(s[1] for s in segs)
    if zg <= zd:
        return 0, 0
    return zg, zd


def build(one):
    code, name = one
    b = bars(code)
    if len(b) < 80:
        return None
    fl = flow5(code)
    bd = board(code)
    return dict(code=code, name=name, bars=b, flow=fl, board=bd)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--limit", type=int, default=1500)
    ap.add_argument("--pages", type=int, default=15)
    ap.add_argument("--out", default=os.path.join(HERE, "winrate.json"))
    ap.add_argument("--log", default=os.path.join(HERE, "table.log"))
    ap.add_argument("--workers", type=int, default=6)
    a = ap.parse_args()

    t0 = time.time()
    log = open(a.log, "a")
    def say(s):
        msg = time.strftime("%Y-%m-%d %H:%M:%S") + " " + s
        print(msg)
        log.write(msg + "\n")
        log.flush()

    say("start limit=%d pages=%d" % (a.limit, a.pages))
    uni = universe(a.pages)[:a.limit]
    say("universe %d" % len(uni))
    nas = nas_hist()
    say("nas days %d" % len(nas))

    with ThreadPoolExecutor(max_workers=a.workers) as ex:
        packs = [p for p in ex.map(build, uni) if p]
    say("packs %d (%.1fs)" % (len(packs), time.time() - t0))

    # 每日每票涨幅，用于“板块翻红”（同板块其他票当日涨幅均值）
    rets = {}
    for p in packs:
        d = {}
        for k in range(1, len(p["bars"])):
            c, pc = p["bars"][k][4], p["bars"][k - 1][4]
            if pc > 0:
                d[p["bars"][k][0]] = c / pc * 100 - 100
        rets[p["code"]] = d
    board_day = {}
    for p in packs:
        if not p["board"]:
            continue
        for d, v in rets[p["code"]].items():
            board_day.setdefault((p["board"], d), []).append((p["code"], v))

    samples = []
    for p in packs:
        b = p["bars"]
        h = [x[2] for x in b]; l = [x[3] for x in b]; c = [x[4] for x in b]; vol = [x[5] for x in b]
        fl = p["flow"]; bd = p["board"]
        ret = rets[p["code"]]
        for i in range(70, len(b) - 4):
            zg, zd = zgzd(zig(h[:i + 1], l[:i + 1], 0.06))
            if zd <= 0:
                continue
            zs = zig(h[:i + 1], l[:i + 1], 0.06)
            dirup = zs[-2][2] == "L" if len(zs) >= 2 else False
            price = c[i]
            ma5 = sum(c[i - 4:i + 1]) / 5
            sup = [e[1] for e in zs if e[2] == "L" and e[1] < price]
            sup.sort(reverse=True)
            fail = sup[0] if sup else 0
            if fail <= 0:
                continue
            faild = (price / fail - 1) * 100
            if dirup and price > ma5 and faild >= 3:
                t1 = "A"
            elif (not dirup and not (price > ma5)) or faild < 3:
                t1 = "C"
            else:
                t1 = "B"
            # 5 日主力净额（亿）
            d0 = b[i][0]
            days = [x[0] for x in b[max(0, i - 4):i + 1]]
            f5 = sum(fl.get(x, 0) for x in days) / 1e8
            # 量比
            v5 = sum(vol[i - 5:i]) / 5
            vr = vol[i] / v5 if v5 > 0 else 0
            chg = ret.get(d0, 0)
            # 纳指：上一美股交易日涨幅
            prev_days = [x[0] for x in b[:i]]
            nprev = 0
            for dk in reversed(prev_days[-6:]):
                if dk in nas:
                    nprev = nas[dk]
                    break
            # 板块：同板块其他票当日涨幅均值
            ind = 0
            if bd:
                arr = board_day.get((bd, d0), [])
                others = [v for cc, v in arr if cc != p["code"]]
                ind = sum(others) / len(others) if others else 0
            bonus = (1 if 0 <= f5 <= 1 else 0) + (1 if nprev > 1 else 0) + (1 if vr > 2.5 else 0) \
                    + (1 if chg > 6 else 0) + (1 if ind > 0 else 0)
            bonus = min(bonus, 4)
            r = {}
            for k in (1, 2, 3, 4):
                r[k] = c[i + k] > price
            samples.append(dict(d=d0, c=p["code"], t=t1, b=bonus, r=r))

    def wr(sub):
        n = len(sub)
        if not n:
            return None
        return dict(n=n, **{str(k): round(sum(1 for x in sub if x["r"][k]) / n * 100, 1) for k in (1, 2, 3, 4)})

    cells, byb, byg = {}, {}, {}
    for g in ("A", "B", "C"):
        for bi in range(5):
            w = wr([x for x in samples if x["t"] == g and x["b"] == bi])
            if w:
                cells["%s|%d" % (g, bi)] = w
    for bi in range(5):
        w = wr([x for x in samples if x["b"] == bi])
        if w:
            byb[str(bi)] = w
    for g in ("A", "B", "C"):
        w = wr([x for x in samples if x["t"] == g])
        if w:
            byg[g] = w

    tab = dict(cells=cells, byb=byb, byg=byg, overall=wr(samples),
               meta=dict(sample=len(samples), stocks=len(packs),
                         date=time.strftime("%Y%m%d"), ts=time.strftime("%Y-%m-%d %H:%M:%S"),
                         version=time.strftime("%Y%m%d") + "-" + str(len(samples))))
    json.dump(tab, open(a.out, "w"), ensure_ascii=False, indent=1)
    say("done samples=%d stocks=%d out=%s (%.1fs)" % (len(samples), len(packs), a.out, time.time() - t0))
    # 变更摘要：各加分档胜率
    for bi in range(5):
        w = byb.get(str(bi))
        if w:
            say("bonus %d n=%d T+1 %.1f%% T+3 %.1f%%" % (bi, w["n"], w["1"], w["3"]))


if __name__ == "__main__":
    main()
