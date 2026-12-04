import io,json,re,os
import numpy as np
P=os.path.dirname(os.path.abspath(__file__)); COST=0.15
D=np.load(os.path.join(P,'nfq_samples.npz'),allow_pickle=True)
t,b,f,oo,dy=D['t'],D['b'],D['f'],D['oo'],D['day']
src=io.open(os.path.join(P,'..','src','com','doubao','chanlun','Data.java'),encoding='utf-8').read()
def tbl(name):
    m=re.search(r'static int\[\]\[\]\[\] '+name+r' = \{(.*?)\n    \};',src,re.S)
    return np.array([[int(x) for x in re.findall(r'-?\d+',r)] for r in re.findall(r'\{([^{}]*)\}',m.group(1))]).reshape(3,5,4)
W=tbl('WEXP').astype(float); O=tbl('OEXP').astype(float)
def build(kind,mode):
    E=np.zeros((3,5,4))
    for gi in range(3):
        for bi in range(5):
            m=(t==gi)&(b==bi)
            for k in range(4):
                net=f[m,k]-COST-(oo[m] if kind=='open' else 0)
                if mode=='mean': v=net.mean()
                elif mode=='w1':
                    lo,hi=np.percentile(net,[1,99]); v=np.clip(net,lo,hi).mean()
                elif mode=='w5':
                    lo,hi=np.percentile(net,[5,95]); v=np.clip(net,lo,hi).mean()
                elif mode=='med': v=np.median(net)
                elif mode=='day':
                    dd=D['d'][m]; df={}
                    for a,bb in zip(dd,net): df.setdefault(a,[]).append(bb)
                    v=np.mean([np.mean(x) for x in df.values()])
                E[gi,bi,k]=v*100
    return E
for kind in ('close','open'):
    for mode in ('mean','w1','w5','med','day'):
        E=build(kind,mode)
        for nm,J in (('WEXP',W),('OEXP',O)):
            d=np.abs(J-E); print('%s %-5s %s 命中%d/60 最大偏差%.1f 平均偏差%.1f'%(kind,mode,nm,(d<=8).sum(),d.max(),d.mean()))
