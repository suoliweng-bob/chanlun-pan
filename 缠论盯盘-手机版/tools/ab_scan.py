# -*- coding: utf-8 -*-
"""买入时点 A/B 对比（P1-②）。

A（现状）：D 日收盘判定 → D+1 开盘买 → D+1 收盘卖，净 = f0 - oo - COST
B（尾盘）：D 日收盘前买入 → D+1 收盘卖，净 = f0 - COST

两者只差 oo（D+1 开盘相对 D 日收盘的跳空）。所以本研究真正回答的是：
「如果能在收盘前就判定出这批票，尾盘买能比次日开盘买多赚多少平均跳空」。

现实约束：App 的判定时点是 15:12（收盘后取快照），B 在 App 内不可执行。
本表只作为口径参照，不改变 App 的记账方式。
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
        if (cl / prev - 1) * 100 >= thr:
            streak += 1
            LU[si, di] = min(streak, 200)
        else:
            streak = 0
        prev = cl

lu = LU[sk, d]
prev_lu = np.where(d > 0, LU[sk, np.maximum(d - 1, 0)], 0)
netA = f[:, 0] - oo - COST
netB = f[:, 0] - COST
dy = day[d]

brk = (prev_lu >= 3) & (lu == 0) & (ch <= 6)
shou = (prev_lu >= 3) & (lu == 0) & (ch <= -4)


def stat(m, x):
    m = m & np.isfinite(x) & np.isfinite(netA)
    if m.sum() < 30:
        return None
    v = x[m]
    return int(m.sum()), round(float(v.mean()), 2), round(float((v > 0).mean() * 100), 1)


out = ['# 买入时点 A/B：尾盘买 vs 次日开盘买', '',
       '口径：A = D+1 开盘买、D+1 收盘卖；B = D 日收盘买、D+1 收盘卖。都扣 0.15%。',
       '两者只差 D+1 开盘跳空（oo），所以「B−A」= 这批票次日开盘的平均高开幅度。', '',
       '| 族 | n | A 笔均 | A 胜率 | B 笔均 | B 胜率 | B−A | 次日高开占比 |',
       '|---|---|---|---|---|---|---|---|']
for lb, m in (('断板（连板≥3、未封、涨≤+6%）', brk), ('首阴（连板≥3、跌≤-4%）', shou)):
    a = stat(m, netA); b = stat(m, netB)
    if not a or not b:
        out.append('| %s | — | — | — | — | — | — | — |' % lb)
        continue
    up = float((oo[m & np.isfinite(netA)] > 0).mean() * 100)
    out.append('| %s | %d | %+.2f | %.1f | %+.2f | %.1f | %+.2f | %.0f%% |' % (
        lb, a[0], a[1], a[2], b[1], b[2], b[1] - a[1], up))

out += ['', '## 分年（B−A，即平均跳空 %）', '', '| 族 | 2024 | 2025 | 2026 |', '|---|---|---|---|']
for lb, m in (('断板', brk), ('首阴', shou)):
    cells = []
    for y in (2024, 2025, 2026):
        mm = m & ((dy // 10000) == y) & np.isfinite(netA) & np.isfinite(netB)
        cells.append('%+.2f(%d)' % (float(netB[mm].mean() - netA[mm].mean()), int(mm.sum())) if mm.sum() >= 30 else '—')
    out.append('| %s | %s |' % (lb, ' | '.join(cells)))

out += ['', '## 分漂移档（|oo| 越大，A 相对 B 的损失越集中在高开票）', '',
        '| oo 档 | 断板 n | 断板 A | 断板 B | 首阴 n | 首阴 A | 首阴 B |', '|---|---|---|---|---|---|---|']
for lb, lo, hi in (('低开 ≤-2%', -999, -2), ('-2~0%', -2, 0), ('0~+2%', 0, 2),
                   ('+2~+5%', 2, 5), ('≥+5%', 5, 999)):
    row = ['%s' % lb]
    for m in (brk, shou):
        a = stat(m & (oo >= lo) & (oo < hi), netA)
        b = stat(m & (oo >= lo) & (oo < hi), netB)
        row += [a[0] if a else '—', ('%+.2f' % a[1]) if a else '—', ('%+.2f' % b[1]) if b else '—']
    out.append('| ' + ' | '.join(str(x) for x in row) + ' |')

md = '\n'.join(out) + '\n'
p = os.path.join(T, 'ab_scan_out.md')
open(p, 'w', encoding='utf-8').write(md)
print(md)
print('已写', p)
