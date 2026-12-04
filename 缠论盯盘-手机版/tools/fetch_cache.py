# -*- coding: utf-8 -*-
"""预取多因子回溯所需数据（日线 / 资金流 / 行业 / 美股），落盘缓存，供 backtest_v2 使用。

说明：东财 push2his（资金流历史、板块 K 线）在本机全部拒连，因此：
  资金 → 新浪 MoneyFlow（num=40，返回 40 个交易日的净额/净占比）
  板块/可比股 → 用“同行业其他票的当日涨幅均值”自造（行业归属取东财 slist 第一板块）
  外围 → 腾讯美股日线（usIXIC 纳斯达克、usDJI 道指）
"""
import json, os, re, sys, time

sys.path.insert(0, ".")
import check_stock as C

HERE = os.path.dirname(os.path.abspath(__file__))
BARS = os.path.join(HERE, "_v2_bars.json")
FLOW = os.path.join(HERE, "_v2_flow.json")
IND = os.path.join(HERE, "_v2_ind.json")
US = os.path.join(HERE, "_v2_us.json")


def load(p, d=None):
    try:
        return json.load(open(p))
    except Exception:
        return d if d is not None else {}


def daily_ext(code):
    t = C.get("https://d.10jqka.com.cn/v6/line/hs_%s/01/last.js" % code,
              referer="https://stockpage.10jqka.com.cn/")
    m = re.search(r'"data":"([^"]+)"', t)
    if not m:
        return []
    out = []
    for r in m.group(1).split(";"):
        if not r:
            continue
        f = r.split(",")
        try:
            out.append([f[0], float(f[1]), float(f[2]), float(f[3]), float(f[4]),
                        float(f[7]), float(f[6]) / 1e8])
        except Exception:
            continue
    return out


def flow40(code):
    mk = ("sh" if code[0] in "69" else "sz") + code
    u = ("https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php/"
         "MoneyFlow.ssl_qsfx_zjlrqs?page=1&num=40&sort=opendate&asc=0&daima=%s" % mk)
    try:
        arr = json.loads(C.get(u, referer="https://finance.sina.com.cn/"))
    except Exception:
        return {}
    out = {}
    for a in arr:
        try:
            out[str(a["opendate"])[:10]] = [float(a["netamount"]) / 1e8, float(a["ratioamount"]) * 100]
        except Exception:
            continue
    return out


def us_index(code):
    u = ("https://web.ifzq.gtimg.cn/appstock/app/usfqkline/get?param=%s,day,,,150,qfq" % code)
    try:
        j = json.loads(C.get(u, referer="https://gu.qq.com/"))
        d = (j.get("data") or {}).get(code) or {}
        k = d.get("qfqday") or d.get("day") or []
    except Exception:
        return {}
    out, prev = {}, None
    for row in k:
        day, c = row[0], float(row[2])
        if prev:
            out[day] = (c / prev - 1) * 100
        prev = c
    return out


def main():
    codes = json.load(open(os.path.join(HERE, "_univ300.json")))
    bars = load(BARS)
    flow = load(FLOW)
    ind = load(IND)
    print("代码 %d，已有 bars %d / flow %d / ind %d" % (len(codes), len(bars), len(flow), len(ind)))

    for i, c in enumerate(codes):
        if c not in bars:
            try:
                b = daily_ext(c)
                if len(b) > 80:
                    bars[c] = b
            except Exception:
                pass
        if c not in flow:
            try:
                f = flow40(c)
                if f:
                    flow[c] = f
            except Exception:
                pass
        if c not in ind:
            try:
                nm = C.board(c)[0]
                if nm:
                    ind[c] = nm
            except Exception:
                pass
        if (i + 1) % 40 == 0:
            json.dump(bars, open(BARS, "w"))
            json.dump(flow, open(FLOW, "w"))
            json.dump(ind, open(IND, "w"))
            print("  %d/%d" % (i + 1, len(codes)))
            sys.stdout.flush()
        time.sleep(0.22)

    json.dump(bars, open(BARS, "w"))
    json.dump(flow, open(FLOW, "w"))
    json.dump(ind, open(IND, "w"))

    us = {"ixic": us_index("usIXIC"), "dji": us_index("usDJI")}
    json.dump(us, open(US, "w"))
    print("完成：bars %d / flow %d / ind %d / us %d 天" % (len(bars), len(flow), len(ind), len(us["ixic"])))


if __name__ == "__main__":
    main()
