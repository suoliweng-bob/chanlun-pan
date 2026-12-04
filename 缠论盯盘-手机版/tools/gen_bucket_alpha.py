# -*- coding: utf-8 -*-
"""分桶实测超额表（透明查表，不是 ML）。

背景：8.31.0 把排序键换成同池超额后，发现「格 alpha」只有 15 个离散值
（braw 全格 alp 在 -0.29~+0.16 的窄带内，se 0.010~0.091），
按格 alpha 排序几乎等于在一个很窄的区间里排噪声。
本表把次级差异落到可观察的两个特征上：
  量比 vr 5 档（固定阈值，不随样本漂移）：
    V0 <0.8 缩量 / V1 0.8~1.2 平量 / V2 1.2~1.8 温和放量 /
    V3 1.8~3.0 明显放量 / V4 >=3.0 剧烈放量
  当日涨幅 ch 5 档：
    G0 <-3 大跌 / G1 -3~0 小跌 / G2 0~2 小涨 / G3 2~4 中涨 / G4 >=4 追高
25 个桶 × T+1~T+4 四个窗口，口径与 mkt_nfq.py 完全一致：
  基线 = 同日全池 F（净收益）等权均值；alpha = 桶日均值 - 基线；
  只在当日该桶 >=3 笔的交易日上算，日间等权、日内等权（日聚类）；
  SE = 日差标准差 / sqrt(天数)；有效天数 <30 的桶不参与 BH。
BH 按窗口各做一次（25 个检验），输出 0 / ±1(FDR10%) / ±2(FDR5%)。

用法：
  python3 gen_bucket_alpha.py zigzag   # nfq_samples.npz -> bucket_alpha.json
  python3 gen_bucket_alpha.py strict   # nfq_samples_strict.npz -> bucket_alpha_strict.json
"""
import os
import sys
import json
import math
import time
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))

VR_EDGES = [0.8, 1.2, 1.8, 3.0]
CH_EDGES = [-3.0, 0.0, 2.0, 4.0]
VR_LABELS = ["<0.8", "0.8~1.2", "1.2~1.8", "1.8~3.0", ">=3.0"]
CH_LABELS = ["<-3", "-3~0", "0~2", "2~4", ">=4"]
MINCNT = 3          # 当日该桶至少 3 笔才计入
MINDAYS = 30        # 有效交易日下限（与 clu_stat 一致）


def say(m):
    print("[%s] %s" % (time.strftime("%H:%M:%S"), m), flush=True)


