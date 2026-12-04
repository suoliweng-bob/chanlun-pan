# -*- coding: utf-8 -*-
"""HOT 阈值扫描：沪深300 20 日涨幅分档下，龙头族的笔均净收益。

问题：DragonTac.HOT=3.0（20 日 >+3% 整体关闭）是样本内选的，没做 walk-forward。
本脚本把 m20 分成若干档，看：
  1) 3% 以上到底是不是全为负（若是，阈值方向对）；
  2) 2~3% 这一档是否也差（若是，降到 2% 有据）；
  3) 各档单调性如何（若 1~2% 也差，说明该关得更早）。

口径与 dragon_v2.py 完全一致：D 日收盘判定 → D+1 开盘买 → T+1 收盘卖 → 扣 0.15%。
用法：python3 hot_scan.py
"""
import os, json
import numpy as np

T = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
z = np.load(os.path.join(T, 'nfq_samples.npz'), allow_pickle=True)
d = z['d'].astype(np.int64); sk = z['sk'].astype(np.int64)
f = z['f'].astype(np.float64); oo = z['oo'].astype(np.float64)
ch = z['ch'].astype(np.float64)
day = z['day'].astype(np.int64); codes = z['codes']
NS, ND = len(codes), len(day)
DIX = {int(x): i for i, x in enumerate(day)}

LU = np.zeros((NS, ND), np.int16)
for si, code in enumerate(codes):
    p = os.path.join(T, 'cache', 'bars_nfq', str(code) + '.json')
    if not os.path.exists(p):
        continue
    try:
        arr = json.load(open(p))
    except Exception:
        continue
    c = str(code)
    thr = 29.5 if c.startswith(('8', '4', '92')) else (19.5 if c.startswith(('30', '688', '689')) else 9.5)
    prev, streak = 0.0, 0
    for it in arr:
        try:
            dt = int(it[0]); cl = float(it[4])
        except Exception:
            continue
        di = DIX.get(dt)
        if di is None or prev <= 0:
            prev = cl
            continue
        g = (cl / prev - 1) * 100
        if g >= thr:
            streak += 1
            LU[si, di] = min(streak, 200)
        else:
            streak = 0
        prev = cl

lu = LU[sk, d]
prev_lu = np.where(d > 0, LU[sk, np.maximum(d - 1, 0)], 0)
net = f[:, 0] - oo - COST

# 沪深300 20 日涨幅（%）
h = json.load(open(os.path.join(T, 'cache', 'sh000300_240.json')))
cl = [(int(x['day'].replace('-', '')), float(x['close'])) for x in h]
m20 = {}
for i in range(20, len(cl)):
    m20[cl[i][0]] = (cl[i][1] / cl[i - 20][1] - 1) * 100
M20 = np.array([m20.get(int(x), np.nan) for x in day[d]], dtype=np.float64)

brk = (prev_lu >= 3) & (lu == 0) & (ch <= 6)
shou = (prev_lu >= 3) & (lu == 0) & (ch <= -4)


