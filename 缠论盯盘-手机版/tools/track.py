# -*- coding: utf-8 -*-
"""名单追踪（8.3.1）：追踪「入选之后涨了多少 / 跌了多少」，并给同期对照基准

数据源：tools/pick_hist.jsonl（pick.py 每次落盘追加一天；同日同档重跑覆盖）
行情：优先本地 tools/cache/bars_nfq（不复权日线，和选股同一份数据），缺了才走新浪
0 点两个口径都算：
  A 入选当日收盘  —— 和 15:05 尾盘照价买一致
  B 入选次日开盘  —— 假设第二天开盘才买，和 A 的差就是跳空吃掉多少
追踪到 T+4，之后标「已过持有期」，数字留着不再更新。不扣成本（成本 0.15% 单列）。

对照基准（8.3.1 新增，用来回答「名单到底比随便买强多少」）：
  bench —— 当天全部候选等权（pool），市场基准
  qual  —— 当天「合格但没排进名单」的全部票等权（qual），检验排序和配额有没有价值
输出：tools/track.json
"""
import json
import os
import sys
import time
import urllib.request

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))

# 8.12.0：两套口径的台账彻底隔离，一次运行只算一套、只写一份，代码里不存在"同时读两本"的路径。
# 隔开的是入参和产物；行情缓存（cache/bars_nfq、_kline_cache）是只读事实，两套共用，不复制。
BI = "zigzag"
HIST = os.path.join(HERE, "pick_hist.jsonl")
OUT = os.path.join(HERE, "track.json")


def _paths(bi):
    """按口径决定读哪本存档、写哪份台账。后缀规则固定：严格笔一律 _strict"""
    global BI, HIST, OUT
    BI = (bi or "zigzag").strip().lower()
    HIST = os.path.join(HERE, "pick_hist_strict.jsonl" if BI == "strict" else "pick_hist.jsonl")
    OUT = os.path.join(HERE, "track_strict.json" if BI == "strict" else "track.json")
CACHE = os.path.join(HERE, "_kline_cache")
LOCAL = os.path.join(HERE, "cache", "bars_nfq")


def say(s):
    print(s, flush=True)


