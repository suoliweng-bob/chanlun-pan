# -*- coding: utf-8 -*-
"""bars_nfq 不复权日线缓存的增量更新器（默认）/ 全量重建（--full）/ 离线体检（--check）。

【8.34.6 起的位置变化】产线 L0 已改为 update_all.py（按 tools/data_sources 声明统一调度
所有数据源），本脚本只保留给「单独重建某一只/某一批票、单独排查某一层」的手工场景。
日常不要再用它当入口：它只管 bars_nfq 一个源，且它原来取的「最近交易日」来自
cache/sz399006_240.json 这个无人维护的预研缓存，8.34.5 已确认那是数据静默停更的根因。

为什么需要它：warm_nfq.py 每次都对 5200+ 只票全量重拉 2021..今年共 6 个年份请求，
本地明明已有完整历史也要重拉，慢（约 9 分钟）、浪费请求、易触发限流；且 years 是死参数。

专业做法（本脚本）：
1. 增量：读本地缓存末日期，只拉「末日期所在年份 ~ 当前年份」，日常每只票通常仅 1 个请求；
   新股 / 本地无文件回退全量。当日 K 线会随盘中→收盘变化，所以末日期所在年份整段重拉覆盖。
2. 原子写：先写 .tmp 再 os.replace，写一半不会被下游读到半截文件。
3. 失败保留旧缓存：拉取为空、或合并后行数反减，一律不覆盖，记 fail 等下轮重试。
4. 新鲜度清单 _fresh.json：每只票 last/bars/updated，--check 不联网即可报告 stale。

用法：
  python3 update_nfq.py                 # 增量更新（日常 L0 用这个）
  python3 update_nfq.py --full          # 全量重建（怀疑数据损坏/改口径时，等同 warm_nfq）
  python3 update_nfq.py --check         # 只扫描本地，按最近交易日报告 stale，不联网
  python3 update_nfq.py --workers 14
"""
import os
import sys
import json
import time
import argparse
from concurrent.futures import ThreadPoolExecutor

import market_table as m

HERE = m.HERE
OUT = os.path.join(HERE, "cache", "bars_nfq")
# 新鲜度清单放在 bars_nfq 目录外：该目录约定「每文件一只股票」，pick/data_audit 等都按此遍历，
# 往里塞非股票 JSON 会让它们 json.load 出 dict 而报错。
FRESH = os.path.join(HERE, "cache", "bars_nfq_fresh.json")
Y0_DEFAULT = 2021
os.makedirs(OUT, exist_ok=True)


def fetch(code, yy):
    url = "https://d.10jqka.com.cn/v6/line/hs_%s/00/%d.js" % (code, yy)
    delay = 0.6
    for _ in range(5):
        try:
            t = m.get(url, m.REF_THS).decode("utf-8", "ignore")
            r = m._parse_ths(t)
            if r:
                return r
        except Exception:
            pass
        time.sleep(delay)
        delay *= 2                 # 指数退避：0.6→1.2→2.4→4.8，扛接口限流
    return []


def _load_old(code):
    p = os.path.join(OUT, code + ".json")
    if not os.path.exists(p):
        return None, p
    try:
        with open(p, encoding="utf-8") as fp:
            return json.load(fp), p
    except Exception:
        return None, p


def _atomic_write(p, rows):
    tmp = p + ".tmp"
    with open(tmp, "w", encoding="utf-8") as fp:
        json.dump(rows, fp, ensure_ascii=False)
    os.replace(tmp, p)


def latest_trade_day():
    """从本地创业板指缓存取最近交易日（YYYYMMDD 整数）。读不到就用今天。"""
    idx = os.path.join(HERE, "cache", "sz399006_240.json")
    try:
        d = json.load(open(idx, encoding="utf-8"))
        return int(d[-1]["day"].replace("-", ""))
    except Exception:
        return int(time.strftime("%Y%m%d"))


def update_one(item, full=False, latest=None):
    code = item[0]
    old, p = _load_old(code)
    y1 = int(time.strftime("%Y"))
    # 快速路径：本地末根已到最近交易日，就没有新 K 线可拉，直接跳过（不发任何网络请求）。
    # 这样日常重复跑 L0 时，已最新的票零开销；只有真 stale 的票才联网。
    if not full and old is not None and latest is not None and int(old[-1][0]) >= latest:
        return dict(code=code, status="unchanged", bars=len(old), added=0,
                    last=int(old[-1][0]))
    if full or old is None:
        y0, base = Y0_DEFAULT, []
    else:
        try:
            y0, base = int(str(old[-1][0])[:4]), old
        except Exception:
            y0, base = Y0_DEFAULT, []
    got = []
    for yy in range(y0, y1 + 1):
        got += fetch(code, yy)
    if not got:
        return dict(code=code, status="fail", reason="拉取为空（保留旧缓存）",
                    bars=len(base))
    d = {r[0]: list(r) for r in base}
    for r in got:
        d[r[0]] = list(r)
    rows = [d[k] for k in sorted(d)]
    if old is not None and len(rows) < len(old):
        return dict(code=code, status="fail",
                    reason="合并后行数反减 %d<%d（保留旧缓存）" % (len(rows), len(old)),
                    bars=len(old))
    _n_added = len(rows) - (len(old) if old else 0)
    # 数据完全没变化：不重写文件（避免 4000+ 次无意义的原子写和 mtime 抖动）
    if old is not None and _n_added == 0 and rows == old:
        return dict(code=code, status="unchanged", bars=len(rows), added=0,
                    last=int(rows[-1][0]))
    _atomic_write(p, rows)
    return dict(code=code, status="ok", bars=len(rows), added=_n_added,
                last=int(rows[-1][0]))


