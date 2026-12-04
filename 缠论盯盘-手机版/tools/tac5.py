# -*- coding: utf-8 -*-
"""市场档拆分离线验证：三档（现行）vs 五档（±1%/±3%）

只读样本库 + 沪深300，不写 tactics.json、不动线上表。
同一套四道门，只换「市场档」的分桶边界，看每档还剩多少条、够不够用。

用法：
    python3 tac5.py            # 三档 + 五档都跑，打印对比
    python3 tac5.py --json out.json
"""
import numpy as np, os, json, sys

T = os.path.dirname(os.path.abspath(__file__))
COST = 0.15
MINN = 1200          # 进候选的最少笔数（与 tactic.py 同）
USER_N = 2000        # 质量门要求的最少笔数（与 tactic.py 同）

z = np.load(os.path.join(T, 'nfq_samples.npz'), allow_pickle=True)
d = z['d'].astype(np.int64); b = z['b']; f = z['f'].astype(np.float64); oo = z['oo'].astype(np.float64)
day = z['day'].astype(np.int64); ND = len(day)
net = np.stack([f[:, k] - oo - COST for k in range(4)], 1)
ok = np.isfinite(net[:, 3])
di = np.unique(d[ok]); half = di[len(di) // 2]
yr = day // 10000


def hs300():
    js = json.load(open(os.path.join(T, 'cache', 'hs300.json')))
    m = {int(x['day'].replace('-', '')): float(x['close']) for x in js}
    c = np.array([m.get(int(x), np.nan) for x in day])
    m20 = np.full(ND, np.nan)
    for i in range(20, ND):
        if np.isfinite(c[i]) and np.isfinite(c[i - 20]) and c[i - 20] > 0:
            m20[i] = c[i] / c[i - 20] - 1
    return m20


m20 = hs300()

SCHEMES = {
    'three': ([-0.02, 0.02], ['跌<-2%', '平-2~+2%', '涨>+2%']),
    'five': ([-0.03, -0.01, 0.01, 0.03],
             ['深跌<-3%', '跌-3~-1%', '平-1~+1%', '涨+1~+3%', '强涨>+3%']),
}

GROUPS = [(0, 0), (1, 1), (2, 2), (3, 3), (4, 4), (2, 3), (3, 4), (0, 1)]


def bucket(edges, v):
    out = np.zeros(len(v), dtype=np.int8)
    for i, e in enumerate(edges):
        out += (v >= e)
    out[~np.isfinite(v)] = -1
    return out


def run(edges, labels, verbose=False):
    ms = bucket(np.array(edges), m20)
    msa = ms[d]
    rows = []
    for mi in range(len(labels)):
        base0 = (msa == mi) & ok
        for lo, hi in GROUPS:
            gp = (b >= lo) & (b <= hi)
            for oth in (None, 0, 1):
                oq = np.ones(d.size, bool) if oth is None else (oo <= oth)
                for k in range(4):
                    m = base0 & gp & oq
                    n = int(m.sum())
                    if n < MINN:
                        continue
                    x = net[m, k]
                    avg = float(x.mean())
                    wr = float((x > 0).mean() * 100)
                    win = float(x[x > 0].mean()) if (x > 0).any() else 0.0
                    loss = float(x[x <= 0].mean()) if (x <= 0).any() else 0.0
                    pay = abs(win / loss) if loss else 0.0
                    a = net[m & (d < half), k]; bb = net[m & (d >= half), k]
                    same = bool(len(a) > 200 and len(bb) > 200 and (a.mean() > 0) == (bb.mean() > 0))
                    ys = []
                    for yy in (2024, 2025, 2026):
                        q = net[m & (yr[d] == yy), k]
                        ys.append(round(float(q.mean()), 2) if len(q) >= 100 else None)
                    posy = sum(1 for v in ys if v is not None and v > 0)
                    rows.append(dict(mkt=mi, mktlb=labels[mi], blo=lo, bhi=hi, oo=oth, hold=k + 1,
                                     n=n, days=len(np.unique(d[m])), avg=round(avg, 2),
                                     wr=round(wr, 1), pay=round(pay, 2), perday=round(avg / (k + 1), 3),
                                     same=same, years=ys, posy=posy))
    passed = [r for r in rows if r['n'] >= USER_N and r['same'] and r['posy'] >= 2 and r['avg'] > 0]
    return rows, passed


def summary(rows, passed, labels, tag):
    print('\n===== %s =====' % tag)
    print('候选 %d 条 → 过门 %d 条' % (len(rows), len(passed)))
    print('%-9s %6s %6s %8s %8s %7s %6s %5s' % ('档', '候选', '过门', '最好日/天', '中位日/天', '最好胜率', '最好N', '可用'))
    tot = 0
    for mi, lb in enumerate(labels):
        ca = [r for r in rows if r['mkt'] == mi]
        ps = [r for r in passed if r['mkt'] == mi]
        tot += len(ps)
        pd = sorted([r['perday'] for r in ps])
        best = max(ps, key=lambda x: x['perday']) if ps else None
        usable = [r for r in ps if r['perday'] > 0.15]
        print('%-9s %6d %6d %8s %8s %7s %6s %5d' % (
            lb, len(ca), len(ps),
            ('%+.3f' % best['perday']) if best else '—',
            ('%+.3f' % pd[len(pd) // 2]) if pd else '—',
            ('%.1f%%' % best['wr']) if best else '—',
            best['n'] if best else '—',
            len(usable)))
    print('过门合计 %d' % tot)
    return tot


def main():
    res = {}
    for tag in ('three', 'five'):
        edges, labels = SCHEMES[tag]
        rows, passed = run(edges, labels)
        res[tag] = dict(edges=edges, labels=labels, cand=len(rows), passed_n=len(passed),
                        passed=passed)
        summary(rows, passed, labels, '%s（%s）' % (tag, '/' .join('%+.0f%%' % (e * 100) for e in edges)))

    # 现行表核对：三档过门数应为 48/17/42
    print('\n对照现行 tactics.json：')
    tj = json.load(open(os.path.join(T, 'tactics.json'), encoding='utf-8'))
    import collections
    c = collections.Counter(p['mkt'] for p in tj['passed'])
    print('  线上表 %s：%s（合计 %d）' % (tj['ver'], dict(c), sum(c.values())))
    c2 = collections.Counter(p['mkt'] for p in res['three']['passed'])
    print('  本脚本三档：%s（合计 %d）' % (dict(c2), len(res['three']['passed'])))

    # 五档相对三档的关键问题：平市拆开后还剩几条
    print('\n关键结论数据：')
    for tag in ('three', 'five'):
        r = res[tag]
        for p in sorted(r['passed'], key=lambda x: -x['perday'])[:1]:
            pass
        best = sorted(r['passed'], key=lambda x: -x['perday'])
        if best:
            b0 = best[0]
            print('  %s 全表最好：%s 加分%d-%d oo=%s 持T+%d 日均 %+.3f%% n=%d' % (
                tag, b0['mktlb'], b0['blo'], b0['bhi'], b0['oo'], b0['hold'], b0['perday'], b0['n']))
    if '--json' in sys.argv:
        p = sys.argv[sys.argv.index('--json') + 1]
        json.dump({k: {kk: vv for kk, vv in v.items() if kk != 'passed'} for k, v in res.items()},
                  open(p, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
        print('已写 %s' % p)


if __name__ == '__main__':
    main()
