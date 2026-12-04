# -*- coding: utf-8 -*-
"""情绪宽度 × 板块动量 × 加分档 三维检验（不复权口径，只做统计，不改线上表）"""
import json, os, sys, numpy as np

T = os.path.dirname(os.path.abspath(__file__))
z = np.load(os.path.join(T, 'nfq_samples.npz'), allow_pickle=True)
d = z['d'].astype(np.int64); b = z['b'].astype(np.int64); f = z['f'].astype(np.float64)
day = z['day'].astype(np.int64); codes = list(z['codes'])
DI = {int(x): i for i, x in enumerate(day)}
ND = len(day)
print('samples', len(d), 'days', ND)

# ---------- 1. 全市场日线 -> 每日宽度 ----------
barsdir = os.path.join(T, 'cache', 'bars_nfq')
up = np.zeros(ND); cnt = np.zeros(ND); ret = np.zeros(ND); lim = np.zeros(ND)
stockret = {}   # code -> {dayidx: ret}
board = json.load(open(os.path.join(T, 'cache', 'board.json')))
files = os.listdir(barsdir)
for n, fn in enumerate(files):
    if not fn.endswith('.json'):
        continue
    code = fn[:-5]
    try:
        rows = json.load(open(os.path.join(barsdir, fn)))
    except Exception:
        continue
    if len(rows) < 3:
        continue
    ds = []; cs = []
    for r in rows:
        di = DI.get(int(r[0]))
        if di is not None:
            ds.append(di); cs.append(float(r[4]))
    if len(ds) < 3:
        continue
    ds = np.array(ds); cs = np.array(cs)
    rt = cs[1:] / cs[:-1] - 1.0
    idx = ds[1:]
    np.add.at(up, idx, (rt > 0).astype(np.float64))
    np.add.at(cnt, idx, 1.0)
    np.add.at(ret, idx, rt)
    np.add.at(lim, idx, (rt >= 0.098).astype(np.float64))
    stockret[code] = dict(zip(idx.tolist(), rt.tolist()))
    if (n + 1) % 1000 == 0:
        print('  bars', n + 1, flush=True)

valid = cnt > 500
breadth = np.where(valid, up / np.maximum(cnt, 1), np.nan)   # 上涨家数占比
eqret = np.where(valid, ret / np.maximum(cnt, 1), np.nan)    # 等权收益
limr = np.where(valid, lim / np.maximum(cnt, 1), np.nan)     # 涨停占比
print('breadth avg %.3f  min %.3f max %.3f' % (np.nanmean(breadth), np.nanmin(breadth), np.nanmax(breadth)))

# ---------- 2. 板块日收益 -> 板块动量/广度 ----------
boards = sorted(set(board.values()))
bmom = {bb: np.full(ND, np.nan) for bb in boards}
bup = {bb: np.full(ND, np.nan) for bb in boards}
acc = {bb: (np.zeros(ND), np.zeros(ND), np.zeros(ND)) for bb in boards}
for code, bb in board.items():
    sr = stockret.get(code)
    if not sr:
        continue
    s, c, u = acc[bb]
    for di, rt in sr.items():
        s[di] += rt; c[di] += 1; u[di] += 1 if rt > 0 else 0
for bb in boards:
    s, c, u = acc[bb]
    m = c >= 3
    avg = np.where(m, s / np.maximum(c, 1), np.nan)
    bup[bb] = np.where(m, u / np.maximum(c, 1), np.nan)
    # 20 日动量（板块平均日收益累加）
    mom = np.full(ND, np.nan)
    cs = 0.0; buf = []
    for i in range(ND):
        v = avg[i]
        buf.append(v if np.isfinite(v) else 0.0)
        if len(buf) > 20:
            buf.pop(0)
        if i >= 20 and m[i]:
            mom[i] = float(np.sum(buf))
    bmom[bb] = mom
print('boards', len(boards))

# ---------- 3. 滚动 250 日分位（无未来函数） ----------
def rpct(x, win=250):
    out = np.full(len(x), np.nan)
    for i in range(len(x)):
        if not np.isfinite(x[i]):
            continue
        seg = x[max(0, i - win):i]
        seg = seg[np.isfinite(seg)]
        if len(seg) < 60:
            continue
        out[i] = (seg < x[i]).mean()
    return out

pb = rpct(breadth)
pm = {bb: rpct(bmom[bb]) for bb in boards}
pu = {bb: rpct(bup[bb]) for bb in boards}