def ymd(day):
    return "%d-%02d-%02d" % (day // 10000, day // 100 % 100, day % 100)


def _sym(code):
    c = str(code)
    if c[0] in "56":
        return "sh" + c
    if c[0] in "48":
        return "bj" + c
    return "sz" + c


_MEM = {}


# 8.12.1：561 天回放时 track.py 要扫上万只票，原来把 K 线存成 list of list（每票约 500KB，
# 5000 票就 2.5GB）并且 _idx_of 线性扫 1430 行，实测会 OOM / 小时级。改成读 memmap 切片 +
# 二分查找，单票只占一个只读视图。索引缺失时退回本地 JSON 再退回新浪，结果口径不变。
_MMARR = None
_MMI = None
_MMOFF = None
try:
    _mm = os.path.join(HERE, "_bars_mm.npy")
    _mmm = os.path.join(HERE, "_bars_mm.json")
    if os.path.exists(_mm) and os.path.exists(_mmm) and \
            os.path.getmtime(_mm) >= os.path.getmtime(LOCAL):
        _MMARR = np.load(_mm, mmap_mode="r")
        _mmeta = json.load(open(_mmm, encoding="utf-8"))
        _MMOFF = _mmeta["offsets"]
        _MMI = {c: i for i, c in enumerate(_mmeta["codes"])}
except Exception:
    _MMARR = None


def bars(code):
    """日线，返回 (dates int64, open, high, low, close, vol) 六个等长数组（不复权）"""
    c = str(code)
    if c in _MEM:
        return _MEM[c]
    got = None
    if _MMARR is not None:
        i = _MMI.get(c)
        if i is not None:
            a0, a1 = _MMOFF[i], _MMOFF[i + 1]
            if a1 > a0:
                blk = _MMARR[a0:a1]
                got = (blk[:, 0].astype(np.int64),
                       np.asarray(blk[:, 1]), np.asarray(blk[:, 2]), np.asarray(blk[:, 3]),
                       np.asarray(blk[:, 4]), np.asarray(blk[:, 5]))
    if got is None:
        lp = os.path.join(LOCAL, c + ".json")
        if os.path.exists(lp):
            try:
                raw = json.load(open(lp, encoding="utf-8"))
                if raw:
                    raw.sort(key=lambda r: r[0])
                    # 本地列序 [date,open,high,low,close,vol]
                    got = (np.array([int(r[0]) for r in raw], dtype=np.int64),
                           np.array([float(r[1]) for r in raw]),
                           np.array([float(r[2]) for r in raw]),
                           np.array([float(r[3]) for r in raw]),
                           np.array([float(r[4]) for r in raw]),
                           np.array([float(r[5]) if len(r) > 5 else 0.0 for r in raw]))
            except Exception:
                got = None
    if got is None:
        raw = _sina(c)   # 新浪列序 [day,open,close,high,low,vol]
        got = (np.array([int(str(x[0]).replace("-", "")) for x in raw], dtype=np.int64),
               np.array([float(x[1]) for x in raw]),
               np.array([float(x[3]) for x in raw]),
               np.array([float(x[4]) for x in raw]),
               np.array([float(x[2]) for x in raw]),
               np.array([float(x[5]) for x in raw]))
    _MEM[c] = got
    return got


def _sina(code, n=400):
    sym = _sym(code)
    os.makedirs(CACHE, exist_ok=True)
    cf = os.path.join(CACHE, sym + ".json")
    if os.path.exists(cf) and time.time() - os.path.getmtime(cf) < 6 * 3600:
        try:
            return json.load(open(cf, encoding="utf-8"))
        except Exception:
            pass
    u = ("https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData?"
         "symbol=%s&scale=240&ma=no&datalen=%d" % (sym, n))
    last = None
    for att in range(3):
        try:
            t = urllib.request.urlopen(
                urllib.request.Request(u, headers={"User-Agent": "Mozilla/5.0",
                                                   "Referer": "https://finance.sina.com.cn"}),
                timeout=20).read().decode("utf-8", "ignore")
            j = json.loads(t[t.index("["):])
            arr = [[x["day"], x["open"], x["close"], x["high"], x["low"], x.get("volume", "0")] for x in j]
            if not arr:
                raise ValueError("empty bars")
            json.dump(arr, open(cf, "w", encoding="utf-8"))
            return arr
        except Exception as e:
            last = e
            time.sleep(0.5 + att)
    raise last


def pct(x):
    return round(x * 100, 2)


def fp(v):
    return ("%+.2f%%" % v) if v is not None else "—"


def _idx_of(dt, day):
    """入选日那根的下标（day 为 20261127 整数）；当天停牌返回 None（不拿旧价冒充）"""
    i = int(np.searchsorted(dt, int(day), side="right")) - 1
    return i if i >= 0 and int(dt[i]) == int(day) else None


def track_one(row, day):
    ds = ymd(day)
    try:
        dt, op, hi, lo, cl, vo = bars(row["code"])
    except Exception as e:
        return dict(code=row["code"], name=row["name"], ok=row.get("ok", 0),
                    tag=row.get("tag"), err="行情取不到：%s" % str(e)[:40])
    idx = _idx_of(dt, day)
    if idx is None:
        return dict(code=row["code"], name=row["name"], ok=row.get("ok", 0),
                    tag=row.get("tag"), err="入选日无K线（停牌）")
    base = float(cl[idx])
    nxt = idx + 1
    base_o = float(op[nxt]) if nxt < len(dt) else None
    out = dict(code=row["code"], name=row["name"], bname=row.get("bname", ""),
               ok=int(row.get("ok", 0)), tag=row.get("tag") or ("do" if row.get("ok") == 1 else "watch"),
               price=row.get("price"), t2=row.get("t2"),
               stop=row.get("stop"), why=(row.get("why") or row.get("how") or ""),
               day_used=ds, base_close=round(base, 2), base_open=round(base_o, 2) if base_o else None,
               # 8.9.29 入池依据（结构档/加分档/量能档/原定持有/入池净期望/观察原因）：
               # 没有这几项，追踪页只能显示"跌了多少"，显示不出"当初凭什么选它、现在偏离多少"
               b=row.get("b"), t1=row.get("t1"), vp=row.get("vp"),
               hold=row.get("hold"), cell=(row.get("cell") or ""), rk=row.get("rk"),
               net=row.get("net"), why_no=(row.get("why_no") or ""),
               win_exp=row.get("win_exp"))
    for k in (1, 2, 3, 4):
        i = idx + k
        out["t%d" % k] = pct(float(cl[i]) / base - 1) if i < len(dt) else None
        if base_o and i < len(dt):
            out["t%db" % k] = pct(float(cl[i]) / base_o - 1)
        else:
            out["t%db" % k] = None
    have = len(dt) - 1 - idx
    lastp = float(cl[-1])
    out["last_date"] = ymd(int(dt[-1]))
    out["last"] = pct(lastp / base - 1)
    out["lastb"] = pct(lastp / base_o - 1) if base_o else None
    out["bars"] = have
    out["status"] = "已过持有期" if have >= 4 else "追踪中 %d/4" % max(have, 0)
    return out


def group_ret(codes, day):
    """一组票在 day 入选、以当日收盘为 0 点的 T+1..T+4 等权表现 + T+2 胜率"""
    ds = ymd(day)
    vals = {1: [], 2: [], 3: [], 4: []}
    n = 0
    for c in codes:
        if isinstance(c, (list, tuple)):
            c = c[0]          # 8.3.1：pool 存明细 [code,amt,atr%,ch]
        try:
            dt, op, hi, lo, cl, vo = bars(c)
        except Exception:
            continue
        if len(dt) == 0:
            continue
        idx = _idx_of(dt, day)
        if idx is None:
            continue
        c0 = float(cl[idx])
        if c0 <= 0:
            continue
        n += 1
        for k in (1, 2, 3, 4):
            j = idx + k
            if j < len(dt):
                vals[k].append(float(cl[j]) / c0 - 1)
    r = dict(n=n)
    for k in (1, 2, 3, 4):
        v = vals[k]
        r["t%d" % k] = pct(sum(v) / len(v)) if v else None
    v2 = vals[2]
    r["win2"] = round(100.0 * sum(1 for x in v2 if x > 0) / len(v2), 1) if v2 else None
    return r


def main():
    if not os.path.exists(HIST):
        say("还没有历史存档：先跑一次 pick.py --bi %s（会自动追加 %s）"
            % (BI, os.path.basename(HIST)))
        return 1
    days = []
    for ln in open(HIST, encoding="utf-8"):
        ln = ln.strip()
        if not ln:
            continue
        try:
            o = json.loads(ln)
        except Exception:
            continue
        # 防呆：这本存档里混进别的口径就当脏数据跳过，不静默算进去
        if (o.get("bi") or "zigzag") != BI:
            say("   跳过口径不符的记录：day=%s bi=%s" % (o.get("day"), o.get("bi")))
            continue
        days.append(o)
    days.sort(key=lambda x: (int(x["day"]), x.get("batch") or ""))

    out = dict(ts=time.strftime("%Y-%m-%d %H:%M"), n_days=len(days), bi=BI,
               caliber="日线不复权，不扣成本；0 点：A 入选日收盘 / B 次日开盘", days=[])
    for d in days:
        day = int(d["day"])
        rows_in = d.get("rows", [])
        say("== %s %s 档：%d 只（可做 %d / 观察 %d）"
            % (day, d.get("batch", ""), len(rows_in),
               sum(1 for r in rows_in if r.get("tag") == "do"),
               sum(1 for r in rows_in if r.get("tag") != "do")))
        rs = []
        for row in rows_in:
            r = track_one(row, day)
            rs.append(r)
            if r.get("err"):
                say("   %-6s %-6s %s" % (r["code"], r["name"], r["err"]))
            else:
                say("   %-6s %-6s %s  收 %5.2f  T+1 %7s  T+2 %7s  T+3 %7s  T+4 %7s  至今 %7s (%s)"
                    % (r["code"], r["name"], "可做" if r.get("tag") == "do" else "观察",
                       r["base_close"], fp(r["t1"]), fp(r["t2"]), fp(r["t3"]), fp(r["t4"]),
                       fp(r["last"]), r["status"]))

        def avg(key, only=None):
            v = [r[key] for r in rs if not r.get("err") and r.get(key) is not None
                 and (only is None or r.get("tag") == only)]
            return round(sum(v) / len(v), 2) if v else None

        # 超跌反转名单（8.4.0）：与战法并行，单独记账
        dip_rs = []
        for x in (d.get("dip") or []):
            r = track_one(dict(x, tag="dip", name=x.get("name") or x["code"]), day)
            dip_rs.append(r)
            if not r.get("err"):
                say("   超跌 %-6s %-6s 跌%5.2f%% 收 %5.2f  T+1 %7s  T+2 %7s"
                    % (x["code"], (x.get("name") or "")[:6], float(x.get("ch") or 0),
                       r["base_close"], fp(r["t1"]), fp(r["t2"])))
        dv = [r["t2"] for r in dip_rs if not r.get("err") and r.get("t2") is not None]
        dw = [r["t2"] for r in dip_rs if not r.get("err") and r.get("t2") is not None and r["t2"] > 0]
        dipblk = None
        if dv:
            dipblk = dict(n=len(dv), t2=round(sum(dv) / len(dv), 2),
                          win2=round(len(dw) * 100.0 / len(dv), 1),
                          rows=[r for r in dip_rs if not r.get("err")])
            say("   超跌组 %d 只：T+2 %+.2f%% 胜率 %.1f%%" % (dipblk["n"], dipblk["t2"], dipblk["win2"]))

        bench = group_ret(d.get("pool") or [], day) if d.get("pool") else None
        qual = group_ret(d.get("qual") or [], day) if d.get("qual") else None
        if bench:
            say("   基准·全候选 %d 只：T+1 %s T+2 %s T+3 %s T+4 %s  T+2胜率 %s%%"
                % (bench["n"], fp(bench["t1"]), fp(bench["t2"]), fp(bench["t3"]),
                   fp(bench["t4"]), bench["win2"]))
        if qual:
            say("   基准·合格池 %d 只：T+1 %s T+2 %s T+3 %s T+4 %s  T+2胜率 %s%%"
                % (qual["n"], fp(qual["t1"]), fp(qual["t2"]), fp(qual["t3"]),
                   fp(qual["t4"]), qual["win2"]))

        out["days"].append(dict(
            day=day, batch=d.get("batch", ""), ts=d.get("ts", ""), mktlb=d.get("mktlb", ""),
            bi=BI,
            n=len(rs), n_pick=sum(1 for r in rs if r.get("tag") == "do"),
            n_backup=sum(1 for r in rs if r.get("tag") == "backup"),
            n_pool=len(d.get("pool") or []), n_qual=len(d.get("qual") or []),
            bench=bench, qual=qual, dip=dipblk,
            rows=rs,
            avg=dict(do_t2=avg("t2", "do"), watch_t2=avg("t2", "watch"),
                     backup_t2=avg("t2", "backup"), backup_t4=avg("t4", "backup"),
                     backup_last=avg("last", "backup"),
                     do_last=avg("last", "do"), watch_last=avg("last", "watch"),
                     do_t2b=avg("t2b", "do"), do_lastb=avg("lastb", "do"))))

    def _avg_key(key, grp):
        v = [x[grp][key] for x in out["days"] if x.get(grp) and x[grp].get(key) is not None]
        return round(sum(v) / len(v), 2) if v else None

    def _avg_days(key):
        v = [x["avg"][key] for x in out["days"] if x["avg"].get(key) is not None]
        return round(sum(v) / len(v), 2) if v else None

    wb = [x["bench"]["win2"] for x in out["days"] if x.get("bench") and x["bench"]["win2"] is not None]
    wq = [x["qual"]["win2"] for x in out["days"] if x.get("qual") and x["qual"]["win2"] is not None]
    out["all"] = dict(
        n_days=len(out["days"]),
        do_t2=_avg_days("do_t2"), watch_t2=_avg_days("watch_t2"),
        backup_t2=_avg_days("backup_t2"), backup_t4=_avg_days("backup_t4"),
        bench_t2=_avg_key("t2", "bench"), qual_t2=_avg_key("t2", "qual"),
        bench_t4=_avg_key("t4", "bench"), qual_t4=_avg_key("t4", "qual"),
        bench_win2=round(sum(wb) / len(wb), 1) if wb else None,
        qual_win2=round(sum(wq) / len(wq), 1) if wq else None,
        dip_t2=_avg_key("t2", "dip"), dip_win2=_avg_key("win2", "dip"),
        n_dip=sum(1 for x in out["days"] if x.get("dip")), n_dipc=sum((x.get("dip") or {}).get("n") or 0 for x in out["days"]),
        n_bench=sum(1 for x in out["days"] if x.get("bench")),
        n_qual=sum(1 for x in out["days"] if x.get("qual")))

    json.dump(out, open(OUT, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    a = out["all"]
    say("\n汇总（%d 天）：可做 T+2 %s ｜ 观察 T+2 %s ｜ 全候选 T+2 %s ｜ 合格池 T+2 %s"
        % (a["n_days"], fp(a["do_t2"]), fp(a["watch_t2"]), fp(a["bench_t2"]), fp(a["qual_t2"])))
    say("写出 %s（%d 天，%.0f KB）" % (OUT, len(out["days"]), os.path.getsize(OUT) / 1024.0))
    return 0


def _cli():
    """--bi 决定整套输入输出（zigzag→track.json / strict→track_strict.json）；
       --hist / --out 仅用于临时对照，正常不要传，避免把隔离弄乱"""
    a = sys.argv[1:]
    bi = "zigzag"
    if "--bi" in a:
        bi = a[a.index("--bi") + 1]
    _paths(bi)
    if "--hist" in a:
        globals()["HIST"] = a[a.index("--hist") + 1]
    if "--out" in a:
        globals()["OUT"] = a[a.index("--out") + 1]


if __name__ == "__main__":
    _cli()
    sys.exit(main())
