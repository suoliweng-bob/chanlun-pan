# -*- coding: utf-8 -*-
"""第 1 步：三条标签回算（MFE@4 / net@k / excess@k）。

为什么只有三条：
  扫描要知道「会不会动」→ MFE@4（未来 4 日最大有利变动）
  入选要知道「动了赚不赚」→ net@k（扣双边成本后的收益）
  观察/战法要比「比同池强多少」→ excess@k（减去当日池中位数）
  其余一切指标都从这三条派生，不再各自定义一套，避免五个模块五个口径。

关键口径：
  · 全部按「尾盘照价买」定锚：今收 C[t]，隔夜收益用 open[t+1]，多日收益用 C[t+k]。
  · 净收益一律扣 COST=0.15%（双边），胜率定义为 net>0，不是 ret>0。
  · 标签只允许用 t 及以前的信息定锚，收益取 t 之后，无前视。
  · 全量标签只算创业板（只做创业板），全市场只留逐日聚合，控制体积。
"""
import glob
import io
import json
import os

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, "cache", "bars_nfq")
WIN = 520
DENSE = 3000
COST = 0.15 / 100.0
KS = (1, 2, 3, 4)


def load():
    rows, dates = {}, set()
    for fp in sorted(glob.glob(os.path.join(CACHE, "*.json"))):
        code = os.path.basename(fp)[:-5]
        try:
            d = json.load(io.open(fp, encoding="utf-8"))[-WIN:]
        except Exception:
            continue
        if d:
            rows[code] = d
            dates.update(x[0] for x in d)
    dates = sorted(dates)
    di = {d: i for i, d in enumerate(dates)}
    codes = sorted(rows)
    C = np.full((len(codes), len(dates)), np.nan)
    O = np.full((len(codes), len(dates)), np.nan)
    H = np.full((len(codes), len(dates)), np.nan)
    L = np.full((len(codes), len(dates)), np.nan)
    for i, c in enumerate(codes):
        for x in rows[c]:
            j = di[x[0]]
            O[i, j] = float(x[1])
            H[i, j] = float(x[2])
            L[i, j] = float(x[3])
            C[i, j] = float(x[4])
    return codes, dates, O, H, L, C


def build(O, H, L, C):
    n, T = C.shape
    r = {}
    r["on1"] = np.full((n, T), np.nan)
    r["on1"][:, :-1] = O[:, 1:] / C[:, :-1] - 1.0
    for k in KS:
        a = np.full((n, T), np.nan)
        a[:, :-k] = C[:, k:] / C[:, :-k] - 1.0
        r["r%d" % k] = a
    mfe = np.full((n, T), np.nan)
    mae = np.full((n, T), np.nan)
    for k in KS:
        hh = np.full((n, T), np.nan)
        ll = np.full((n, T), np.nan)
        for j in range(1, k + 1):
            hh[:, :-k] = np.fmax(hh[:, :-k], H[:, j:j + C.shape[1] - k])
            ll[:, :-k] = np.fmin(ll[:, :-k], L[:, j:j + C.shape[1] - k])
        mfe = np.where(np.isnan(mfe), hh / C - 1.0, np.fmax(mfe, hh / C - 1.0))
        mae = np.where(np.isnan(mae), ll / C - 1.0, np.fmin(mae, ll / C - 1.0))
    r["mfe4"] = mfe
    r["mae4"] = mae
    return r


