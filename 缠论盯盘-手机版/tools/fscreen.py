# -*- coding: utf-8 -*-
"""单因子筛查（横截面）：从 samples_all.jsonl 单遍流式构造滚动特征，逐日算 rankIC。

特征全部只用「T 日及之前」的数据（用收益率累乘重建指数，规避按年前复权假跳空）：
  rev1 当日涨幅 / rev5 / rev20 累计收益 / gap1 当日跳空 / gap5 5日跳空累计
  vol20 20日涨幅标准差 / bias20 BIAS20 / d20h 距20日高点
  vr 量比 / fd 距失效% / b 加分 / t 结构档(A=2,B=1,C=0)
标签 y = 次日开盘买入、T+1 收盘卖出（f1 - oo，%）

输出：逐日 rankIC 均值、t 值、正比例、五分位多空差（毛/净 0.15%）。
"""
import json, math, os, time
from array import array
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "samples_all.jsonl")
# gap1/gap5 已剔除：样本里的 oo 是「次日跳空」，而标签 y = f1 - oo 里也含 oo，
# 拿它当特征等于把标签的一部分喂给模型（IC=-0.11 是泄漏，不是信号）
FEATS = ["rev1", "rev5", "rev20", "vol20", "bias20", "d20h", "vr", "fd", "b", "t"]


def say(s):
    print("[%s] %s" % (time.strftime("%H:%M:%S"), s), flush=True)


def build():
    dt, y, F = array("i"), array("f"), {k: array("f") for k in FEATS}
    cur, pi, chg, oo = None, [], [], []
    n = 0
    with open(SRC) as f:
        for line in f:
            o = json.loads(line)
            c = o["c"]
            if c != cur:
                cur, pi, chg, oo = c, [], [], []
            g = o["chg"]
            ov = o.get("oo", 0.0)
            p = (pi[-1] if pi else 1.0) * (1 + g / 100.0)
            pi.append(p)
            chg.append(g)
            oo.append(ov)
            rev5 = (p / pi[-6] - 1) * 100 if len(pi) >= 6 else 0.0
            rev20 = (p / pi[-21] - 1) * 100 if len(pi) >= 21 else 0.0
            k20 = chg[-20:]
            vol20 = float(np.std(k20)) if len(k20) > 1 else 0.0
            ps = np.array(pi[-20:])
            dt.append(int(o["d"]))
            y.append(o["f"]["1"] - ov)
            F["rev1"].append(g)
            F["rev5"].append(rev5)
            F["rev20"].append(rev20)
            F["vol20"].append(vol20)
            F["bias20"].append((p / ps.mean() - 1) * 100)
            F["d20h"].append((p / ps.max() - 1) * 100)
            F["vr"].append(o.get("vr", 0.0))
            F["fd"].append(o.get("fd", 0.0))
            F["b"].append(o["b"])
            F["t"].append({"A": 2, "B": 1, "C": 0}.get(o["t"], 0))
            n += 1
            if n % 1000000 == 0:
                say("构造 %d 万行" % (n // 10000))
    out = dict(d=np.frombuffer(dt, dtype=np.int32), y=np.frombuffer(y, dtype=np.float32))
    for k in FEATS:
        out[k] = np.frombuffer(F[k], dtype=np.float32)
    return out


def ranks(a):
    o = np.argsort(a, kind="stable")
    r = np.empty(len(a), dtype=np.float64)
    r[o] = np.arange(len(a))
    return r


def main():
    t0 = time.time()
    D = build()
    say("构造完成 %.0fs  样本 %d" % (time.time() - t0, len(D["y"])))
    days = np.unique(D["d"])
    y = D["y"]
    order = np.argsort(D["d"], kind="stable")
    bounds = np.searchsorted(D["d"][order], days)
    bounds = np.append(bounds, len(order))
    print()
    print("=" * 78)
    print("单因子横截面 rankIC   （标签：次日开盘买、T+1 收盘卖，含跳空）")
    print("=" * 78)
    print("%-8s %8s %7s %7s %7s %10s %10s" % ("因子", "rankIC", "t值", "正比例", "天数", "Q5-Q1毛", "Q5-Q1净"))
    res = []
    for k in FEATS:
        x = D[k]
        ics, spreads = [], []
        for bi in range(len(days)):
            ii = order[bounds[bi]:bounds[bi + 1]]
            if len(ii) < 300:
                continue
            xv, yv = x[ii], y[ii]
            if xv.std() < 1e-9:
                continue
            ics.append(np.corrcoef(ranks(xv), ranks(yv))[0, 1])
            q = np.array_split(np.argsort(xv), 5)
            spreads.append(yv[q[-1]].mean() - yv[q[0]].mean())
        ics = np.array(ics)
        if len(ics) < 20:
            continue
        mu, se = ics.mean(), ics.std(ddof=1) / math.sqrt(len(ics))
        sp = float(np.mean(spreads))
        res.append((k, mu, se))
        print("%-8s %+8.4f %7.2f %6.0f%% %7d %9.3f%% %9.3f%%"
              % (k, mu, mu / se if se else 0, (ics > 0).mean() * 100, len(ics), sp, sp - 0.15))
    print()
    ok = [r for r in res if abs(r[1]) >= 0.02 and abs(r[1] / r[2]) >= 3]
    print("过线（|rankIC|≥0.02 且 |t|≥3）: %s"
          % (", ".join("%s(%+.3f)" % (r[0], r[1]) for r in ok) or "无"))
    print("总样本 %d   交易日 %d   成本 0.15%% 双边" % (len(y), len(days)))
    print("说明：样本内筛查，未做 holdout；只用于挑因子，不能当成可交易收益。")
    say("完成 %.0fs" % (time.time() - t0))


if __name__ == "__main__":
    main()
