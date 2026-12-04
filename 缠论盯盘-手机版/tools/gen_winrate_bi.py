#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""按口径重算「结构档 × 加分档 → 净期望」格子表（成本版）。

为什么要有这个：
  winrate.json 是全市场样本（每票每天）统计出来的 15 格表，两套口径共用。
  但 6% 阈值（zigzag）和标准缠论笔（strict）选出来的是两批完全不同的票，
  严格笔的净期望却拿 zigzag 池子的先验在判——这就是「出票隔离了、判定没隔离」。
  本脚本用该口径回放时落盘的「全部候选」明细（_cand_<bi>.jsonl）重算格子表，
  避免只用入选票造成的选择偏差。

口径固定：
  0 点 = 入选当日收盘（与 15:05 尾盘照价买一致）；
  收益 = T+k 收盘 / 当日收盘 - 1，再扣 0.15% 成本（成本版）；
  有效样本 = T+4 有价（和 tactic.py 的 ok 判定一致）；
  r250 = 最近 250 个交易日。

输入：tools/_cand_<bi>.jsonl   （day, code, t1, b, ch, vr）
输出：tools/winrate_<bi>.json   （zigzag 输出 winrate_zigzag_pool.json，不覆盖线上 winrate.json）

用法：python3 gen_winrate_bi.py strict
     python3 gen_winrate_bi.py zigzag
