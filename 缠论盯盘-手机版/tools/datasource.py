# -*- coding: utf-8 -*-
"""数据源声明加载与校验（折中方案：JSON 声明为主 + 内置适配器，复杂源用 module:func 插件）。

设计目标（用户 2026-11-30 提出）：以后新增任何要更新的数据，只要往 data_sources/ 丢一个声明，
就自动被采集、校验、写进报告，主流程一行不用改。

两档接入方式（折中方案）：
  A 档（推荐，覆盖绝大多数）：adapter 填内置适配器名，只写声明；
  B 档（极少数复杂源）：adapter 写 "模块:函数"，函数签名 refresh(ctx) -> dict，
     例如 "ds_refresh:names"。B 档也要有声明，所以「登记」这步不会漏。

声明必填字段：
  name      唯一名，^[a-z][a-z0-9_]*$
  kind      per_stock（逐股一个文件）| single_file（单文件快照）
  adapter   内置名 或 模块:函数
  path      落盘路径（相对 tools/，不许跳出 tools）
  enabled   true/false；false 必须写 reason，禁止静默关掉
  freshness {type: trading_day|ttl, ...}
逐股型另需：
  store     rows（[[date,...]]）| date_map（{"date": 值}）
  universe  a_share（剔北交所）| cyb（创业板）| none
"""
import io
import json
import os
import re
import time

HERE = os.path.dirname(os.path.abspath(__file__))
SRC_DIR = os.path.join(HERE, "data_sources")

KINDS = ("per_stock", "per_stock_custom", "single_file")
STORES = ("rows", "date_map")
UNIVERSES = ("a_share", "cyb", "none")
FRESH_TYPES = ("trading_day", "ttl")
GROUPS = ("core", "slow")

NAME_RE = re.compile(r"^[a-z][a-z0-9_]*$")

BUILTIN_ADAPTERS = ("ths_year_line", "ths_sina_fallback", "sina_day_kline",
                    "tencent_kline", "eastmoney_ann", "sina_moneyflow")

REQUIRED = ("name", "kind", "adapter", "path", "enabled", "freshness")


class SourceError(ValueError):
    pass


# ---------------------------------------------------------------- 名单

_UNIV_CACHE = {}


def universe_checked(kind="a_share", retries=3):
    """全市场名单 + 完整性校验。

    修的是 8.34.5 发现的老毛病：新浪分页某页失败就 break，名单被悄悄砍一半，
    更新范围跟着缩小而没有任何报错。这里要求数量与前缀分布同时达标，不达标就重试。
    """
    if kind in _UNIV_CACHE:
        return _UNIV_CACHE[kind]
    if kind == "none":
        return []

    import market_table as m
    last_err = ""
    for _ in range(retries):
        raw = m.universe(56)
        a = [x for x in raw if not x[0].startswith(("92", "8", "4", "900", "200"))]
        pre = {c[:2] for c, _ in a}
        # 完整性：全市场应 >=4000 只，且沪深创三个前缀都在
        ok_len = len(a) >= 4000
        ok_pre = ("60" in pre) and ("00" in pre) and ("30" in pre)
        if ok_len and ok_pre:
            out = a if kind == "a_share" else [x for x in a if x[0].startswith(("300", "301"))]
            _UNIV_CACHE[kind] = out
            return out
        last_err = "名单不完整：%d 只，前缀 %s" % (len(a), sorted(pre))
        time.sleep(1.0)
    raise SourceError("股票池拉取失败三次，%s" % last_err)


# ---------------------------------------------------------------- 适配器

def _decode(t):
    """同花顺/腾讯这些接口回的是 bytes，_parse_ths 只吃 str。
    早期只对给了几年的老票走过 decode 分支，新股/无缓存票会直接抛
    'cannot use a string pattern on a bytes-like object'，这里统一收口。"""
    return t.decode("utf-8", "ignore") if isinstance(t, (bytes, bytearray)) else t


