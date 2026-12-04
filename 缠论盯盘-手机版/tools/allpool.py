# -*- coding: utf-8 -*-
"""全市场（剔除北交所）样本库 + 分年胜率表。

与 market_table.py 同口径，区别：
  1) 股票池取全市场 56 页并按代码排序，剔除北交所（92/8/4 开头）；
  2) 板块等权涨幅用 (sum_ret - self)/(n-1) 计算，与"排除自身求均值"完全等价，
     从而不必把每只票每天的收益常驻内存（原版 5,000 只全市场会 OOM）；
  3) 样本先落盘 samples_all.jsonl，再按年切片统计，峰值内存只与单年样本量有关。

用法：python3 allpool.py [年数] [保留K线数]
"""
import json, os, sys, time
from concurrent.futures import ThreadPoolExecutor
import market_table as m

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = m.CACHE
OUT = os.path.join(HERE, "samples_all.jsonl")
YEARS = int(sys.argv[1]) if len(sys.argv) > 1 else 6
m.YEARS = YEARS
m.KEEP = int(sys.argv[2]) if len(sys.argv) > 2 else 1800
WORK = 14
CHUNK = 400


def say(s):
    print("[%s] %s" % (time.strftime("%H:%M:%S"), s), flush=True)


def pool():
    u = m.universe(56)
    keep = [(c, n) for c, n in u if not str(c).startswith(("92", "8", "4"))]
    say("池子 %d（全市场 %d，剔除北交所 %d）" % (len(keep), len(u), len(u) - len(keep)))
    return keep


def build_idx(uni):
    """(板块, 日期) -> [涨幅和, 只数]"""
    idx = {}

    def one(it):
        code = it[0]
        p = os.path.join(CACHE, "bars", code + ".json")
        try:
            b = json.load(open(p))
        except Exception:
            return
        if len(b) < 2:
            return
        bd = m.board_cached(code)
        if not bd:
            return
        prev = None
        for r in b:
            if prev is not None and prev > 0:
                k = (bd, r[0])
                v = idx.get(k)
                rr = (r[4] / prev - 1) * 100
                if v is None:
                    idx[k] = [rr, 1]
                else:
                    v[0] += rr
                    v[1] += 1
            prev = r[4]

    with ThreadPoolExecutor(max_workers=WORK) as ex:
        list(ex.map(one, uni))
    m.board_flush()
    say("板块指数 %d 个格子" % len(idx))
    return idx


def make_samples(p, nas, bidx):
    b = p["bars"]
    h = [x[2] for x in b]
    l = [x[3] for x in b]
    c = [x[4] for x in b]
    vol = [x[5] for x in b]
    fl = p["flow"]
    bd = p["board"]
    out = []
    for i in range(70, len(b) - 4):
        zs = m.zig(h[:i + 1], l[:i + 1], 0.06)
        zg, zd = m.zgzd(zs)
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
        chg = (c[i] / c[i - 1] - 1) * 100 if i > 0 and c[i - 1] > 0 else 0
        nprev = 0
        for dk in reversed([x[0] for x in b[:i]][-6:]):
            if dk in nas:
                nprev = nas[dk]
                break
        ind = 0
        if bd:
            v = bidx.get((bd, d0))
            if v and v[1] > 1:
                ind = (v[0] - chg) / (v[1] - 1)
        bonus = (1 if 0 <= f5 <= 1 else 0) + (1 if nprev > 1 else 0) + (1 if vr > 2.5 else 0) \
                + (1 if chg > 6 else 0) + (1 if ind > 0 else 0)
        bonus = min(bonus, 4)
        r = {}
        fw = {}
        for k in (1, 2, 3, 4):
            pc = c[i + k]
            r[k] = 1 if pc > price else 0
            fw[k] = round((pc / price - 1) * 100, 2)
        o1 = b[i + 1][1]
        oo = round((o1 / price - 1) * 100, 2) if (o1 and price) else 0
        out.append(dict(d=d0, c=p["code"], t=t1, b=bonus, r=r, f=fw, oo=oo,
                        fd=round(faild, 2), vr=round(vr, 2), chg=round(chg, 2)))
    return out


