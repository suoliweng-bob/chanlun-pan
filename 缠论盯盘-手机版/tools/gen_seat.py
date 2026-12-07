# -*- coding: utf-8 -*-
"""席位行为产线 → assets/seats.json（11.12.0）。

一份文件装两套统计（docs/11 手法 + docs/12 次日），因为两者都按席位查，
拆成两个文件等于让 App 解析两遍、多一次 IO。

【手法】判的是「这个席位过去怎么做」，不是「这次会怎么做」：
  n      买入上榜次数
  hold   「首次买入日 → 首个卖出日」的交易日间隔中位数（0 = 当天买当天卖）
  nxt    次日卖出率：间隔恰好 1 个交易日的比例
  board  打板率：买入当日 |涨跌幅| >= 9.8 的比例
  amt    买入均额（万元）
  口径坑：nxt 的分母是「能观察到卖出的买入」——只有进卖五才看得见卖出，
  这个比例天然是下限，不是「明天砸盘概率」。页面上必须写清。

【次日】判的是「上榜之后第二天普遍怎么走」：
  op/cl   次日开盘 / 收盘 相对 T 日收盘的涨跌幅中位（%）
  hi/lo   次日最高 / 最低 相对 T 日收盘（%）
  io      次日收盘 > 开盘 的比例
  up      次日收涨比例
  ex      超额 = cl - base.med（必须扣基准，样本期大盘本身在跌）
  用中位数不用均值：连板与闪崩都会把均值拉飞。

日线来源：腾讯 kline/kline（fqkline/get 实测 501 不可用）。
  param=<sym>,day,,,340  返回 [日期, 开, 收, 高, 低, 量]
本地缓存 tools/cache/kl/<code>.json，重跑不重复取。

用法：python3 gen_seat.py [回溯交易日数，默认 90]
产物：assets/seats.json
"""
import io
import json
import os
import statistics
import sys
import time
import urllib.request
from concurrent.futures import ThreadPoolExecutor

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
ASSETS = os.path.join(ROOT, "assets")
CACHE = os.path.join(HERE, "cache", "_kl")   # 下划线前缀＝中间件缓存，不算数据目录

BASE = "https://datacenter-web.eastmoney.com/api/data/v1/get"
RN_BUY = "RPT_BILLBOARD_DAILYDETAILSBUY"
RN_SELL = "RPT_BILLBOARD_DAILYDETAILSSELL"
UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/120.0 Safari/537.36")
REF = "https://data.eastmoney.com/stock/lhb.html"
KLINE = "https://web.ifzq.gtimg.cn/appstock/app/kline/kline?param=%s,day,,,340"

# 与 gen_lhb.py 完全一致的短名归一 —— 两处必须同步，否则 App 拼不上席位名
DROP = ("证券股份有限公司", "股份有限公司", "有限责任公司", "有限公司",
        "证券营业部", "营业部", "证券", "分公司")

MIN_N = 20          # 样本门槛：低于这个数不入库，页面显示「--」，不猜
BOARD = 9.8         # 打板判定阈值


def short(n):
    s = n or ""
    for d in DROP:
        s = s.replace(d, "")
    return s.strip()


IDX = {"000300": "sh000300", "000001": "sh000001", "399001": "sz399001"}


def sym(c):
    if c in IDX:          # 指数要显式给市场，否则 000300 会被当成深市股票
        return IDX[c]
    if c[:1] in "695":
        return "sh" + c
    if c[:1] in "48":
        return "bj" + c
    return "sz" + c


def api(rn, date):
    u = ("%s?reportName=%s&columns=ALL&pageNumber=1&pageSize=500&source=WEB&client=WEB"
         "&filter=(TRADE_DATE%%3D%%27%s%%27)" % (BASE, rn, date))
    try:
        r = urllib.request.Request(u, headers={"User-Agent": UA, "Referer": REF})
        j = json.loads(urllib.request.urlopen(r, timeout=25).read().decode("utf-8", "ignore"))
        return (j.get("result") or {}).get("data") or []
    except Exception:
        return []


def _kl_need():
    """缓存该更新到哪一天：优先问交易日历（与 pipeline 同一口径），取不到再自己按收盘时间判。

    12-07 修：这里原来只在「文件不存在」时联网，等于缓存一旦落盘就永久有效。
    指数日线停在 12-04，整张席位画像就跟着停在 12-04（L5 的日期校验才发现），
    而页面上的「次日中位」看着是新的——属于静默过期。
    """
    try:
        import trade_calendar
        v = str((trade_calendar.latest_trade_day(probe=False) or {}).get("latest") or "")
        if v.isdigit():
            return "%s-%s-%s" % (v[:4], v[4:6], v[6:8])
    except Exception:
        pass
    if time.strftime("%H%M") >= "1505":
        return time.strftime("%Y-%m-%d")
    return ""


