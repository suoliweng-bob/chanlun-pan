# -*- coding: utf-8 -*-
"""8.29.0 —— 60 格多重比较（BH）校正：哪些格的超额 alpha 在多重比较后仍然显著

口径与 winrate.json 一致：
  毛期望 exp = p*平均涨 + (1-p)*平均跌（%），成本 COST=0.15%，净值 = exp - 0.15
  alpha = 相对收益 ors = ((1+F/100)/(1+OO/100)-1)*100 的均值（剥掉当日大盘 beta）
  显著性按日聚合：每个交易日先算等权日 alpha，再对日序列做 t 检验（F-100 的口径），
  这样不会把同一天几百只票当成独立样本（否则 t 值虚高 10 倍以上）。
多重比较：Benjamini-Hochberg，m=60（3 结构档 × 5 加分档 × 4 窗口），FDR 0.05 与 0.10 两档。
"""
import io
import json
import math
import numpy as np

T = '/home/user/Doubao/chats/38454381042666754/缠论盯盘-手机版/tools/'
COST = 0.15
z = np.load(T + 'nfq_samples2.npz', mmap_mode='r')
d = np.asarray(z['d']).astype('i8')
t1 = np.asarray(z['t']).astype('i8')
b = np.asarray(z['b']).astype('i8')
F = np.asarray(z['f']).astype('f8')
R = np.asarray(z['r']).astype('f8')
OO = np.asarray(z['oo']).astype('f8')
OK = np.asarray(z['ok']).astype('f8')
N = len(d)

# 折交易日序号（用于按日聚合）
uniq = np.unique(d)
dmap = {int(v): i for i, v in enumerate(uniq)}
di = np.array([dmap[int(v)] for v in d], dtype='i4')
ND = len(uniq)

# 超额基准 = 同一交易日、同一窗口的全样本均值（同池同期基准，剥掉当日/近几日的市场与创业板 beta）
dcode = d.astype('i8')
BASE = np.zeros((int(dcode.max()) + 2, 4))
for kk in range(4):
    mk = OK[:, kk] > 0.5
    ssum = np.bincount(dcode[mk], weights=F[mk, kk])
    scnt = np.bincount(dcode[mk])
    BASE[:len(ssum), kk] = np.where(scnt > 0, ssum / np.maximum(scnt, 1), 0.0)
EX = F - BASE[dcode]  # 相对同池同期基准的超额（%）

rows = []
for g in range(3):
    for bi in range(5):
        m = (t1 == g) & (b == bi)
        if m.sum() < 200:
            continue
        for kk in range(4):
            ok = OK[m, kk] > 0.5
            if ok.sum() < 200:
                continue
            f = F[m, kk][ok]
            r = R[m, kk][ok]
            a = EX[m, kk][ok]
            p = float((r > 0.5).mean())
            up = f[r > 0.5]
            dn = f[r <= 0.5]
            exp = p * (up.mean() if up.size else 0.0) + (1 - p) * (dn.mean() if dn.size else 0.0)
            # 日聚合 alpha
            gi = di[m][ok]
            sums = np.bincount(gi, weights=a, minlength=ND)
            cnts = np.bincount(gi, minlength=ND)
            sel = cnts >= 3
            if sel.sum() < 60:
                continue
            da = sums[sel] / cnts[sel]
            nd = int(sel.sum())
            mu = float(da.mean())
            sd = float(da.std(ddof=1))
            tstat = mu / (sd / math.sqrt(nd)) if sd > 0 else 0.0
            # 双尾 p（正态近似，日数>60 足够）
            pval = 2 * (1 - 0.5 * (1 + math.erf(abs(tstat) / math.sqrt(2))))
            rows.append(dict(g='ABC'[g], b=bi, k=kk + 1, n=int(ok.sum()), days=nd,
                             wr=round(p * 100, 1), exp=round(exp, 3),
                             net=round(exp - COST, 3), alpha=round(mu, 4),
                             t=round(tstat, 2), p=pval))

rows.sort(key=lambda x: x['p'])
mnum = len(rows)
for i, r in enumerate(rows):
    r['bh_q'] = round(r['p'] * mnum / (i + 1), 4)

# BH 逐步拒绝：找最大 i 使 p_i <= i/m*q
def bh(rows, q):
    ok = [False] * len(rows)
    kmax = -1
    for i, r in enumerate(rows):
        if r['p'] <= (i + 1) / mnum * q:
            kmax = i
    for i in range(kmax + 1):
        ok[i] = True
    return ok

for q, tag in ((0.05, 'bh05'), (0.10, 'bh10')):
    flags = bh(rows, q)
    for r, fl in zip(rows, flags):
        r[tag] = bool(fl)

print('=== 60 格（实际有效 %d 格）按 p 排序前 15 ===' % mnum)
print('%-4s %-4s %-3s %8s %7s %7s %8s %7s %7s' % ('档', '加分', '窗', 'n', '胜率', '毛', '净', 'alpha', 't'))
for r in rows[:15]:
    print('%-4s %-4s T+%-2d %8d %6.1f%% %+7.3f %+8.3f %+8.4f %+7.2f  p=%.2e BH5=%d BH10=%d'
          % (r['g'], r['b'], r['k'], r['n'], r['wr'], r['exp'], r['net'], r['alpha'], r['t'],
             r['p'], r['bh05'], r['bh10']))

for tag, name in (('bh05', 'FDR 0.05'), ('bh10', 'FDR 0.10')):
    sel = [r for r in rows if r[tag]]
    print('\n%s 后仍显著：%d 格' % (name, len(sel)))
    for r in sel:
        print('   %s|%d T+%d  n=%d  净 %+.2f%%  alpha %+.4f  t=%+.2f' % (r['g'], r['b'], r['k'], r['n'], r['net'], r['alpha'], r['t']))

print('\n净值为正（未做多重比较）的格数：', sum(1 for r in rows if r['net'] > 0))
print('净值为正且 alpha>0 的格数：', sum(1 for r in rows if r['net'] > 0 and r['alpha'] > 0))

json.dump({'m': mnum, 'rows': rows}, io.open(T + 'bh_8290.json', 'w', encoding='utf-8'),
          ensure_ascii=False, indent=1)
print('\n写入 bh_8290.json')
