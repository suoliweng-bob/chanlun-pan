# -*- coding: utf-8 -*-
"""战法库生成器（按口径）：市场档 × 加分档组 × 持有期 → 实测日均净溢价 + 三道稳定性门

用法：
  python3 gen_tac_bi.py zigzag   # 默认，读 nfq_samples.npz   → tactics.json
  python3 gen_tac_bi.py strict   # 读 nfq_samples_strict.npz → tactics_strict.json

两套口径的表结构与门完全一致，只是样本来源不同；不许互相填充。
"""
import sys
import numpy as np, os, json, urllib.request
import s4lib as S4

BI = (sys.argv[1] if len(sys.argv) > 1 else "zigzag").strip().lower()
SRC = "nfq_samples.npz" if BI == "zigzag" else "nfq_samples_strict.npz"
OUTF = "tactics.json" if BI == "zigzag" else "tactics_strict.json"

# 买入口径：close＝当日收盘买（线上口径，与缺口未补一致）；open＝次日开盘买（旧口径，留作对照）
BUY = os.environ.get('BUY', 'close')

T = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
z = np.load(os.path.join(T, SRC), allow_pickle=True)
d = z['d'].astype(np.int64); b = z['b']; f = z['f'].astype(np.float64); oo = z['oo'].astype(np.float64)
day = z['day'].astype(np.int64); ND = len(day)
if BUY == 'close':
    net = np.stack([f[:, k] - COST for k in range(4)], 1)       # 收盘买，省掉隔夜跳空成本
else:
    net = np.stack([f[:, k] - oo - COST for k in range(4)], 1)  # 开盘买，要付跳空
