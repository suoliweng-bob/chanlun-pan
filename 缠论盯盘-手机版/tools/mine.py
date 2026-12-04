# -*- coding: utf-8 -*-
"""高胜簇挖掘（T+1~T+4）：按可解释分箱枚举格子，找「胜率显著高于基准 且 净期望为正」的簇。

判定（不只看胜率，避免用窄目标刷胜率）：
  1. n ≥ 500
  2. 胜率溢价 Δ = p − p0（p0 = 同 N 全样本胜率）≥ 5pp
  3. 净期望 = 平均收益 − 0.15% > 0
  4. Wilson 下限（95%）> p0
  5. BH-FDR(q=0.10) 多重检验校正后仍显著
"""
import glob, json, math, os, time
from array import array
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
BARS = os.path.join(HERE, "cache", "bars")
COST = 0.15
BINS = {
    "rev1": [-100, -3, 0, 3, 6, 100],
    "vol20": [-1, 1.5, 2.5, 3.5, 100],
    "bias20": [-100, -8, -2, 3, 8, 100],
    "vr": [-1, 0.8, 1.5, 2.5, 100],
}


def say(s):
    print("[%s] %s" % (time.strftime("%H:%M:%S"), s), flush=True)


def build():
    dt = array("i")
    F = {k: array("f") for k in BINS}
    Y = {k: array("f") for k in (1, 2, 3, 4)}
    files = sorted(glob.glob(os.path.join(BARS, "*.json")))
    ns = 0
    for fp in files:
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
        chg[1:] = np.where(c[:-1] > 0, (c[1:] / np.where(c[:-1] > 0, c[:-1], 1) - 1) * 100, 0)
        bad = np.abs(chg) > 21
        start = 0
        for t in range(n):
            if bad[t]:
                start = t
                continue
            if t + 4 >= n or t - start < 20:
                continue
            sl = slice(max(start, t - 19), t + 1)
            cs = c[sl]
            if len(cs) < 20:
                continue
            vm = v[max(0, t - 5):t]
            vr = float(v[t] / (vm.mean() + 1e-9)) if len(vm) else 1.0
            dt.append(int(d[t]))
            F["rev1"].append(chg[t])
            F["vol20"].append(float(np.std(chg[t - 19:t + 1])))
            F["bias20"].append((c[t] / cs.mean() - 1) * 100)
            F["vr"].append(min(max(vr, 0), 20))
            oo = o[t + 1]
            for k in (1, 2, 3, 4):
                Y[k].append((c[t + k] / oo - 1) * 100)
        ns += 1
    D = {k: np.frombuffer(a, dtype=np.float32) for k, a in F.items()}
    D["d"] = np.frombuffer(dt, dtype=np.int32)
    for k in (1, 2, 3, 4):
        D["y%d" % k] = np.frombuffer(Y[k], dtype=np.float32)
    return D, ns


def wilson(p, n, z=1.96):
    if n <= 0:
        return 0.0, 0.0
    d = 1 + z * z / n
    c = (p + z * z / (2 * n)) / d
    h = z * math.sqrt(p * (1 - p) / n + z * z / (4 * n * n)) / d
    return c - h, c + h


def main():
    t0 = time.time()
    D, ns = build()
    say("构造完成 %.0fs 股票 %d 样本 %d" % (time.time() - t0, ns, len(D["d"])))

    keys = list(BINS)
    codes = []
    lbl = {}
    for k in keys:
        e = np.array(BINS[k], dtype=np.float32)
        idx = np.clip(np.searchsorted(e, D[k], side="right") - 1, 0, len(e) - 2)
        codes.append(idx.astype(np.int32))
        lbl[k] = ["%g~%g" % (e[i], e[i + 1]) for i in range(len(e) - 1)]
    cell = np.zeros(len(codes[0]), dtype=np.int32)
    mult = 1
    for c0 in reversed(codes):
        cell = cell + c0 * mult
        mult *= (c0.max() + 1)

    out = {}
    print()
    for N in (1, 2, 3, 4):
        y = D["y%d" % N]
        p0 = float((y > 0).mean())
        m0 = float(y.mean())
        print("=" * 84)
        print("T+%d  基准胜率 %.2f%%  基准均值 %+.3f%%（扣费净 %+.3f%%）  样本 %d"
              % (N, p0 * 100, m0, m0 - COST, len(y)))
        print("=" * 84)
        rows = []
        for cv in np.unique(cell):
            m = cell == cv
            n = int(m.sum())
            if n < 500:
                continue
            yy = y[m]
            p = float((yy > 0).mean())
            lo, hi = wilson(p, n)
            delta = (p - p0) * 100
            net = float(yy.mean()) - COST
            # 各维名称
            t = int(cv)
            nm = []
            for k in reversed(keys):
                kk = t % len(lbl[k])
                t //= len(lbl[k])
                nm.append("%s %s" % (k, lbl[k][kk]))
            rows.append(dict(n=n, p=p, lo=lo, delta=delta, net=net, name=" · ".join(nm)))
        # BH-FDR
        rows.sort(key=lambda r: -r["delta"])
        mtests = len(rows)
        keep = []
        for i, r in enumerate(rows):
            z = (r["p"] - p0) / math.sqrt(max(p0 * (1 - p0), 1e-9) / r["n"])
            r["z"] = z
            r["q"] = min(1.0, (r["delta"] > 0 and 1.0 or 1.0) * 0)
        # 用 z 值做 BH：从大到小累计
        mm = len(rows)
        passed = []
        for i, r in enumerate(rows):
            pv = 0.5 * math.erfc(r["z"] / math.sqrt(2))
            r["pv"] = pv
        for i in range(mm - 1, -1, -1):
            if rows[i]["pv"] <= 0.10 * (i + 1) / mm:
                for j in range(i + 1):
                    rows[j]["bh"] = True
                break
        good = [r for r in rows if r.get("bh") and r["delta"] >= 5 and r["net"] > 0 and r["lo"] * 100 > p0 * 100]
        print("枚举 %d 格（n≥500），过线 %d 格（Δ≥5pp 且 净>0 且 Wilson下限>基准 且 BH 校正后显著）" % (mm, len(good)))
        for r in good[:12]:
            print("  n=%5d 胜率 %5.2f%%（Δ %+5.2fpp，下限 %5.2f%%）净 %+.3f%%  ｜ %s"
                  % (r["n"], r["p"] * 100, r["delta"], r["lo"] * 100, r["net"], r["name"]))
        out["T%d" % N] = dict(base=round(p0 * 100, 2), cells=mm, good=len(good),
                              top=[{k: (round(v, 3) if isinstance(v, float) else v) for k, v in r.items()
                                    if k in ("n", "p", "delta", "net", "lo", "name")} for r in good[:20]])
    json.dump(out, open(os.path.join(HERE, "clusters.json"), "w"), ensure_ascii=False, indent=1)
    say("完成 %.0fs" % (time.time() - t0))


if __name__ == "__main__":
    main()
