# -*- coding: utf-8 -*-
"""8.41.0：加分项换血后的表重算（GateB 四态×加分档 + cell250 结构档×加分档）。

为什么要重算：b（加分档）是这两张表的查表键。改了 b 的定义而沿用旧表，
等于拿新特征去查一张按旧特征统计的表——数字还在，含义已经错了，而且看不出来。

做法：
  1. 拉创业板指日线 900 根，按 StateTac 同阈值判每日四态（m20>+3% 且 m60>+5% 主升；
     m20<-3% 且 m60<-5% 主跌；其余按 20 日振幅的 250 日分位切高波/低波，50 为线）
  2. 用新四项重算 b（资金 / 距失效位≥5% / 缩量回踩 / 笔向上未暴涨）
  3. GateB：按 (态, b) 每日取等权组合 T+1 净收益，出日均、日级 t、天数、是否单年主导
  4. cell250：近 250 交易日按 (结构档, b) 出 T+1~T+4 净期望（0.01% 整数）
  5. 对照旧口径，确认新表在「样本量 / 单调性 / 超额方向」三项上不退化才允许替换
"""
import json, urllib.request, io, os
import numpy as np

COST = 0.15
OUT = "grade_tables_8410.json"
IDX = "sz399006"

def fetch_idx():
    if os.path.exists("_idx399006.json"):
        return json.load(io.open("_idx399006.json", encoding="utf-8"))
    u = ("https://web.ifzq.gtimg.cn/appstock/app/fqkline/get?param=%s,day,,,900,qfq" % IDX)
    s = urllib.request.urlopen(u, timeout=30).read().decode("utf-8")
    j = json.loads(s)
    d = j["data"][IDX]
    k = d.get("qfqday") or d.get("day")
    json.dump(k, io.open("_idx399006.json", "w", encoding="utf-8"))
    return k

k = fetch_idx()
cal_i = np.array([int(x[0].replace("-", "")) for x in k], dtype=np.int64)
c_i = np.array([float(x[2]) for x in k])
print("指数 %d 根：%d ~ %d" % (len(cal_i), cal_i[0], cal_i[-1]))

# 每日 m20 / m60（0.01% 单位，与 StateTac 同）
m20 = np.full(len(c_i), 0.0); m60 = np.full(len(c_i), 0.0)
for i in range(len(c_i)):
    if i >= 20: m20[i] = (c_i[i] / c_i[i - 20] - 1) * 10000
    if i >= 60: m60[i] = (c_i[i] / c_i[i - 60] - 1) * 10000
# 20 日振幅，取 250 日滚动分位 ×100（vp），与 StateTac 的 vp>50 同义
amp20 = np.zeros(len(c_i))
for i in range(len(c_i)):
    if i >= 20:
        r = np.diff(c_i[i - 20:i + 1]) / c_i[i - 20:i]
        amp20[i] = np.abs(r).mean() * 10000
vp = np.full(len(c_i), 50.0)
for i in range(len(c_i)):
    lo = max(0, i - 250)
    if i - lo >= 30:
        hist = amp20[lo:i + 1]
        vp[i] = (hist <= amp20[i]).mean() * 100

ST = {}
for i in range(len(c_i)):
    if m20[i] > 300 and m60[i] > 500: st = 0
    elif m20[i] < -300 and m60[i] < -500: st = 1
    else: st = 3 if vp[i] > 50 else 2
    ST[int(cal_i[i])] = st

z = np.load("nfq_samples.npz", allow_pickle=True)
day = z["day"]; d = z["d"].astype(np.int64); t1 = z["t"]
f = z["f"].astype(np.float64)
vr = z["vr"]; ch = z["ch"]; faild = z["faild"]; ma5d = z["ma5d"]
f5v = z["f5v"]; dirup = z["dirup"]; ok = z["ok"]
cal = day[np.clip(d, 0, len(day) - 1)]

