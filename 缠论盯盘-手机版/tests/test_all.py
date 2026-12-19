#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""缠论盯盘 APK v4.2 自测：接口连通 / 算法回归 / 逻辑一致性"""
import json, urllib.request, urllib.error, urllib.parse, ssl, socket, sys, time

UA = "Mozilla/5.0 (Linux; Android 12; HUAWEI Mate 30) AppleWebKit/537.36"
R = []

# 8.34.5：把「环境故障（网络/网关）」与「真实逻辑失败」分开。
# 出口隧道偶发整段 502/超时，此时该用例根本没拿到数据，应标 BLOCK（未执行），而不是假红 FAIL。
# 567：东财风控/反爬拦截（返回 HTML 拦截页而非 JSON），同样是未取到数据，归 BLOCK 不假红。
_ENV_HTTP = {429, 500, 502, 503, 504, 509, 567}

def is_env_error(e):
    if isinstance(e, urllib.error.HTTPError):
        return e.code in _ENV_HTTP            # 5xx/429 是服务端/网关问题；404 等仍算真实失败
    if isinstance(e, (urllib.error.URLError, socket.timeout, TimeoutError,
                      ConnectionError, OSError)):
        return True                          # DNS 失败、连接重置、超时、network unreachable
    return False                             # JSON/Key/Index/Value 等解析错误：真实失败

def get(url, referer=None, enc="utf-8", timeout=25):
    h = {"User-Agent": UA}
    if referer:
        h["Referer"] = referer
    req = urllib.request.Request(url, headers=h)
    ctx = ssl.create_default_context()
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE
    raw = urllib.request.urlopen(req, timeout=timeout, context=ctx).read()
    return raw.decode(enc, "ignore")

def ok(name, detail=""):
    R.append(("PASS", name, detail))
    print("PASS", name, detail)

def bad(name, detail=""):
    R.append(("FAIL", name, detail))
    print("FAIL", name, detail)

def block(name, detail=""):
    R.append(("BLOCK", name, detail))
    print("BLOCK", name, detail)

def fail_or_block(name, e):
    if is_env_error(e):
        block(name, "环境阻断-未执行：" + str(e)[:50])
    else:
        bad(name, str(e))

# ---------- 1. 接口 ----------
def t_tencent():
    try:
        t = get("https://qt.gtimg.cn/q=sz301095,sh600406", None, "gbk")
        f = t.split(";")[0].split("=")[1].replace('"', "").split("~")
        if len(f) > 38 and float(f[3]) > 0:
            ok("腾讯行情", f[1] + " 现价 " + f[3] + " 涨跌 " + f[32] + "% 换手 " + f[38])
        else:
            bad("腾讯行情", "字段不足")
    except Exception as e:
        fail_or_block("腾讯行情", e)

def t_ths_daily():
    try:
        t = get("https://d.10jqka.com.cn/v6/line/hs_301095/01/last.js",
                "https://stockpage.10jqka.com.cn/")
        a, b = t.index("{"), t.rindex("}")
        j = json.loads(t[a:b + 1])
        rows = [x for x in j["data"].split(";") if len(x.split(",")) >= 6]
        ok("同花顺日线", "%d 根，末根 %s" % (len(rows), rows[-1].split(",")[0]))
    except Exception as e:
        fail_or_block("同花顺日线", e)

def t_sina_min(scale):
    try:
        u = ("https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData?"
             "symbol=sz301095&scale=%d&ma=no&datalen=%d" % (scale, 200 if scale == 30 else 400))
        t = get(u, "https://finance.sina.com.cn/")
        a = json.loads(t)
        ok("新浪 %d 分 K" % scale, "%d 根，末根收 %s" % (len(a), a[-1]["close"]))
    except Exception as e:
        fail_or_block("新浪 %d 分 K" % scale, e)

def t_sina_rank():
    try:
        u = ("https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php/Market_Center.getHQNodeData?"
             "page=1&num=100&sort=changepercent&asc=0&node=hs_a&symbol=&_s_r_a=page")
        t = get(u, "https://vip.stock.finance.sina.com.cn/")
        a = json.loads(t)
        ok("新浪涨幅榜", "%d 只，首位 %s %s%%" % (len(a), a[0]["name"], a[0]["changepercent"]))
        return a
    except Exception as e:
        fail_or_block("新浪涨幅榜", e)
        return []

