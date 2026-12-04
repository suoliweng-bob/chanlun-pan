# -*- coding: utf-8 -*-
"""类比定价（k-NN analog）：用历史相似样本给当下这只票一个期望。

特征（全部来自样本库，尺度无关）：
  距失效% fd、量比 log(vr)、当日涨幅 chg、加分 b、结构档 onehot(t)
标签：次日开盘买入、T+1 收盘卖出的净收益（%，已含隔夜跳空折算）

验证：走样本外。查询日只允许用「10 个交易日之前」的样本做邻居（purge），
      邻居权重 = 相似度核 × 时间衰减（半衰期 18 个月）。
输出：IC（预测值与实际收益的相关系数）、十分位收益、多空差。

用法：python3 knn.py [--k 200] [--days 60]
"""
import json, math, os, sys, time
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "samples_all.jsonl")
HALF = 540.0          # 半衰期（自然日）≈18 个月


def say(s):
    print("[%s] %s" % (time.strftime("%H:%M:%S"), s), flush=True)


def load():
    d, c, t, b, fd, vr, chg, oo, f1 = [], [], [], [], [], [], [], [], []
    n = 0
    with open(SRC) as f:
        for line in f:
            n += 1
            o = json.loads(line)
            oo_v = o.get("oo", 0)
            fo = ((1 + o["f"]["1"] / 100.0) / (1 + oo_v / 100.0) - 1) * 100
            d.append(int(o["d"]))
            c.append(int(o["c"]))
            t.append({"A": 0, "B": 1, "C": 2}.get(o["t"], 2))
            b.append(o["b"])
            fd.append(min(max(o.get("fd", 0), -20), 40))
            vr.append(min(math.log1p(max(o.get("vr", 0), 0)), 3))
            chg.append(min(max(o.get("chg", 0), -11), 11))
            oo.append(max(min(oo_v, 10), -10))
            f1.append(fo)
    say("载入 %d 行" % n)
    X = np.array([fd, vr, chg, b, t], dtype=np.float32).T
    # 结构档 onehot
    tt = np.array(t, dtype=np.int8)
    X = np.hstack([X[:, :4], (tt[:, None] == 0).astype(np.float32),
                   (tt[:, None] == 1).astype(np.float32),
                   (tt[:, None] == 2).astype(np.float32)])
    mu, sd = X.mean(0), X.std(0)
    sd[sd == 0] = 1
    X = (X - mu) / sd
    return dict(X=X, d=np.array(d, dtype=np.int32), c=np.array(c, dtype=np.int32),
                y=np.array(f1, dtype=np.float32), oo=np.array(oo, dtype=np.float32))