def kline(code):
    p = os.path.join(CACHE, code + ".json")
    need = _kl_need()
    if os.path.exists(p):
        try:
            j = json.load(io.open(p, encoding="utf-8"))
            fresh = (time.time() - os.path.getmtime(p)) < 6 * 3600
            last = max(j) if j else ""
            # 两个条件都用上：末根已达 need 且缓存不过期；need 取不到时只看 6 小时 TTL
            if last and (last >= need if need else fresh):
                return j
        except Exception:
            pass
    out = {}
    try:
        r = urllib.request.Request(KLINE % sym(code), headers={"User-Agent": UA})
        j = json.loads(urllib.request.urlopen(r, timeout=15).read().decode("utf-8", "ignore"))
        d = (j.get("data") or {}).get(sym(code)) or {}
        for x in (d.get("day") or []):
            if len(x) >= 5:
                out[x[0]] = [float(x[1]), float(x[2]), float(x[3]), float(x[4])]
    except Exception:
        out = {}
    if out:
        io.open(p, "w", encoding="utf-8").write(json.dumps(out))
    elif os.path.exists(p):
        # 拉取失败时退回旧缓存，别让整层因为一次网络抖动就没数据
        try:
            return json.load(io.open(p, encoding="utf-8"))
        except Exception:
            pass
    return out


def trade_days(n):
    """按交易日往回推：先取沪深300的日线日期序列，不自己算节假日"""
    k = kline("000300")
    ds = sorted(k.keys())
    return ds[-n:] if len(ds) >= n else ds


def med(v):
    return round(statistics.median(v), 2) if v else None