# ---------- 4. 挂到样本上 ----------
sB = pb[d]
bm = board
codeidx = {c: i for i, c in enumerate(codes)}
sk = z['sk'].astype(np.int64)
scode = np.array([codes[i] for i in sk]) if sk.max() < len(codes) else None
print('sk max', sk.max(), 'codes', len(codes))
sec_pm = np.full(len(d), np.nan); sec_pu = np.full(len(d), np.nan)
for bb in boards:
    mask_codes = np.array([c for c, x in bm.items() if x == bb])
    if len(mask_codes) == 0:
        continue
    sel = np.isin(scode, mask_codes)
    if not sel.any():
        continue
    sec_pm[sel] = pm[bb][d[sel]]
    sec_pu[sel] = pu[bb][d[sel]]
print('coverage breadth %.3f secmom %.3f' % (np.isfinite(sB).mean(), np.isfinite(sec_pm).mean()))

# ---------- 5. 评估 ----------
COST = 0.15
def terc(v):
    o = np.full(len(v), -1)
    o[np.isfinite(v) & (v < 1/3)] = 0
    o[np.isfinite(v) & (v >= 1/3) & (v < 2/3)] = 1
    o[np.isfinite(v) & (v >= 2/3)] = 2
    return o

tB = terc(sB); tM = terc(sec_pm); tU = terc(sec_pu)
np.savez_compressed(os.path.join(T, 'sent_feat.npz'), tB=tB, tM=tM, tU=tU,
                    sB=sB, sM=sec_pm, sU=sec_pu, breadth=breadth)
print('saved sent_feat.npz')
FORO = np.isfinite(z['oo'])  # 次日开盘价可得
oos = d >= (ND - 30)

def tab(mask_dim, name, k=4):
    print('\n=== %s × 加分档 → T+%d 净期望(开盘买口径近似：f-%.2f) ===' % (name, k, COST))
    print('档  n      全均   低     中     高    极差')
    rows = []
    for bi in range(5):
        base = (b == bi)
        tot = f[base, k - 1].mean()
        vals = []
        for q in range(3):
            m = base & (mask_dim == q)
            vals.append(f[m, k - 1].mean() if m.sum() > 200 else np.nan)
        sp = np.nanmax(vals) - np.nanmin(vals)
        print('%d %7d %6.2f %6.2f %6.2f %6.2f %6.2f' % (bi, base.sum(), tot, vals[0], vals[1], vals[2], sp))
        rows.append((bi, tot, vals, sp))
    return rows

rB = tab(tB, '情绪宽度分位')
rM = tab(tM, '板块20日动量分位')
rU = tab(tU, '板块当日广度分位')

# 样本外：最近 30 日，格内实际 vs 全样本格内预测 的 MAD
def oos_mad(mask_dim, name, k=4):
    tot = 0.0; n = 0
    for bi in range(5):
        for q in range(3):
            m = (b == bi) & (mask_dim == q)
            ins = m & (~oos)
            out = m & oos
            if ins.sum() < 500 or out.sum() < 30:
                continue
            tot += abs(f[ins, k - 1].mean() - f[out, k - 1].mean()) * out.sum()
            n += out.sum()
    print('%s 样本外加权 MAD(T+%d) = %.2fpp  (n=%d)' % (name, k, (tot / max(n, 1)) * 100, n))
    return (tot / max(n, 1)) * 100

print()
mB = oos_mad(tB, '情绪宽度'); mM = oos_mad(tM, '板块动量'); mU = oos_mad(tU, '板块广度')
m0 = 0.0; n0 = 0
for bi in range(5):
    m = (b == bi); ins = m & (~oos); out = m & oos
    m0 += abs(f[ins, 3].mean() - f[out, 3].mean()) * out.sum(); n0 += out.sum()
print('纯加分档基线 样本外加权 MAD(T+4) = %.2fpp  (n=%d)' % (m0 / n0 * 100, n0))

json.dump({'breadth': {str(int(day[i])): (float(breadth[i]) if np.isfinite(breadth[i]) else None) for i in range(ND)},
           'mad': {'base': m0 / n0 * 100, 'breadth': mB, 'sectmom': mM, 'sectup': mU}},
          open(os.path.join(T, 'sent_probe.json'), 'w'), ensure_ascii=False)
print('\nsaved sent_probe.json')
