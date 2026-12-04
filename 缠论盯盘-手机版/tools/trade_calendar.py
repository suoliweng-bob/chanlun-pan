# -*- coding: utf-8 -*-
"""独立可信交易日历：最近交易日一律对外部行情源现取，禁止读任何业务缓存。

为什么要单独一个模块（8.34.6）：
  8.34.5 发现 bars_nfq 增量更新把「最近交易日」取自 cache/sz399006_240.json。
  那个文件是预研脚本 idxpos.py 的本地缓存，产线没有任何任务在维护它。
  一旦它停更，所有票都会被判「本地已最新」而零请求，整表静默不更新、退出码还是 0。
  这类错误最难查：数值对得上、流程没报错、只是数据停在旧日期。

本模块的三道保证（t12 有断言，改坏了会红）：
  1) 只从外部接口取：同花顺指数年线 + 新浪指数日线，两个互不依赖的源。
  2) 交叉验证：两源一致才直接采信；不一致取更新的那个并标 disagree；
     两源都失败就抛异常，绝不拿「今天」冒充交易日。
  3) 探针自证：若两源给的日期早于今天且今天是工作日、已过收盘，
     随机探 3 只个股的最后交易日；有票已到今天，说明是日历错了，直接前进到今天。

缓存只用于省请求，放 cache/cal/，与业务数据物理隔离；
TTL 盘中 60s、盘后 6h；文件损坏按无缓存处理，永远回退到现取。
"""
import io
import json
import os
import time
import datetime

import market_table as m

HERE = os.path.dirname(os.path.abspath(__file__))
CAL_DIR = os.path.join(HERE, "cache", "cal")
CAL_FILE = os.path.join(CAL_DIR, "trade_cal.json")

IDX_THS = "399006"          # 创业板指，与业务同源同口径
IDX_SINA = "sz399006"

# 探针股票：覆盖三个交易所前缀，避免单一市场停牌造成误判
PROBES = ["300750", "600519", "000001"]


class TradeCalendarError(RuntimeError):
    pass


# ---------------------------------------------------------------- 取数源

def _from_ths(timeout=15):
    """同花顺指数年线：直接取自今年文件，返回最后交易日 yyyymmdd。"""
    yy = int(time.strftime("%Y"))
    for y in (yy, yy - 1):
        url = "https://d.10jqka.com.cn/v6/line/hs_%s/00/%d.js" % (IDX_THS, y)
        try:
            t = m.get(url, m.REF_THS, timeout).decode("utf-8", "ignore")
            rows = m._parse_ths(t)
            if rows:
                return int(rows[-1][0])
        except Exception:
            pass
    raise TradeCalendarError("同花顺指数年线取不到")


def _from_sina(timeout=15):
    """新浪指数日线（scale=240 即日线），返回最后交易日 yyyymmdd。"""
    url = ("https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData"
           "?symbol=%s&scale=240&ma=no&datalen=30" % IDX_SINA)
    try:
        t = m.get(url, "https://finance.sina.com.cn/", timeout).decode("utf-8", "ignore")
        js = json.loads(t[t.index("["):])
        if not js:
            raise ValueError("empty")
        return int(str(js[-1]["day"]).replace("-", ""))
    except Exception as e:
        raise TradeCalendarError("新浪指数日线取不到：%s" % e)


def _probe_stocks(timeout=10):
    """探 3 只个股的最后交易日，用来反证日历是不是停更了。"""
    got = []
    for code in PROBES:
        url = "https://d.10jqka.com.cn/v6/line/hs_%s/01/last.js" % code
        try:
            t = m.get(url, m.REF_THS, timeout).decode("utf-8", "ignore")
            rows = m._parse_ths(t)
            if rows:
                got.append(int(rows[-1][0]))
        except Exception:
            pass
    return got


# ---------------------------------------------------------------- 判定辅助

def _today_int():
    return int(time.strftime("%Y%m%d"))


def _after_close(now=None):
    now = now or datetime.datetime.now()
    return now.hour * 60 + now.minute >= 15 * 60 + 10


def is_weekday(day_int=None):
    if day_int is None:
        d = datetime.date.today()
    else:
        s = str(day_int)
        d = datetime.date(int(s[:4]), int(s[4:6]), int(s[6:8]))
    return d.weekday() < 5


def _ttl_sec(now=None):
    now = now or datetime.datetime.now()
    if is_weekday() and 9 * 60 + 10 <= now.hour * 60 + now.minute <= 15 * 60 + 40:
        return 60
    return 6 * 3600


# ---------------------------------------------------------------- 缓存

def _load_cached(max_age):
    try:
        d = json.load(io.open(CAL_FILE, encoding="utf-8"))
        if time.time() - float(d.get("ts", 0)) <= max_age and d.get("latest"):
            return d
    except Exception:
        pass
    return None


def _save_cached(day, meta):
    try:
        os.makedirs(CAL_DIR, exist_ok=True)
        tmp = CAL_FILE + ".tmp"
        with io.open(tmp, "w", encoding="utf-8") as fp:
            json.dump(dict(latest=int(day), ts=time.time(),
                           at=time.strftime("%Y-%m-%d %H:%M:%S"),
                           meta=meta), fp, ensure_ascii=False)
        os.replace(tmp, CAL_FILE)
    except Exception:
        pass


# ---------------------------------------------------------------- 主入口

def latest_trade_day(force=False, probe=True):
    """返回最近交易日（yyyymmdd int）。

    返回值带 self_check 说明，供 update_all 打进报告：
      {"latest": int, "source": "ths+sina" | "ths" | "sina" | "probe",
       "disagree": bool, "probe_advanced": bool}
    """
    if not force:
        c = _load_cached(_ttl_sec())
        if c:
            return dict(latest=int(c["latest"]), source=(c.get("meta") or {}).get("source", "cache"),
                        disagree=bool((c.get("meta") or {}).get("disagree")),
                        probe_advanced=bool((c.get("meta") or {}).get("probe_advanced")),
                        cached=True)

    a = b = None
    errs = []
    try:
        a = _from_ths()
    except TradeCalendarError as e:
        errs.append(str(e))
    try:
        b = _from_sina()
    except TradeCalendarError as e:
        errs.append(str(e))

    if a is None and b is None:
        raise TradeCalendarError("两个日历源都失败：%s" % "；".join(errs))

    disagree = (a is not None and b is not None and a != b)
    latest = max(x for x in (a, b) if x is not None)
    source = "ths+sina" if (a is not None and b is not None) else ("ths" if a is not None else "sina")
    probe_adv = False

    # 探针自证：日历说「还没到今天」，但今天确实是交易日的话，个股里会有人已经有了
    today = _today_int()
    if probe and is_weekday(today) and _after_close() and latest < today:
        got = _probe_stocks()
        if got and max(got) > latest:
            latest = max(got)
            source = "probe"
            probe_adv = True

    meta = dict(source=source, disagree=disagree, probe_advanced=probe_adv,
                a=a, b=b, errs=errs)
    _save_cached(latest, meta)
    return dict(latest=int(latest), source=source, disagree=disagree,
                probe_advanced=probe_adv, cached=False)


def describe() -> str:
    """一行人类可读的日历结论，给汇报用。"""
    r = latest_trade_day()
    s = "最近交易日 %d（来源 %s" % (r["latest"], r["source"])
    if r["disagree"]:
        s += "，两源不一致已取更新者"
    if r["probe_advanced"]:
        s += "，探针已自证前进"
    return s + "）"


if __name__ == "__main__":
    print(describe())
    print(json.dumps(latest_trade_day(force=True), ensure_ascii=False, indent=1))
