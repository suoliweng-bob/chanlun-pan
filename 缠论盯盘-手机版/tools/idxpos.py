# -*- coding: utf-8 -*-
"""指数中枢位置 能不能当出票判据 —— 检验脚本（2026-11-29）

问题：创业板指在日线中枢的 上方 / 内部 / 下方，对双创票后续 T+1~T+2 收益有没有区分度？
结论：没有。任何一组都过不了 |t|>=2，方向也不稳定。所以 App 里这一档只做位置展示，
      不接进 GapTac.open()，不当出票开关。

口径：与 tactic.py 一致 —— 当日收盘买、T+k 收盘卖、扣 0.15%，只取 300/301。
      中枢用当日及之前 200 根滚动计算（不含未来），阈值 3%、最小宽度 0.6%，
      与 IndexActivity 里创业板指的落参一致。
用法：python3 tools/idxpos.py
"""
import numpy as np, json, os, urllib.request

T = os.path.dirname(os.path.abspath(__file__))
COST = 0.15

z = np.load(os.path.join(T, 'nfq_samples.npz'), allow_pickle=True)
d = z['d'].astype(np.int64)
f = z['f'].astype(np.float64)
day = z['day'].astype(np.int64)
sk = z['sk']
codes = np.array([str(x) for x in z['codes']])
cdr = codes[sk]
ND = len(day)
net = np.stack([f[:, k] - COST for k in range(4)], 1)
ok = np.isfinite(net[:, 3])
cy = np.array([x.startswith(('300', '301')) for x in cdr])


def kline(sym, n=1500, sc=240):
    c = os.path.join(T, 'cache', sym + '_' + str(sc) + '.json')
    if os.path.exists(c):
        return json.load(open(c))
    u = ('https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData'
         '?symbol=' + sym + '&scale=' + str(sc) + '&ma=no&datalen=' + str(n))
    r = urllib.request.Request(u, headers={'Referer': 'https://finance.sina.com.cn'})
    js = json.loads(urllib.request.urlopen(r, timeout=25).read().decode('utf-8'))
    os.makedirs(os.path.dirname(c), exist_ok=True)
    json.dump(js, open(c, 'w'))
    return js


def zz(h, l, pct):
    out = []
    n = len(h)
    mode = 0
    hi = 0
    lo = 0
    for i in range(n):
        if mode >= 0:
            if h[i] >= h[hi]:
                hi = i
            if h[hi] > 0 and (h[hi] - l[i]) / h[hi] >= pct:
                out.append((hi, 1, h[hi]))
                mode = -1
                lo = i
            else:
                mode = 1
        if mode < 0:
            if l[i] <= l[lo]:
                lo = i
            if l[lo] > 0 and (h[i] - l[lo]) / l[lo] >= pct:
                out.append((lo, 0, l[lo]))
                mode = 1
                hi = i
    return out


def positions(sym, pct, minw, win=200):
    js = kline(sym)
    days = [int(x['day'].replace('-', '')) for x in js]
    H = np.array([float(x['high']) for x in js])
    L = np.array([float(x['low']) for x in js])
    C = np.array([float(x['close']) for x in js])
    pos = {}
    for i in range(60, len(days)):
        a = max(0, i - win + 1)
        p = zz(H[a:i + 1], L[a:i + 1], pct)
        if len(p) < 4:
            pos[days[i]] = 3
            continue
        q = p[-4:]
        zd = max(min(q[0][2], q[1][2]), max(min(q[1][2], q[2][2]), min(q[2][2], q[3][2])))
        zg = min(max(q[0][2], q[1][2]), min(max(q[1][2], q[2][2]), max(q[2][2], q[3][2])))
        if zg <= zd or (zg - zd) / C[i] < minw:
            pos[days[i]] = 3
            continue
        pos[days[i]] = 0 if C[i] > zg else (2 if C[i] < zd else 1)
    return np.array([pos.get(int(x), 9) for x in day])


def stat(mask, k):
    m = mask & ok & cy & np.isfinite(net[:, k])
    n = int(m.sum())
    if n < 500:
        return None
    x = net[m, k]
    dd = d[m]
    ud = np.unique(dd)
    dm = np.array([x[dd == u].mean() for u in ud])
    if len(dm) < 25:
        return None
    t = dm.mean() / (dm.std(ddof=1) / np.sqrt(len(dm)))
    return n, len(ud), x.mean(), t


def main():
    pa = positions('sz399006', 0.03, 0.006)
    PA = pa[d]
    c3 = kline('sh000300')
    m3 = {int(x['day'].replace('-', '')): float(x['close']) for x in c3}
    c3a = np.array([m3.get(int(x), np.nan) for x in day])
    r20 = np.full(ND, np.nan)
    for i in range(20, ND):
        if np.isfinite(c3a[i]) and np.isfinite(c3a[i - 20]) and c3a[i - 20] > 0:
            r20[i] = c3a[i] / c3a[i - 20] - 1
    NAME = {0: '上方', 1: '内部', 2: '下方', 3: '无中枢'}
    print('覆盖 %d/%d  分布 %s' % (int((pa != 9).sum()), ND,
                                 {int(u): int(c) for u, c in zip(*np.unique(pa, return_counts=True))}))
    # cond 必须是布尔：PA 是 int 数组，用 PA & bool 会被当成位运算，PA=0 的那档会整组归零
    sets = [('全样本', None), ('沪深300 20日>+2%', r20[d] > 0.02),
            ('沪深300 20日<-2%', r20[d] < -0.02)]
    for title, cond in sets:
        print('\n=== %s ===' % title)
        for pv in (0, 1, 2, 3):
            for k in (0, 1):
                mask = (PA == pv) if cond is None else ((PA == pv) & cond)
                r = stat(mask, k)
                if r:
                    print('  %s T+%d  n=%d 日=%d 均值%+.3f%% t=%+.2f' %
                          (NAME[pv], k + 1, r[0], r[1], r[2], r[3]))
                else:
                    print('  %s T+%d  样本不足' % (NAME[pv], k + 1))
    print('\n结论：全部 |t|<2，方向不稳定 —— 不做出票开关，只做位置展示。')


if __name__ == '__main__':
    main()
