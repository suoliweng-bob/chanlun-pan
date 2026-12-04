#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""核对 Java 里内嵌的胜率/期望表到底是哪个口径。
用 nfq_samples 的 f（未来收盘涨幅，相对今日收盘）重算：
  收盘口径 net = f - COST；开盘口径 net = f - oo - COST
再与 Data.java 里的 WEXP / OEXP / WS / OWR 逐格比对，得出结论。
"""
import io, json, re, os
import numpy as np

P = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
D = np.load(os.path.join(P, 'nfq_samples.npz'), allow_pickle=True)
t = D['t']; b = D['b']; f = D['f']; oo = D['oo']

def tbl(src, name):
    """从 Data.java 抓 int[][][] 常量"""
    m = re.search(r'static int\[\]\[\]\[\] ' + name + r' = \{(.*?)\n    \};', src, re.S)
    body = m.group(1)
    rows = re.findall(r'\{([^{}]*)\}', body)
    out = []
    for r in rows:
        out.append([int(x) for x in re.findall(r'-?\d+', r)])
    return np.array(out).reshape(3, 5, 4)

src = io.open(os.path.join(P, '..', 'src', 'com', 'doubao', 'chanlun', 'Data.java'), encoding='utf-8').read()
J = {n: tbl(src, n) for n in ('WEXP', 'OEXP', 'WS', 'OWR')}

res = {}
for name, kind in (('收盘', 'close'), ('开盘', 'open')):
    exp = np.zeros((3, 5, 4)); wr = np.zeros((3, 5, 4))
    for gi in range(3):
        for bi in range(5):
            m = (t == gi) & (b == bi)
            if m.sum() == 0:
                exp[gi, bi] = 0; wr[gi, bi] = 0; continue
            for k in range(4):
                net = f[m, k] - COST - (oo[m] if kind == 'open' else 0)
                exp[gi, bi, k] = net.mean() * 100          # 0.01%
                wr[gi, bi, k] = (net > 0).mean() * 100     # %
    res[name] = (exp, wr)

def cmp(java, calc, tol, label):
    d = np.abs(java - calc)
    n = (d <= tol).sum()
    tot = d.size
    return '%s 命中 %d/%d 格（最大偏差 %.1f）' % (label, n, tot, d.max())

print('样本 %d 条' % len(t))
print('WEXP vs', cmp(J['WEXP'], res['收盘'][0], 8, '收盘口径期望'))
print('WEXP vs', cmp(J['WEXP'], res['开盘'][0], 8, '开盘口径期望'))
print('OEXP vs', cmp(J['OEXP'], res['收盘'][0], 8, '收盘口径期望'))
print('OEXP vs', cmp(J['OEXP'], res['开盘'][0], 8, '开盘口径期望'))
print('WS   vs', cmp(J['WS'],   res['收盘'][1], 2, '收盘口径胜率'))
print('WS   vs', cmp(J['WS'],   res['开盘'][1], 2, '开盘口径胜率'))
print('OWR  vs', cmp(J['OWR'],  res['收盘'][1], 2, '收盘口径胜率'))
print('OWR  vs', cmp(J['OWR'],  res['开盘'][1], 2, '开盘口径胜率'))

out = dict(n=int(len(t)), wexp_close=res['收盘'][0].round(2).tolist(),
           wexp_open=res['开盘'][0].round(2).tolist(),
           ws_close=res['收盘'][1].round(1).tolist(), oexp_java=J['OEXP'].tolist())
io.open(os.path.join(P, '_caliber_check.json'), 'w', encoding='utf-8').write(
    json.dumps(out, ensure_ascii=False, indent=1))
print('\n期望均值（0.01%）：收盘 %+.2f ｜ 开盘 %+.2f ｜ 差 %+.2f'
      % (res['收盘'][0].mean(), res['开盘'][0].mean(),
         res['收盘'][0].mean() - res['开盘'][0].mean()))
print('胜率均值（%）：收盘 %.1f ｜ 开盘 %.1f' % (res['收盘'][1].mean(), res['开盘'][1].mean()))