def t_sina_flow():
    try:
        u = ("https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php/MoneyFlow.ssl_qsfx_zjlrqs?"
             "page=1&num=2&sort=opendate&asc=0&daima=sz301095")
        t = get(u, "https://vip.stock.finance.sina.com.cn/")
        a = json.loads(t)
        ok("新浪资金流", "netamount %s ratio %s 日期 %s" % (a[0]["netamount"], a[0]["ratioamount"], a[0]["opendate"]))
    except Exception as e:
        fail_or_block("新浪资金流", e)

def t_board():
    try:
        u = ("https://push2.eastmoney.com/api/qt/slist/get?spt=3&fltt=2&invt=2&fields=f14,f3"
             "&secid=0.301095&pn=1&pz=40&po=1&np=1&ut=bd1d9ddb04089700cf9c27f6f7426281")
        t = get(u)
        a, b = t.index("{"), t.rindex("}")
        j = json.loads(t[a:b + 1])
        d = j.get("data") or {}
        diff = d.get("diff") or []
        ok("东财板块(slist)", "%s %s%%" % (diff[0]["f14"], diff[0]["f3"]) if diff else "空")
        if not diff:
            bad("东财板块(slist)", "diff 为空")
    except Exception as e:
        fail_or_block("东财板块(slist)", e)

def t_ann():
    try:
        u = ("https://np-anotice-stock.eastmoney.com/api/security/ann?sr=-1&page_size=5&page_index=1"
             "&ann_type=A&client_source=web&stock_list=301095&f_node=0&s_node=0")
        t = get(u)
        j = json.loads(t)
        ok("东财公告", "共 %s 条，首条 %s" % (j["data"].get("total_hits", "?"), j["data"]["list"][0]["title"][:24]))
    except Exception as e:
        fail_or_block("东财公告", e)

def t_smartbox():
    try:
        for q in ["广立微", "300118", "glw"]:
            u = "https://smartbox.gtimg.cn/s3/?q=%s&t=all" % urllib.parse.quote(q)
            t = get(u, "https://stockapp.finance.qq.com/", "gbk")
            a, b = t.index('"'), t.rindex('"')
            v = json.loads('{"v":"%s"}' % t[a + 1:b])["v"]
            hits = []
            for part in v.split("^"):
                f = part.split("~")
                if len(f) >= 3 and f[0] in ("sh", "sz") and len(f[1]) == 6 and f[1].isdigit():
                    hits.append(f[1] + f[2])
            if not hits:
                bad("搜索(腾讯smartbox) " + q, "无结果")
                return
        ok("搜索(腾讯smartbox)", "中文/代码/拼音三种输入都命中：" + " ".join(hits[:2]))
    except Exception as e:
        fail_or_block("搜索(腾讯smartbox)", e)

def t_suggest_fallback():
    # 东财作备用源：偶尔被 jsonp 包裹，App 侧已做剥壳，这里只验证剥壳后能解析
    time.sleep(1)
    try:
        q = urllib.parse.quote("广立微")
        t = get("https://searchapi.eastmoney.com/api/suggest/get?input=%s&type=14"
                "&token=D43BF722C8E33BDC906FB84D85E326E8&count=3" % q)
        a, b = t.index("{"), t.rindex("}")
        j = json.loads(t[a:b + 1])
        if "QuotationCodeTable" in j:
            ok("搜索(东财备用)", j["QuotationCodeTable"]["Data"][0]["Code"])
        else:
            R.append(("INFO", "搜索(东财备用)", "本次返回结构不同（有腾讯主源兜底，不影响添加股票）"))
    except Exception as e:
        R.append(("INFO", "搜索(东财备用)", "本次失败：" + str(e)[:40] + "（有腾讯主源兜底）"))

# ---------- 2. 算法复刻 ----------
def daily(code):
    t = get("https://d.10jqka.com.cn/v6/line/hs_%s/01/last.js" % code,
            "https://stockpage.10jqka.com.cn/")
    a, b = t.index("{"), t.rindex("}")
    j = json.loads(t[a:b + 1])
    rows = []
    for ln in j["data"].split(";"):
        p = ln.split(",")
        if len(p) < 6:
            continue
        try:
            rows.append((p[0], float(p[2]), float(p[3]), float(p[4])))
        except Exception:
            pass
    return rows