def build_all(uni, bidx, nas):
    t0 = time.time()
    total = 0
    with open(OUT, "w") as f:
        for i in range(0, len(uni), CHUNK):
            chunk = uni[i:i + CHUNK]
            with ThreadPoolExecutor(max_workers=WORK) as ex:
                packs = [p for p in ex.map(m.build, chunk) if p]
            m.board_flush()
            for p in packs:
                for s in make_samples(p, nas, bidx):
                    f.write(json.dumps(s, ensure_ascii=False, separators=(",", ":")) + "\n")
                    total += 1
            del packs
            say("写入 %d/%d 只，样本 %d，%.0fs" % (min(i + CHUNK, len(uni)), len(uni), total, time.time() - t0))
    return total


def load_year(y, lo=0):
    out = []
    with open(OUT) as f:
        for line in f:
            if line[6:10] != str(y):
                continue
            if lo and int(line[6:14]) < lo:
                continue
            o = json.loads(line)
            o["r"] = {int(k): v for k, v in o["r"].items()}
            o["f"] = {int(k): v for k, v in o["f"].items()}
            out.append(o)
    return out


def tables(samples, today):
    byb = {}
    for bi in range(5):
        st = m.stats([x for x in samples if x["b"] == bi], today)
        if st:
            byb[bi] = st
    byg = {}
    for g in ("A", "B", "C"):
        st = m.stats([x for x in samples if x["t"] == g], today)
        if st:
            byg[g] = st
    cells = {}
    for g in ("A", "B", "C"):
        for bi in range(5):
            st = m.stats([x for x in samples if x["t"] == g and x["b"] == bi], today)
            if st:
                cells["%s|%d" % (g, bi)] = st
    vp = {}
    for k in range(4):
        st = m.stats([x for x in samples if m.vpat(x) == k], today)
        if st:
            vp[k] = st
    ov = m.stats(samples, today)
    return dict(byb=byb, byg=byg, cells=cells, vpat=vp, overall=ov,
                stocks=len({x["c"] for x in samples}))


def msum(ts):
    """按 nw 加权合并多期统计（wr/exp/owr/oexp 都是加权均值，可精确合并）"""
    ts = [t for t in ts if t]
    if not ts:
        return None
    tot = sum(t["nw"] for t in ts) or 1.0
    o = dict(n=sum(t["n"] for t in ts), nw=round(tot, 1))
    for k in range(1, 5):
        for pre in ("wr_", "up_", "dn_", "exp_", "owr_", "oexp_"):
            key = pre + str(k)
            o[key] = round(sum(t["nw"] * t[key] for t in ts) / tot, 2 if pre != "wr_" else 1)
        lo, hi = m.wilson(o["wr_%d" % k] / 100.0, tot)
        o["lo_%d" % k] = round(lo * 100, 1)
        o["hi_%d" % k] = round(hi * 100, 1)
    return o


def flat(s):
    if not s:
        return None
    return dict(n=s["n"],
                wr=[s["wr_%d" % k] for k in range(1, 5)],
                lo=[s["lo_%d" % k] for k in range(1, 5)],
                hi=[s["hi_%d" % k] for k in range(1, 5)],
                up=[s["up_%d" % k] for k in range(1, 5)],
                dn=[s["dn_%d" % k] for k in range(1, 5)],
                exp=[s["exp_%d" % k] for k in range(1, 5)],
                owr=[s["owr_%d" % k] for k in range(1, 5)],
                oexp=[s["oexp_%d" % k] for k in range(1, 5)])