def main():
    n_days = int(sys.argv[1]) if len(sys.argv) > 1 else 90
    if not os.path.isdir(CACHE):
        os.makedirs(CACHE)

    days = trade_days(n_days)
    if not days:
        print("取不到交易日序列（沪深300 日线为空），中止")
        return 1
    print("回溯 %s ~ %s 共 %d 个交易日" % (days[0], days[-1], len(days)))

    # ---- 1 拉榜：买侧 / 卖侧 ----
    buys = []    # (seat, code, date, chg, wan)
    sells = {}   # (seat, code) -> [date...]
    t0 = time.time()
    for d in days:
        for x in api(RN_BUY, d):
            c = (x.get("SECURITY_CODE") or "").strip()
            s = short(x.get("OPERATEDEPT_NAME"))
            if not c or not s:
                continue
            try:
                v = float(x.get("BUY") or 0) / 1e4      # 元 -> 万元
            except Exception:
                v = 0.0
            buys.append((s, c, d, float(x.get("CHANGE_RATE") or 0), v))
        for x in api(RN_SELL, d):
            c = (x.get("SECURITY_CODE") or "").strip()
            s = short(x.get("OPERATEDEPT_NAME"))
            if not c or not s:
                continue
            sells.setdefault((s, c), []).append(d)
    print("买侧 %d 条 / 卖侧席位-票 %d 组，取数 %.0fs" % (len(buys), len(sells), time.time() - t0))
    if not buys:
        print("当日区间无榜单数据，不写文件")
        return 1

    # ---- 2 日线 ----
    codes = sorted({b[1] for b in buys})
    print("涉及 %d 只票，取日线…" % len(codes))
    K = {}
    t0 = time.time()
    with ThreadPoolExecutor(6) as ex:
        for c, k in zip(codes, ex.map(kline, codes)):
            K[c] = k
    print("日线就绪 %.0fs（命中 %d/%d）" % (time.time() - t0,
                                          sum(1 for v in K.values() if v), len(codes)))

    # ---- 3 次日指标 ----
    rows = []   # (seat, op, cl, hi, lo, io)
    for s, c, d, chg, wan in buys:
        k = K.get(c) or {}
        ds = sorted(k.keys())
        if d not in k:
            continue
        i = ds.index(d)
        if i + 1 >= len(ds):
            continue
        o, t, hi, lo = k[d]
        no, nc, nh, nl = k[ds[i + 1]]
        if t <= 0 or no <= 0:
            continue
        rows.append((s, (no / t - 1) * 100, (nc / t - 1) * 100,
                     (nh / t - 1) * 100, (nl / t - 1) * 100, 1 if nc > no else 0))
    if not rows:
        print("次日样本为 0（日线全缺），不写文件")
        return 1
    base_med = round(statistics.median([r[2] for r in rows]), 2)
    base_up = round(100.0 * sum(1 for r in rows if r[2] > 0) / len(rows))
    print("次日可用样本 %d，基准收盘中位 %+.2f%% 上涨 %.0f%%" % (len(rows), base_med, base_up))

    # ---- 4 手法指标 ----
    by_seat = {}
    for s, c, d, chg, wan in buys:
        by_seat.setdefault(s, []).append((c, d, chg, wan))

    # 席位行为：只用「次日现身率」，不做买卖配对。
    # 为什么放弃配对：买入看得全、卖出只有进卖五才看得见，任何「这次卖出属于哪次买入」都得猜。
    # 首版试过三种配法，同一席位能算出 24% / 8% / 73%，全是配法决定的，不是数据决定的。
    # 现在只问一个无歧义的问题：买入段的下一个交易日，该席位在不在同一只票的卖五里。
    # 这个数天然是下限（卖了没进前五就看不见），所以它只能证明「跑得快」，永远不能证明「格局」。
    buy_seq = {}
    for s_, c_, d_, chg_, wan_ in buys:
        buy_seq.setdefault((s_, c_), []).append(d_)
    idx = {d_: i for i, d_ in enumerate(days)}

    def segment(dates):
        ds = sorted(set(dates))
        out = []
        for x in ds:
            if not out or idx.get(x, 0) - idx.get(out[-1], 0) > 2:
                out.append(x)
        return out

    sell_set = {k_: set(v_) for k_, v_ in sells.items()}
    hit, tot, two = {}, {}, {}
    for (s_, c_), lst_ in buy_seq.items():
        ss = sell_set.get((s_, c_), ())
        for bd_ in segment(lst_):
            i_ = idx.get(bd_, -1)
            if i_ < 0:
                continue
            tot[s_] = tot.get(s_, 0) + 1
            onday = bd_ in ss
            nextday = (i_ + 1 < len(days)) and (days[i_ + 1] in ss)
            if nextday:
                hit[s_] = hit.get(s_, 0) + 1
            if onday or nextday:
                two[s_] = two.get(s_, 0) + 1
    nxt_base = round(100.0 * sum(hit.values()) / sum(tot.values()), 1) if tot else None
    print("次日现身率基准 %.1f%%（全部 %d 个买入段）" % (nxt_base or 0, sum(tot.values())))

    seat_stat = {}
    for s_, lst in by_seat.items():
        n = len(lst)
        seg = tot.get(s_, 0)
        nxt = round(100.0 * hit.get(s_, 0) / seg) if seg else None
        board = round(100.0 * sum(1 for x in lst if abs(x[2]) >= BOARD) / n)
        amt = round(sum(x[3] for x in lst) / n)
        mine = [r for r in rows if r[0] == s_]
        # 没有次日样本的席位不入库：只有手法没有次日，页面上会显示成 0.00%，比不给更糟
        if n >= MIN_N and mine:
            seat_stat[s_] = {
                "n": n, "seg": seg, "nxt": nxt, "board": board, "amt": amt,
                # two = 同日进出 + 次日现身，两日合计。
                # 不单独给「同日」：通道类席位（机构专用 80%、股通 98%）同日买卖来自不同产品，
                # 不是同一笔钱回头，单独显示必被误读成「当天出货」。合并成一个「两日内现身」
                # 只用于产线判定，页面只显示次日那个数。
                "two": round(100.0 * two.get(s_, 0) / seg) if seg else None,
                "op": med([r[1] for r in mine]), "cl": med([r[2] for r in mine]),
                "ex": round(med([r[2] for r in mine]) - base_med, 2) if mine else None,
                "hi": med([r[3] for r in mine]), "lo": med([r[4] for r in mine]),
                "io": round(100.0 * sum(r[5] for r in mine) / len(mine)) if mine else None,
                "up": round(100.0 * sum(1 for r in mine if r[2] > 0) / len(mine)) if mine else None,
            }

    res = {
        "ver": "11.12.0", "date": days[-1], "src": "eastmoney-lhb+tencent-kline",
        "from": days[0], "to": days[-1], "min_n": MIN_N,
        "base": {"n": len(rows), "med": base_med, "up": base_up, "nxt": nxt_base},
        "n_seat": len(seat_stat), "s": seat_stat,
    }
    p = os.path.join(ASSETS, "seats.json")
    io.open(p, "w", encoding="utf-8").write(
        json.dumps(res, ensure_ascii=False, separators=(",", ":")))
    print("写出 %s：%d 席位 / %d 字节" % (p, len(seat_stat), os.path.getsize(p)))

    for s, v in sorted(seat_stat.items(), key=lambda kv: -kv[1]["n"])[:6]:
        print("  %-22s n=%4d seg=%4d 两日%s%% 次日%s%% 板%d%% amt=%d万 收%+.2f%%(%+.2f)"
              % (s[:22], v["n"], v["seg"], v["two"], v["nxt"], v["board"], v["amt"],
                 v["cl"] or 0, v["ex"] or 0))
    return 0


if __name__ == "__main__":
    sys.exit(main())
