# -*- coding: utf-8 -*-
"""四维度预研（2026-12-01）：全部结论只用 nfq_samples.npz 里已有的 147.6 万笔样本算，
   不引入新数据源，口径与 maxexp.json 完全一致：net = f - oo - 0.15，筛 ok[:,3] & 1<=ch<=9。
   产出：控制台表格 + 四维度预研_20261201.md
"""
import io, numpy as np

z = np.load('nfq_samples.npz')
f, oo, ok, ch = z['f'], z['oo'], z['ok'], z['ch']
t, b, ind, vr, faild, ma5d, f5v = z['t'], z['b'], z['ind'], z['vr'], z['faild'], z['ma5d'], z['f5v']
nprev, dirup, mae = z['nprev'], z['dirup'], z['mae']
d, day = z['d'], z['day']

m = np.isfinite(f[:, 3]) & (ok[:, 3] == 1) & (ch >= 1) & (ch <= 9)
sl = lambda a: a[m]
f4 = f[m]
oo4, t4, b4 = oo[m], t[m], b[m]
net4 = f4[:, 3] - oo4 - 0.15          # T+4 净
mx = f4.max(axis=1)                    # 四天最高收盘
mxn = mx - oo4 - 0.15                  # 四天最高的净（neg 用）
neg = mxn <= 0
gap = mx - f4[:, 3]                    # 上限 − 净期望（oo 抵消），单位 pp
mae4 = mae[m][:, 3]
year = day[d[m]].astype(np.int64) // 10000
N = len(net4)
print('样本 %d 笔' % N)

out = []
def w(s=''):
    out.append(s)
    print(s)

w('# 四维度预研（2026-12-01）')
w('')
w('样本 %d 笔（20210104~20261130，筛 ok[:,3] & 1%%≤ch≤9），口径 net = f − oo − 0.15。' % N)
w('')

# ---------- A 中位全负 / 动态筛格 ----------
w('## A. 11 格 T+4 中位全负，动态筛格是否可行')
w('')
w('| 格 | n | 中位 | 均值 | 上限中位 | neg |')
w('|---|---|---|---|---|---|')
cells = []
for ti in range(3):
    for bi in range(5):
        s = (t4 == ti) & (b4 == bi)
        n = int(s.sum())
        if n < 500:
            continue
        med, mean = np.median(net4[s]), net4[s].mean()
        cells.append(('ABC'[ti] + '|' + str(bi), n, med, mean, np.median(mx[s]), neg[s].mean()))
        w('| %s | %d | %+.2f%% | %+.2f%% | %+.2f%% | %.1f%% |' % (
            cells[-1][0], n, med, mean, cells[-1][4], cells[-1][5] * 100))
pos = [c for c in cells if c[2] > 0]
w('')
w('中位为正的格子：%d 个（共 %d 个）。' % (len(pos), len(cells)))
w('')

# 分年中位，看近年有没有转正
w('分年中位（%）——若近期某些格转正，"按近 250 日动态筛格"才有路：')
w('')
yrs = sorted(set(year.tolist()))
w('| 格 | ' + ' | '.join(str(y) for y in yrs) + ' |')
w('|---|' + '---|' * len(yrs))
for name, _, _, _, _, _ in cells:
    ti = 'ABC'.index(name[0]); bi = int(name[2])
    row = []
    for y in yrs:
        s = (t4 == ti) & (b4 == bi) & (year == y)
        row.append('%+.2f' % np.median(net4[s]) if s.sum() >= 200 else '—')
    w('| %s | %s |' % (name, ' | '.join(row)))
w('')
# 最近 250 日
recent = day[d[m]] >= np.sort(day)[-250]
rp = 0
for name, _, _, _, _, _ in cells:
    ti = 'ABC'.index(name[0]); bi = int(name[2])
    s = (t4 == ti) & (b4 == bi) & recent
    if s.sum() >= 200 and np.median(net4[s]) > 0:
        rp += 1
w('近 250 个交易日里，中位转正的格子：%d 个。' % rp)
w('')

# ---------- B 单维度能否把中位翻正 ----------
w('## B. 现有维度分桶，中位能否翻正')
w('')
dims = [('板块相对强度 ind', ind[m], 5), ('开盘缺口 oo', oo4, 5), ('量比 vr', vr[m], 5),
        ('距失败位 faild', faild[m], 5), ('MA5 距离 ma5d', ma5d[m], 5),
        ('5日主力 f5v', f5v[m], 5), ('当日涨幅 ch', ch[m], 5), ('前日连板 nprev', nprev[m], 'u')]
w('| 维度 | 桶 | n | 中位 | 均值 |')
w('|---|---|---|---|---|')
good_all = []
for name, arr, k in dims:
    if k == 'u':
        edges = np.unique(arr)
        groups = [(int(v), arr == v) for v in edges]
    else:
        qs = np.percentile(arr, np.linspace(0, 100, k + 1))
        qs[0] -= 1e-9
        groups = [('Q%d' % (i + 1), (arr > qs[i]) & (arr <= qs[i + 1])) for i in range(k)]
    for lab, s in groups:
        if s.sum() < 2000:
            continue
        r = (name, lab, int(s.sum()), np.median(net4[s]), net4[s].mean())
        if r[3] > 0:
            good_all.append(r)
        w('| %s | %s | %d | %+.2f%% | %+.2f%% |' % (name, lab, r[2], r[3], r[4]))
w('')
w('单维度里中位为正的桶：%d 个（共 %d 个桶）。' % (len(good_all), len(dims) * 5))
for r in good_all:
    w('- %s %s：n=%d 中位 %+.2f%% 均值 %+.2f%%' % r)
w('')

