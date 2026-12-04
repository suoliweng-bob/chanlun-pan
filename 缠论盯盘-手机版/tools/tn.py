# -*- coding: utf-8 -*-
"""T+1~T+10 全持有期验证（直接从日线缓存重建，不依赖 samples_all 的 f1~f4）。

口径：T 日收盘选股 → T+1 开盘买入 → 持有到 T+N 收盘卖出；成本 0.15% 双边只收一次。
特征（全部只用 T 日及之前）：rev1/rev5/rev20、vol20、bias20、d20h、vr
跳空/复权处理：|单日涨跌| > 21% 判为数据断点（按年前复权拼接的假跳空），该日不作为样本并清空滚动窗口。
"""
import glob, json, math, os, time
from array import array
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
BARS = os.path.join(HERE, "cache", "bars")
COST = 0.15
W = 20


def say(s):
    print("[%s] %s" % (time.strftime("%H:%M:%S"), s), flush=True)


def main():
    t0 = time.time()
    dt, F, Y = array("i"), {k: array("f") for k in ("rev1", "rev5", "rev20", "vol20", "bias20", "d20h", "vr")}, \
        {k: array("f") for k in range(1, 11)}
    files = sorted(glob.glob(os.path.join(BARS, "*.json")))
    nstock = 0
    for fi, fp in enumerate(files):
        try:
            bars = json.load(open(fp))
        except Exception:
            continue
        n = len(bars)
        if n < 60:
            continue
        d = [b[0] for b in bars]
        o = np.array([float(b[1]) for b in bars])
        c = np.array([float(b[4]) for b in bars])
        v = np.array([float(b[5]) for b in bars])
        chg = np.zeros(n)
        chg[1:] = (c[1:] / c[:-1] - 1) * 100
        bad = np.abs(chg) > 21
        pi = 1.0
        start = 0
        for t in range(n):
            if bad[t]:
                pi, start = c[t], t          # 断点：重置累计指数与窗口起点
                continue
            if t + 10 >= n or t - start < 20:
                continue
            sl = slice(max(start, t - 19), t + 1)
            cs = c[sl]
            if len(cs) < 20:
                continue
            ret20 = c[t] / c[t - 20] - 1
            dt.append(int(d[t]))
            F["rev1"].append(chg[t])
            F["rev5"].append((c[t] / c[t - 5] - 1) * 100)
            F["rev20"].append(ret20 * 100)
            F["vol20"].append(float(np.std(chg[t - 19:t + 1])))
            F["bias20"].append((c[t] / cs.mean() - 1) * 100)
            F["d20h"].append((c[t] / cs.max() - 1) * 100)
            F["vr"].append(float(min(max(v[t] / (v[max(0, t - 5):t].mean() + 1e-9), 0), 20)))
            oo = o[t + 1]
            for k in range(1, 11):
                Y[k].append((c[t + k] / oo - 1) * 100)
        nstock += 1
        if nstock % 500 == 0:
            say("已处理 %d 只  样本 %d 万" % (nstock, len(dt) // 10000))
    say("构造完成 %.0fs  股票 %d  样本 %d" % (time.time() - t0, nstock, len(dt)))

    D = {k: np.asarray(a, dtype=np.float32) for k, a in F.items()}
    D["d"] = np.frombuffer(dt, dtype=np.int32)
    days = np.unique(D["d"])
    order = np.argsort(D["d"], kind="stable")
    bounds = np.append(np.searchsorted(D["d"][order], days), len(order))

    def ranks(a):
        o = np.argsort(a, kind="stable")
        r = np.empty(len(a))
        r[o] = np.arange(len(a))
        return r

    FE = [("rev1", -1), ("rev5", -1), ("rev20", -1), ("vol20", -1), ("bias20", -1), ("d20h", -1), ("vr", -1)]
    comp = np.zeros(len(D["d"]), dtype=np.float32)
    ok = []
    for bi in range(len(days)):
        ii = order[bounds[bi]:bounds[bi + 1]]
        if len(ii) < 300:
            continue
        sc = np.zeros(len(ii))
        for k, sg in FE:
            x = D[k][ii].astype(np.float64)
            sd = x.std()
            if sd < 1e-9:
                continue
            sc += sg * np.clip((x - x.mean()) / sd, -3, 3)
        comp[ii] = sc / len(FE)
        ok.append(bi)

    print()
    print("=" * 80)
    print("全持有期 T+1~T+10  合成因子（7 因子等权，方向固定）  成本 %.2f%% 双边一次" % COST)
    print("=" * 80)
    print("%-4s %9s %7s %10s %10s %10s %10s" % ("N", "rankIC", "t", "Top10%毛", "Top10%净", "Q5-Q1毛", "Q5-Q1净"))
    rows = []
    for k in range(1, 11):
        y = np.asarray(Y[k], dtype=np.float32)
        ics, hi, q1, q5 = [], [], [], []
        for bi in ok:
            ii = order[bounds[bi]:bounds[bi + 1]]
            c0, y0 = comp[ii], y[ii]
            if y0.std() < 1e-9:
                continue
            ics.append(np.corrcoef(ranks(c0), ranks(y0))[0, 1])
            q = np.array_split(np.argsort(c0), 5)
            top = q[-1][-max(1, len(q[-1]) // 2):]
            hi.append(y0[top].mean())
            q1.append(y0[q[0]].mean())
            q5.append(y0[q[-1]].mean())
        ics = np.array(ics)
        mu, se = ics.mean(), ics.std(ddof=1) / math.sqrt(len(ics))
        print("%-4d %+9.4f %7.2f %9.3f%% %9.3f%% %9.3f%% %9.3f%%"
              % (k, mu, mu / se if se else 0, np.mean(hi), np.mean(hi) - COST,
                 np.mean(q5) - np.mean(q1), np.mean(q5) - np.mean(q1) - COST))
        rows.append(dict(n=k, ic=round(float(mu), 4), t=round(float(mu / se), 2) if se else 0,
                         hi=round(float(np.mean(hi)), 3), hin=round(float(np.mean(hi) - COST), 3),
                         q51=round(float(np.mean(q5) - np.mean(q1)), 3)))
    json.dump(dict(days=int(len(ok)), samples=int(len(D["d"])), stocks=nstock, rows=rows),
              open(os.path.join(HERE, "holdN.json"), "w"), ensure_ascii=False, indent=1)
    say("完成 %.0fs" % (time.time() - t0))


if __name__ == "__main__":
    main()
