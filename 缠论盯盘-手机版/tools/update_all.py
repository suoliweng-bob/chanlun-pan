# -*- coding: utf-8 -*-
"""统一数据更新入口：扫描 data_sources/ → 分发适配器 → 覆盖率报告 → 如实退出码。

这是 8.34.6 起 L0 的唯一入口，替代原先「每个源各写一个脚本、pipeline 只认一个」的做法。
新增数据源不再需要改这里：往 data_sources/ 丢一个声明即可（SOP 见 docs）。

用法：
  python3 update_all.py                  # 全部启用的源，按需更新
  python3 update_all.py --check          # 只校验声明 + 报新鲜度，不联网写盘
  python3 update_all.py --only bars_nfq  # 只跑指定源（逗号分隔）
  python3 update_all.py --full           # 全量重拉（逐股型忽略快速路径）
  python3 update_all.py --workers 10

退出码：0 全部达标；2 有真实失败或覆盖率不足；3 声明本身有问题。
环境阻断（网络/网关类）单独计数，不当作数据错误，但也如实报出来。
"""
import argparse
import io
import json
import os
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import datasource as ds          # noqa: E402
import trade_calendar as cal     # noqa: E402

REPORT = os.path.join(HERE, "cache", "update_all_report.json")
DEFAULT_START_YEAR = 2021


# ---------------------------------------------------------------- 小工具

def _load_json(p):
    try:
        return json.load(io.open(p, encoding="utf-8"))
    except Exception:
        return None


def _atomic(path, obj):
    d = os.path.dirname(path)
    if d:
        os.makedirs(d, exist_ok=True)
    tmp = path + ".tmp"
    with io.open(tmp, "w", encoding="utf-8") as fp:
        json.dump(obj, fp, ensure_ascii=False)
    os.replace(tmp, path)


# 收盘后多久算「当天这根 bar 已经定型」。留 5 分钟余量给数据源落库。
CLOSE_HHMM = (15, 5)


def _close_ts(yyyymmdd):
    import datetime
    d = datetime.datetime(int(str(yyyymmdd)[:4]), int(str(yyyymmdd)[4:6]),
                          int(str(yyyymmdd)[6:8]), CLOSE_HHMM[0], CLOSE_HHMM[1])
    return time.mktime(d.timetuple())


def _needs_fetch(fp, old, latest, full=False):
    """要不要去拉一次。返回 (bool, 原因)。

    这里有个不显眼但很要命的点：盘中定时任务（11:50 / 14:35）会把当天
    「半日 K 线」写进日线缓存，mtime 停在上下午的某个时点。如果只看
    「本地末根日期 >= 最近交易日就跳过」，收盘后的那次更新会把这些半日线
    当成已完成的一日 K 线直接跳过，**当天的收盘价永远补不进来**。
    所以末根等于最近交易日时还要看写入时刻：早于收盘 + 余量，就认定是盘中
    残留，收盘后必须重取一次，由合并逻辑用最终值覆盖。
    """
    if full or old is None:
        return True, "全量/无缓存"
    last = _cell(old)
    if last is None:
        return True, "取不到末日期"
    li = int(str(last)[:8])
    if li < latest:
        return True, "末根 %d < 最近交易日 %d" % (li, latest)
    if li > latest:
        return False, "末根 %d 已领先日历 %d" % (li, latest)
    # li == latest：末根正好是最近交易日，看是不是盘中写的
    if latest != int(time.strftime("%Y%m%d")):
        return False, "末根 %d 为历史完整日" % li
    if os.path.getmtime(fp) < _close_ts(latest):
        return True, "末根 %d 为盘中写入，需用收盘值覆盖" % li
    return False, "末根 %d 收盘后已写入" % li


def _cell(it):
    """逐股文件统一取「末日期」：rows=数组末元素首列；date_map=最大日期键；
    asof 包（ann 那种带 code/asof/win 的归档）取显式 asof 字段。"""
    if isinstance(it, list):
        return str(it[-1][0]) if it else None
    if isinstance(it, dict):
        if "asof" in it:
            return str(it["asof"])
        keys = [k for k in it if str(k)[:8].isdigit()]
        return max(keys) if keys else None
    return None