def main(bi):
    if bi not in ("zigzag", "strict"):
        say("用法：gen_bucket_alpha.py zigzag|strict")
        return 2
    src = os.path.join(HERE, "nfq_samples.npz" if bi == "zigzag" else "nfq_samples_strict.npz")
    out = os.path.join(HERE, "bucket_alpha.json" if bi == "zigzag" else "bucket_alpha_strict.json")
    z = np.load(src, allow_pickle=True)
    d = z["d"].astype(np.int64)
    F = z["f"].astype(np.float64)          # 净收益 %（4 窗口）
    R = z["r"].astype(np.float64)          # 0/1 指示位（4 窗口）
    vr = z["vr"].astype(np.float64)
    ch = z["ch"].astype(np.float64)
    ndays = int(d.max()) + 1
    N = len(d)
    # OK：strict npz 没有 ok 字段时默认全部可成交
    OK = z["ok"].astype(np.float64) if "ok" in z.files else np.ones((N, 4), dtype=np.float64)
    bv = np.digitize(vr, VR_EDGES)         # 0..4
    gv = np.digitize(ch, CH_EDGES)         # 0..4
    alld = z["day"] if "day" in z.files else np.arange(ndays)
    say("samples %d days %d bi %s" % (N, len(alld), bi))

    # 同日全池基线（F 口径，OK 过滤），与 mkt_nfq.BASEX 同算法
    basex = []
    for k in range(4):
        s = np.bincount(d, weights=F[:, k] * OK[:, k], minlength=ndays)
        n = np.bincount(d, weights=OK[:, k], minlength=ndays)
        basex.append(np.where(n > 0, s / np.maximum(n, 1), 0.0))

    # 结果容器：[5 vr][5 ch][4 horizon]
    A = np.full((5, 5, 4), np.nan)
    SE = np.full((5, 5, 4), np.nan)
    MED = np.full((5, 5, 4), np.nan)
    WR = np.full((5, 5, 4), np.nan)
    NC = np.zeros((5, 5, 4), dtype=np.int64)
    NDY = np.zeros((5, 5, 4), dtype=np.int64)

    for vi in range(5):
        for gi in range(5):
            base_mask = (bv == vi) & (gv == gi)
            for k in range(4):
                m = base_mask & (OK[:, k] > 0.5)
                NC[vi, gi, k] = int(m.sum())
                if m.sum() < MINCNT * MINDAYS:
                    continue
                dm = d[m]
                fv = F[m, k]
                # 桶内日均值
                cnt = np.bincount(dm, minlength=ndays)
                sm = np.bincount(dm, weights=fv, minlength=ndays)
                valid = cnt >= MINCNT
                if int(valid.sum()) < MINDAYS:
                    continue
                day_bucket = np.where(valid, sm / np.maximum(cnt, 1), 0.0)
                diff = (day_bucket - basex[k])[valid]
                mean = float(diff.mean())
                sd = float(diff.std(ddof=1))
                A[vi, gi, k] = round(mean, 3)
                SE[vi, gi, k] = round(sd / math.sqrt(len(diff)) if sd > 0 else 0.0, 4)
                NDY[vi, gi, k] = int(valid.sum())
                MED[vi, gi, k] = round(float(np.median(fv)), 3)
                WR[vi, gi, k] = round(float(R[m, k].mean()) * 100, 2)

    # BH：每个窗口在 25 个桶上各做一次
    BH = np.zeros((5, 5, 4), dtype=np.int8)
    n_sig = n_pos = n_valid = 0
    for k in range(4):
        cells = []
        for vi in range(5):
            for gi in range(5):
                a, se = A[vi, gi, k], SE[vi, gi, k]
                if not np.isnan(a) and not np.isnan(se) and se > 0:
                    t = a / se
                    p = 2 * (1 - 0.5 * (1 + math.erf(abs(t) / math.sqrt(2))))
                    cells.append((vi, gi, t, p))
        m = len(cells)
        n_valid += m
        order = sorted(range(m), key=lambda i: cells[i][3])
        qs = [1.0] * m
        prev = 1.0
        for rank in range(m - 1, -1, -1):
            i = order[rank]
            val = min(prev, cells[i][3] * m / (rank + 1))
            qs[i] = val
            prev = val
        for i, (vi, gi, t, _p) in enumerate(cells):
            q = qs[i]
            if q <= 0.05:
                BH[vi, gi, k] = 2 if t > 0 else -2
            elif q <= 0.10:
                BH[vi, gi, k] = 1 if t > 0 else -1
            if BH[vi, gi, k]:
                n_sig += 1
                if BH[vi, gi, k] > 0:
                    n_pos += 1

    def nested(a, decimals=3):
        return [[[None if np.isnan(a[vi, gi, k]) else round(float(a[vi, gi, k]), decimals)
                  for k in range(4)] for gi in range(5)] for vi in range(5)]

    lo = A - 1.96 * SE
    hi = A + 1.96 * SE
    tab = dict(
        schema=1,
        version="BUCKET-%s-%d" % (int(alld[-1]), N),
        bi=bi,
        meta=dict(
            vr_edges=VR_EDGES, ch_edges=CH_EDGES,
            vr_labels=VR_LABELS, ch_labels=CH_LABELS,
            sample=N, days=int(len(alld)),
            span=[str(int(alld.min())), str(int(alld.max()))],
            ci="day-clustered", mincnt=MINCNT, mindays=MINDAYS,
            bh=dict(m=n_valid, sig=n_sig, pos=n_pos),
            ts=time.strftime("%Y-%m-%d %H:%M:%S"),
        ),
        n=NDY.tolist(),
        cnt=NC.tolist(),
        wr=nested(WR, 2),
        alp=nested(A, 3),
        alpse=nested(SE, 4),
        lo=nested(lo, 3),
        hi=nested(hi, 3),
        med=nested(MED, 3),
        bh=BH.tolist(),
    )
    json.dump(tab, open(out, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    say("wrote %s | BH m=%d sig=%d pos=%d" % (out, n_valid, n_sig, n_pos))
    # 自检：打印 T+1 一列，方便人工扫一眼方向是否合理
    for vi in range(5):
        row = []
        for gi in range(5):
            a = A[vi, gi, 0]
            row.append("  NA " if np.isnan(a) else ("%+.2f" % a).rjust(6))
        say("T+1 V%d [%s]" % (vi, " ".join(row)))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else ""))