def _fetch_ths_year_line(code, ctx):
    """同花顺按年 line。price_mode 00=不复权 / 01=前复权（只取日期与价量）。"""
    mode = str(ctx["params"].get("price_mode", "00"))
    out = []
    for yy in range(ctx["y0"], ctx["y1"] + 1):
        url = "https://d.10jqka.com.cn/v6/line/hs_%s/%s/%d.js" % (code, mode, yy)
        rows = ctx["retry_call"](lambda u=url: ctx["parse_ths"](_decode(ctx["get"](u, ctx["ref_ths"]))))
        if rows:
            out += rows
    return out


def _fetch_ths_sina_fallback(code, ctx):
    """首选同花顺（00 不复权）；若其末根落后最近交易日，用新浪（同为不复权）补齐缺失日期。

    两源都是不复权、同口径：重叠日期以同花顺为准，只把新浪独有的新日期补进来。
    若新浪也没有更新日期（停牌等），原样返回同花顺数据，不硬造、不拿前复权源顶替。

    主源硬封（403/超时）不重试：单次尝试，抛错立即置空交新浪兜底，避免在主源
    重试上空等拖垮并发（2026-12-25 同花顺 403 期间实测：主源重试 4 次把并发卡死）。
    """
    once = dict(ctx)
    once["retry_call"] = lambda fn: fn()
    try:
        out = _fetch_ths_year_line(code, once)
    except Exception:
        out = []
    latest = int(str(ctx.get("latest") or 0)[:8])
    last = int(str(out[-1][0])[:8]) if out else 0
    if latest and last < latest:
        sn = _fetch_sina_day_kline(code, ctx)
        if sn and int(str(sn[-1][0])[:8]) > last:
            d = {str(r[0]): list(r) for r in out}
            for r in sn:
                k = str(r[0])
                if k not in d:
                    d[k] = list(r)
            out = [d[k] for k in sorted(d)]
    return out


def _fetch_sina_day_kline(code, ctx):
    """新浪日线（scale=240）。按 datalen 一次给够，天然增量合并由引擎负责。"""
    import market_table as m
    sym = ("sh" if code[0] in "69" else "sz") + code
    n = int(ctx["params"].get("datalen", 400))
    url = ("https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData"
           "?symbol=%s&scale=240&ma=no&datalen=%d" % (sym, n))

    def one():
        t = m.get(url, "https://finance.sina.com.cn/").decode("utf-8", "ignore")
        js = json.loads(t[t.index("["):])
        return [[str(x["day"]).replace("-", ""), float(x["open"]), float(x["high"]),
                 float(x["low"]), float(x["close"]), float(x.get("volume", 0) or 0)] for x in js]

    return ctx["retry_call"](one) or []


def _fetch_tencent_kline(code, ctx):
    """腾讯 qfq 日线。"""
    import market_table as m
    sym = ("sh" if code[0] in "69" else "sz") + code
    n = int(ctx["params"].get("datalen", 600))
    url = ("https://web.ifzq.gtimg.cn/appstock/app/fqkline/get?param=%s,day,,,%d,qfq"
           % (sym, n))

    def one():
        t = m.get(url, None).decode("utf-8", "ignore")
        j = json.loads(t[t.index("{"):])
        d = (j.get("data") or {}).get(sym) or {}
        arr = d.get("qfqday") or d.get("day") or []
        out = []
        for r in arr:
            try:
                out.append([str(r[0]).replace("-", ""), float(r[1]), float(r[2]),
                            float(r[3]), float(r[4]), float(r[5])])
            except Exception:
                continue
        return out

    return ctx["retry_call"](one) or []


