# -*- coding: utf-8 -*-
"""龙头族分层体检（第 1 步：先量化，不改线上表）。

口径与 dragon.py 完全一致：D 日收盘判定 → D+1 开盘买 → D+k 收盘卖，扣 0.15%。
事件定义：昨日涨停或连板（prev_lu>=1）、今日未封板（lu==0）—— 也就是「涨停后没封住」这一族。

分层维度：
  1) 连板高度 prev_lu: 1 / 2 / 3 / >=4
  2) 今日涨跌幅 ch: <-7 / -7~-4 / -4~-2 / -2~0 / 0~3 / 3~6 / >=6
  3) 量比 vr: <0.7 / 0.7~1.0 / 1.0~1.5 / >=1.5   （缩量回踩是否更稳）
  4) 回落天数: 首阴（昨涨今跌）/ 二阴（今昨都跌）/ 未跌

输出：每格的 n / 笔均净 / 胜率 / 日级 t（按天聚合，避免同一天多票互相抬高显著度）/ 三年分年。
只读 nfq_samples.npz + cache/bars_nfq，不写任何线上表。

用法：
    python3 dragon_strat.py                 # 打印表格
    python3 dragon_strat.py --md out.md     # 另存 markdown
"""
import os, sys, json
import numpy as np

T = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
z = np.load(os.path.join(T, 'nfq_samples.npz'), allow_pickle=True)
d = z['d'].astype(np.int64); sk = z['sk'].astype(np.int64)
f = z['f'].astype(np.float64); oo = z['oo'].astype(np.float64)
vr = z['vr'].astype(np.float64); ch = z['ch'].astype(np.float64)
day = z['day'].astype(np.int64); codes = z['codes']
NS, ND = len(codes), len(day)
DIX = {int(x): i for i, x in enumerate(day)}
N = d.size


def limit_of(code):
    c = str(code)
    if c.startswith(('30', '688', '689')):
        return 0.20
    if c.startswith(('8', '4', '92')):
        return 0.30
    return 0.10


# ---------- 连板高度（与 dragon.py 同法，从本地不复权日线重算） ----------
LU = np.zeros((NS, ND), np.int8)
CHD = np.zeros((NS, ND), np.float32)
miss = 0
for si, code in enumerate(codes):
    p = os.path.join(T, 'cache', 'bars_nfq', str(code) + '.json')
    if not os.path.exists(p):
        miss += 1
        continue
    try:
        arr = json.load(open(p))
    except Exception:
        miss += 1
        continue
    lim = limit_of(code)
    prev = 0.0
    streak = 0
    for it in arr:
        try:
            dt = int(it[0]); cl = float(it[4])
        except Exception:
            continue
        di = DIX.get(dt)
        if di is None or prev <= 0:
            prev = cl
            continue
        c0 = cl / prev - 1
        if abs(c0) <= 0.21:
            CHD[si, di] = c0 * 100
            if cl >= round(prev * (1 + lim), 2) - 0.005:
                streak += 1
                LU[si, di] = min(streak, 120)
            else:
                streak = 0
        prev = cl

lu = LU[sk, d]
prev_lu = np.where(d > 0, LU[sk, np.maximum(d - 1, 0)], 0)
prev_ch = np.where(d > 0, CHD[sk, np.maximum(d - 1, 0)], 0.0)

EV = (prev_lu >= 1) & (lu == 0)
EV &= np.isfinite(ch) & (np.abs(ch) <= 21)


def t_day(net, dd):
    """日级 t：每个交易日先取当天的等权均值，再对日序列做单样本 t。"""
    v = net
    if len(v) < 30:
        return float('nan'), 0
    days = np.unique(dd)
    mu = np.array([v[dd == x].mean() for x in days])
    if len(mu) < 20:
        return float('nan'), len(days)
    sd = mu.std(ddof=1)
    return (mu.mean() / (sd / np.sqrt(len(mu)))) if sd > 0 else float('nan'), len(days)


def stat(mask, k=0):
    m = mask & np.isfinite(f[:, k]) & (z['ok'][:, k] == 1)
    n = int(m.sum())
    if n < 60:
        return None
    net = f[m, k] - oo[m] - COST
    avg = float(net.mean())
    wr = float((net > 0).mean() * 100)
    td, nd = t_day(net, day[d[m]])
    ys = []
    dd = day[d[m]] // 10000
    for y in (2024, 2025, 2026):
        q = net[dd == y]
        ys.append(round(float(q.mean()), 2) if len(q) >= 60 else None)
    return dict(n=n, avg=round(avg, 3), wr=round(wr, 1), t=(None if np.isnan(td) else round(td, 2)),
                days=nd, years=ys)


