# -*- coding: utf-8 -*-
"""三池口径回测：按格子先验（净均值/净中值/上限）选格，格内按 ATR% 取 K 只。
用途：回答「按净中值排序能否压回撤」。纯口径对比，不引入新特征。"""
import numpy as np, json, sys
K = int(sys.argv[1]) if len(sys.argv) > 1 else 6
z = np.load('nfq_samples.npz')
d, t, b, f, oo, ok, ch, sk = z['d'], z['t'], z['b'], z['f'], z['oo'], z['ok'], z['ch'], z['sk']
m = np.isfinite(f[:,3]) & (ok[:,3]==1) & (ch>=1) & (ch<=9)
net = f[m,3] - oo[m] - 0.15
tt, bb, dd, ss = t[m].astype(np.int8), b[m].astype(np.int8), d[m].astype(np.int16), sk[m].astype(np.int16)
mx = json.load(open('maxexp.json'))
cells = mx['cells'] if 'cells' in mx else mx
def cell_arr(tag, i):
    # cells 结构：{"A":[[...],[...]],"B":...,"C":...}
    return np.array(cells[tag][str(i)], dtype=float)
tags = {'A':0,'B':1,'C':2}
gi = np.where(tt==0, bb, np.where(tt==1, 5+bb, 10+bb))
# 建 15 格统计表
def build(idx):
    e_med, e_mean, m_mean = np.zeros(15), np.zeros(15), np.zeros(15)
    for tag,ti in tags.items():
        for i in range(len(cells[tag])):
            r = cell_arr(tag,i)
            g = ti*5+i if ti<2 else 10+i
            e_med[g], e_mean[g], m_mean[g] = r[0], r[3], r[4]
    return [e_med, e_mean, m_mean][idx]
atr = np.load('cache/atr_pct.npz')['atr']
atrp = atr[ss, dd]
uroll = np.unique(dd)
def run(score, name, topn=1):
    daily, ratios = [], []
    for day in uroll:
        w = dd==day
        if w.sum() < 20: continue
        gs = np.unique(gi[w])
        gsc = {g: score[g] for g in gs}
        best = sorted(gsc, key=lambda g: -gsc[g])[:topn]
        sel = []
        for g in best:
            ww = w & (gi==g)
            idxs = np.where(ww)[0]
            ii = idxs[np.argsort(atrp[idxs])][:K]
            sel.append(ii)
        if not sel: continue
        sel = np.concatenate(sel)
        daily.append(net[sel].mean()); ratios.append(len(sel))
    daily = np.array(daily)
    cum = np.cumsum(daily)  # 单位 %，每日等权
    peak = np.maximum.accumulate(cum); mdd = (cum-peak).min()
    # 年化：1357 交易日按日复利近似
    ann = (np.prod(1+daily/100.0)**(252/len(daily))-1)*100
    return dict(name=name, days=len(daily), mean=round(daily.mean(),3),
                win=round((daily>0).mean()*100,1), cum=round(cum[-1],1),
                mdd=round(mdd,1), ann=round(ann,1), avg_pick=round(np.mean(ratios),1))
res = [run(build(1),'净均值排序'), run(build(0),'净中值排序'), run(build(2),'上限排序')]
base = run(np.zeros(15),'全市场基线')
res.append(base)
for r in res: print(r)
# 双榜：用当日选中格的净收益符号做「涨/跌市」代理不合适，另按 regime 数据另跑