def _fetch_eastmoney_ann(code, ctx):
    """东财公告：返回 {date: [条目...]} 形态由 ann 模块负责归类，这里只回原始列表。"""
    import ann
    lst = ann.fetch(code)
    if lst is None:
        raise SourceError("公告接口返回空")
    win = int(ctx["params"].get("win", 10))
    latest = ctx["latest"]
    import datetime
    try:
        A = datetime.date(int(str(latest)[:4]), int(str(latest)[4:6]), int(str(latest)[6:8]))
    except Exception:
        A = datetime.date.today()
    out = {}
    for it in lst:
        d0 = ann.norm(it.get("notice_date"))
        if not d0:
            continue
        try:
            B = datetime.date(int(d0[:4]), int(d0[4:6]), int(d0[6:8]))
        except Exception:
            continue
        if not (0 <= (A - B).days <= win):
            continue
        kind, cat = ann.classify(it.get("title"), ann.cols_of(it))
        if not kind:
            continue
        rec = {"d": d0, "cat": cat, "t": ann.brief(it.get("title")), "code": it.get("art_code")}
        out.setdefault(d0, []).append(dict(rec, kind=kind))
    return out


def _fetch_sina_moneyflow(code, ctx):
    """新浪主力净额（近 num 个交易日），返回 {date: 净额元}。"""
    import check_stock as C
    mk = ("sh" if code[0] in "69" else "sz") + code
    num = int(ctx["params"].get("num", 40))
    url = ("https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php/"
           "MoneyFlow.ssl_qsfx_zjlrqs?page=1&num=%d&sort=opendate&asc=0&daima=%s" % (num, mk))

    def one():
        arr = json.loads(C.get(url, referer="https://finance.sina.com.cn/"))
        out = {}
        for a in arr:
            try:
                out[str(a["opendate"])[:10].replace("-", "")] = float(a["netamount"])
            except Exception:
                continue
        return out

    return ctx["retry_call"](one) or {}


BUILTINS = {
    "ths_year_line": _fetch_ths_year_line,
    "ths_sina_fallback": _fetch_ths_sina_fallback,
    "sina_day_kline": _fetch_sina_day_kline,
    "tencent_kline": _fetch_tencent_kline,
    "eastmoney_ann": _fetch_eastmoney_ann,
    "sina_moneyflow": _fetch_sina_moneyflow,
}


def resolve_adapter(spec):
    """内置名 → 函数；"模块:函数" → 动态导入（B 档插件逃生口）。"""
    if spec in BUILTINS:
        return BUILTINS[spec], "builtin"
    if ":" in spec:
        mod, fn = spec.split(":", 1)
        try:
            __import__(mod)
            o = __import__(mod, fromlist=[fn])
            return getattr(o, fn), "plugin"
        except Exception as e:
            raise SourceError("插件 %s 加载失败：%s" % (spec, e))
    raise SourceError("未知适配器 %s（内置：%s；插件写 模块:函数）"
                      % (spec, "/".join(BUILTIN_ADAPTERS)))


# ---------------------------------------------------------------- 声明校验

