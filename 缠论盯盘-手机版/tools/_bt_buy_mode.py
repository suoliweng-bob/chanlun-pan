# -*- coding: utf-8 -*-
"""口径试算：同一套战法格子在「次日开盘买」与「当日收盘买」两种口径下的差异。

不写任何线上文件，只打印对比，用来决定要不要把主名单整体切尾盘口径。
"""
import numpy as np, os, json

T = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
z = np.load(os.path.join(T, 'nfq_samples.npz'), allow_pickle=True)
d = z['d'].astype(np.int64); b = z['b']; f = z['f'].astype(np.float64); oo = z['oo'].astype(np.float64)
day = z['day'].astype(np.int64); ND = len(day)

NET_OPEN = np.stack([f[:, k] - oo - COST for k in range(4)], 1)    # 次日开盘买 → T+(k+1) 收盘卖
NET_CLOSE = np.stack([f[:, k] - COST for k in range(4)], 1)        # 当日收盘买 → T+(k+1) 收盘卖
ok = np.isfinite(NET_CLOSE[:, 3])
di = np.unique(d[ok]); half = di[len(di) // 2]
yr = day // 10000

js = json.load(open(os.path.join(T, 'cache', 'hs300.json')))
mm = {int(x['day'].replace('-', '')): float(x['close']) for x in js}
c = np.array([mm.get(int(x), np.nan) for x in day])
m20 = np.full(ND, np.nan)
for i in range(20, ND):
    if np.isfinite(c[i]) and np.isfinite(c[i - 20]) and c[i - 20] > 0:
        m20[i] = c[i] / c[i - 20] - 1
ms = np.where(m20 < -0.02, 0, np.where(m20 > 0.02, 2, 1))
msa = ms[d]
LB = ['跌<-2%', '平-2~+2%', '涨>+2%']
GROUPS = [(0, 0), (1, 1), (2, 2), (3, 3), (4, 4), (2, 3), (3, 4), (0, 1)]

def grid(net, use_oo):
    rows = []
    for mi in range(3):
        for lo, hi in GROUPS:
            base = (msa == mi) & (b >= lo) & (b <= hi) & ok
            for oth in ((None, 0, 1) if use_oo else (None,)):
                mb = base if oth is None else (base & (oo <= oth))
                for k in range(4):
                    n = int(mb.sum())
                    if n < 1200:
                        continue
                    x = net[mb, k]
                    avg = float(x.mean())
                    a = net[mb & (d < half), k]; bb = net[mb & (d >= half), k]
                    same = bool(len(a) > 200 and len(bb) > 200 and (a.mean() > 0) == (bb.mean() > 0))
                    ys = []
                    for yy in (2024, 2025, 2026):
                        q = net[mb & (yr[d] == yy), k]
                        ys.append(round(float(q.mean()), 2) if len(q) >= 100 else None)
                    posy = sum(1 for v in ys if v is not None and v > 0)
                    key = (mi, lo, hi, oth, k)
                    rows.append(dict(key=key, n=n, avg=round(avg, 2), wr=round(float((x > 0).mean() * 100), 1),
                                     perday=round(avg / (k + 1), 3), same=same, years=ys, posy=posy,
                                     mktlb=LB[mi], blo=lo, bhi=hi, oo=oth, hold=k + 1))
    return rows

def passed(rows):
    out = [r for r in rows if r['n'] >= 2000 and r['same'] and r['posy'] >= 2 and r['avg'] > 0]
    out.sort(key=lambda r: -r['perday'])
    return out

ro = grid(NET_OPEN, True)
rc = grid(NET_CLOSE, False)
po, pc = passed(ro), passed(rc)

def name(r):
    tag = '加分%d' % r['blo'] if r['blo'] == r['bhi'] else '加分%d-%d' % (r['blo'], r['bhi'])
    o = '' if r.get('oo') is None else ('｜次日低开≤%d%%' % r['oo'])
    return '%s｜%s%s｜持T+%d' % (r['mktlb'], tag, o, r['hold'])

print('格子总数：开盘口径 %d 格，尾盘口径 %d 格（尾盘少掉「次日低开」筛选）' % (len(ro), len(rc)))
print('过门：开盘 %d 条，尾盘 %d 条' % (len(po), len(pc)))
print('\n== 尾盘口径过门（按日均排，前 15）==')
print('%-34s %7s %8s %6s %8s' % ('战法', '笔均%', '日均%', '胜率%', 'n'))
for r in pc[:15]:
    print('%-34s %+7.2f %+8.3f %6.1f %8d' % (name(r), r['avg'], r['perday'], r['wr'], r['n']))
print('\n== 同一批格子两口径对比（尾盘过门的）==')
mo = {r['key']: r for r in po}
print('%-34s %8s %8s %8s' % ('战法（尾盘）', '尾笔均', '开笔均', '差'))
for r in pc[:15]:
    o = mo.get(r['key'])
    print('%-34s %+8.2f %8s %8s' % (name(r), r['avg'],
          ('%+.2f' % o['avg']) if o else '—',
          ('%+.2f' % (r['avg'] - o['avg'])) if o else '—'))

json.dump({'open_pass': len(po), 'close_pass': len(pc),
           'close_passed': pc[:40], 'open_passed': [{k: v for k, v in r.items() if k != 'key'} for r in po[:40]]},
          open(os.path.join(T, '_buy_mode.json'), 'w'), ensure_ascii=False, indent=1)
print('\n→ tools/_buy_mode.json')