def main():
    K = 200
    ndays = 60
    if "--k" in sys.argv:
        K = int(sys.argv[sys.argv.index("--k") + 1])
    if "--days" in sys.argv:
        ndays = int(sys.argv[sys.argv.index("--days") + 1])
    t0 = time.time()
    D = load()
    X, dt, y = D["X"], D["d"], D["y"]
    EX = "--excess" in sys.argv
    if EX:
        # 横截面口径：每只票的收益减去「当日全市场均值」，只留选股信息，剔掉大盘涨跌
        tot = {}; cnt = {}
        for di, yv in zip(dt.tolist(), y.tolist()):
            tot[di] = tot.get(di, 0.0) + yv
            cnt[di] = cnt.get(di, 0) + 1
        mu = np.array([tot[di] / cnt[di] for di in dt], dtype=np.float32)
        y = (y - mu).astype(np.float32)
    uniq = np.unique(dt)
    qdays = uniq[-ndays:]
    preds, acts, qds = [], [], []
    for qdi, qd in enumerate(qdays):
        cut = dt <= (qd - 100000 * 0)  # 占位
        # purge：只用查询日之前至少 10 个交易日的样本
        pos = np.searchsorted(uniq, qd)
        if pos < 11:
            continue
        purge_day = uniq[pos - 10]
        mask = dt < purge_day
        if mask.sum() < 100000:
            continue
        Xt, yt, dtt = X[mask], y[mask], dt[mask]
        q = np.where(dt == qd)[0]
        if len(q) == 0:
            continue
        if len(q) > 400:
            q = np.random.RandomState(qd).choice(q, 400, replace=False)
        Q = X[q]
        qn = (Q * Q).sum(1)[:, None]
        best_d = np.full((len(q), K), 1e9, dtype=np.float32)
        best_i = np.zeros((len(q), K), dtype=np.int32)
        B = 100000
        for st0 in range(0, len(Xt), B):
            sub = Xt[st0:st0 + B]
            dd = qn + (sub * sub).sum(1)[None, :] - 2.0 * (Q @ sub.T)
            np.maximum(dd, 0, out=dd)
            if dd.shape[1] >= K:
                idx = np.argpartition(dd, K - 1, axis=1)[:, :K]
                vals = np.take_along_axis(dd, idx, 1)
            else:
                idx = np.tile(np.arange(dd.shape[1]), (len(q), 1))
                vals = dd
            cat_i = np.hstack([best_i, idx.astype(np.int32) + st0])
            cat_d = np.hstack([best_d, vals])
            sel = np.argpartition(cat_d, K - 1, axis=1)[:, :K]
            best_i = np.take_along_axis(cat_i, sel, 1)
            best_d = np.take_along_axis(cat_d, sel, 1)
        order = np.argsort(best_d, 1)
        dsel = np.take_along_axis(best_d, order, 1)
        isel = np.take_along_axis(best_i, order, 1)
        sim = np.exp(-dsel / (np.median(dsel[:, -1:]) + 1e-6))
        age = (qd - dtt[isel]).astype(np.float32)
        decay = np.power(0.5, age / HALF)
        w = sim * decay
        w = w / w.sum(1, keepdims=True)
        pred = (w * yt[isel]).sum(1)
        preds.append(pred)
        acts.append(y[q])
        qds.append(np.full(len(q), qd, dtype=np.int32))
        if qdi % 10 == 0:
            say("查询 %d/%d  日 %d  邻居池 %d" % (qdi + 1, len(qdays), qd, mask.sum()))
    P = np.concatenate(preds)
    A = np.concatenate(acts)
    ic = np.corrcoef(P, A)[0, 1]
    print()
    print("=" * 66)
    print("类比定价 走样本外验证   K=%d  查询日 %d  样本 %d" % (K, len(qdays), len(P)))
    print("=" * 66)
    print("IC（预测 vs 实际 T+1 %s）  %.4f" % ("超额收益" if EX else "净收益", ic))
    order = np.argsort(P)
    n = len(P)
    dec = np.array_split(order, 10)
    print("十分位（按预测期望从低到高）:")
    for i, seg in enumerate(dec):
        print("   D%-2d n=%6d  平均预测 %+7.3f%%  实际 %+7.3f%%  胜率 %.1f%%"
              % (i + 1, len(seg), P[seg].mean(), A[seg].mean(), (A[seg] > 0).mean() * 100))
    top = A[dec[-1]].mean()
    bot = A[dec[0]].mean()
    print("多空差（最高十分位 − 最低十分位）: %+.3f%%" % (top - bot))
    print("整体实际均值 %+.3f%%   预测均值 %+.3f%%" % (A.mean(), P.mean()))

    # 逐日横截面 Spearman IC（选股能力的正确度量：剔除当天大盘涨跌）
    Qd = np.concatenate(qds)
    ics = []
    for d0 in np.unique(Qd):
        m0 = Qd == d0
        if m0.sum() < 30:
            continue
        p0, a0 = P[m0], A[m0]
        rp = np.argsort(np.argsort(p0)).astype(np.float64)
        ra = np.argsort(np.argsort(a0)).astype(np.float64)
        if rp.std() < 1e-9 or ra.std() < 1e-9:
            continue
        ics.append(np.corrcoef(rp, ra)[0, 1])
    ics = np.array(ics)
    if len(ics):
        se = ics.std(ddof=1) / math.sqrt(len(ics))
        print("逐日 rankIC  均值 %+.4f  标准误 %.4f  正比例 %.0f%%  天数 %d"
              % (ics.mean(), se, (ics > 0).mean() * 100, len(ics)))
        print("  t 值 %+.2f  （|t|>2 才算有选股能力）" % (ics.mean() / se if se else 0))
    say("完成 %.0fs" % (time.time() - t0))


if __name__ == "__main__":
    main()