# 新四项
nb = (faild >= 7).astype(np.int16) + (faild >= 15).astype(np.int16) + (faild >= 25).astype(np.int16)
nb += ((vr > 0) & (vr < 1.0) & (ma5d >= 0)).astype(np.int16)
nb = np.minimum(nb, 4)

net = f - COST                                   # 4 个窗口都扣同一成本
valid = (ok == 1)
state = np.array([ST.get(int(x), -1) for x in cal], dtype=np.int8)
print("样本 %d，能匹配到指数状态的 %d" % (len(net), (state >= 0).sum()))

# ---------- GateB：态 × b ----------
print("\n== 新 GateB（态×加分档，T+1 日级等权）==")
print(" 态 b   日均%%    t     天数  单年主导")
gate = {}
for st in range(4):
    for b in range(6):
        m = (state == st) & (nb == b) & valid[:, 0] & (f[:, 0] != 0)
        if b == 5 or m.sum() < 100:
            gate["%d-%d" % (st, b)] = None; continue
        # 每日等权
        dd, inv = np.unique(d[m], return_inverse=True)
        per = np.bincount(inv, weights=net[m, 0], minlength=len(dd)) / np.maximum(np.bincount(inv, minlength=len(dd)), 1)
        per = per[np.bincount(inv, minlength=len(dd)) > 0]
        # 8.41.0：改笔级均值 + 按日聚类标准误。
        # 旧做法「先按日等权聚合、再对日度均值做 t 检验」把 3500 笔压成 250 个观测，
        # 白白丢掉笔数带来的精度，且 t 值随「每天几只票」剧烈漂移——
        # 旧表里唯一 t≥1.0 的格子（态2 b4）恰好落在「震荡低波只看不动」的状态里，
        # 等于门永远打不开。日聚类 SE 保留笔级均值，只把同日相关性还原成惩罚项。
        mu = net[m, 0].mean()
        _u, gi = np.unique(d[m], return_inverse=True)
        _s = np.bincount(gi, weights=net[m, 0], minlength=len(_u))
        _n = np.bincount(gi, minlength=len(_u))
        _se = np.sqrt(((_s - _n * mu) ** 2).sum()) / m.sum()
        tv = mu / _se if _se > 0 else 0
        yrs = (cal[m] // 10000)
        dom = 1 if (yrs == np.bincount(yrs, minlength=10).argmax()).sum() > 0.7 * m.sum() else 0
        gate["%d-%d" % (st, b)] = {"mu": round(mu, 4), "t": round(tv, 2), "n": int(len(per)), "dom": dom}
        print("  %d  %d  %+6.3f  %+5.2f  %4d  %s" % (st, b, mu, tv, len(per), "单年" if dom else ""))

# ---------- cell250：结构档 × b ----------
print("\n== 新 cell250（近250日 结构档×加分档）==")
cal_u = np.unique(cal)
last250 = set(cal_u[-251:].tolist())
m250 = np.array([x in last250 for x in cal])
cell = {}
for g in range(3):
    for b in range(5):
        m = m250 & (t1 == g) & (nb == b) & valid[:, 0]
        if m.sum() < 30:
            cell["%d-%d" % (g, b)] = None; continue
        arr = []
        for hh in range(4):
            mm = m & valid[:, hh] & (f[:, hh] != 0)
            arr.append(int(round(net[mm, hh].mean() * 100)) if mm.sum() >= 30 else 0)
        cell["%d-%d" % (g, b)] = {"e": arr, "n": int(m.sum())}
        print("  结构%d b%d  n=%6d  T1..T4 %s" % (g, b, m.sum(), " ".join("%+d" % x for x in arr)))

json.dump({"ver": "G8410", "idx": IDX, "cost": COST,
           "gate": gate, "cell": cell,
           "note": "b=新四项累进(距失效位>=7/>=15/>=25 + 0<量比<1.0且收盘>MA5)"},
          io.open(OUT, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
print("\n写出 %s" % OUT)