def main():
    codes, dates, O, H, L, C = load()
    n, T0 = C.shape
    R = np.full((n, T0), np.nan)
    R[:, 1:] = C[:, 1:] / C[:, :-1] - 1.0
    R[np.abs(R) > 0.5] = np.nan
    keep = [j for j in range(T0) if (~np.isnan(R[:, j])).sum() >= DENSE]
    a, b = keep[0], keep[-1] + 1
    # 去掉最后一个不完整的当日（今天盘中半日线）
    C, O, H, L = C[:, a:b], O[:, a:b], H[:, a:b], L[:, a:b]
    dd = dates[a:b]
    n, T = C.shape
    print("面板 %d 只 × %d 日（%s ~ %s）" % (n, T, dd[0], dd[-1]))

    lab = build(O, H, L, C)
    cyb = np.array([c[:2] in ("30",) for c in codes])

    # 同池超额：全市场当日中位数（选股池口径一致，不用创业板单独中位数以外的口径）
    for k in KS:
        med = np.nanmedian(lab["r%d" % k], axis=0)
        lab["x%d" % k] = lab["r%d" % k] - med[None, :]
    med_on = np.nanmedian(lab["on1"], axis=0)
    lab["x_on"] = lab["on1"] - med_on[None, :]

    print("\n=== 基准率（创业板，扣成本 0.15%%，N=%d 个观测）===" % int(np.isfinite(lab["r1"][cyb]).sum()))
    summ = {}
    for nm, key in (("隔夜 open/close", "on1"), ("T+1 收盘", "r1"), ("T+2", "r2"), ("T+3", "r3"), ("T+4", "r4")):
        v = lab[key][cyb]
        v = v[np.isfinite(v)]
        nv = v - COST
        w = nv[nv > 0]
        l = nv[nv <= 0]
        summ[key] = dict(n=int(v.size), mean=round(float(v.mean()) * 100, 3),
                         med=round(float(np.median(v)) * 100, 3),
                         win_raw=round(float((v > 0).mean()) * 100, 2),
                         win_net=round(float((nv > 0).mean()) * 100, 2),
                         aw=round(float(w.mean()) * 100, 3) if w.size else 0,
                         al=round(float(l.mean()) * 100, 3) if l.size else 0,
                         payoff=round(float(w.mean() / abs(l.mean())), 2) if w.size and l.size else None)
        print("  %-14s 均值%+6.2f%% 中位%+6.2f%% 胜率(原)%5.1f%% 胜率(净)%5.1f%% 赔率%4.2f"
              % (nm, summ[key]["mean"], summ[key]["med"], summ[key]["win_raw"],
                 summ[key]["win_net"], summ[key]["payoff"]))

    v = lab["mfe4"][cyb]
    v = v[np.isfinite(v)]
    print("\n=== 「会不会动」：MFE@4（创业板）===")
    base = {}
    for th in (3, 5, 7, 10):
        q = float((v >= th / 100.0).mean()) * 100
        base["mfe%d" % th] = round(q, 1)
        print("  4 日内最高摸到 +%2d%% 的概率：%5.1f%%" % (th, q))
    mae = lab["mae4"][cyb]
    mae = mae[np.isfinite(mae)]
    for th in (3, 5, 7):
        print("  4 日内最低破到 -%2d%% 的概率：%5.1f%%" % (th, float((mae <= -th / 100.0).mean()) * 100))

    print("\n=== 收益结构（T+4，创业板，净）===")
    v4 = lab["r4"][cyb]
    v4 = v4[np.isfinite(v4)] - COST
    s = np.sort(v4)
    top5 = s[-int(s.size * 0.05):].sum() / s.sum()
    top10 = s[-int(s.size * 0.10):].sum() / s.sum()
    print("  中位 %+.2f%% ｜ 均值 %+.2f%% ｜ 前 5%% 贡献总收益 %.0f%% ｜ 前 10%% 贡献 %.0f%%"
          % (np.median(s) * 100, s.mean() * 100, top5 * 100, top10 * 100))

    # 逐日聚合（全市场，给产线做环境级基线）
    daily = []
    for j in range(T):
        row = dict(d=dd[j])
        for k in (1, 4):
            x = lab["x%d" % k][:, j]
            x = x[np.isfinite(x)]
            if x.size > 1000:
                row["x%d_p50" % k] = round(float(np.median(x)) * 100, 3)
        row["mfe5"] = round(float(np.nanmean(lab["mfe4"][:, j] >= 0.05)) * 100, 1)
        daily.append(row)

    out = os.path.join(HERE, "labels_cyb.npz")
    np.savez_compressed(out, codes=np.array(codes)[cyb], dates=np.array(dd),
                        **{k: v[cyb].astype(np.float32) for k, v in lab.items()})
    json.dump(dict(panel=[dd[0], dd[-1]], cost=0.15, base=summ, mfe=base, daily=daily[-60:]),
              io.open(os.path.join(HERE, "labels_summary.json"), "w", encoding="utf-8"),
              ensure_ascii=False, indent=1)
    print("\n已写出 %s（%.1f MB）与 labels_summary.json"
          % (os.path.basename(out), os.path.getsize(out) / 1e6))
    return 0


if __name__ == "__main__":
    raise SystemExit(main() or 0)