def cell(m):
    m = m & np.isfinite(net) & np.isfinite(M20)
    if m.sum() < 40:
        return None
    x = net[m]
    dy = day[d[m]]
    uq, inv = np.unique(dy, return_inverse=True)
    dm = np.bincount(inv, weights=x) / np.bincount(inv)
    t = float(dm.mean() / (dm.std(ddof=1) / np.sqrt(len(dm)))) if len(dm) > 2 else 0.0
    ys = [round(float(x[(dy // 10000) == y].mean()), 2) if ((dy // 10000) == y).sum() >= 30 else None
          for y in (2024, 2025, 2026)]
    return dict(n=int(m.sum()), avg=round(float(x.mean()), 2), wr=round(float((x > 0).mean() * 100), 1),
                t=round(t, 2), years=ys)


BUCKETS = [
    ('m20 < -3%',              lambda v: v < -3),
    ('-3 ~ -1%',               lambda v: (v >= -3) & (v < -1)),
    ('-1 ~ 0%',                lambda v: (v >= -1) & (v < 0)),
    ('0 ~ +1%',                lambda v: (v >= 0) & (v < 1)),
    ('+1 ~ +2%',               lambda v: (v >= 1) & (v < 2)),
    ('+2 ~ +3%',               lambda v: (v >= 2) & (v < 3)),
    ('+3 ~ +5%',               lambda v: (v >= 3) & (v < 5)),
    ('≥ +5%',                  lambda v: v >= 5),
]

out = ['# HOT 阈值扫描（m20 分档）', '',
       '样本 %d 事件 / %d 只，%d~%d；m20 取沪深300 收盘/20 日前收盘-1。' % (d.size, NS, day[0], day[-1]), '']
for name, m in (('断板族（昨连板≥3、今未封、涨≤+6%）', brk), ('首阴族（昨连板≥3、今跌≤-4%）', shou)):
    out.append('## %s' % name)
    out.append('')
    out.append('| m20 档 | n | 笔均净% | 胜率% | 日级t | 24/25/26 |')
    out.append('|---|---|---|---|---|---|')
    for lb, fn in BUCKETS:
        s = cell(m & fn(M20))
        out.append('| %s | %d | %+.2f | %.1f | %.2f | %s |' % (lb, s['n'], s['avg'], s['wr'], s['t'], s['years']) if s
                   else '| %s | — | — | — | — | — |' % lb)
    s = cell(m)
    out.append('| 全体 | %d | %+.2f | %.1f | %.2f | %s |' % (s['n'], s['avg'], s['wr'], s['t'], s['years']) if s else '| 全体 | — | — | — | — | — |')
    out.append('')

# 阈值敏感性：把 >=X 当关闭档，看被关掉那部分的合计笔均
out.append('## 阈值敏感性：被「关闭」的那部分（m20 ≥ X）')
out.append('')
out.append('| X | 断板 n | 断板笔均 | 首阴 n | 首阴笔均 |')
out.append('|---|---|---|---|---|')
for X in (1.0, 2.0, 2.5, 3.0, 4.0, 5.0):
    a = cell(brk & (M20 >= X)); b = cell(shou & (M20 >= X))
    out.append('| %.1f%% | %s | %s | %s | %s |' % (
        X, a['n'] if a else '—', ('%+.2f' % a['avg']) if a else '—',
        b['n'] if b else '—', ('%+.2f' % b['avg']) if b else '—'))
out.append('')

md = '\n'.join(out) + '\n'
p = os.path.join(T, 'hot_scan_out.md')
open(p, 'w', encoding='utf-8').write(md)
print(md)
print('已写', p)

# ---------------- walk-forward：不同关断阈值在逐年 / 前后段的表现 ----------------
def seg_avg(m, y=None):
    m = m & np.isfinite(net) & np.isfinite(M20)
    if y is not None:
        yy = day[d]
        m = m & ((yy // 10000) == y) if isinstance(y, int) else m & (yy <= y[0]) if y[0] == 'L' else m & (yy >= y[1])
    if m.sum() < 20:
        return None
    return (int(m.sum()), round(float(net[m].mean()), 2))


fam = brk | shou
lines = ['', '## walk-forward：关断阈值逐年表现（断板+首阴合并，笔均净%）', '',
         '| 规则 | n | 合计 | 2021 | 2022 | 2023 | 2024 | 2025 | 2026 | 2021-24 | 2025-26 |',
         '|---|---|---|---|---|---|---|---|---|---|---|']
yy = day[d]
for lb, cond in (('全开（不关）', np.ones_like(fam)),
                 ('m20 < 5 才做', M20 < 5),
                 ('m20 < 3 才做（现状）', M20 < 3),
                 ('m20 < 2 才做', M20 < 2),
                 ('m20 < 1 才做', M20 < 1)):
    m = fam & cond
    cells = []
    for y in (2021, 2022, 2023, 2024, 2025, 2026):
        v = seg_avg(m, y)
        cells.append('%+.2f(%d)' % (v[1], v[0]) if v else '—')
    a24 = seg_avg(m & (yy <= 20241231))
    a25 = seg_avg(m & (yy >= 20250101))
    tot = seg_avg(m)
    lines.append('| %s | %d | %+.2f | %s | %s | %s |' % (
        lb, tot[0], tot[1], ' | '.join(cells),
        ('%+.2f(%d)' % (a24[1], a24[0])) if a24 else '—',
        ('%+.2f(%d)' % (a25[1], a25[0])) if a25 else '—'))
lines.append('')
md = '\n'.join(lines)
open(p, 'a', encoding='utf-8').write('\n' + md + '\n')
print(md)
