# -*- coding: utf-8 -*-
"""龙头族体检：在「次日开盘买、T+k 收盘卖、扣 0.15%」的我方口径下，
测量涨停 / 连板 / 断板 / 龙头首阴这些传统龙头战法还剩多少溢价。

只读 cache/bars_nfq + nfq_samples.npz，不写任何线上表。

用法：python3 dragon.py [--json out.json]
输出：各族 n / 笔均净 / 胜率 / 赔率 / 日均 / 分年份，以及涨停族的高开-低开拆解。
"""
import os, json, sys, numpy as np

T = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
z = np.load(os.path.join(T, 'nfq_samples.npz'), allow_pickle=True)
d = z['d'].astype(np.int64); sk = z['sk'].astype(np.int64)
f = z['f'].astype(np.float64); oo = z['oo'].astype(np.float64)
vp = z['vp']; b = z['b']
day = z['day'].astype(np.int64); codes = z['codes']
NS, ND = len(codes), len(day)
DIX = {int(x): i for i, x in enumerate(day)}
yr = day // 10000
N = d.size

# ---------- 涨停 / 连板 ----------
def limit_of(code):
    c = str(code)
    if c.startswith(('30', '688', '689')):
        return 0.20
    if c.startswith(('8', '4', '92')):
        return 0.30
    return 0.10

LU = np.zeros((NS, ND), np.int8)      # 连板高度，0=当日非涨停
CH = np.zeros((NS, ND), np.float32)   # 当日涨跌幅%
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
        ch = cl / prev - 1
        CH[si, di] = ch * 100
        if abs(ch) <= 0.21:                     # 除权断点不计涨停
            if cl >= round(prev * (1 + lim), 2) - 0.005:
                streak += 1
                LU[si, di] = min(streak, 120)
            else:
                streak = 0
        prev = cl

lu = LU[sk, d]
prev_lu = np.where(d > 0, LU[sk, np.maximum(d - 1, 0)], 0)
chg = CH[sk, d]

# ---------- 分组 ----------
lu1 = lu == 1
lu2 = lu == 2
lu3 = lu == 3
lu4 = lu >= 4
broken = (prev_lu > 0) & (lu == 0)
shouyin = (prev_lu >= 2) & (lu == 0) & (chg < 0)
none = lu == 0

GROUPS = [
    ('全体（基准）', np.ones(N, bool)),
    ('非涨停股', none),
    ('今日涨停（合计）', lu > 0),
    ('  ├ 首板', lu1),
    ('  ├ 二板', lu2),
    ('  ├ 三板', lu3),
    ('  └ 四板及以上', lu4),
    ('涨停·次日高开', (lu > 0) & (oo > 0)),
    ('涨停·次日低开', (lu > 0) & (oo <= 0)),
    ('涨停缩量(vp=1)', (lu > 0) & (vp == 1)),
    ('断板次日（昨涨停今未封）', broken),
    ('龙头首阴（连板≥2后首根跌）', shouyin),
    ('首板·次日低开', lu1 & (oo <= 0)),
    ('二板+·次日低开', (lu >= 2) & (oo <= 0)),
]


def stat(m, k):
    if m.sum() < 50:
        return None
    net = f[m, k] - oo[m] - COST
    avg = float(net.mean())
    wr = float((net > 0).mean() * 100)
    win = float(net[net > 0].mean()) if (net > 0).any() else 0.0
    loss = float(net[net <= 0].mean()) if (net <= 0).any() else 0.0
    pay = abs(win / loss) if loss else 0.0
    ys = []
    dd = day[d[m]]
    for y in (2024, 2025, 2026):
        q = net[(dd // 10000) == y]
        ys.append(round(float(q.mean()), 2) if len(q) >= 50 else None)
    return dict(n=int(m.sum()), avg=round(avg, 2), wr=round(wr, 1), pay=round(pay, 2),
                perday=round(avg / (k + 1), 3), years=ys)


rows = []
print('样本 %d，股票 %d（缺日线 %d），日期 %s~%s' % (N, NS, miss, day[0], day[-1]))
print('\n%-26s %2s %8s %8s %7s %6s %7s  %s' % ('族', 'k', 'n', '笔均净%', '胜率%', '赔率', '日均%', '年份24/25/26'))
for name, m in GROUPS:
    for k in range(4):
        s = stat(m, k)
        if not s:
            continue
        rows.append(dict(group=name, hold=k + 1, **s))
        print('%-26s T+%d %8d %+8.2f %8.1f %6.2f %+7.3f  %s' % (
            name, k + 1, s['n'], s['avg'], s['wr'], s['pay'], s['perday'], s['years']))

# ---------- 只看 T+1，按连板高度看衰减 ----------
print('\n连板高度 × 持有期（笔均净%）')
print('%-10s %8s %8s %8s %8s' % ('高度', 'T+1', 'T+2', 'T+3', 'T+4'))
for name, m in [('0(非涨停)', none), ('1', lu1), ('2', lu2), ('3', lu3), ('>=4', lu4)]:
    if m.sum() < 50:
        print('%-10s %8s' % (name, '样本不足 n=%d' % m.sum()))
        continue
    vals = []
    for k in range(4):
        net = f[m, k] - oo[m] - COST
        vals.append('%+8.2f' % float(net.mean()))
    print('%-10s %s' % (name, ''.join(vals)))

if '--json' in sys.argv:
    p = sys.argv[sys.argv.index('--json') + 1]
    json.dump(rows, open(p, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print('\n已写 %s' % p)
