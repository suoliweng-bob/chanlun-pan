# -*- coding: utf-8 -*-
"""给 pick.json 每只票补上「卖出阶梯」四档（T+1..T+4 的同格历史 avg/wr/n 与目标价）。
只加字段，不改名单、不改任何判据。用法： python3 add_ladder.py [--asof 20261127]
"""
import argparse, io, json, os, shutil, time

HERE = os.path.dirname(os.path.abspath(__file__))
ap = argparse.ArgumentParser()
ap.add_argument('--pick', default=os.path.join(HERE, 'pick.json'))
ap.add_argument('--tac', default=os.path.join(HERE, 'tactics.json'))
a = ap.parse_args()

pick = json.load(io.open(a.pick, encoding='utf-8'))
tac = json.load(io.open(a.tac, encoding='utf-8'))
mkt = pick.get('mkt')
mktlb = pick.get('mktlb', '')
# 市场档：优先用名单里记的 mkt 索引，缺失时按标签反查
LB = ['跌<-2%', '平-2~+2%', '涨>+2%']
if mkt is None and mktlb in LB:
    mkt = LB.index(mktlb)

rows = [r for r in tac['passed'] if r['mkt'] == mkt]
ALL = [r for r in (tac.get('rows_all') or []) if r['mkt'] == mkt]

def ladder(bv):
    cand = [r for r in rows if r['blo'] <= bv <= r['bhi']]
    if not cand:
        return {}
    exact = [r for r in cand if r['blo'] == r['bhi'] == bv]
    pool = exact or sorted(cand, key=lambda r: (r['bhi'] - r['blo'], -r['perday']))[:4]
    best = {}
    for r in pool:
        k = r['hold']
        if k not in best or r['perday'] > best[k]['perday']:
            best[k] = r
    out = {}
    for k, r in best.items():
        out[str(k)] = dict(avg=r['avg'], wr=r['wr'], n=r['n'], perday=r['perday'])
    return out

def weak1(bv):
    """T+1 弱档：同格未过门的 T+1 行（n、笔均、日均、胜率）；没有就返回 None"""
    cand = [r for r in ALL if r['hold'] == 1 and r['blo'] <= bv <= r['bhi']]
    if not cand:
        return None
    cand.sort(key=lambda r: (r['bhi'] - r['blo'], -r['n']))
    r = cand[0]
    return dict(avg=r['avg'], wr=r['wr'], n=r['n'], perday=r['perday'], weak=1)


n_add = 0
for p in pick.get('picks', []):
    lad = ladder(p.get('b'))
    if not lad:
        continue
    price = float(p['price'])
    w = weak1(p.get('b'))
    if w and '1' not in lad:
        w['tgt'] = round(price * (1 + w['avg'] / 100.0), 2)
        lad['1'] = w
    for k, v in lad.items():
        v['tgt'] = round(price * (1 + v['avg'] / 100.0), 2)
    p['lad'] = lad
    n_add += 1

pick['lad_ts'] = time.strftime('%Y-%m-%d %H:%M')
shutil.copy2(a.pick, a.pick + '.bak-lad')
io.open(a.pick, 'w', encoding='utf-8').write(json.dumps(pick, ensure_ascii=False, indent=1))
print('补阶梯：%d 只 / 可用档位示例 %s' % (n_add, json.dumps(pick['picks'][0].get('lad'), ensure_ascii=False)))
