# -*- coding: utf-8 -*-
"""B 档插件集合：schema 与内置适配器不同的源，在这里实现 refresh(ctx)。

为什么需要插件而不是硬塞进内置适配器：
  bars_nfq / flow 是「纯日期键」的结构，内置适配器一条通用规则就能覆盖；
  但 names 是 {代码:名称}、board 是 {代码:板块}、hs300 是行列表、ann 是按 asof 归档的事件包，
  四种 schema 全不一样。硬套一个通用写入器只会把它们写坏，所以这些走「声明 + 插件」：
  仍然要登记（不漏），只是写入语义自己负责（不写坏）。

每个插件的契约：
  refresh(ctx) -> {"status": "ok|unchanged|fail", "detail": str, "count": int}
  ctx: path / params / latest / log / universe()
逐股自定义（per_stock_custom）：
  refresh_one(ctx, code) -> 同样结构
"""
import io
import json
import os
import time

HERE = os.path.dirname(os.path.abspath(__file__))


def _atomic(path, obj):
    d = os.path.dirname(path)
    if d:
        os.makedirs(d, exist_ok=True)
    tmp = path + ".tmp"
    with io.open(tmp, "w", encoding="utf-8") as fp:
        json.dump(obj, fp, ensure_ascii=False)
    os.replace(tmp, path)


def _same(a, b):
    try:
        return json.dumps(a, sort_keys=True, ensure_ascii=False) == json.dumps(b, sort_keys=True, ensure_ascii=False)
    except Exception:
        return False


def _load(path):
    try:
        return json.load(io.open(path, encoding="utf-8"))
    except Exception:
        return None


# ---------------------------------------------------------------- 快照类

def names(ctx):
    """{代码:名称}。只补缺，不重拉已有的；拉空不覆盖。"""
    import names as N
    codes = [c for c, _ in ctx["universe"]()]
    old = _load(ctx["path"]) or {}
    cur = N.refresh(codes)
    if not cur:
        return dict(status="fail", detail="名称一条都没拿到，保留旧文件", count=len(old))
    if _same(cur, old):
        return dict(status="unchanged", detail="名称无变化", count=len(cur))
    _atomic(ctx["path"], cur)
    return dict(status="ok", detail="名称 %d 只（新增 %d）" % (len(cur), len(cur) - len(old)), count=len(cur))


def board(ctx):
    """{代码:东财一级板块}。已有的直接用缓存，只补缺；一条都没补到就不覆盖。"""
    import market_table as m
    codes = [c for c, _ in ctx["universe"]()]
    old = _load(ctx["path"]) or {}
    m.BOARD_MAP.update(old)
    before = len(m.BOARD_MAP)
    got = 0
    for c in codes:
        if c in m.BOARD_MAP:
            continue
        if m.board_cached(c):
            got += 1
    after = len(m.BOARD_MAP)
    if after == before:
        return dict(status="unchanged", detail="板块归属无需补", count=after)
    m.board_flush()
    return dict(status="ok", detail="板块归属 %d 只（新增 %d）" % (after, after - before), count=after)


def hs300(ctx):
    """沪深300 日线，保留 {"day","open","high","low","close","volume"}（值为字符串，与旧文件一致）。"""
    import market_table as m
    n = int(ctx["params"].get("datalen", 600))
    url = ("https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData"
           "?symbol=sh000300&scale=240&ma=no&datalen=%d" % n)
    t = m.get(url, "https://finance.sina.com.cn/").decode("utf-8", "ignore")
    js = json.loads(t[t.index("["):])
    rows = [{"day": str(x["day"]), "open": str(x["open"]), "high": str(x["high"]),
             "low": str(x["low"]), "close": str(x["close"]),
             "volume": str(x.get("volume", "0"))} for x in js]
    if len(rows) < 200:
        return dict(status="fail", detail="只拿到 %d 根，不覆盖" % len(rows), count=0)
    old = _load(ctx["path"]) or []
    if old and str(old[-1].get("day")) == str(rows[-1].get("day")) and len(old) == len(rows):
        return dict(status="unchanged", detail="hs300 无新根", count=len(rows))
    _atomic(ctx["path"], rows)
    return dict(status="ok", detail="hs300 %d 根，末根 %s" % (len(rows), rows[-1]["day"]), count=len(rows))


def nas_hist(ctx):
    """{yyyymmdd: 涨跌幅%}。空返回不覆盖。"""
    import market_table as m
    got = m.nas_hist()
    if not got:
        return dict(status="fail", detail="纳指历史取空，保留旧文件", count=0)
    old = _load(ctx["path"]) or {}
    if _same(got, old):
        return dict(status="unchanged", detail="纳指无变化", count=len(got))
    _atomic(ctx["path"], got)
    return dict(status="ok", detail="纳指 %d 天，末 %s" % (len(got), max(got)), count=len(got))


# ---------------------------------------------------------------- 逐股自定义

def ann_one(ctx, code):
    """公告事件包：按 asof 归档，schema 由 ann 模块自己定，这里只负责触发与判定。"""
    import ann
    win = int(ctx["params"].get("win", 10))
    latest = ctx["latest"]
    fp = os.path.join(ctx["path"], "%s.json" % code)
    old = _load(fp)
    d = ann.get(code, latest, win)
    if d is None:
        return dict(status="fail", detail="公告接口取不到")
    if old is not None and old.get("asof") == d.get("asof") and _same(old, d):
        return dict(status="unchanged", detail="同日公告无变化")
    _atomic(fp, d)
    nh, ns = len(d.get("hard") or []), len(d.get("soft") or [])
    return dict(status="ok", detail="硬 %d / 软 %d" % (nh, ns))