"""
import json
import os
import sys
import time

import numpy as np

from gates import bucket_gate   # 8.34.5：分桶表接产物级质量门

HERE = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
GLB = "ABC"


# 8.46.19：展示窗口（交易日数；None=全样本）
WINS = [("r10", 10), ("r22", 22), ("r66", 66), ("r130", 130), ("r250", 250), ("all", None)]

def load_mm():
    mm = os.path.join(HERE, "_bars_mm.npy")
    mmm = os.path.join(HERE, "_bars_mm.json")
    arr = np.load(mm, mmap_mode="r")
    meta = json.load(open(mmm, encoding="utf-8"))
    return arr, {c: i for i, c in enumerate(meta["codes"])}, meta["offsets"]


def main():
    bi = (sys.argv[1] if len(sys.argv) > 1 else "strict").strip().lower()
    # 8.17.0：优先读 _cand2_（第4列是未压缩 braw 0~5），旧的 _cand_ 只做兜底
    cand_p = os.path.join(HERE, "_cand2_%s.jsonl" % bi)
    if not os.path.exists(cand_p):
        cand_p = os.path.join(HERE, "_cand_%s.jsonl" % bi)
    out_p = os.path.join(HERE, "winrate2_%s.json" % bi)
    # 8.18.0：允许 --cand/--out 指到别处，用少量样本先验证代码路径，
    # 不碰线上表（回放跑到一半时最需要这个：半截样本建出来的表必须是废的，不能顶上去）。
    for _i, _v in enumerate(sys.argv):
        if _v == "--cand" and _i + 1 < len(sys.argv):
            cand_p = sys.argv[_i + 1]
        if _v == "--out" and _i + 1 < len(sys.argv):
            out_p = sys.argv[_i + 1]
    if not os.path.exists(cand_p):
        print("缺少 %s：先用 pick.py --bi %s --dump-cand 跑回放" % (cand_p, bi))
        return 1

    t0 = time.time()
    day, codei, t1, bb, ch, vr = [], [], [], [], [], []
    codes = []
    cidx = {}
    for ln in open(cand_p, encoding="utf-8"):
        p = ln.rstrip("\n").split("\t")
        if len(p) < 6:
            continue
        c = p[1]
        ci = cidx.get(c)
        if ci is None:
            ci = len(codes)
            cidx[c] = ci
            codes.append(c)
        day.append(int(p[0]))
        codei.append(ci)
        t1.append(int(p[2]))
        bb.append(int(p[3]))
        ch.append(float(p[4]))
        vr.append(float(p[5]))
    day = np.array(day, dtype=np.int64)
    codei = np.array(codei, dtype=np.int32)
    t1 = np.array(t1, dtype=np.int8)
    bb = np.array(bb, dtype=np.int8)
    ch = np.array(ch, dtype=np.float32)
    vr = np.array(vr, dtype=np.float32)
    N = len(day)
    print("候选 %d 行 / %d 只 / 解析 %.1fs" % (N, len(codes), time.time() - t0), flush=True)

    arr, midx, moff = load_mm()
    F = np.full((N, 4), np.nan, dtype=np.float32)
    order = np.argsort(codei, kind="stable")
    print("按票算 T+1..T+4 收益 ...", flush=True)
    pos = 0
    while pos < N:
        ci = int(codei[order[pos]])
        j = pos
        while j < N and int(codei[order[j]]) == ci:
            j += 1
        rows_idx = order[pos:j]
        pos = j
        ci2 = midx.get(codes[ci])
        if ci2 is None:
            continue
        blk = arr[moff[ci2]:moff[ci2 + 1]]
        if blk.shape[0] < 2:
            continue
        dts = blk[:, 0].astype(np.int64)
        cls = blk[:, 4]
        dd = day[rows_idx]
        i = np.searchsorted(dts, dd, side="right") - 1
        good = (i >= 0) & (dts[np.clip(i, 0, len(dts) - 1)] == dd)
        for k in range(1, 5):
            jj = i + k
            ok = good & (jj < len(dts))
            base = np.where(good, cls[np.clip(i, 0, len(dts) - 1)], np.nan)
            val = np.where(ok, (cls[np.clip(jj, 0, len(dts) - 1)] / base - 1) * 100 - COST, np.nan)
            F[rows_idx, k - 1] = val
    print("收益完成 %.1fs，有效样本（T+4 有价）%d"
          % (time.time() - t0, int(np.isfinite(F[:, 3]).sum())), flush=True)

    ok = np.isfinite(F[:, 3])
    days_sorted = np.array(sorted(set(day.tolist())), dtype=np.int64)
    last250 = set(days_sorted[-250:].tolist())
    m1y = np.isin(day, list(last250))

    # ---- 8.31.0：同池同日基线 + 按日聚类 ----
    # 以前这里的 t 用「逐笔标准差 / sqrt(笔数)」，等于把同一天几百只票当成独立样本：
    # 实测 704,122 笔的格只有 557 天，日聚类 SE 比朴素口径大 3~6 倍，t 值虚高。
    # 现在所有 t、alpha 都按日聚合（当日该格 ≥3 笔才计一天，日间等权）。
    R = F + COST                                   # 还原成毛收益（%）
    _di_map = {int(v): i for i, v in enumerate(days_sorted)}
    di = np.array([_di_map[int(v)] for v in day], dtype=np.int32)
    ND = len(days_sorted)
    BASE = np.zeros((ND, 4))
    for kk in range(4):
        mk = ok & np.isfinite(R[:, kk])
        s = np.bincount(di[mk], weights=R[mk, kk], minlength=ND)
        c = np.bincount(di[mk], minlength=ND)
        BASE[:, kk] = np.where(c > 0, s / np.maximum(c, 1), 0.0)
    EX = R - BASE[di]

    def _clu(x, dsub, mincnt=3):
        """按日聚类的（日均值, SE, 天数）"""
        cnt = np.bincount(dsub, minlength=ND)
        s = np.bincount(dsub, weights=x, minlength=ND)
        sel = cnt >= mincnt
        if sel.sum() < 30:
            return None
        dm = s[sel] / cnt[sel]
        return float(dm.mean()), float(dm.std(ddof=1) / np.sqrt(sel.sum())), int(sel.sum())

    def _clu2(x, dsub, mincnt=3, minday=2):
        """展示用按日聚类：不设 30 天门槛（LCB 那个门槛会把 10/22 日窗直接判成无 SE）。
        只有 ≥2 天可算才返回，否则 None。"""
        fin = np.isfinite(x)
        if int(fin.sum()) == 0:
            return None
        cnt = np.bincount(dsub[fin], minlength=ND)
        s = np.bincount(dsub[fin], weights=x[fin], minlength=ND)
        sel = cnt >= mincnt
        if int(sel.sum()) < minday:
            return None
        dm = s[sel] / cnt[sel]
        if len(dm) < 2:
            return None
        return float(dm.mean()), float(dm.std(ddof=1) / np.sqrt(len(dm))), int(sel.sum())

    def cell(mask):
        m = mask & ok
        n = int(m.sum())
        if n == 0:
            return None
        e = F[m]                                   # 净（已扣成本）
        r_ = R[m]                                  # 毛
        w = (e > 0).mean(0) * 100
        up = np.where(e > 0, e, np.nan)
        dn = np.where(e <= 0, e, np.nan)
        mu = np.nanmean(e, 0)
        dsub = di[m]
        al, ase, tt = [], [], []
        emu, ese, edn = [], [], []          # 净期望本身的按日聚类（均值, SE, 天数）→ LCB 用
        lo, hi = [], []
        for kk in range(4):
            v = _clu(EX[m, kk], dsub)
            if v:
                al.append(round(v[0], 3)); ase.append(round(v[1], 3))
                tt.append(round(v[0] / v[1], 2) if v[1] > 0 else 0.0)
            else:
                al.append(0.0); ase.append(0.0); tt.append(0.0)
            ve = _clu(e[:, kk], dsub)
            if ve:
                emu.append(round(ve[0], 3)); ese.append(round(ve[1], 3)); edn.append(ve[2])
            else:
                emu.append(round(float(mu[kk]), 2)); ese.append(0.0); edn.append(0)
            vw = _clu((e[:, kk] > 0).astype(np.float64), dsub)
            p = w[kk] / 100.0
            se = vw[1] if vw else 0.0
            lo.append(round(max(0.0, p - 1.96 * se) * 100, 1))
            hi.append(round(min(1.0, p + 1.96 * se) * 100, 1))
        # 中位与最差 10% 用「净」收益，和 exp 同一口径（以前用毛 r_，显示比期望乐观 0.15pp）
        med = [round(float(np.median(e[:, kk])), 2) for kk in range(4)]
        cv10 = [round(float(np.mean(np.sort(e[:, kk])[:max(1, int(n * 0.10))])), 2) for kk in range(4)]
        # 窗口建议：只在按日聚类 t>1.5 的窗口里取期望最大的那个；一个都不显著就退回 T+4
        cand_k = [k for k in range(4) if np.isfinite(tt[k]) and tt[k] > 1.5]
        hold = int(max(cand_k, key=lambda k: mu[k])) + 1 if cand_k else 4
        d = dict(n=n, hold=hold, t=[round(float(x), 2) for x in tt],
                 wr=[round(float(x), 1) for x in w],
                 exp=[round(float(x), 2) for x in mu],
                 expm=emu, expse=ese, expd=edn,
                 alp=al, alpse=ase, med=med, cv10=cv10,
                 pc=[round(float(x), 1) for x in w],   # 本口径收益已扣成本，wr 本身就是成本后胜率
                 lo=lo, hi=hi,
                 up=[round(float(np.nanmean(up[:, k])), 2) if np.isfinite(up[:, k]).any() else None
                     for k in range(4)],
                 dn=[round(float(np.nanmean(dn[:, k])), 2) if np.isfinite(dn[:, k]).any() else None
                     for k in range(4)])
        mm = m & m1y
        n1 = int(mm.sum())
        if n1 >= 30:
            e1 = F[mm]
            r1 = R[mm]
            d1 = di[mm]
            a1 = []; m1 = []; em1 = []; s1 = []; dn1 = []
            for kk in range(4):
                v = _clu(EX[mm, kk], d1)
                a1.append(round(v[0], 3) if v else 0.0)
                m1.append(round(float(np.median(e1[:, kk])), 2))
                ve1 = _clu(e1[:, kk], d1)
                if ve1:
                    em1.append(round(ve1[0], 3)); s1.append(round(ve1[1], 3)); dn1.append(ve1[2])
                else:
                    em1.append(round(float(e1[:, kk].mean()), 2)); s1.append(0.0); dn1.append(0)
            d["r250"] = dict(n=n1,
                             wr=[round(float(x), 1) for x in (e1 > 0).mean(0) * 100],
                             exp=[round(float(x), 2) for x in e1.mean(0)],
                             expm=em1, se=s1, d=dn1,
                             alp=a1, med=m1)
        else:
            d["r250"] = {}
        # 8.46.19：多窗口格子序列——纯展示给用户横向对比，不参与任何判定/排序。
        # 只给 exp / wr / n / wd（覆盖交易日数）/ se（按日聚类），10 日那档的有效样本是
        # 「天数」不是「笔数」，所以 wd 必须跟着数字一起出来，否则 968 笔会骗人。
        dyn = {}
        for _wn, _wk in WINS:
            if _wk is None or len(days_sorted) <= _wk:
                cut = int(days_sorted[0])
            else:
                cut = int(days_sorted[-_wk])
            mw = m & (day >= cut)
            nw = int(mw.sum())
            wd = int(len(np.unique(day[mw]))) if nw else 0
            ew = F[mw]
            xw = EX[mw]
            dw = di[mw]
            _e, _s, _w, _a, _as, _m = [], [], [], [], [], []
            for kk in range(4):
                _e.append(round(float(np.nanmean(ew[:, kk])), 2))          # 与 r250.exp 同口径（原始均值）
                _w.append(round(float(np.nanmean(ew[:, kk] > 0) * 100), 1))
                ve = _clu2(ew[:, kk], dw)                                   # 展示用：不设 30 天门槛
                _s.append(round(ve[1], 3) if ve else 0.0)
                # 9.0.0：同池超额与中位也按窗口算——判定要在同一样本窗里看「比池子好多少」
                va = _clu2(xw[:, kk], dw)
                _a.append(round(va[0], 3) if va else 0.0)
                _as.append(round(va[1], 3) if va else 0.0)
                _m.append(round(float(np.nanmedian(ew[:, kk])), 2) if nw else 0.0)
            dyn[_wn] = dict(n=nw, wd=wd, exp=_e, wr=_w, se=_s,
                            alp=_a, alpse=_as, med=_m,
                            thin=1 if (nw < 30 or wd < 20) else 0)
        d["win"] = dyn
        return d

    # 压缩档（3 if braw>=5 else min(braw,4)），与 pick.py 现有判定用的 b 完全一致
    bcomp = np.where(bb >= 5, 3, np.minimum(bb, 4)).astype(np.int8)
    cells, cells_raw = {}, {}
    for g in range(3):
        for bv in range(5):
            c = cell((t1 == g) & (bcomp == bv))
            if c:
                cells["%s|%d" % (GLB[g], bv)] = c
        for bv in range(6):
            c = cell((t1 == g) & (bb == bv))
            if c:
                cells_raw["%s|%d" % (GLB[g], bv)] = c
    byb, byb_raw, byg = {}, {}, {}
    for bv in range(5):
        c = cell(bcomp == bv)
        if c:
            byb[str(bv)] = c
    for bv in range(6):
        c = cell(bb == bv)
        if c:
            byb_raw[str(bv)] = c
    for g in range(3):
        c = cell(t1 == g)
        if c:
            byg[GLB[g]] = c
    ov = cell(np.ones(N, dtype=bool))

    _n_sample = int(ok.sum())
    _bg, _bpassed = bucket_gate(byb, _n_sample, len(codes))

    out = dict(schema=3, version="%s-braw%d" % (int(days_sorted[-1]), N), cost=COST, bi=bi,
               cells=cells, cells_raw=cells_raw, byb=byb, byb_raw=byb_raw, byg=byg, overall=ov,
               gate_passed=bool(_bpassed),
               bgrade=dict(kind="braw", range=[0, 6], note="cells_raw 用未压缩 5 项分；cells 用压缩档，兼容 pick.py 现有键"),
               meta=dict(sample=_n_sample, rows=int(N), stocks=len(codes), cost=COST,
                         span=[str(int(days_sorted[0])), str(int(days_sorted[-1]))],
                         days=len(days_sorted),
                         source=os.path.basename(cand_p) + " + bars_nfq",
                         gate=_bg,
                         built=time.strftime("%Y-%m-%d %H:%M:%S")))
    # 样本充足度：不足 400 天 / 120 万行的表只配自检，不许覆盖线上（半截回放最容易踩这个）
    thin = len(days_sorted) < 400 or int(ok.sum()) < 1200000
    if thin:
        out["thin"] = 1
        print("[警告] 样本偏少：%d 天 / %d 有效样本——这张表只适合自检，不要覆盖线上表"
              % (len(days_sorted), int(ok.sum())))
    json.dump(out, open(out_p, "w", encoding="utf-8"), ensure_ascii=False, indent=1)

    print("\n== %s 口径 · 未压缩 braw 格子表（扣 %.2f%% 成本）==" % (bi, COST))
    print("%-6s %8s %24s %6s %s" % ("格子", "n", "净期望 T1..T4", "建议持", "t(T1..T4)"))
    for k in sorted(cells_raw):
        c = cells_raw[k]
        print("%-6s %8d %24s %4d天 %s" % (k, c["n"], " ".join("%+.2f" % x for x in c["exp"]),
                                          c["hold"], " ".join("%+.1f" % x for x in c["t"])))
    print("\n-- 压缩档（与 pick.py 现有键一致）--")
    for k in sorted(cells):
        c = cells[k]
        print("%-6s %8d %24s %4d天" % (k, c["n"], " ".join("%+.2f" % x for x in c["exp"]), c["hold"]))
    print("\n写出 %s（%.1fs）" % (os.path.basename(out_p), time.time() - t0))
    return 0


if __name__ == "__main__":
    sys.exit(main())
