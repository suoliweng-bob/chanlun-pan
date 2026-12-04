# -*- coding: utf-8 -*-
"""dual 榜分年拆解（宽度缓存到 cache/breadth.npy，避免重算）。"""
import numpy as np, json, io, os
K=6
z=np.load('nfq_samples.npz')
d,t,b,f,oo,ok,ch,sk=z['d'],z['t'],z['b'],z['f'],z['oo'],z['ok'],z['ch'],z['sk']
m=np.isfinite(f[:,3])&(ok[:,3]==1)&(ch>=1)&(ch<=9)
net=f[m,3]-oo[m]-0.15
tt,bb,dd,ss=t[m].astype(np.int8),b[m].astype(np.int8),d[m].astype(np.int16),sk[m].astype(np.int16)
gi=np.where(tt==0,bb,np.where(tt==1,5+bb,10+bb))
cells=json.load(io.open('maxexp.json',encoding='utf-8'))['cells']
E_MED=np.zeros(15);E_MEAN=np.zeros(15)
for tag,o in (('A',0),('B',5),('C',10)):
    for i,r in cells[tag].items():
        g=o+int(i);E_MED[g],E_MEAN[g]=r[0],r[3]
atrp=np.load('cache/atr_pct.npz')['atr'][ss,dd]
DAYDATE=z['day']
CP='cache/breadth.npy'
if os.path.exists(CP):
    arr=np.load(CP); sd=arr[0].astype(np.int64); br=arr[1]
else:
    a=np.load('_bars_mm.npy',mmap_mode='r'); meta=json.load(io.open('_bars_mm.json',encoding='utf-8'))
    off,ncode=meta['offsets'],len(meta['codes'])
    sd=np.sort(np.unique(a[off[0]:off[1],0].astype(np.int64)))
    tot=np.zeros(len(sd)); up=np.zeros(len(sd))
    for i in range(ncode):
        blk=a[off[i]:off[i+1]]
        if blk.shape[0]<21: continue
        dv,cc=blk[:,0].astype(np.int64),blk[:,4]
        ma=np.convolve(cc,np.ones(20)/20.0,mode='valid'); okma=cc[19:]>ma
        pos=np.searchsorted(sd,dv[19:]); v=pos<len(sd); pos,okma=pos[v],okma[v]
        tot+=np.bincount(pos,minlength=len(sd)); up+=np.bincount(pos[okma],minlength=len(sd))
    br=np.where(tot>0,up/np.maximum(tot,1),np.nan); np.save(CP,np.vstack([sd,br]))
dayidx={int(sd[i]):float(br[i]) for i in range(len(sd)) if not np.isnan(br[i])}
order=np.argsort(dd,kind='stable'); dd_s=dd[order]
uniq,starts=np.unique(dd_s,return_index=True); ends=np.append(starts[1:],len(dd_s))
groups={int(uniq[i]):order[starts[i]:ends[i]] for i in range(len(uniq))}
def pick(day,score):
    idx=groups[day]; g=gi[idx]; gs=np.unique(g)
    best=sorted(gs,key=lambda x:-score[x])[0]
    w=np.where(g==best)[0]
    return idx[w[np.argsort(atrp[idx[w]])][:K]]
def series(mode):
    out,dates=[],[]; prev=None
    for day in sorted(groups):
        if len(groups[day])<20: prev=day; continue
        b0=dayidx.get(int(DAYDATE[prev]),np.nan) if prev is not None else np.nan
        if mode=='mean': sc=E_MEAN
        elif mode=='med': sc=E_MED
        else: sc=E_MEAN if (not np.isnan(b0) and b0>=0.4) else E_MED
        s=pick(day,sc); out.append(net[s].mean()); dates.append(int(DAYDATE[day])); prev=day
    return np.array(out),np.array(dates)
R={}
for mo in ('mean','med','dual'): R[mo]=series(mo)
print('年份  n   mean     med      dual     dual-mean')
for y in range(2021,2027):
    row=[]
    base=R['mean'][1]//10000
    w=base==y
    if w.sum()<20: continue
    a,b2,c=R['mean'][0][w],R['med'][0][w],R['dual'][0][w]
    print('%d %4d %+.3f%% %+.3f%% %+.3f%% %+.3fpp' % (y,w.sum(),a.mean(),b2.mean(),c.mean(),(c-a).mean()))
for mo in ('mean','med','dual'):
    v=R[mo][0]; print('%-5s 全期均值%+.4f%% 中位%+.4f%% 最差日%+.2f%%'%(mo,v.mean(),np.median(v),v.min()))
# 弱市/强市分段
b_all=R['mean'][1]//10000