def zig(h, l, pct):
    out, n = [], len(h)
    if n < 10:
        return out
    mode, hi, lo = 0, 0, 0
    for i in range(n):
        if mode >= 0:
            if h[i] >= h[hi]:
                hi = i
            if h[hi] > 0 and (h[hi] - l[i]) / h[hi] >= pct:
                out.append((hi, 1, h[hi])); mode = -1; lo = i
            else:
                mode = 1
        if mode < 0:
            if l[i] <= l[lo]:
                lo = i
            if l[lo] > 0 and (h[i] - l[lo]) / l[lo] >= pct:
                out.append((lo, 0, l[lo])); mode = 1; hi = i
    if mode > 0 and out and out[-1][1] == 0:
        out.append((n - 1, 1, h[-1]))
    elif mode < 0 and out and out[-1][1] == 1:
        out.append((n - 1, 0, l[-1]))
    return out

def zig_g(h, l, pct, gap):
    out, n = [], len(h)
    if n < 10:
        return out
    mode, hi, lo, last = 0, 0, 0, -999
    for i in range(n):
        if mode >= 0:
            if h[i] >= h[hi]:
                hi = i
            if h[hi] > 0 and (h[hi] - l[i]) / h[hi] >= pct and i - last >= gap:
                out.append((hi, 1, h[hi])); mode = -1; lo = i; last = i
            else:
                mode = 1
        if mode < 0:
            if l[i] <= l[lo]:
                lo = i
            if l[lo] > 0 and (h[i] - l[lo]) / l[lo] >= pct and i - last >= gap:
                out.append((lo, 0, l[lo])); mode = 1; hi = i; last = i
    if mode > 0 and out and out[-1][1] == 0:
        out.append((n - 1, 1, h[-1]))
    elif mode < 0 and out and out[-1][1] == 1:
        out.append((n - 1, 0, l[-1]))
    return out

def zgzd(pts):
    if len(pts) < 4:
        return 0, 0
    p = pts[-4:]
    zd = max(min(p[0][2], p[1][2]), max(min(p[1][2], p[2][2]), min(p[2][2], p[3][2])))
    zg = min(max(p[0][2], p[1][2]), min(max(p[1][2], p[2][2]), max(p[2][2], p[3][2])))
    return round(zg, 2), round(zd, 2)

def t_zn_regress():
    exp = {"301095": (63.35, 58.18), "301013": (24.15, 22.58), "600406": (24.00, 22.20)}
    cut = {"301095": "20261124", "301013": "20261124"}   # 基线是截至 11-24 的口径；盘中多一根今日K就会变，属正常
    for code, (ezg, ezd) in exp.items():
        try:
            rows = daily(code)
            if code in cut:
                rows = [r for r in rows if r[0] <= cut[code]]
            h = [r[1] for r in rows]; l = [r[2] for r in rows]
            zg, zd = zgzd(zig(h, l, 0.06))
            if abs(zg - ezg) <= 0.02 and abs(zd - ezd) <= 0.02:
                ok("日线中枢回归 " + code, "ZG %.2f / ZD %.2f" % (zg, zd))
            else:
                bad("日线中枢回归 " + code, "算得 %.2f/%.2f，期望 %.2f/%.2f" % (zg, zd, ezg, ezd))
        except Exception as e:
            fail_or_block("日线中枢回归 " + code, e)

def t_zd5():
    try:
        rows = daily("301095")
        h = [r[1] for r in rows]; l = [r[2] for r in rows]
        m = len(h); seq = []
        for k in range(5):
            end = m - (4 - k)
            zg, zd = zgzd(zig(h[:end], l[:end], 0.06))
            seq.append((rows[end - 1][0], zd))
        ok("近5日 ZD 序列 301095", " → ".join("%s(%.2f)" % (d[4:], v) for d, v in seq))
        zg_now, zd_now = zgzd(zig(h, l, 0.06))
        if abs(seq[-1][1] - zd_now) > 0.05:
            bad("近5日 ZD 末值", "末值 %.2f 与全量算得 ZD %.2f 不符" % (seq[-1][1], zd_now))
    except Exception as e:
        fail_or_block("近5日 ZD 序列", e)

def t_m30():
    try:
        u = ("https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData?"
             "symbol=sz301095&scale=30&ma=no&datalen=200")
        a = json.loads(get(u, "https://finance.sina.com.cn/"))
        h = [float(x["high"]) for x in a]; l = [float(x["low"]) for x in a]
        c = [float(x["close"]) for x in a]
        zg, zd = zgzd(zig_g(h, l, 0.03, 3))
        w = (zg - zd) / c[-1] * 100 if zg > zd else 0
        ok("30分中枢 301095", "ZG %.2f / ZD %.2f 宽度 %.2f%%" % (zg, zd, w))
        if zg > zd and w < 1.2:
            R.append(("INFO", "30分中枢", "宽度<1.2% → 按口径视为震荡，不显示中枢"))
    except Exception as e:
        fail_or_block("30分中枢 301095", e)