def _merge(old, new, store):
    """旧数据 + 新数据按日期去重合并且升序。新股 old=None。"""
    if store == "rows":
        d = {}
        for r in (old or []):
            d[str(r[0])] = list(r)
        for r in (new or []):
            d[str(r[0])] = list(r)
        return [d[k] for k in sorted(d)]
    d = dict(old or {})
    d.update(new or {})
    return {k: d[k] for k in sorted(d)}


def _is_env_error(e):
    """网络/限流类算环境阻断，不算数据错误。"""
    s = "%s" % e
    for k in ("timed out", "timeout", "Connection", "connection", "URLError",
              "SSL", "502", "503", "504", "429", "Temporary failure", "Reset"):
        if k in s:
            return True
    return False


def _retry_call(fn, attempts=4, base=0.6):
    last = None
    delay = base
    for _ in range(attempts):
        try:
            return fn()
        except Exception as e:
            last = e
            time.sleep(delay)
            delay *= 2
    raise last if last else RuntimeError("未知失败")


def _ctx(src, latest, extra=None):
    import market_table as m
    c = dict(params=src.get("params") or {}, latest=latest,
             retry_call=_retry_call, get=m.get, parse_ths=m._parse_ths,
             ref_ths=m.REF_THS, y0=DEFAULT_START_YEAR,
             y1=int(time.strftime("%Y")), path=os.path.join(HERE, src["path"]),
             log=lambda s: print("      " + s, flush=True))
    if extra:
        c.update(extra)
    return c


# ---------------------------------------------------------------- 逐股通用引擎

