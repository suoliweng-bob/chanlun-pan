# -*- coding: utf-8 -*-
"""龙头族口径修正 + 非涨停族体检（v2）。

为什么重写：dragon.py / dragon_strat.py 用「收盘价 == round(昨收×1.1, 2)」判涨停，
不复权价经过复权后差几分钱就判不出来（实测 000001 六年内只有 2 次被认成涨停，
真实远不止），导致连板高度整体失真。这里改成与 App 一致的口径：涨跌幅 ≥ 9.5 / 19.5 / 29.5。

口径：D 日收盘判定 → D+1 开盘买 → T+1 收盘卖 → 扣 0.15%。

用法：python3 dragon_v2.py [--md out.md]
"""
import os, sys, json
import numpy as np

T = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
z = np.load(os.path.join(T, 'nfq_samples.npz'), allow_pickle=True)
d = z['d'].astype(np.int64); sk = z['sk'].astype(np.int64)
f = z['f'].astype(np.float64); oo = z['oo'].astype(np.float64)
ch = z['ch'].astype(np.float64); vr = z['vr'].astype(np.float64)
ma5d = z['ma5d'].astype(np.float64); f5v = z['f5v'].astype(np.float64)
dirup = z['dirup'].astype(np.int8); faild = z['faild'].astype(np.float64)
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

rows = []


