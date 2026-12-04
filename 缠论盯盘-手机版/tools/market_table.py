# -*- coding: utf-8 -*-
"""全市场历史回溯重算 T+1~T+4 胜率查表（v2：长历史 + 增量 + 盈亏比/期望 + 置信区间）。

口径与 App / 电脑面板保持一致（与 v1 完全相同，只换数据通道与统计层）：
  日线中枢 = 6% zigzag 取最后 4 端点 3 段重叠；ZG=min(各段高)，ZD=max(各段低)
  结构档 A/B/C：向上笔 + 价>MA5 + 距失效>=3% → A；非向上且不站 MA5，或距失效<3% → C；其余 B
  加分 5 项：5日主力净额 0~1 亿、隔夜纳指>1%、量比>2.5、当日涨幅>6%、板块翻红（上限 4 分）
  胜率 = 同格子样本里 T+k 收盘价高于样本日收盘价的比例

v2 新增：
  · 日线用同花顺按年文件（01/YYYY.js，与 App 同源同前复权口径），覆盖 2 年余；
  · 样本落盘 samples.jsonl，可增量追加，不再每次从接口重拉；
  · 每格同时给：加权胜率 wr、Wilson 95% 区间 lo/hi、平均涨/跌、期望值 exp、向加分档收缩后的 sw；
  · 时间衰减：近 250 日权重 1.0，更早线性衰减到 0.5；
  · 质量门脚本化，不过门不产出 ints（两端不覆盖）。

用法：
  python3 market_table.py --mode auto                 # 定时任务用（周日/首次全量，其余增量）
  python3 market_table.py --mode full --pages 20 --limit 2000
  python3 market_table.py --mode incr
  python3 market_table.py --limit 60 --mode full --out /tmp/t.json   # 小样验证
"""
import json, os, re, sys, time, math, argparse
from concurrent.futures import ThreadPoolExecutor
from gates import quality_gate   # 8.34.5：质量门单一事实源，本文件不再自带实现

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, "cache")
UA = ("Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
REF_SINA = "https://finance.sina.com.cn/"
REF_THS = "https://stockpage.10jqka.com.cn/"
REF_EM = "https://quote.eastmoney.com/"
SHIFT = 300          # 贝叶斯收缩强度（样本条数）
DECAY_DAYS = 250     # 时间衰减半程起点


def say(m):
    print("[%s] %s" % (time.strftime("%H:%M:%S"), m), flush=True)


def get(u, ref=REF_SINA, to=20):
    import urllib.request
    h = {"User-Agent": UA, "Accept": "*/*", "Accept-Language": "zh-CN,zh;q=0.9"}
    if ref:
        h["Referer"] = ref
    return urllib.request.urlopen(urllib.request.Request(u, headers=h), timeout=to).read()


# ---------------- 基础数据 ----------------

def universe(pages=56, sort="symbol", asc=1):
    """全市场股票池。sort 默认按代码（稳定，每次取到同一批票）；
    旧版按 changepercent 降序只取前 N 名 = 只留当日涨幅榜前面的票，样本严重偏向强势股。"""
    out = []
    for p in range(1, pages + 1):
        try:
            t = get("https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php/"
                    "Market_Center.getHQNodeData?page=%d&num=100&sort=%s&asc=%d&node=hs_a&symbol=&_s_r_a=page"
                    % (p, sort, asc),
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


def _parse_ths(t):
    """同花顺 line 接口 → [(yyyymmdd, open, high, low, close, volume)]"""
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


def _ths(code, path):
    try:
        return _parse_ths(get("https://d.10jqka.com.cn/v6/line/hs_%s/01/%s" % (code, path), REF_THS).decode("utf-8", "ignore"))
    except Exception:
        return []


def _cache_path(kind, code):
    d = os.path.join(CACHE, kind)
    os.makedirs(d, exist_ok=True)
    return os.path.join(d, code + ".json")


def _fresh(p, hours):
    try:
        return (time.time() - os.path.getmtime(p)) < hours * 3600
    except Exception:
        return False


KEEP = 640         # 保留多少根日线
YEARS = 3          # 拉几年（--years 覆盖）；默认 3 年文件 ≈ 640 根


def bars_cached(code, keep=640, full_hours=24 * 6):
    """长历史日线（同花顺前复权）。缓存过期才拉按年文件，其余时候只补 last.js。
    注意：缓存不足 keep 就强制全量重拉，否则老缓存只有 640 根，扩到 5 年会取不到。"""
    p = _cache_path("bars", code)
    old = []
    try:
        old = json.load(open(p))
    except Exception:
        old = []
    if (not old) or len(old) < max(keep - 60, 300) or not _fresh(p, full_hours):
        y = int(time.strftime("%Y"))
        got = []
        for yy in range(y - YEARS + 1, y + 1):
            got += _ths(code, "%d.js" % yy)
        got += _ths(code, "last.js")
        if got:
            m = {}
            for r in got:
                m[r[0]] = r
            old = [m[k] for k in sorted(m)]
    else:
        add = _ths(code, "last.js")
        if add:
            m = {r[0]: r for r in old}
            for r in add:
                m[r[0]] = r
            old = [m[k] for k in sorted(m)]
        # 老缓存起点晚于需要的最早年份 → 只补缺的那几年文件（每股 1~2 个请求，不整段重拉）
        need_y = int(time.strftime("%Y")) - YEARS + 1
        if old and int(old[0][0][:4]) > need_y:
            extra = []
            for yy in range(need_y, int(old[0][0][:4])):
                extra += _ths(code, "%d.js" % yy)
            if extra:
                m = {r[0]: r for r in extra}
                for r in old:
                    m[r[0]] = r
                old = [m[k] for k in sorted(m)]
    if old:
        old = old[-keep:]
        json.dump(old, open(p, "w"))
    return old


def flow_cached(code, n=560, full_hours=24 * 6):
    """新浪资金流（主力净额，元）。缓存过期拉长区间，否则只补近 60 日。"""
    p = _cache_path("flow", code)
    old = {}
    try:
        old = json.load(open(p))
    except Exception:
        old = {}
    num = n if (not old or not _fresh(p, full_hours)) else 60
    mkt = "sh" if code[0] in ("6", "9", "5") else "sz"
    try:
        t = get("https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php/"
                "MoneyFlow.ssl_qsfx_zjlrqs?page=1&num=%d&sort=opendate&asc=0&daima=%s%s" % (num, mkt, code),
                REF_SINA).decode("utf-8", "ignore")
        arr = json.loads(t)
        for r in arr:
            d = str(r.get("opendate", "")).replace("-", "")
            try:
                old[d] = float(r.get("r0_net", 0))
            except Exception:
                continue
    except Exception:
        pass
    if old:
        ks = sorted(old)[-n:]
        old = {k: old[k] for k in ks}
        json.dump(old, open(p, "w"))
    return old


BOARD_MAP = {}
_BOARD_LOADED = [False]


def board_load():
    if _BOARD_LOADED[0]:
        return
    _BOARD_LOADED[0] = True
    try:
        BOARD_MAP.update(json.load(open(os.path.join(CACHE, "board.json"))))
    except Exception:
        pass


def board_flush():
    try:
        json.dump(BOARD_MAP, open(os.path.join(CACHE, "board.json"), "w"))
    except Exception:
        pass


def board_cached(code, hours=24 * 20):
    """东财板块归属（内存缓存，跑完统一落盘，避免多线程写坏）"""
    board_load()
    if code in BOARD_MAP:
        return BOARD_MAP[code]
    mkt = 1 if code[0] in ("6", "9", "5") else 0
    b = ""
    try:
        t = get("https://push2.eastmoney.com/api/qt/slist/get?spt=3&fltt=2&invt=2&fields=f14,f3&secid=%d.%s"
                "&pn=1&pz=40&po=1&np=1&ut=bd1d9ddb04089700cf9c27f6f7426281" % (mkt, code), REF_EM).decode("utf-8", "ignore")
        j = json.loads(t[t.index("{"):t.rindex("}") + 1])
        d = (j.get("data") or {}).get("diff") or []
        b = d[0].get("f14", "") if d else ""
    except Exception:
        b = ""
    if b:
        BOARD_MAP[code] = b
    return b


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


# ---------------- 缠论口径（与两端一致，勿改） ----------------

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
    b = bars_cached(code, keep=KEEP)
    if len(b) < 120:
        return None
    fl = flow_cached(code)
    bd = board_cached(code)
    return dict(code=code, name=name, bars=b, flow=fl, board=bd)


def stock_samples(p, nas, board_day, rets):
    """单票所有样本日：与 v1 完全同口径，额外记录 T+k 涨跌幅"""
    b = p["bars"]
    h = [x[2] for x in b]; l = [x[3] for x in b]; c = [x[4] for x in b]; vol = [x[5] for x in b]
    fl = p["flow"]; bd = p["board"]; ret = rets[p["code"]]
    out = []
    for i in range(70, len(b) - 4):
        zs = zig(h[:i + 1], l[:i + 1], 0.06)
        zg, zd = zgzd(zs)
        if zd <= 0:
            continue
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
        d0 = b[i][0]
        days = [x[0] for x in b[max(0, i - 4):i + 1]]
        f5 = sum(fl.get(x, 0) for x in days) / 1e8
        v5 = sum(vol[i - 5:i]) / 5
        vr = vol[i] / v5 if v5 > 0 else 0
        chg = ret.get(d0, 0)
        prev_days = [x[0] for x in b[:i]]
        nprev = 0
        for dk in reversed(prev_days[-6:]):
            if dk in nas:
                nprev = nas[dk]
                break
        ind = 0
        if bd:
            arr = board_day.get((bd, d0), [])
            others = [v for cc, v in arr if cc != p["code"]]
            ind = sum(others) / len(others) if others else 0
        bonus = (1 if 0 <= f5 <= 1 else 0) + (1 if nprev > 1 else 0) + (1 if vr > 2.5 else 0) \
                + (1 if chg > 6 else 0) + (1 if ind > 0 else 0)
        bonus = min(bonus, 4)
        r = {}
        fw = {}
        for k in (1, 2, 3, 4):
            pc = c[i + k]
            r[k] = 1 if pc > price else 0
            fw[k] = round((pc / price - 1) * 100, 2)
        # oo：次日开盘相对样本日收盘的跳空%（供「次日开盘买入」口径复盘）
        o1 = b[i + 1][1]
        oo = round((o1 / price - 1) * 100, 2) if (o1 and price) else 0
        out.append(dict(d=d0, c=p["code"], t=t1, b=bonus, r=r, f=fw, oo=oo,
                        fd=round(faild, 2), vr=round(vr, 2), chg=round(chg, 2)))
    return out


# ---------------- 统计 ----------------

def wilson(p, n, z=1.96):
    if n <= 0:
        return 0.0, 0.0
    d = 1 + z * z / n
    c = p + z * z / (2 * n)
    r = z * math.sqrt(max(p * (1 - p) / n + z * z / (4 * n * n), 0))
    return max(0.0, (c - r) / d), min(1.0, (c + r) / d)


def weight(d, today, decay=True):
    if not decay or not today:
        return 1.0
    try:
        age = (time.mktime(time.strptime(today, "%Y%m%d")) - time.mktime(time.strptime(d, "%Y%m%d"))) / 86400.0
    except Exception:
        return 1.0
    if age <= DECAY_DAYS:
        return 1.0
    return max(0.5, 1.0 - 0.5 * (age - DECAY_DAYS) / 250.0)


def stats(sub, today, decay=True, shrink_to=None):
    n = len(sub)
    if not n:
        return None
    w = [weight(x["d"], today, decay) for x in sub]
    nw = sum(w) or 1.0
    o = dict(n=n, nw=round(nw, 1))
    for k in (1, 2, 3, 4):
        sk = str(k)
        p = sum(wi * x["r"][k] for wi, x in zip(w, sub)) / nw
        ups = [x["f"][k] for x in sub if x["r"][k]]
        dns = [x["f"][k] for x in sub if not x["r"][k]]
        au = sum(ups) / len(ups) if ups else 0.0
        ad = sum(dns) / len(dns) if dns else 0.0
        lo, hi = wilson(p, nw)
        o["wr_" + sk] = round(p * 100, 1)
        o["lo_" + sk] = round(lo * 100, 1)
        o["hi_" + sk] = round(hi * 100, 1)
        o["up_" + sk] = round(au, 2)
        o["dn_" + sk] = round(ad, 2)
        o["exp_" + sk] = round(p * au + (1 - p) * ad, 2)
        # 次日开盘买入口径：只有这个口径是能真成交的价（收盘口径含隔夜跳空，买不到）
        ors = [((1 + x["f"][k] / 100) / (1 + x.get("oo", 0) / 100) - 1) * 100 for x in sub]
        ow = sum(wi * (1 if v > 0 else 0) for wi, v in zip(w, ors)) / nw
        o["owr_" + sk] = round(ow * 100, 1)
        o["oexp_" + sk] = round(sum(wi * v for wi, v in zip(w, ors)) / nw, 2)
    if shrink_to:
        for k in (1, 2, 3, 4):
            sk = str(k)
            base = shrink_to["wr_" + sk]
            o["sw_" + sk] = round((nw * o["wr_" + sk] + SHIFT * base) / (nw + SHIFT), 1)
    return o


def flat(s):
    """把 stats 结果按 [T+1..T+4] 折成数组，方便两端直接用"""
    if not s:
        return None
    d = dict(n=s["n"], nw=s["nw"])
    for key in ("wr", "lo", "hi", "up", "dn", "exp", "sw", "owr", "oexp"):
        arr = [s.get("%s_%d" % (key, k)) for k in (1, 2, 3, 4)]
        if any(v is not None for v in arr):
            d[key] = arr
    return d


VPAT = ("其他", "缩量涨停", "缩量大涨", "放量")


def vpat(x):
    """量价形态档（0 其他 / 1 缩量涨停 / 2 缩量大涨 / 3 放量）"""
    chg = x.get("chg", 0)
    vr = x.get("vr", 0)
    if chg > 9.5 and 0 < vr < 1:
        return 1
    if 6 < chg <= 9.5 and 0 < vr < 1:
        return 2
    if vr > 3:
        return 3
    return 0


def main():
    global YEARS, KEEP
    ap = argparse.ArgumentParser()
    ap.add_argument("--limit", type=int, default=5600)
    ap.add_argument("--pages", type=int, default=56)   # 56 页 × 100 ≈ 5,580 只全市场
    ap.add_argument("--mode", default="auto", choices=("auto", "full", "incr"))
    ap.add_argument("--bars", type=int, default=640)
    ap.add_argument("--years", type=int, default=3)   # 5 = 从 2021 起拉满
    ap.add_argument("--window", type=int, default=0)   # 统计窗口（年）：0=全库，2=近两年，5=近五年
    ap.add_argument("--store", default=os.path.join(HERE, "samples.jsonl"))
    ap.add_argument("--out", default=os.path.join(HERE, "winrate.json"))
    ap.add_argument("--no-decay", action="store_true")
    ap.add_argument("--workers", type=int, default=12)
    ap.add_argument("--min-hist", type=int, default=5500)   # 低于此值强制全量
    ap.add_argument("--from-store", action="store_true")     # 只用已有样本库重算统计
    a = ap.parse_args()
    YEARS = max(1, min(8, a.years))
    KEEP = max(300, a.bars)

    mode = a.mode
    if mode == "auto":
        try:
            prev = json.load(open(a.out))
            pn = prev.get("meta", {}).get("sample", 0)
        except Exception:
            pn = 0
        sunday = (time.localtime().tm_wday == 6)
        mode = "full" if (sunday or pn < a.min_hist or not os.path.exists(a.store)) else "incr"
    say("mode=%s limit=%d pages=%d" % (mode, a.limit, a.pages))

    t0 = time.time()
    if a.from_store:
        samples = [json.loads(l) for l in open(a.store) if l.strip()]
        packs = [dict(code=c) for c in sorted({x["c"] for x in samples})]
        added = 0
        say("from-store %d samples / %d stocks" % (len(samples), len(packs)))
    else:
        uni = universe(a.pages)[:a.limit]
        say("universe %d" % len(uni))
        nas = nas_hist()
        say("nas days %d" % len(nas))

        with ThreadPoolExecutor(max_workers=a.workers) as ex:
            packs = [p for p in ex.map(build, uni) if p]
        board_flush()
        say("packs %d (%.1fs)" % (len(packs), time.time() - t0))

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

        old = {}
        if mode == "incr" and os.path.exists(a.store):
            for line in open(a.store):
                line = line.strip()
                if not line:
                    continue
                try:
                    o = json.loads(line)
                    old[o["c"] + "|" + o["d"]] = o
                except Exception:
                    continue
            say("store loaded %d" % len(old))

        added = 0
        with ThreadPoolExecutor(max_workers=a.workers) as ex:
            groups = ex.map(lambda p: stock_samples(p, nas, board_day, rets), packs)
            for gs in groups:
                for s2 in gs:
                    k = s2["c"] + "|" + s2["d"]
                    if k not in old:
                        old[k] = s2
                        added += 1
        samples = list(old.values())
        samples.sort(key=lambda x: (x["d"], x["c"]))
        with open(a.store, "w") as f:
            for s2 in samples:
                f.write(json.dumps(s2, ensure_ascii=False, separators=(",", ":")) + "\n")
        say("samples %d (+%d)" % (len(samples), added))

    for x in samples:   # jsonl 落盘后键变成字符串，读回时归一到 int
        x["r"] = {int(k): v for k, v in x["r"].items()}
        x["f"] = {int(k): v for k, v in x["f"].items()}
    today = max(x["d"] for x in samples)
    full_n = len(samples)
    if a.window:
        _y, _m, _d = today // 10000, today // 100 % 100, today % 100
        cut = (_y - a.window) * 10000 + _m * 100 + _d
        samples = [x for x in samples if x["d"] > cut]
        say("window %dy cut=%d → %d / %d samples" % (a.window, cut, len(samples), full_n))
    say("samples %d (+%d) today=%s" % (len(samples), added, today))

    decay = not a.no_decay
    byb_raw, byg_raw = {}, {}
    for bi in range(5):
        s = stats([x for x in samples if x["b"] == bi], today, decay)
        if s:
            byb_raw[bi] = s
    for g in ("A", "B", "C"):
        s = stats([x for x in samples if x["t"] == g], today, decay)
        if s:
            byg_raw[g] = s

    cells = {}
    for g in ("A", "B", "C"):
        for bi in range(5):
            base = byb_raw.get(bi)
            s = stats([x for x in samples if x["t"] == g and x["b"] == bi], today, decay, base)
            if s:
                cells["%s|%d" % (g, bi)] = flat(s)

    # 超额口径：同日全样本胜率作基线，剔除大盘/市况漂移
    day_all = {}
    for x in samples:
        acc = day_all.setdefault(x["d"], [0, 0])
        acc[0] += x["r"][1]
        acc[1] += 1
    base_day = {d: v[0] / v[1] for d, v in day_all.items() if v[1]}

    def excess(sub, k=1):
        if not sub:
            return 0.0
        return round(sum(x["r"][k] - base_day.get(x["d"], 0.5) for x in sub) / len(sub) * 100, 2)

    vpat_tab = {}
    for vi in range(4):
        _s = stats([x for x in samples if vpat(x) == vi], today, decay)
        if _s:
            _sub = [x for x in samples if vpat(x) == vi]
            d = flat(_s)
            d["ex1"] = excess(_sub, 1)
            d["ex3"] = excess(_sub, 3)
            vpat_tab[VPAT[vi]] = d

    byb = {str(k): flat(v) for k, v in byb_raw.items()}
    byg = {k: flat(v) for k, v in byg_raw.items()}
    overall = flat(stats(samples, today, decay))
    _oo = [x.get("oo", 0) for x in samples]
    overall["gap"] = round(sum(_oo) / len(_oo), 2) if _oo else 0
    # 近 30 个交易日基线：弱市里 48% 的票其实是超额，UI 要用这条判断"高低"
    _dts = sorted({x["d"] for x in samples})
    _rec = [x for x in samples if x["d"] >= _dts[-30]] if len(_dts) > 40 else samples
    _r = stats(_rec, today, decay)
    overall["base30"] = round(_r["wr_1"], 1)
    overall["base30_day"] = _dts[-30] if len(_dts) > 40 else _dts[0]
    overall["base30_n"] = len(_rec)

    # 样本外校验：最后 30 个交易日做验证段
    dates = sorted({x["d"] for x in samples})
    cut = dates[-30] if len(dates) > 40 else None
    oos = None
    if cut:
        tr = [x for x in samples if x["d"] < cut]
        va = [x for x in samples if x["d"] >= cut]
        dev, dev_ex = [], []
        for bi in range(5):
            st = stats([x for x in tr if x["b"] == bi], today, False)
            sv = stats([x for x in va if x["b"] == bi], today, False)
            if st and sv and sv["n"] >= 40:
                dev.append(abs(st["wr_1"] - sv["wr_1"]))
        for vi in range(4):
            a1 = [x for x in tr if vpat(x) == vi]
            a2 = [x for x in va if vpat(x) == vi]
            if len(a1) >= 400 and len(a2) >= 40:
                dev_ex.append(abs(excess(a1, 1) - excess(a2, 1)))
        oos = dict(cut=cut, n_train=len(tr), n_valid=len(va),
                   mad=round(sum(dev) / len(dev), 2) if dev else None,
                   mad_ex=round(sum(dev_ex) / len(dev_ex), 2) if dev_ex else None,
                   cells=len(dev), cells_ex=len(dev_ex))

    n_stock = len({x["c"] for x in samples})
    gate, passed = quality_gate(byb, len(samples), n_stock, vpat_tab, oos, cut)
    say("gate " + ("PASS" if passed else "FAIL") + " | " + " | ".join(
        ("%s:%s(%s)" % (g["name"], "ok" if g["ok"] else "FAIL", g["detail"])) for g in gate))

    version = time.strftime("%Y%m%d") + "-" + str(len(samples))
    tab = dict(schema=2, version=version, cells=cells, byb=byb, byg=byg, overall=overall, vpat=vpat_tab,
               meta=dict(sample=len(samples), stocks=n_stock, added=added, mode=mode,
                         date=time.strftime("%Y%m%d"), ts=time.strftime("%Y-%m-%d %H:%M:%S"),
                         span=[dates[0], dates[-1]], days=len(dates), decay=decay,
                         bars=a.bars, gate=gate, passed=passed, oos=oos,
                         base=overall["wr"][0], base30=overall["base30"],
                         base30_day=overall["base30_day"], gap=overall["gap"]))

    # 两端要用的整数表（每格样本 <200 用收缩后的 sw）
    def iarr(v):
        return [int(round(x)) if x is not None else 0 for x in v]
    ints = dict(WR={}, WRN={}, WRB={}, WS={}, WEXP={}, OWR={}, OEXP={})
    for g in ("A", "B", "C"):
        ints["WR"][g] = {}
        ints["WRN"][g] = {}
        ints["WS"][g] = {}
        ints["WEXP"][g] = {}
        ints["OWR"][g] = {}
        ints["OEXP"][g] = {}
        for bi in range(5):
            c = cells.get("%s|%d" % (g, bi))
            if not c:
                continue
            ints["WR"][g][str(bi)] = iarr(c["wr"])
            ints["WRN"][g][str(bi)] = c["n"]
            ints["WS"][g][str(bi)] = iarr(c.get("sw") or c["wr"])
            ints["WEXP"][g][str(bi)] = [int(round(x * 100)) for x in c["exp"]]
            ints["OWR"][g][str(bi)] = iarr(c.get("owr") or c["wr"])
            ints["OEXP"][g][str(bi)] = [int(round(x * 100)) for x in (c.get("oexp") or c["exp"])]
    for bi in range(5):
        b = byb.get(str(bi))
        if b:
            ints["WRB"][str(bi)] = iarr(b["wr"])
    tab["ints"] = ints

    outp = a.out if passed else (a.out + ".candidate.json")
    json.dump(tab, open(outp, "w"), ensure_ascii=False, indent=1)
    # 两端拉取用的紧凑表（16KB 级）：手机/电脑直接读这一份，过门才写
    if passed:
        live = dict(version=version, vpwr=[int(round(x)) for x in (tab["vpat"]["其他"]["wr"] or [0]*4)],
                    vpn=[], vpex=[], base=int(round(overall["wr"][0] * 10)),
                    base30=int(round(overall["base30"] * 10)), baseday=str(overall["base30_day"]))
        order = ("其他", "缩量涨停", "缩量大涨", "放量")
        live["vpwr"] = [[int(round(x)) for x in (vpat_tab[k]["wr"] if k in vpat_tab else [0, 0, 0, 0])] for k in order]
        live["vpn"] = [vpat_tab[k]["n"] if k in vpat_tab else 0 for k in order]
        live["vpex"] = [int(round((vpat_tab[k].get("ex1") or 0) * 10)) if k in vpat_tab else 0 for k in order]
        for _k in ("WR", "WRN", "WRB", "WS", "WEXP", "OWR", "OEXP"):
            if _k in ("WRB",):
                live[_k] = [ints["WRB"].get(str(i), [0, 0, 0, 0]) for i in range(5)]
            else:
                live[_k] = [[ints[_k][g].get(str(i), [0] * 4) for i in range(5)] for g in ("A", "B", "C")]
        json.dump(live, open(os.path.join(os.path.dirname(outp), "wr_live.json"), "w"),
                  ensure_ascii=False, indent=1)
        say("wr_live.json 已更新（两端拉取用）")
    say("done samples=%d stocks=%d span=%s..%s out=%s (%.1fs)" % (
        len(samples), len(packs), dates[0], dates[-1], outp, time.time() - t0))
    for bi in range(5):
        b = byb.get(str(bi))
        if b:
            say("bonus %d n=%d T+1 %.1f%% T+3 %.1f%% exp1 %+.2f%%" % (
                bi, b["n"], b["wr"][0], b["wr"][2], b["exp"][0]))
    if not passed:
        say("GATE FAIL → 不更新两端常量，请查 %s" % a.store)
        sys.exit(3)


if __name__ == "__main__":
    main()