ok = np.isfinite(net[:, 3])
di = np.unique(d[ok]); half = di[len(di) // 2]
yr = day // 10000

# ---------- 沪深300 20 日涨幅（两端同源）----------
CACHE = os.path.join(T, 'cache', 'hs300.json')
def hs300():
    try:
        if os.path.exists(CACHE) and os.path.getmtime(CACHE) > 0:
            js = json.load(open(CACHE))
        else:
            raise IOError('no cache')
    except Exception:
        u = ('https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData'
             '?symbol=sh000300&scale=240&ma=no&datalen=600')
        req = urllib.request.Request(u, headers={'Referer': 'https://finance.sina.com.cn'})
        raw = urllib.request.urlopen(req, timeout=20).read().decode('utf-8')
        js = json.loads(raw)
        json.dump(js, open(CACHE, 'w'))
    m = {int(x['day'].replace('-', '')): float(x['close']) for x in js}
    c = np.array([m.get(int(x), np.nan) for x in day])
    m20 = np.full(ND, np.nan)
    for i in range(20, ND):
        if np.isfinite(c[i]) and np.isfinite(c[i - 20]) and c[i - 20] > 0:
            m20[i] = c[i] / c[i - 20] - 1
    return m20

m20 = hs300()
ms = np.where(m20 < -0.02, 0, np.where(m20 > 0.02, 2, 1))
msa = ms[d]
LB = ['跌<-2%', '平-2~+2%', '涨>+2%']

GROUPS = [(0, 0), (1, 1), (2, 2), (3, 3), (4, 4), (2, 3), (3, 4), (0, 1)]

rows = []
for mi in range(3):
    for lo, hi in GROUPS:
        base = (msa == mi) & (b >= lo) & (b <= hi) & ok
        for oth in ((None,) if BUY == 'close' else (None, 0, 1)):
          mb = base if oth is None else (base & (oo <= oth))
          for k in range(4):
            m = mb
            n = int(m.sum())
            # 8.43.0：容量线 1200 -> 200。原线把涨市 b4（848 笔）挡在表外，mapTac 匹配不到战法，
            # 整段票在选股链第一关消失。样本够不够是展示信息，不是"能不能存在"的条件。
            if n < 200:
                continue
            x = net[m, k]
            avg = float(x.mean())
            wr = float((x > 0).mean() * 100)
            win = float(x[x > 0].mean()) if (x > 0).any() else 0.0
            loss = float(x[x <= 0].mean()) if (x <= 0).any() else 0.0
            pay = abs(win / loss) if loss else 0.0
            ndays = len(np.unique(d[m]))
            a = net[m & (d < half), k]; bb = net[m & (d >= half), k]
            same = bool(len(a) > 200 and len(bb) > 200 and (a.mean() > 0) == (bb.mean() > 0))
            ys = []
            for yy in (2024, 2025, 2026):
                q = net[m & (yr[d] == yy), k]
                ys.append(round(float(q.mean()), 2) if len(q) >= 100 else None)
            pos_y = sum(1 for v in ys if v is not None and v > 0)
            u, dp, _cnt = S4.panel_flat(d[mb], net[mb, k])
            sq = S4.stats(u, dp) or {}
            # 8.9.45：再加一套近一年口径（最近 250 个交易日），两年等权掩盖不了近期失效
            m1y = m & (d >= ND - 250)
            n1y = int(m1y.sum())
            if n1y >= 200:
                x1y = net[m1y, k]
                avg1y = float(x1y.mean())
                wr1y = float((x1y > 0).mean() * 100)
                perday1y = round(avg1y / (k + 1), 3)
            else:
                avg1y = wr1y = perday1y = None
            rows.append(dict(mkt=mi, mktlb=LB[mi], blo=lo, bhi=hi, oo=oth, hold=k + 1, n=n, days=ndays,
                             avg=round(avg, 2), wr=round(wr, 1), pay=round(pay, 2),
                             perday=round(avg / (k + 1), 3), same=same, years=ys, posy=pos_y,
                             n_1y=n1y, avg_1y=None if avg1y is None else round(avg1y, 2),
                             wr_1y=None if wr1y is None else round(wr1y, 1),
                             perday_1y=perday1y,
                             d_nd=sq.get('nd'), d_mean=sq.get('dmean'), d_t=sq.get('t'),
                             d_wr=sq.get('dwr'), d_r250=sq.get('r250')))

# ---------- 质量门 ----------
user_bad = [r for r in rows if r['n'] >= 2000]
# 8.41.0：与主口径同门——后两段同号 + 与近一年同号 + 日级 t>=1.0。
# 原来要求三段同号 + 两段为正，换血后把近一年仍有效的格也一并否决了（2024 段噪声太大）。
def _pass(r):
    y = r['years']; a = r['avg_1y']
    if r['avg'] <= 0 or r.get('d_t') is None or r['d_t'] < 1.0: return False
    if y[1] is None or y[2] is None or y[1] * y[2] <= 0: return False
    if a is None or a <= 0 or y[2] * a <= 0: return False
    return True
passed = [r for r in user_bad if _pass(r)]
failed = [r for r in user_bad if r not in passed]

def name_of(r):
    tag = '加分%d' % r['blo'] if r['blo'] == r['bhi'] else '加分%d-%d' % (r['blo'], r['bhi'])
    o = '' if r.get('oo') is None else ('｜次日低开≤%d%%' % r['oo'])
    return '%s｜%s%s｜持T+%d' % (r['mktlb'], tag, o, r['hold'])

for r in passed:
    r['name'] = name_of(r)
passed.sort(key=lambda r: -r['perday'])

out = dict(ver='TAC-%s-b4' % int(day[-1]), caliber=BI, buy=BUY, cost=COST, samp=int(ok.sum()),
           half=str(int(day[half])),
           m20_now=round(float(m20[-1]) * 100, 2) if np.isfinite(m20[-1]) else None,
           mkt_now=int(ms[-1]), pass_n=len(passed), fail_n=len(failed),
           passed=passed, failed=failed[:20],
           best_by_mkt={str(mi): [r for r in passed if r['mkt'] == mi][:5] for mi in range(3)},
           rows_all=rows)

# ---------- 证据线用的格子均值表（8.43.0）----------
# 15 格（3 档 × 5 个精确加分档）× 4 个持有期的笔均与样本数。
# 和 rows_all 的区间均值不是一回事：rows_all 是「b∈[lo,hi]」这一段的均值，相邻分数会摊薄；
# 这里是精确分数，用来回答「这一格今天值不值得出手」，而不是「这一格跟哪条」。
# 两套口径各自算、各自输出，不许互相填充。
grid, gridn = {}, {}
for mi in range(3):
    for v in range(5):
        aa, nn = [], []
        for k in range(4):
            m = (msa == mi) & (b == v) & ok & np.isfinite(net[:, k])
            n_ = int(m.sum())
            aa.append(round(float(net[m, k].mean()), 2) if n_ > 0 else 0.0)
            nn.append(n_)
        grid['%d|%d' % (mi, v)] = aa
        gridn['%d|%d' % (mi, v)] = nn
out['grid'] = grid
out['grid_n'] = gridn
json.dump(out, open(os.path.join(T, OUTF), 'w'), ensure_ascii=False, indent=1)

print('样本 %d  分界 %s  当前市场 %s (m20 %+.2f%%)' % (ok.sum(), day[half], LB[ms[-1]], m20[-1] * 100))
print('\n== 过门战法（按日均净溢价排序，前 12）==')
print('%-30s %8s %7s %6s %6s %8s %s' % ('战法', '笔均%', '日均%', '胜率%', '赔率', 'n', '分年'))
for r in passed[:12]:
    print('%-30s %+8.2f %+7.3f %6.1f %6.2f %8d %s' % (r['name'], r['avg'], r['perday'], r['wr'], r['pay'], r['n'], r['years']))
print('\n== 没过门（负期望或前后半段反向），只作警示 ==')
for r in sorted(failed, key=lambda x: x['perday'])[:8]:
    print('%-30s %+8.2f %+7.3f %6.1f %%  same=%s %s' % (name_of(r), r['avg'], r['perday'], r['wr'], r['same'], r['years']))
print('\nsaved ' + OUTF)
