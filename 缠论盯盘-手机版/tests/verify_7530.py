#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""7.53.0 校验：止损口径（收盘确认 + 日线ZD−0.3ATR20）、破位剔除、距加位>3% 只观察、档位时点"""
import io, json, os, re, sys

P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
T = os.path.join(P, 'tools')
S = os.path.join(P, 'src', 'com', 'doubao', 'chanlun')
ok = fail = 0


def A(c, m):
    global ok, fail
    if c:
        ok += 1
    else:
        fail += 1
        print('FAIL ' + m)


def rd(p):
    return io.open(p, encoding='utf-8').read()


d = rd(os.path.join(S, 'Data.java'))
p = rd(os.path.join(S, 'PickLocal.java'))
pk = rd(os.path.join(T, 'pick.py'))
pj = json.load(io.open(os.path.join(T, 'pick.json'), encoding='utf-8'))

# ---- 源码层：字段与算式 ----
A('public double atr = 0;' in d, 'Row 有 atr 字段')
A('public double stop = 0;' in d, 'Row 有 stop 字段')
A('r.atr = round2(s20 / c20)' in d, '日线 ATR20 计算（TR 的 20 日均）')
A('r.stop = r.atr > 0 ? round2(r.zd - 0.3 * r.atr) : round2(r.zd)' in d, 'stop = 日线ZD − 0.3ATR20')
A('r.atr = o.optDouble("atr")' in d, '快刷回填 atr')
A('PKBATCH = ""' in d and 'PKBATCH = j.optString("batch"' in d, '解析 batch')
A('b.append(PKBATCH).append(" 档 · ")' in d, '头部先显示档位时点')
A('o.optDouble("stop", 0) > 0 ? " ｜ 止损"' in d, '名单行显示本票止损位')

# ---- 源码层：两条硬过滤 ----
A('if (r.zd > 0 && r.price < r.zd) { nBroke++; continue; }' in p, '破日线ZD 直接剔除')
A('boolean far = r.zg > 0 && r.price < r.zg && (r.zg - r.price) / r.price > 0.03;' in p, '距加位>3% 判定')
A('o.put("far", 1);' in p and 'fars.add(o);' in p, 'far 进观察不进可做')
A('int nFar = Math.min(fars.size(), 8);' in p, 'far 最多挂 8 只')
A('out.put("n_pick", pa.length() - nFar)' in p, 'n_pick 不算 far')
A('out.put("n_far", fars.size())' in p, '输出 n_far')
A('ss.put("破位", nBroke);' in p, 'skip_stat 分项计破位')
A('o.put("stop", round2(r.stop > 0 ? r.stop : r.failPx))' in p, 'picks 带 stop')
A('static String batchOf(String slot)' in p and 'return "11:32";' in p, 'batchOf 槽位映射')
A('T+2 收盘主卖、T+4 收盘必清' in p, 'how 写明持有与卖出')
A('（日线ZD−0.3ATR）次日开盘清，盘中插针不动' in p, 'how 写明止损触发方式')


# ---- 离线口径同源 ----
A('def batch_of' in pk or '--batch' in pk, 'pick.py 支持 --batch')
A('skip_stat' in pk, 'pick.py 输出 skip_stat')
A('n_far' in pk, 'pick.py 输出 n_far')

# ---- 产物层：pick.json ----
picks = pj.get('picks') or []
A(pj.get('buy') == 'close', '仍为收盘买')
A(pj.get('batch') in ('09:31', '11:32', '14:45', '15:05'), 'batch 字段有效（%s）' % pj.get('batch'))
A(pj.get('n_far', 0) >= 0 and 'n_far' in pj, 'n_far 存在')
A(isinstance(pj.get('skip_stat'), dict), 'skip_stat 为对象')
A(len(picks) <= 20, '名单不超 20 只（含观察 far）')
bad = [x for x in picks if x.get('far') != 1 and x.get('zd') and x.get('price', 0) < x['zd']]
A(not bad, '名单里没有已破日线ZD 的票（越界 %s）' % [x['code'] for x in bad])
for x in picks:
    if x.get('far') == 1:
        A(x.get('ok') == 0, '%s far 一律 ok=0' % x.get('code'))
        break
okp = [x for x in picks if x.get('ok') == 1]
A(all(x.get('stop', 0) < x.get('zd', 0) < x.get('price', 0) for x in okp), '可做票 stop < zd < price')
A(all(x.get('atr', 0) > 0 for x in okp), '可做票都有 ATR')
A(not [x for x in okp if x.get('far') == 1], '可做列表不含 far')
A(all(x['price'] >= x['zg'] - 1e-9 or (x['zg'] - x['price']) / x['price'] <= 0.03 for x in okp),
  '可做票要么站上加位、要么距加位 ≤3%')

# ---- 版本 ----
b = rd(os.path.join(P, 'build.sh'))
m = re.search(r'--version-code (\d+)', b)
v = re.search(r'--version-name "([\d.]+)"', b)
A(m and int(m.group(1)) >= 146, 'versionCode >= 146')
A(v and tuple(int(x) for x in v.group(1).split('.')) >= (7, 53, 0), 'versionName >= 7.53.0')

print('7.53.0 校验：%d 项通过，%d 项失败' % (ok, fail))
sys.exit(1 if fail else 0)
