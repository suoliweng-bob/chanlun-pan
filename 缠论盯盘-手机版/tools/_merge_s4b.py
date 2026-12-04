# -*- coding: utf-8 -*-
"""把 tail_multi.py 与 s4_b.py 的按日聚合也改成 s4lib：消除第 3、4 份实现。"""
import io

T = "/home/user/Doubao/chats/38454381042666754/缠论盯盘-手机版/tools/"

# 1) s4lib 增 panel_flat / stats
p = T + "s4lib.py"
s = io.open(p, encoding="utf-8").read()
if "def panel_flat(" not in s:
    anchor = "def mean_t(dp):"
    add = '''def panel_flat(dd, x):
    """扁平输入版本（日索引数组 + 收益数组）→ (u, dp, cnts)"""
    dd = np.asarray(dd)
    x = np.asarray(x, float)
    if dd.size == 0:
        return None, None, None
    u, inv = np.unique(dd, return_inverse=True)
    sums = np.bincount(inv, weights=x)
    cnts = np.bincount(inv)
    return u, sums / np.maximum(cnts, 1), cnts


def stats(u, dp, r250=250):
    """由 (u, dp) 算 nd/dmean/t/dwr/wl/r250；不足两日返回 None"""
    if u is None or dp is None or len(u) < 2:
        return None
    mu, t = mean_t(dp)
    nd = int(len(u))
    k = int((np.asarray(dp) > 0).sum())
    last = np.asarray(dp)[np.asarray(u) > np.asarray(u).max() - r250]
    return {'nd': nd, 'dmean': round(mu, 3), 't': round(float(t), 2),
            'dwr': round(k * 100.0 / nd, 1), 'wl': round(wilson(k, nd), 1),
            'r250': None if last.size < 20 else round(float(last.mean()), 3)}


''' + anchor
    s = s.replace(anchor, add, 1)
    # s4 改为复用 stats
    i = s.index("def s4(mask, fut, yr=None")
    j = s.index("if yr is not None:")
    new = '''def s4(mask, fut, yr=None, years=(2024, 2025, 2026), r250=250):
    """一行给全；yr 为空则不算单年主导。返回 None 表示样本不足以做日级检验。"""
    u, dp = panel(mask, fut)
    out = stats(u, dp, r250)
    if out is None:
        return None
    out['dom'] = 0
    '''
    s = s[:i] + new + s[j:]
    io.open(p, "w", encoding="utf-8").write(s)
    print("s4lib upgraded")

# 2) tail_multi：_wilson/_daily/_s4 转发
p = T + "tail_multi.py"
s = io.open(p, encoding="utf-8").read()
i = s.index("def _wilson(k, n, z=1.96):")
j = s.index("def stat(m):")
new = '''import s4lib as S4


def _wilson(k, n, z=1.96):
    return S4.wilson(k, n, z)


def _daily(m):
    """一天一个等权组合观测（实现在 s4lib）"""
    return S4.panel_flat(d[m], NET['T1C'][m])


def _s4(m):
    u, dp, cnts = _daily(m)
    r = S4.stats(u, dp)
    if r is None:
        return None
    tot = float(NET['T1C'][m].sum())
    share = {}
    for y in (2024, 2025, 2026):
        m2 = m & (yr == y)
        if m2.sum() > 0 and tot != 0:
            share[str(y)] = round(float(NET['T1C'][m2].sum()) / tot, 2)
    top = max(share.values()) if share else 0
    r['share'] = share
    r['domin'] = 1 if top >= 0.7 else 0
    return r


'''
s = s[:i] + new + s[j:]
io.open(p, "w", encoding="utf-8").write(s)
print("tail_multi merged")

# 3) s4_b：s4 转发
p = T + "s4_b.py"
s = io.open(p, encoding="utf-8").read()
i = s.index("def s4(m):")
j = s.index("js = json.load(")
new = '''def s4(m):
    """一天一个等权组合观测（实现在 s4lib）"""
    u, dp, cnts = S4.panel_flat(d[m], NET[m])
    return S4.stats(u, dp)


'''
s = s[:i] + new + s[j:]
s = s.replace("import numpy as np", "import numpy as np\nimport s4lib as S4", 1)
io.open(p, "w", encoding="utf-8").write(s)
print("s4_b merged")