# 交叉：结构档 × ind 五分位
w('交叉一：结构档 t × 板块相对强度 ind 五分位（中位 / 均值，%）')
w('')
iq = np.percentile(sl(ind), [20, 40, 60, 80])
w('| t | ind Q1 | Q2 | Q3 | Q4 | Q5 |')
w('|---|---|---|---|---|---|')
cross_pos = 0
for ti in range(3):
    row = []
    for i in range(5):
        lo = -1e9 if i == 0 else iq[i - 1]
        hi = 1e9 if i == 4 else iq[i]
        s = (t4 == ti) & (sl(ind) > lo) & (sl(ind) <= hi)
        if s.sum() < 500:
            row.append('—')
        else:
            md = np.median(net4[s])
            if md > 0:
                cross_pos += 1
            row.append('%+.2f / %+.2f' % (md, net4[s].mean()))
    w('| %s | %s |' % ('ABC'[ti], ' | '.join(row)))
w('')
w('结构档×ind 的 15 个交叉格里，中位为正：%d 个。' % cross_pos)
w('')

# 交叉：加分档 × ind
w('交叉二：加分档 b × ind 五分位（中位，%）')
w('')
w('| b | Q1 | Q2 | Q3 | Q4 | Q5 |')
w('|---|---|---|---|---|---|')
c2 = 0
for bi in range(3):
    row = []
    for i in range(5):
        lo = -1e9 if i == 0 else iq[i - 1]
        hi = 1e9 if i == 4 else iq[i]
        s = (b4 == bi) & (sl(ind) > lo) & (sl(ind) <= hi)
        if s.sum() < 500:
            row.append('—')
        else:
            md = np.median(net4[s])
            if md > 0:
                c2 += 1
            row.append('%+.2f' % md)
    w('| %d | %s |' % (bi, ' | '.join(row)))
w('')
w('b×ind 的 15 格里中位为正：%d 个。' % c2)
w('')

# ---------- C 差值当波动标签 ----------
w('## C. 「上限 − 净期望」差值能否当波动标签')
w('')
w('差值 gap = 四天最高收盘 − T+4 收盘（pp，oo 抵消）。分 5 档看下行风险：')
w('')
gq = np.percentile(gap, [20, 40, 60, 80])
w('| gap 档 | n | gap 中位 | net4 均值 | net4 中位 | mae 中位 | f 最低中位 |')
w('|---|---|---|---|---|---|---|')
fmin = f4.min(axis=1)
for i in range(5):
    lo = -1e9 if i == 0 else gq[i - 1]
    hi = 1e9 if i == 4 else gq[i]
    s = (gap > lo) & (gap <= hi)
    w('| Q%d | %d | %+.2f | %+.2f%% | %+.2f%% | %+.2f%% | %+.2f%% |' % (
        i + 1, s.sum(), np.median(gap[s]), net4[s].mean(), np.median(net4[s]),
        np.median(mae4[s]), np.median(fmin[s])))
w('')
# 同净期望内比较
w('同净期望内比较：按 net4 五分位分组，组内再按 gap 高低二分，看 mae：')
w('')
nq = np.percentile(net4, [20, 40, 60, 80])
w('| net4 档 | gap 低组 mae | gap 高组 mae | 差 |')
w('|---|---|---|---|')
for i in range(5):
    lo = -1e9 if i == 0 else nq[i - 1]
    hi = 1e9 if i == 4 else nq[i]
    base = (net4 > lo) & (net4 <= hi)
    gm = np.median(gap[base])
    lowg = base & (gap <= gm)
    highg = base & (gap > gm)
    a1, a2 = np.median(mae4[lowg]), np.median(mae4[highg])
    w('| Q%d | %+.2f%% | %+.2f%% | %+.2fpp |' % (i + 1, a1, a2, a2 - a1))
w('')
# 相关性
c1 = np.corrcoef(gap, mae4)[0, 1]
c2 = np.corrcoef(gap, fmin)[0, 1]
c3 = np.corrcoef(gap, net4)[0, 1]
w('相关系数：gap vs mae %.3f；gap vs 四天最低 %.3f；gap vs net4 %.3f' % (c1, c2, c3))
w('')

# ---------- D neg 率 ----------
w('## D. neg 比例（四天最高也不赚）作为主展示')
w('')
w('全样本 neg = %.1f%%（n=%d）。对照：T+4 实际亏损概率 P(net4<0) = %.1f%%。' % (
    neg.mean() * 100, N, (net4 < 0).mean() * 100))
w('')
w('| 格 | n | neg | P(net4<0) | 差 |')
w('|---|---|---|---|---|')
for name, n, med, mean, mm, ng in cells:
    ti = 'ABC'.index(name[0]); bi = int(name[2])
    s = (t4 == ti) & (b4 == bi)
    w('| %s | %d | %.1f%% | %.1f%% | %+.1fpp |' % (name, n, ng * 100, (net4[s] < 0).mean() * 100,
                                                  (ng - (net4[s] < 0).mean()) * 100))
w('')
w('按年稳定性（全样本 neg 率）：')
w('')
w('| 年 | n | neg | P(net4<0) |')
w('|---|---|---|---|')
for y in yrs:
    s = year == y
    w('| %d | %d | %.1f%% | %.1f%% |' % (y, s.sum(), neg[s].mean() * 100, (net4[s] < 0).mean() * 100))
sd_neg = np.std([neg[year == y].mean() for y in yrs]) * 100
sd_med = np.std([np.median(net4[year == y]) for y in yrs])
w('')
w('年度间标准差：neg %.2fpp；T+4 中位 %.2fpp。' % (sd_neg, sd_med))
w('')
io.open('/home/user/Doubao/chats/38454381042666754/四维度预研_20261201.md', 'w', encoding='utf-8').write('\n'.join(out))
print('\n已写 四维度预研_20261201.md')
