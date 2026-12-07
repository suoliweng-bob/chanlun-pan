# -*- coding: utf-8 -*-
"""盘后小集合公告事件预热（T-82）

背景：data_sources/ann.json 声明 group=slow（全市场 5000+ 请求，不进每晚 core），
但全仓没有任何地方真正按 slow 组跑过它——声明里的"周末/按需"从没落到代码上。
实际上 pick.py 会惰性现取，可它只查得到"排到最后、已经要进名单的票"，
观察区和被 skip 的票永远是"未查"，详情页打开时才知道有雷。

所以这里补最小的一步：每天盘后，把「今日名单 + 观察 + 跳过 + PC 端池子」这几十只
一次性查好缓存，pick 的惰性路径就全部命中，不用现取。
不做全市场——那是 slow 组的活，这里只保证人真正会点开的那几十只是新鲜的。
"""
import io
import json
import os
import sys
import time
from concurrent.futures import ThreadPoolExecutor

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import ann  # noqa: E402

PC_POOL = os.path.join(HERE, "..", "..", "pc-panel", "pool.txt")
PICKS = ["pick.json", "pick_strict.json"]
OUT = os.path.join(HERE, "ann_cov.json")
SECTIONS = ("picks", "watch", "dip", "skip")
WORKERS = 10


def codes_of(path):
    """从名单文件里抠出所有 code：picks/watch/dip/skip 四段都算"""
    out = []
    try:
        d = json.load(io.open(path, encoding="utf-8"))
    except Exception:
        return out, ""
    day = str(d.get("day") or "")
    for sec in SECTIONS:
        for r in (d.get(sec) or []):
            if isinstance(r, dict) and r.get("code"):
                out.append((str(r["code"]), sec))
    return out, day


def pool_codes():
    out = []
    try:
        for ln in io.open(PC_POOL, encoding="utf-8"):
            c = ln.strip().split(":")[0]
            if len(c) == 6 and c.isdigit():
                out.append((c, "pool"))
    except Exception:
        pass
    return out


def main():
    args = sys.argv[1:]
    day = ""
    for i, a in enumerate(args):
        if a == "--day" and i + 1 < len(args):
            day = args[i + 1]
    seen, src, days = {}, {}, []
    for fn in PICKS:
        rows, d = codes_of(os.path.join(HERE, fn))
        if d:
            days.append(d)
        for c, sec in rows:
            seen.setdefault(c, sec)
            src[c] = fn.split(".")[0]
    for c, sec in pool_codes():
        seen.setdefault(c, sec)
        src.setdefault(c, "")
    if day:
        pass
    elif days:
        day = max(days)
    else:
        day = time.strftime("%Y%m%d")

    items = sorted(seen.items())
    print("公告预热：%d 只（名单/观察/跳过/池子），asof=%s，并发 %d" % (len(items), day, WORKERS))
    t0 = time.time()
    hard, miss = [], []
    lock = __import__("threading").Lock()

    def one(item):
        code, sec = item
        try:
            d = ann.get(code, day, 10)
        except Exception as e:
            d = None
            print("  取数异常 %s: %s" % (code, e))
        if d is None:
            with lock:
                miss.append(code)
            return
        h = d.get("hard") or []
        if h:
            with lock:
                hard.append({"code": code, "sec": sec, "src": src.get(code, ""),
                             "cat": h[0].get("cat"), "d": h[0].get("d"),
                             "t": (h[0].get("t") or "")[:24]})

    with ThreadPoolExecutor(max_workers=WORKERS) as ex:
        list(ex.map(one, items))

    cost = time.time() - t0
    ok = len(items) - len(miss)
    out = {"day": day, "n": len(items), "ok": ok, "miss": len(miss),
           "miss_codes": miss[:20], "hard_n": len(hard),
           "hard": sorted(hard, key=lambda x: (x["sec"], x["code"])),
           "cost_s": round(cost, 1), "win": 10, "v": 2}
    tmp = OUT + ".tmp"
    with io.open(tmp, "w", encoding="utf-8") as fp:
        fp.write(json.dumps(out, ensure_ascii=False, indent=1))
    os.replace(tmp, OUT)
    print("  成功 %d / 失败 %d，近 10 日有硬事件 %d 只，耗时 %.1fs -> %s"
          % (ok, len(miss), len(hard), cost, os.path.basename(OUT)))
    for x in out["hard"][:8]:
        print("    ! %s（%s）%s %s" % (x["code"], x["sec"], x["cat"], x["t"]))
    # 一半以上取不到 = 上游挂了，让所在的层报出来，别静默半残
    if items and len(miss) * 2 > len(items):
        print("  失败过半，判定为上游异常", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
