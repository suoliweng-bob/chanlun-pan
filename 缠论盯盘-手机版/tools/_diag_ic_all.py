# -*- coding: utf-8 -*-
"""加分表五项方向校验：同一特征在不同加分档内的按日 IC"""
import io, json
import numpy as np
z = np.load('nfq_samples2.npz', mmap_mode='r')
f_all = np.asarray(z['f'])[:, 3].astype(np.float64)
d_all = np.asarray(z['d']).astype(np.int64)
b_all = np.asarray(z['b']).astype(np.int8)
uniq, inv = np.unique(d_all, return_inverse=True)
base = np.bincount(inv, weights=f_all) / np.bincount(inv)
ex = f_all - base[inv]
cut = uniq[int(len(uniq) * 0.6)]
va_day = uniq >= cut

def rank(a):
    o = np.argsort(a, kind='stable'); rk = np.empty(len(a)); rk[o] = np.arange(len(a)); return rk

FE = [('vr','量比'),('ch','当日涨幅'),('f5v','5日主力'),('ind','板块内'),('nprev','涨停家数'),('ma5d','距MA5'),('faild','距失效位')]
print('%-10s %8s %8s %8s %8s' % ('特征','全样本IC','b0 IC','b2 IC','b3 IC'))
out=[]
for k,lab in FE:
    x = np.asarray(z[k]).astype(np.float64)
    row=[lab]
    vals=[]
    for scope,msk in (('all',np.ones(len(x),bool)),('b0',b_all==0),('b2',b_all==2),('b3',b_all==3)):
        ics=[]
        for g in range(len(uniq)):
            if not va_day[g]: continue
            sel=(inv==g)&msk&np.isfinite(x)
            if sel.sum()<30: continue
            rx=rank(x[sel]); ry=rank(ex[sel])
            if rx.std()<1e-12 or ry.std()<1e-12: continue
            ics.append(float(((rx-rx.mean())*(ry-ry.mean())).mean()/(rx.std()*ry.std())))
        vals.append(round(float(np.mean(ics)),4) if len(ics)>=20 else None)
    print('%-10s %8s %8s %8s %8s' % (lab, *[('%+.4f'%v if v is not None else '   -') for v in vals]))
    out.append(dict(key=k,label=lab,all=vals[0],b0=vals[1],b2=vals[2],b3=vals[3]))
io.open('diag_ic_all_8270.json','w',encoding='utf-8').write(json.dumps(out,ensure_ascii=False,indent=1))
print('已写 diag_ic_all_8270.json')
