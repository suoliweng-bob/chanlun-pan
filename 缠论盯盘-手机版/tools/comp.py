# -*- coding: utf-8 -*-
"""多因子合成验证：每日截面 z 分数 → 固定方向等权/IC 加权合成 → 分组 + 持有期净收益。

方向按经济含义固定（不用样本内 IC 定方向，避免过拟合）：
  反转族（rev1/rev5/rev20）、BIAS、量比、波动 —— 高值→低收益，取负号
  d20h（距20日高点，越接近高点越差）、fd（距失效越远越好？实测负向）、b、t —— 取负号
"""
import json, math, os, time
from array import array
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "samples_all.jsonl")
FEATS = [("rev1", -1), ("rev5", -1), ("rev20", -1), ("vol20", -1), ("bias20", -1),
         ("d20h", -1), ("vr", -1), ("fd", -1)]
COST = 0.15


def say(s):
    print("[%s] %s" % (time.strftime("%H:%M:%S"), s), flush=True)


def build():
    dt = array("i")
    F = {k: array("f") for k, _ in FEATS}
    Y = {k: array("f") for k in (1, 2, 3, 4)}
    cur, pi, chg = None, [], []
    n = 0
    with open(SRC) as f:
        for line in f:
            o = json.loads(line)
            c = o["c"]
            if c != cur:
                cur, pi, chg = c, [], []
            g = o["chg"]
            ov = o.get("oo", 0.0)
            p = (pi[-1] if pi else 1.0) * (1 + g / 100.0)
            pi.append(p)
            chg.append(g)
            k20 = chg[-20:]
            ps = np.array(pi[-20:])
            dt.append(int(o["d"]))
            F["rev1"].append(g)
            F["rev5"].append((p / pi[-6] - 1) * 100 if len(pi) >= 6 else 0.0)
            F["rev20"].append((p / pi[-21] - 1) * 100 if len(pi) >= 21 else 0.0)
            F["vol20"].append(float(np.std(k20)) if len(k20) > 1 else 0.0)
            F["bias20"].append((p / ps.mean() - 1) * 100)
            F["d20h"].append((p / ps.max() - 1) * 100)
            F["vr"].append(min(max(o.get("vr", 0.0), 0.0), 20.0))
            F["fd"].append(o.get("fd", 0.0))
            for k in (1, 2, 3, 4):
                Y[k].append(o["f"][str(k)] - ov)     # 开盘买入口径
            n += 1
            if n % 1000000 == 0:
                say("构造 %d 万" % (n // 10000))
    out = dict(d=np.frombuffer(dt, dtype=np.int32))
    for k, _ in FEATS:
        out[k] = np.frombuffer(F[k], dtype=np.float32)
    for k in (1, 2, 3, 4):
        out["y%d" % k] = np.frombuffer(Y[k], dtype=np.float32)
    return out


def main():
    t0 = time.time()
    D = build()
    say("构造完成 %.0fs" % (time.time() - t0))
    days = np.unique(D["d"])
    order = np.argsort(D["d"], kind="stable")
    bounds = np.append(np.searchsorted(D["d"][order], days), len(order))

    # 每日截面 z 分数 → 合成
    comp = np.zeros(len(D["d"]), dtype=np.float32)
    ok_days = []
    for bi in range(len(days)):
        ii = order[bounds[bi]:bounds[bi + 1]]
        if len(ii) < 300:
            continue
        sc = np.zeros(len(ii), dtype=np.float64)
        for k, sg in FEATS:
            x = D[k][ii].astype(np.float64)
            sd = x.std()
            if sd < 1e-9:
                continue
            z = (x - x.mean()) / sd
            z = np.clip(z, -3, 3)
            sc += sg * z
        comp[ii] = sc / len(FEATS)
        ok_days.append(bi)

    def ranks(a):
        o = np.argsort(a, kind="stable")
        r = np.empty(len(a))
        r[o] = np.arange(len(a))
        return r

    print()
    print("=" * 76)
    print("多因子合成（8 因子，方向固定，每日截面 z 等权）  成本 %.2f%% 双边" % COST)
    print("=" * 76)
    for k in (1, 2, 3, 4):
        y = D["y%d" % k]
        ics, q1, q5, dec_hi = [], [], [], []
        for bi in ok_days:
            ii = order[bounds[bi]:bounds[bi + 1]]
            c0, y0 = comp[ii], y[ii]
            ics.append(np.corrcoef(ranks(c0), ranks(y0))[0, 1])
            q = np.array_split(np.argsort(c0), 5)
            q1.append(y0[q[0]].mean())
            q5.append(y0[q[-1]].mean())
            dec_hi.append(y0[q[-1][-max(1, len(q[-1]) // 2):]].mean())  # 最高 10%
        ics = np.array(ics)
        mu, se = ics.mean(), ics.std(ddof=1) / math.sqrt(len(ics))
        print("T+%d  rankIC %+.4f  t %+6.2f   Q5-Q1 毛 %+.3f%% 净 %+.3f%%   Q1(最低) %+.3f%%   Top10%% %+.3f%%"
              % (k, mu, mu / se if se else 0, np.mean(q5) - np.mean(q1), np.mean(q5) - np.mean(q1) - COST,
                 np.mean(q1), np.mean(dec_hi)))
    print()
    print("说明：Q5 为合成分数最高组（做多）；Q5-Q1 为多空差。样本内、未中性化，只用于判断「合成后有没有信号」。")
    say("完成 %.0fs" % (time.time() - t0))


if __name__ == "__main__":
    main()