def cell(m, slip=0.0):
    m = m & np.isfinite(net)
    if m.sum() < 40:
        return None
    x = net[m] - slip
    dy = day[d[m]]
    uq, inv = np.unique(dy, return_inverse=True)
    dm = np.bincount(inv, weights=x) / np.bincount(inv)
    t = float(dm.mean() / (dm.std(ddof=1) / np.sqrt(len(dm)))) if len(dm) > 2 else 0.0
    ys = [round(float(x[(dy // 10000) == y].mean()), 2) if ((dy // 10000) == y).sum() >= 30 else None
          for y in (2024, 2025, 2026)]
    return dict(n=int(m.sum()), avg=round(float(x.mean()), 2), wr=round(float((x > 0).mean() * 100), 1),
                t=round(t, 2), years=ys)


def table(title, buckets, base):
    out = ['', '**%s**' % title, '', '| 分层 | n | 笔均净% | 胜率% | 日级t | 24/25/26 |', '|---|---|---|---|---|---|']
    b = cell(base)
    if b:
        out.append('| 全体 | %d | %+.2f | %.1f | %.2f | %s |' % (b['n'], b['avg'], b['wr'], b['t'], b['years']))
    for lb, m in buckets:
        s = cell(m & base)
        out.append('| %s | — | — | — | — | — |' % lb if not s else
                   '| %s | %d | %+.2f | %.1f | %.2f | %s |' % (lb, s['n'], s['avg'], s['wr'], s['t'], s['years']))
    rows.append('\n'.join(out))


head = ['# 龙头族口径修正 + 非涨停族体检（%d）' % day[-1], '',
        '样本 %d 个事件、%d 只，%d~%d。涨停按涨跌幅 ≥9.5/19.5/29.5 判定（与 App 同口径）。' %
        (d.size, NS, day[0], day[-1])]

LUd = np.unique(lu, return_counts=True)
head.append('')
head.append('今日连板高度分布：' + '、'.join('%s板 %d' % (a, b) for a, b in zip(*LUd) if a <= 5) + ' …')

brk = (prev_lu >= 1) & (lu == 0)
shou = (prev_lu >= 2) & (lu == 0) & (ch <= -4)
low = (lu >= 2) & (oo <= -3)

table('A 断板族（昨涨停今未封）', [
    ('1 板 & 涨 0~3%', (prev_lu == 1) & (ch >= 0) & (ch < 3)),
    ('1 板 & 涨 3~6%', (prev_lu == 1) & (ch >= 3) & (ch <= 6)),
    ('1 板 & 跌 -2~0%', (prev_lu == 1) & (ch >= -2) & (ch < 0)),
    ('1 板 & 跌 ≤-4%', (prev_lu == 1) & (ch <= -4)),
    ('2 板 & 跌 -2~+3%', (prev_lu == 2) & (ch >= -2) & (ch < 3)),
    ('2 板 & 涨 3~6%', (prev_lu == 2) & (ch >= 3) & (ch <= 6)),
    ('2 板 & 跌 ≤-4%', (prev_lu == 2) & (ch <= -4)),
    ('3 板 & 跌 -2~+6%', (prev_lu == 3) & (ch >= -2) & (ch <= 6)),
    ('3 板 & 跌 ≤-4%', (prev_lu == 3) & (ch <= -4)),
    ('≥4 板 & 跌 -2~+6%', (prev_lu >= 4) & (ch >= -2) & (ch <= 6)),
    ('≥4 板 & 跌 ≤-4%', (prev_lu >= 4) & (ch <= -4)),
], brk)

table('B 首阴族（连板≥2 后首根跌 ≤-4%）', [
    ('2 板', (prev_lu == 2)),
    ('3 板', (prev_lu == 3)),
    ('≥4 板', (prev_lu >= 4)),
    ('跌 -4~-6%', (ch > -6)),
    ('跌 -6~-9%', (ch <= -6) & (ch > -9)),
    ('跌 ≤-9%', (ch <= -9)),
], shou)

table('C 低开族（今日连板≥2，次日开盘 ≤-3%）', [
    ('2 板', (lu == 2)),
    ('3 板', (lu == 3)),
    ('≥4 板', (lu >= 4)),
    ('低开 -3~-5%', (oo > -5)),
    ('低开 -5~-7%', (oo <= -5) & (oo > -7)),
    ('低开 ≤-7%', (oo <= -7)),
    ('3板+ & ≤-5%', (lu >= 3) & (oo <= -5)),
    ('4板+ & ≤-5%', (lu >= 4) & (oo <= -5)),
], low)

# ---------------- 非涨停族：昨天今天都没涨停 ----------------
quiet = (prev_lu == 0) & (lu == 0)
table('D 非涨停族（昨、今都未涨停）—— 换血候选', [
    ('价在 MA5 上 & 缩量<0.8 & 涨 -1~+2%', (ma5d > 0) & (vr < 0.8) & (ch >= -1) & (ch <= 2)),
    ('价在 MA5 上 & 量比 0.8~1.5 & 涨 0~3%', (ma5d > 0) & (vr >= 0.8) & (vr <= 1.5) & (ch >= 0) & (ch <= 3)),
    ('价在 MA5 上 & 放量>1.5 & 涨 0~3%', (ma5d > 0) & (vr > 1.5) & (ch >= 0) & (ch <= 3)),
    ('贴近 MA5（-2~0%）& 缩量<0.8', (ma5d <= 0) & (ma5d > -2) & (vr < 0.8)),
    ('跌破 MA5（-2~-5%）& 缩量<0.8', (ma5d <= -2) & (ma5d > -5) & (vr < 0.8)),
    ('资金 5 日净流入>0 & 价在 MA5 上 & 涨 0~3%', (f5v > 0) & (ma5d > 0) & (ch >= 0) & (ch <= 3)),
    ('方向向上 & 距失效>2ATR & 涨 0~3%', (dirup == 1) & (faild > 2) & (ch >= 0) & (ch <= 3)),
    ('方向向上 & 缩量 & 涨 -1~+2%', (dirup == 1) & (vr < 0.8) & (ch >= -1) & (ch <= 2)),
    ('价在 MA5 上 & 涨 3~6%（追强不追涨停）', (ma5d > 0) & (ch >= 3) & (ch < 6)),
], quiet)

# ---------------- 滑点 ----------------
sl = ['', '**E 滑点耐受（T+1 笔均净%，买价＝开盘价＋滑点）**', '',
      '| 族 | n | 0% | +0.3% | +0.5% |', '|---|---|---|---|---|']
fams = [
    ('首阴 ≥4 板', shou & (prev_lu >= 4)),
    ('首阴 2 板', shou & (prev_lu == 2)),
    ('断板 ≥3 板 跌≤-4%', brk & (prev_lu >= 3) & (ch <= -4)),
    ('断板 2 板 涨 3~6%', brk & (prev_lu == 2) & (ch >= 3) & (ch <= 6)),
    ('低开 ≥3 板 ≤-5%', low & (lu >= 3) & (oo <= -5)),
    ('非涨停：MA5 上+缩量+涨 -1~2%', quiet & (ma5d > 0) & (vr < 0.8) & (ch >= -1) & (ch <= 2)),
    ('非涨停：MA5 上+涨 3~6%', quiet & (ma5d > 0) & (ch >= 3) & (ch < 6)),
]
for lb, m in fams:
    v = [cell(m, s) for s in (0.0, 0.3, 0.5)]
    sl.append('| %s | %d | %s | %s | %s |' % (lb, int(m.sum()),
              *['%+.2f' % c['avg'] if c else '—' for c in v]))
rows.append('\n'.join(sl))

md = '\n'.join(head + rows) + '\n'
print(md)
out = None
for i, a in enumerate(sys.argv):
    if a == '--md':
        out = sys.argv[i + 1]
if out:
    open(out, 'w', encoding='utf-8').write(md)
    print('已写', out)