rows = []
out = []


def emit(title, items, k=0):
    out.append('')
    out.append('### ' + title + ('（T+1）' if k == 0 else '（T+2）'))
    out.append('')
    out.append('| 分组 | n | 笔均净% | 胜率% | 日级t | 日数 | 24/25/26 |')
    out.append('|---|---|---|---|---|---|---|')
    for name, mask in items:
        s = stat(mask, k)
        if s is None:
            out.append('| %s | <60 | — | — | — | — | — |' % name)
            continue
        rows.append(dict(panel=title, group=name, hold=k + 1, **s))
        out.append('| %s | %d | %+.2f | %.1f | %s | %d | %s |' % (
            name, s['n'], s['avg'], s['wr'],
            '—' if s['t'] is None else '%+.2f' % s['t'], s['days'],
            '/'.join('—' if x is None else '%+.2f' % x for x in s['years'])))
    out.append('')


hdr = ['# 龙头族分层体检（涨停后未封板族）', '',
       '样本 %d 笔、%d 只、%s~%s；事件（昨涨停/连板 → 今未封）%d 笔。口径：D+1 开盘买、D+k 收盘卖、扣 0.15%%。'
       % (N, NS, day[0], day[-1], int(EV.sum())),
       '', '日级 t 为按交易日聚合后的 t 值（同一天多票只算一个观测），比笔级 t 保守。']

# 基准
base = [('全体样本（含非事件）', np.ones(N, bool)),
        ('全部事件：昨涨停→今未封', EV),
        ('事件·今日仍涨（未跌）', EV & (ch >= 0)),
        ('事件·今日下跌', EV & (ch < 0))]
emit('基准', base)

# 维度 1：连板高度
emit('按昨日连板高度', [('%d 板' % h, EV & (prev_lu == h)) for h in (1, 2, 3)] +
     [('>=4 板', EV & (prev_lu >= 4))])

# 维度 2：今日涨跌幅
emit('按今日涨跌幅', [('<-7%', EV & (ch < -7)), ('-7~-4%', EV & (ch >= -7) & (ch < -4)),
                  ('-4~-2%', EV & (ch >= -4) & (ch < -2)), ('-2~0%', EV & (ch >= -2) & (ch < 0)),
                  ('0~3%', EV & (ch >= 0) & (ch < 3)), ('3~6%', EV & (ch >= 3) & (ch < 6)),
                  ('>=6%', EV & (ch >= 6))])

# 维度 3：量比（回落日缩量 vs 放量）
emit('按当日量比（回踩是否缩量）', [('vr<0.7', EV & (vr < 0.7)), ('0.7~1.0', EV & (vr >= 0.7) & (vr < 1.0)),
                            ('1.0~1.5', EV & (vr >= 1.0) & (vr < 1.5)), ('>=1.5', EV & (vr >= 1.5))])

# 维度 4：回落天数
shou = EV & (ch < 0) & (prev_ch > 0)
eryin = EV & (ch < 0) & (prev_ch <= 0)
up0 = EV & (ch >= 0)
emit('按回落天数', [('首阴（昨涨今跌）', shou), ('二阴（今昨都跌）', eryin), ('今日未跌', up0)])

# 交叉：高度 × 涨跌
cross = []
for h, hn in ((1, '1板'), (2, '2板'), (3, '3板'), (4, '>=4板')):
    hm = EV & ((prev_lu == h) if h < 4 else (prev_lu >= 4))
    for cn, cm in (('跌<-4%', ch < -4), ('跌-4~0%', (ch >= -4) & (ch < 0)), ('涨0~6%', (ch >= 0) & (ch < 6)), ('涨>=6%', ch >= 6)):
        cross.append((hn + ' × ' + cn, hm & cm))
emit('交叉：连板高度 × 今日涨跌', cross)

# 交叉：缩量 × 高度（只留事件里下跌的）
cross2 = []
for h, hn in ((1, '1板'), (2, '2板'), (3, '>=3板')):
    hm = EV & (ch < 0) & ((prev_lu == h) if h < 3 else (prev_lu >= 3))
    for vn, vm in (('缩量<0.8', vr < 0.8), ('放量>=1.5', vr >= 1.5)):
        cross2.append((hn + ' 下跌 × ' + vn, hm & vm))
emit('交叉：下跌回踩 × 量比', cross2)

md = '\n'.join(hdr + out)
print(md)
if '--md' in sys.argv:
    p = sys.argv[sys.argv.index('--md') + 1]
    open(p, 'w', encoding='utf-8').write(md + '\n')
    jp = os.path.splitext(p)[0] + '.json'
    json.dump(rows, open(jp, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print('\n已写 %s / %s' % (p, jp))