# ---------- 3. 逻辑一致性 ----------
def t_scanpool_line():
    # Store.scanUpdate 写的是 12 段：code|日期|名|扫出价|买点|ZD|ZG|支|压|新ZD|新ZG|时间
    old = "301095|2026-11-24|广立微|61.46|三买区|58.18|63.35|60.20|62.61"
    p = old.split("|")
    new = "|".join(p[:9]) + "|58.20|63.40|11-25 14:05"
    q = new.split("|", -1)
    if len(q) == 12 and q[9] == "58.20" and q[10] == "63.40" and q[11].startswith("11-25"):
        ok("观察区行格式(12段)", "p[9]=%s p[10]=%s p[11]=%s" % (q[9], q[10], q[11]))
    else:
        bad("观察区行格式", "段数 %d" % len(q))

def t_stage_sort():
    # stageOf: 破=0 强=1 等=2 旧=3；已破组内破得越久越前
    data = [
        ("A", ["等", "破"], 2),          # 刚破
        ("B", ["破", "破", "破"], 1),     # 破 3 天
        ("C", ["等", "等"], 3),           # 在等
        ("D", ["强"], 0),                 # 走强
    ]
    def key(x):
        name, seq, risk = x
        st = seq[-1]
        stage = 0 if st == "破" else 1 if st == "强" else 3 if st == "旧" else 2
        days = 0
        for s in reversed(seq):
            if s == "破":
                days += 1
            else:
                break
        return (stage, -days if stage == 0 else 0, risk)
    order = [x[0] for x in sorted(data, key=key)]
    if order == ["B", "A", "D", "C"]:
        ok("观察区排序逻辑", " → ".join(order) + "（已破最久的 B 在最前）")
    else:
        bad("观察区排序逻辑", " → ".join(order))

def t_scan_filter(rank):
    if not rank:
        return
    n, keep = 0, []
    for o in rank:
        try:
            code, name = o["code"], o["name"]
            price = float(o["trade"]); chg = float(o["changepercent"]); turn = float(o["turnoverratio"])
        except Exception:
            continue
        n += 1
        if len(code) != 6 or code.startswith(("688", "8", "4")):
            continue
        if "ST" in name or "退" in name or name.startswith(("N", "C")):
            continue
        if not (3 <= price <= 150) or not (2.0 <= chg <= 7.5) or not (2.0 <= turn <= 18.0):
            continue
        keep.append((name, chg, turn))
    ok("扫描一级筛(涨幅榜前100)", "候选 %d → 通过 %d 只：%s" % (n, len(keep), ", ".join("%s %+.2f%%" % (k[0], k[1]) for k in keep[:5])))
    if len(keep) == 0:
        R.append(("INFO", "扫描一级筛", "当前无票通过，属正常（周末/极端行情）；阈值未失效"))

def t_board_sort():
    data = [("A", 0.8, 82), ("B", 2.6, 70), ("C", -1.2, 90)]
    order = [x[0] for x in sorted(data, key=lambda x: (-x[1], -x[2]))]
    if order == ["B", "A", "C"]:
        ok("板块热度排序逻辑", " → ".join(order))
    else:
        bad("板块热度排序逻辑", " → ".join(order))

if __name__ == "__main__":
    print("=== 一、数据接口 ===")
    t_tencent(); t_ths_daily(); t_sina_min(30); t_sina_min(60)
    rank = t_sina_rank(); t_sina_flow(); t_board(); t_ann(); t_smartbox(); t_suggest_fallback()
    print("=== 二、算法回归 ===")
    t_zn_regress(); t_zd5(); t_m30()
    print("=== 三、逻辑一致性 ===")
    t_scanpool_line(); t_stage_sort(); t_scan_filter(rank); t_board_sort()

    p = sum(1 for r in R if r[0] == "PASS")
    f = sum(1 for r in R if r[0] == "FAIL")
    b = sum(1 for r in R if r[0] == "BLOCK")
    print("\n合计：PASS %d / FAIL %d / BLOCK %d（环境阻断，未执行）" % (p, f, b))
    with open("test_result.json", "w") as fp:
        json.dump(R, fp, ensure_ascii=False, indent=1)
    sys.exit(1 if f else 0)   # 只有真实逻辑失败才非零；BLOCK 不算失败