def main():
    t0 = time.time()
    uni = pool()
    nas = m.nas_hist()
    say("纳指 %d 天" % len(nas))
    bidx = build_idx(uni)
    n = build_all(uni, bidx, nas)
    say("样本落盘 %d 条，%.0fs" % (n, time.time() - t0))

    y_now = int(time.strftime("%Y"))
    per_year = {}
    # 2024 只取 0419 之后（与线上表窗口对齐用）
    for y in range(y_now - YEARS + 1, y_now + 1):
        lo = 20240419 if y == 2024 else 0
        sub = load_year(y, lo)
        if not sub:
            continue
        today = max(x["d"] for x in sub)
        t = tables(sub, today)
        t["today"] = today
        per_year[y] = t
        b0 = t["byb"].get(0)
        say("%d 样本 %d 股票 %d  base %.1f%%" % (y, len(sub), t["stocks"],
                                                b0["wr_1"] if b0 else 0))
        del sub

    today = max(t["today"] for t in per_year.values())
    det = {}
    for y, t in per_year.items():
        det[str(y)] = dict(
            n=t["overall"]["n"], stocks=t["stocks"],
            byb={str(k): dict(n=v["n"], wr=v["wr_1"], wr3=v["wr_3"], exp=v["exp_1"],
                              owr=v["owr_1"], oexp=v["oexp_1"]) for k, v in t["byb"].items()},
            byg={g: dict(n=v["n"], wr=v["wr_1"], exp=v["exp_1"], oexp=v["oexp_1"]) for g, v in t["byg"].items()},
            vpat={str(k): dict(n=v["n"], wr=v["wr_1"], oexp=v["oexp_1"]) for k, v in t["vpat"].items()},
            base=t["byb"][0]["wr_1"] if 0 in t["byb"] else 0, today=t["today"])

    def merged(keys):
        ts = [per_year[k] for k in keys if k in per_year]
        return dict(
            byb={bi: msum([t["byb"].get(bi) for t in ts]) for bi in range(5)},
            byg={g: msum([t["byg"].get(g) for t in ts]) for g in "ABC"},
            cells={c: msum([t["cells"].get(c) for t in ts]) for c in list(ts[0]["cells"].keys())},
            vpat={k: msum([t["vpat"].get(k) for t in ts]) for k in range(4)},
            overall=msum([t["overall"] for t in ts]),
            stocks=sum(t["stocks"] for t in ts))

    all_keys = sorted(per_year.keys())
    five = merged(all_keys)
    two_keys = [k for k in all_keys if k >= 2024]
    two = merged(two_keys)

    def pack(m5, keys, name):
        return dict(
            schema=2, version="%s-%d" % (time.strftime("%Y%m%d"), m5["overall"]["n"]),
            cells={k: flat(v) for k, v in m5["cells"].items() if v},
            byb={str(k): flat(v) for k, v in m5["byb"].items() if v},
            byg={k: flat(v) for k, v in m5["byg"].items() if v},
            vpat={str(k): flat(v) for k, v in m5["vpat"].items() if v},
            overall=flat(m5["overall"]),
            meta=dict(pool="全市场剔除北交所", years=keys, sample=m5["overall"]["n"],
                      stocks=m5["stocks"], span=[str(min(k, 10 ** 8)) if False else "%d" % (k * 10000 + 101) for k in keys][:0],
                      base=round(m5["overall"]["wr_1"], 1),
                      by_year=det, source="allpool.py"))

    out5 = pack(five, all_keys, "5y")
    out2 = pack(two, two_keys, "2y")
    for nm, o in (("winrate_all_5y.json", out5), ("winrate_all_2y.json", out2)):
        json.dump(o, open(os.path.join(HERE, nm), "w"), ensure_ascii=False)
        say("写出 %s 样本 %d 股票 %d base %.1f%%" % (nm, o["meta"]["sample"], o["meta"]["stocks"], o["meta"]["base"]))

    print()
    print("== 新池（全市场除北交所）加分档 ==")
    for bi in range(5):
        c = out5["byb"].get(str(bi))
        if c:
            print("  %d 分 n=%d  T+1 %.1f%%  T+3 %.1f%%  开盘期望 %+.2f%%  净 %+.2f%%"
                  % (bi, c["n"], c["wr"][0], c["wr"][2], c["oexp"][0], c["oexp"][0] - 0.15))
    print("== 旧池（涨幅榜前2200）线上表 ==")
    old = json.load(open(os.path.join(HERE, "winrate.json")))
    for bi in range(5):
        c = old["byb"].get(str(bi))
        if c:
            print("  %d 分 n=%d  T+1 %.1f%%  开盘期望 %+.2f%%" % (bi, c["n"], c["wr"][0], c["oexp"][0]))
    say("全部完成 %.0fs" % (time.time() - t0))


if __name__ == "__main__":
    main()