def sync_per_stock(src, latest, full=False, workers=None):
    adapter, kind = ds.resolve_adapter(str(src["adapter"]))
    store = src.get("store", "rows")
    outdir = os.path.join(HERE, src["path"])
    os.makedirs(outdir, exist_ok=True)
    shrink_check = bool((src.get("params") or {}).get("shrink_check", True))
    uni = ds.universe_checked(src.get("universe", "a_share"))
    w = workers or src.get("workers", 14)
    t0 = time.time()

    def one(item):
        code = item[0]
        fp = os.path.join(outdir, "%s.json" % code)
        old = _load_json(fp)
        need, why = _needs_fetch(fp, old, latest, full)
        if not need:
            return dict(code=code, status="unchanged", n=len(old),
                        last=int(str(_cell(old))[:8]))
        # 增量起点：旧数据末根所在年；新股回退到默认起始年
        y0 = DEFAULT_START_YEAR
        if old:
            try:
                y0 = int(str(_cell(old))[:4])
            except Exception:
                y0 = DEFAULT_START_YEAR
        ctx = _ctx(src, latest)
        ctx["y0"] = y0
        try:
            payload = adapter(code, ctx)
        except Exception as e:
            return dict(code=code, status="blocked" if _is_env_error(e) else "fail",
                        reason="%s" % e)
        if not payload:
            if old is not None:
                return dict(code=code, status="fail", reason="拉取为空，保留旧缓存", n=len(old))
            return dict(code=code, status="fail", reason="拉取为空且无旧缓存")
        merged = _merge(old, payload, store)
        if old is not None and shrink_check and len(merged) < len(old):
            return dict(code=code, status="fail",
                        reason="合并后反减 %d<%d，保留旧缓存" % (len(merged), len(old)), n=len(old))
        if old is not None and len(merged) == len(old) and merged == old:
            return dict(code=code, status="unchanged", n=len(merged),
                        last=int(str(_cell(merged))[:8]))
        _atomic(fp, merged)
        return dict(code=code, status="ok", n=len(merged),
                    added=len(merged) - (len(old) if old else 0),
                    last=int(str(_cell(merged))[:8]))

    from concurrent.futures import ThreadPoolExecutor
    by = {}
    for r in _run_pool(one, uni, w):
        by[r["code"]] = r
    # 补漏轮：首轮失败多为限流，降线程重跑，最多 2 轮
    for k in range(2):
        bad = [c for c, r in by.items() if r["status"] in ("fail", "blocked")]
        if not bad:
            break
        sub = [(c, "") for c in bad]
        print("      补漏轮 %d：%d 只失败，降到 %d 线程" % (k + 1, len(bad), max(2, w // 3)), flush=True)
        for r in _run_pool(one, sub, max(2, w // 3)):
            if r["status"] in ("ok", "unchanged") or by.get(r["code"], {}).get("status") not in ("ok", "unchanged"):
                by[r["code"]] = r

    recs = list(by.values())
    okn = sum(1 for r in recs if r["status"] == "ok")
    same = sum(1 for r in recs if r["status"] == "unchanged")
    fail = [r for r in recs if r["status"] == "fail"]
    blk = [r for r in recs if r["status"] == "blocked"]
    added = sum(r.get("added", 0) for r in recs)
    cov = (okn + same) / len(recs) if recs else 0.0
    return dict(name=src["name"], kind=src["kind"], total=len(recs), ok=okn,
                unchanged=same, fail=len(fail), blocked=len(blk),
                added=added, coverage=round(cov, 4), sec=round(time.time() - t0, 1),
                detail=(("失败 %d 只，例：%s" % (len(fail), [(r["code"], r.get("reason", "")) for r in fail[:5]]))
                        if fail else
                        ("阻断 %d 只（环境）" % len(blk) if blk else "全量达标")))


def _run_pool(one, items, workers):
    from concurrent.futures import ThreadPoolExecutor
    with ThreadPoolExecutor(max_workers=workers) as ex:
        return list(ex.map(one, items))


# ---------------------------------------------------------------- 逐股自定义

def sync_per_stock_custom(src, latest, full=False, workers=None):
    adapter, _ = ds.resolve_adapter(str(src["adapter"]))
    outdir = os.path.join(HERE, src["path"])
    os.makedirs(outdir, exist_ok=True)
    uni = ds.universe_checked(src.get("universe", "a_share"))
    w = workers or src.get("workers", 10)
    t0 = time.time()

    def one(item):
        code = item[0]
        ctx = _ctx(src, latest)
        try:
            r = adapter(ctx, code)
        except Exception as e:
            return dict(code=code, status="blocked" if _is_env_error(e) else "fail", reason="%s" % e)
        return dict(code=code, status=r.get("status", "fail"), detail=r.get("detail", ""))

    by = {}
    for r in _run_pool(one, uni, w):
        by[r["code"]] = r
    for k in range(2):
        bad = [c for c, r in by.items() if r["status"] in ("fail", "blocked")]
        if not bad:
            break
        for r in _run_pool(one, [(c, "") for c in bad], max(2, w // 3)):
            if r["status"] in ("ok", "unchanged") or by.get(r["code"], {}).get("status") not in ("ok", "unchanged"):
                by[r["code"]] = r
    recs = list(by.values())
    okn = sum(1 for r in recs if r["status"] == "ok")
    same = sum(1 for r in recs if r["status"] == "unchanged")
    fail = [r for r in recs if r["status"] == "fail"]
    blk = [r for r in recs if r["status"] == "blocked"]
    cov = (okn + same) / len(recs) if recs else 0.0
    return dict(name=src["name"], kind=src["kind"], total=len(recs), ok=okn,
                unchanged=same, fail=len(fail), blocked=len(blk), added=0,
                coverage=round(cov, 4), sec=round(time.time() - t0, 1),
                detail=(("失败 %d 只，例：%s" % (len(fail), [(r["code"], r.get("reason", "")) for r in fail[:5]]))
                        if fail else ("阻断 %d 只（环境）" % len(blk) if blk else "全量达标")))


# ---------------------------------------------------------------- 单文件

def sync_single_file(src, latest, full=False, workers=None):
    adapter, kind = ds.resolve_adapter(str(src["adapter"]))
    t0 = time.time()
    p = os.path.join(HERE, src["path"])
    fr = src["freshness"]
    # TTL 未过期就跳过：快照类源没必要每晚重拉（names/board 这类全量扫描很贵）
    if not full and fr["type"] == "ttl" and os.path.exists(p):
        age_h = (time.time() - os.path.getmtime(p)) / 3600.0
        if age_h < float(fr.get("ttl_hours", 0)):
            return dict(name=src["name"], kind=src["kind"], total=1, ok=0, unchanged=1,
                        fail=0, blocked=0, added=0, coverage=1.0,
                        sec=round(time.time() - t0, 1),
                        detail="TTL 内（%.1fh < %.0fh），跳过" % (age_h, float(fr["ttl_hours"])))
    ctx = _ctx(src, latest, {"universe": lambda: ds.universe_checked("a_share")})
    if kind == "builtin":
        return dict(name=src["name"], kind=src["kind"], total=1, ok=0, unchanged=0,
                    fail=1, blocked=0, added=0, coverage=0.0,
                    sec=round(time.time() - t0, 1),
                    detail="单文件源必须用 模块:函数 插件，不能挂内置逐股适配器")
    try:
        r = adapter(ctx)
    except Exception as e:
        return dict(name=src["name"], kind=src["kind"], total=1, ok=0, unchanged=0,
                    fail=1, blocked=1 if _is_env_error(e) else 0, added=0, coverage=0.0,
                    sec=round(time.time() - t0, 1), detail="异常：%s" % e)
    st = r.get("status", "fail")
    return dict(name=src["name"], kind=src["kind"], total=1,
                ok=1 if st == "ok" else 0,
                unchanged=1 if st == "unchanged" else 0,
                fail=1 if st == "fail" else 0, blocked=0, added=0,
                coverage=1.0 if st in ("ok", "unchanged") else 0.0,
                sec=round(time.time() - t0, 1), detail=r.get("detail", ""))


# ---------------------------------------------------------------- 新鲜度（离线）

def freshness_offline(src, latest):
    """--check 用：不联网，只看本地文件够不够新。"""
    p = os.path.join(HERE, src["path"])
    fr = src["freshness"]
    if not os.path.exists(p):
        return "缺失"
    if fr["type"] == "ttl":
        age = (time.time() - os.path.getmtime(p)) / 3600.0
        return "%.1fh 前更新（TTL %.0fh）" % (age, float(fr["ttl_hours"]))
    if os.path.isdir(p):
        files = [f for f in os.listdir(p) if f.endswith(".json")]
        if not files:
            return "空目录"
        stale = 0
        for f in files:
            it = _load_json(os.path.join(p, f))
            c = _cell(it)
            if c is None or int(str(c)[:8]) < latest:
                stale += 1
        return "%d 个文件，%d 个早于 %d%s" % (len(files), stale, latest,
                                            _last_run_note(src["name"]))
    return "存在（单文件）"


def _last_run_note(name):
    """--check 是静态体检，看不出「落后是因为停牌还是因为没人拉」。
    把上轮实跑结论贴上来，两者一对照就清楚了：上轮达标 → 落后的那几只
    属于停牌/无新数据；上轮没跑或低于下限 → 才是真漏更新。"""
    try:
        rep = json.load(io.open(REPORT, encoding="utf-8"))
    except Exception:
        return "｜上轮：无实跑记录"
    for r in rep.get("results", []):
        if r.get("name") == name:
            cov = r.get("coverage", 0)
            mark = "达标" if cov >= 1.0 else ("低于100%%" if cov > 0 else "零覆盖")
            return "｜上轮 %s %.1f%%（%s）" % (rep.get("at", "")[5:16], cov * 100, mark)
    return "｜上轮：未跑"


# ---------------------------------------------------------------- 主流程

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true")
    ap.add_argument("--only", default="")
    ap.add_argument("--full", action="store_true")
    ap.add_argument("--workers", type=int, default=0)
    ap.add_argument("--group", default="core", choices=("core", "slow", "all"))
    ap.add_argument("--loose", action="store_true",
                    help="不看声明里的 min_coverage，只按真实失败判，用于人工排查")
    ap.add_argument("--strict", action="store_true",
                    help="强制 100%%，忽略声明里的 min_coverage")
    a = ap.parse_args()

    try:
        srcs = ds.load_sources()
    except ds.SourceError as e:
        print("✗ %s" % e)
        return 3
    enabled = [s for s in srcs if s["enabled"]]
    disabled = [s for s in srcs if not s["enabled"]]
    run = enabled if a.group == "all" else [
        s for s in enabled if s.get("group", "core") == a.group]
    only = set(x.strip() for x in a.only.split(",") if x.strip())
    if only:
        run = [s for s in run if s["name"] in only]
        miss = only - {s["name"] for s in run}
        if miss:
            print("✗ 未找到本组内启用的源：%s" % ",".join(sorted(miss)))
            return 3

    c = cal.latest_trade_day()
    print("交易日历：最近交易日 %d（来源 %s%s%s）"
          % (c["latest"], c["source"],
             "，两源不一致已取更新者" if c["disagree"] else "",
             "，探针自证前进" if c["probe_advanced"] else ""), flush=True)
    print("声明 %d 个：启用 %d（本轮 %d，组 %s）/ 关闭 %d"
          % (len(srcs), len(enabled), len(run), a.group, len(disabled)), flush=True)
    for s in disabled:
        print("  - %-16s 关闭：%s" % (s["name"], s.get("reason", "")), flush=True)

    if a.check:
        print("\n[离线体检]")
        for s in srcs:
            print("  %-16s %-14s %s" % (s["name"], s["kind"], freshness_offline(s, c["latest"])))
        return 0

    print("", flush=True)
    results = []
    for s in run:
        print("[%s] %s ..." % (s["name"], s.get("desc", "")), flush=True)
        t0 = time.time()
        if s["kind"] == "per_stock":
            r = sync_per_stock(s, c["latest"], a.full, a.workers or None)
        elif s["kind"] == "per_stock_custom":
            r = sync_per_stock_custom(s, c["latest"], a.full, a.workers or None)
        else:
            r = sync_single_file(s, c["latest"], a.full, a.workers or None)
        print("      %s  覆盖率 %.1f%%  %.1fs"
              % (r["detail"], r["coverage"] * 100, time.time() - t0), flush=True)
        results.append(r)

    rep = dict(at=time.strftime("%Y-%m-%d %H:%M:%S"), latest=c,
               enabled=len(enabled), ran=len(run), group=a.group,
               disabled=len(disabled), results=results)
    _atomic(REPORT, rep)

    tot_fail = sum(r["fail"] for r in results)
    tot_blk = sum(r["blocked"] for r in results)
    def _thr(s):
        if a.strict:
            return 1.0
        if a.loose:
            return 0.0
        return float(s.get("min_coverage", 1.0))
    thr = {s["name"]: _thr(s) for s in run}
    bad = [r for r in results if r["coverage"] < thr.get(r["name"], 1.0)]
    worst = min([r["coverage"] for r in results], default=1.0)
    print("\n合计：%d 个源｜真实失败 %d｜环境阻断 %d｜最低覆盖率 %.1f%%"
          % (len(results), tot_fail, tot_blk, worst * 100))
    if bad:
        print("→ 有 %d 个源低于各自下限：%s，见 %s"
              % (len(bad), ",".join("%s(%.1f%%<%.1f%%)"
                                    % (r["name"], r["coverage"] * 100,
                                       thr.get(r["name"], 1.0) * 100) for r in bad),
                 os.path.relpath(REPORT, HERE)))
        return 2
    if tot_fail:
        print("→ 覆盖率达标，但 %d 只真实失败（未拉新值，旧缓存保留），已记入报告" % tot_fail)
    if tot_blk:
        print("→ 数据覆盖面达标，但有 %d 只因环境阻断未拉取，下轮自动重试" % tot_blk)
    return 0


if __name__ == "__main__":
    sys.exit(main())