def check_only():
    latest = latest_trade_day()
    res, stale, missing = [], [], []
    uni = [x for x in m.universe(56)
           if not x[0].startswith(("92", "8", "4", "900", "200"))]
    have = {x[0] for x in uni}
    for code in sorted(have):
        rows, _ = _load_old(code)
        if rows is None:
            missing.append(code)
            continue
        last = int(rows[-1][0])
        rec = dict(code=code, last=last, bars=len(rows),
                   fresh=(last >= latest))
        res.append(rec)
        if not rec["fresh"]:
            stale.append((code, last))
    print("最近交易日 %d ｜ 在册 %d 只 ｜ 新鲜 %d ｜ stale %d ｜ 缺缓存 %d"
          % (latest, len(have), len(have) - len(stale) - len(missing),
             len(stale), len(missing)))
    for code, last in stale[:20]:
        print("  stale %s 末根 %d（早于最近交易日，长期停牌需结合 data_audit 核对）"
              % (code, last))
    if missing:
        print("  缺缓存 %d 只：%s" % (len(missing), missing[:20]))
    json.dump(dict(latest=latest, checked=time.strftime("%Y-%m-%d %H:%M:%S"),
                   stocks=res),
              open(FRESH, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    return 0


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--full", action="store_true", help="全量重建（默认增量）")
    ap.add_argument("--check", action="store_true", help="离线体检，不联网")
    ap.add_argument("--workers", type=int, default=14)
    a = ap.parse_args()

    if a.check:
        return check_only()

    uni = [x for x in m.universe(56)
           if not x[0].startswith(("92", "8", "4", "900", "200"))]
    mode = "全量" if a.full else "增量"
    print("pool %d  模式 %s  workers %d" % (len(uni), mode, a.workers), flush=True)
    t0 = time.time()
    latest = latest_trade_day()
    print("最近交易日 %d（本地已最新的票走快速路径，不联网）" % latest, flush=True)
    name_by_code = dict(uni)
    by_code = {}

    def run_pass(items, workers, label):
        t1 = time.time()
        out = []

        def wrap(it):
            out.append(update_one(it, full=a.full, latest=latest))
            return None

        with ThreadPoolExecutor(max_workers=workers) as ex:
            list(ex.map(wrap, items))
        print("  [%s] %d 只 耗时 %.0fs" % (label, len(items), time.time() - t1), flush=True)
        return out

    for r in run_pass(uni, a.workers, "首轮"):
        by_code[r["code"]] = r
    # 补漏轮：首轮失败多为高并发限流，降到 1/3 线程（最少 2）重跑，最多 2 轮
    for k in range(2):
        codes = [c for c, r in by_code.items() if r["status"] == "fail"]
        if not codes:
            break
        w = max(2, a.workers // 3)
        print("  补漏轮 %d：%d 只限流失败，降到 %d 线程重跑" % (k + 1, len(codes), w), flush=True)
        for r in run_pass([(c, name_by_code.get(c, "")) for c in codes], w, "补漏%d" % (k + 1)):
            by_code[r["code"]] = r
    recs = [by_code[c] for c in sorted(by_code)]

    okn = sum(1 for r in recs if r["status"] == "ok")
    same = sum(1 for r in recs if r["status"] == "unchanged")
    fail = [r for r in recs if r["status"] == "fail"]
    added = sum(r.get("added", 0) for r in recs)
    json.dump(dict(latest=latest, mode=mode, updated=time.strftime("%Y-%m-%d %H:%M:%S"),
                   ok=okn, unchanged=same, fail=fail, stocks=recs),
              open(FRESH, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    print("done 更新 %d ｜ 无变化跳过 %d ｜ 新增/更新 %d 根 ｜ 失败 %d ｜ 总耗时 %.0fs"
          % (okn, same, added, len(fail), time.time() - t0))
    if fail:
        print("失败清单（前20，旧缓存保留）：%s"
              % [(r["code"], r["reason"]) for r in fail[:20]])
    return 0


if __name__ == "__main__":
    sys.exit(main())
