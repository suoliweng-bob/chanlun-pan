# -*- coding: utf-8 -*-
"""双榜（按 T-1 市场宽度切换排序键）回测 + 4 天块 bootstrap 显著性。"""
import numpy as np, json, io
K = 6
z = np.load('nfq_samples.npz')
d,t,b,f,oo,ok,ch,sk = z['d'],z['t'],z['b'],z['f'],z['oo'],z['ok'],z['ch'],z['sk']
m = np.isfinite(f[:,3])&(ok[:,3]==1)&(ch>=1)&(ch<=9)
net = f[m,3]-oo[m]-0.15
tt,bb,dd,ss = t[m].astype(np.int8),b[m].astype(np.int8),d[m].astype(np.int16),sk[m].astype(np.int16)
gi = np.where(tt==0,bb,np.where(tt==1,5+bb,10+bb))
cells = json.load(io.open('maxexp.json',encoding='utf-8'))['cells']
E_MED=np.zeros(15); E_MEAN=np.zeros(15); M_MEAN=np.zeros(15)
for tag,off in (('A',0),('B',5),('C',10)):
    for i,r in cells[tag].items():
        g=off+int(i); E_MED[g],E_MEAN[g],M_MEAN[g]=r[0],r[3],r[4]
atrp = np.load('cache/atr_pct.npz')['atr'][ss,dd]
# T-1 宽度
a=np.load('_bars_mm.npy',mmap_mode='r'); meta=json.load(io.open('_bars_mm.json',encoding='utf-8'))
off,ncode=meta['offsets'],len(meta['codes']); sd=np.sort(np.unique(a[off[0]:off[1],0].astype(np.int64)))
tot=np.zeros(len(sd)); up=np.zeros(len(sd))
for i in range(ncode):
    blk=a[off[i]:off[i+1]]
    if blk.shape[0]<21: continue
    dv,cc=blk[:,0],blk[:,4]
    ma=np.convolve(cc,np.ones(20)/20.0,mode='valid'); okma=cc[19:]>ma
    pos=np.searchsorted(sd,dv[19:]); v=pos<len(sd); pos,okma=pos[v],okma[v]
    tot+=np.bincount(pos,minlength=len(sd)); up+=np.bincount(pos[okma],minlength=len(sd))
br=np.where(tot>0,up/np.maximum(tot,1),np.nan)
dayidx={int(sd[i]):float(br[i]) for i in range(len(sd)) if tot[i]>0}
DAYDATE=z['day']
print('宽度 20261130 = %.4f  宽度天数=%d' % (dayidx.get(20261130,-1),len(dayidx)))
# 按 day 分组索引
order=np.argsort(dd,kind='stable'); dd_s=dd[order]
uniq,starts=np.unique(dd_s,return_index=True); ends=np.append(starts[1:],len(dd_s))
groups={int(uniq[i]):order[starts[i]:ends[i]] for i in range(len(uniq))}
def pick(day, score, topn=1):
    idx=groups[day]; g=gi[idx]
    gs=np.unique(g); best=sorted(gs,key=lambda x:-score[x])[:topn]
    sel=[]
    for gg in best:
        w=np.where(g==gg)[0]; sel.append(idx[w[np.argsort(atrp[idx[w]])][:K]])
    return np.concatenate(sel) if sel else None
def series(mode):
    out=[]; days=[]
    prev=None
    for day in sorted(groups):
        if len(groups[day])<20: prev=day; continue
        b0=dayidx.get(int(DAYDATE[prev]),np.nan) if prev else np.nan
        if mode=='mean': sc=E_MEAN
        elif mode=='med': sc=E_MED
        else: sc=E_MEAN if (not np.isnan(b0) and b0>=0.4) else E_MED
        s=pick(day,sc)
        if s is None: prev=day; continue
        out.append(net[s].mean()); days.append(day); prev=day
    return np.array(out),days
R={}
for mo in ('mean','med','dual'):
    v,days=series(mo); R[mo]=v
    cum=np.cumsum(v); mdd=(cum-np.maximum.accumulate(cum)).min()
    print('%-5s 日数%d 日均%+.4f%% 胜率%.1f%% 累计%+.1f%% 回撤%.1f' % (mo,len(v),v.mean(),(v>0).mean()*100,cum[-1],mdd))
# 4 天块 bootstrap：dual - mean
def boot(x,y,B=4000,blk=4):
    dif=x-y; n=len(dif); rng=np.random.default_rng(7); out=[]
    nb=int(np.ceil(n/blk))
    for _ in range(B):
        st=rng.integers(0,n-blk,nb); sm=np.concatenate([dif[s:s+blk] for s in st])[:n]; out.append(sm.mean())
    return np.percentile(out,[2.5,97.5])
lo,hi=boot(R['dual'],R['mean']); print('dual-mean %+.4fpp CI[%+.4f,%+.4f]'%( (R['dual']-R['mean']).mean(), lo,hi))
lo,hi=boot(R['med'],R['mean']); print('med-mean  %+.4fpp CI[%+.4f,%+.4f]'%( (R['med']-R['mean']).mean(), lo,hi))