def _check_one(d, where):
    if not isinstance(d, dict):
        raise SourceError("%s 不是对象" % where)
    miss = [k for k in REQUIRED if k not in d]
    if miss:
        raise SourceError("%s 缺字段 %s" % (where, ",".join(miss)))

    if not NAME_RE.match(str(d["name"])):
        raise SourceError("%s name 非法：%s" % (where, d["name"]))
    if d["kind"] not in KINDS:
        raise SourceError("%s kind 只能是 %s" % (where, "/".join(KINDS)))
    if not isinstance(d["enabled"], bool):
        raise SourceError("%s enabled 必须是布尔" % where)
    if not d["enabled"] and not str(d.get("reason", "")).strip():
        raise SourceError("%s 关闭了但没写 reason（禁止静默关掉数据源）" % where)

    p = str(d["path"]).replace("\\", "/")
    if p.startswith("/") or ".." in p.split("/"):
        raise SourceError("%s path 必须是 tools 下的相对路径：%s" % (where, p))
    full = os.path.normpath(os.path.join(HERE, p))
    if not full.startswith(HERE + os.sep):
        raise SourceError("%s path 跳出 tools 目录：%s" % (where, p))

    fr = d["freshness"]
    if not isinstance(fr, dict) or fr.get("type") not in FRESH_TYPES:
        raise SourceError("%s freshness.type 只能是 %s" % (where, "/".join(FRESH_TYPES)))
    if fr["type"] == "ttl":
        try:
            if float(fr.get("ttl_hours", 0)) <= 0:
                raise ValueError
        except Exception:
            raise SourceError("%s ttl_hours 必须为正数" % where)

    if d["kind"] in ("per_stock", "per_stock_custom"):
        if d.get("universe", "a_share") not in UNIVERSES:
            raise SourceError("%s universe 只能是 %s" % (where, "/".join(UNIVERSES)))
        if fr["type"] != "trading_day":
            raise SourceError("%s 逐股型的 freshness 必须是 trading_day" % where)
        if d["kind"] == "per_stock_custom":
            if ":" not in str(d["adapter"]):
                raise SourceError("%s per_stock_custom 必须用 模块:函数 插件适配器" % where)
            if not str(d.get("write_mode", "")).strip():
                raise SourceError("%s per_stock_custom 必须写明 write_mode（自定义写入语义）" % where)
    if d["kind"] == "per_stock":
        if d.get("store") not in STORES:
            raise SourceError("%s per_stock 必须声明 store=%s" % (where, "/".join(STORES)))

    w = d.get("workers", 14)
    if not isinstance(w, int) or not (1 <= w <= 64):
        raise SourceError("%s workers 必须是 1~64 的整数" % where)

    mc = d.get("min_coverage", 1.0)
    if not isinstance(mc, (int, float)) or not (0.0 <= float(mc) <= 1.0):
        raise SourceError("%s min_coverage 必须是 0~1 的小数" % where)

    if d.get("group", "core") not in GROUPS:
        raise SourceError("%s group 只能是 %s" % (where, "/".join(GROUPS)))

    resolve_adapter(str(d["adapter"]))     # 适配器必须可解析
    return True


def load_sources(validate=True, include_disabled=True):
    """扫描 data_sources/ 下全部 *.json，返回按 name 排序的声明列表。"""
    if not os.path.isdir(SRC_DIR):
        return []
    out, errors = [], []
    seen_name, seen_path = {}, {}
    for fn in sorted(os.listdir(SRC_DIR)):
        if not fn.endswith(".json"):
            continue
        p = os.path.join(SRC_DIR, fn)
        try:
            d = json.load(io.open(p, encoding="utf-8"))
        except Exception as e:
            errors.append("%s 解析失败：%s" % (fn, e))
            continue
        d["_file"] = fn
        if validate:
            try:
                _check_one(d, fn)
            except SourceError as e:
                errors.append(str(e))
                continue
        n = d["name"]
        if n in seen_name:
            errors.append("%s 与 %s 重名：%s" % (fn, seen_name[n], n))
            continue
        if d["path"] in seen_path:
            errors.append("%s 与 %s 路径冲突：%s" % (fn, seen_path[d["path"]], d["path"]))
            continue
        seen_name[n] = fn
        seen_path[d["path"]] = fn
        out.append(d)
    if errors:
        raise SourceError("声明校验失败：\n  " + "\n  ".join(errors))
    out.sort(key=lambda x: x["name"])
    if not include_disabled:
        out = [x for x in out if x["enabled"]]
    return out


def coverage_report(known_paths):
    """已知需要更新的缓存路径中，哪些没有任何声明（责任真空）。

    比较前统一规范化成绝对路径：声明里写的是相对 tools/ 的 path，
    调用方传进来的常常是绝对路径，直接比字符串会把一切都判成「没主」。
    """
    root = os.path.dirname(os.path.abspath(__file__))
    declared = {os.path.normpath(os.path.join(root, d["path"]))
                for d in load_sources(validate=False)}
    out = []
    for p in known_paths:
        q = p if os.path.isabs(str(p)) else os.path.join(root, str(p))
        if os.path.normpath(q) not in declared:
            out.append(p)
    return out
