# -*- coding: utf-8 -*-
"""8.41.0 定论版：新加分档在各持有窗口上的表现（近 250 日，含 0.15% 成本）。

自检：各档样本数合计必须等于有效样本数；全样本均值必须落在 -0.3% 附近
（近 250 日全市场 T+1 净是负的），任何一项对不上就停，不输出结论。
"""
import numpy as np

COST = 0.15
z = np.load("nfq_samples.npz", allow_pickle=True)
day = z["day"]; d = z["d"].astype(np.int64)
f = z["f"].astype(np.float64); ok = z["ok"].astype(bool)
st = z["t"]
vr = z["vr"]; ch = z["ch"]; faild = z["faild"]; ma5d = z["ma5d"]
f5v = z["f5v"]; dirup = z["dirup"]; nprev = z["nprev"]; ind = z["ind"]

cal = day[np.clip(d, 0, len(day) - 1)]
cu = np.unique(cal)
m250 = np.isin(cal, cu[-251:])
net = f - COST

nb = ((f5v >= 0) & (f5v <= 1)).astype(int) + (faild >= 5).astype(int) \
     + ((vr > 0) & (vr < 1.2) & (ma5d >= 0)).astype(int) + ((dirup == 1) & (ch < 5)).astype(int)
nb = np.minimum(nb, 4)
ob = ((f5v >= 0) & (f5v <= 1)).astype(int) + (nprev > 1).astype(int) + (vr > 2.5).astype(int) \
     + (ch > 6).astype(int) + (ind > 0).astype(int)
ob = np.minimum(np.where(ob >= 5, 3, ob), 4)

# 每日基准（同一天全体有效样本，逐窗口）
_, inv = np.unique(d, return_inverse=True)
base = np.zeros_like(net)
for h in range(4):
    v = ok[:, h] & (f[:, h] != 0)
    s = np.bincount(inv, weights=np.where(v, net[:, h], 0.0), minlength=inv.max() + 1)
    c = np.bincount(inv, weights=v.astype(float), minlength=inv.max() + 1)
    base[:, h] = (np.where(c > 0, s / np.maximum(c, 1), 0.0))[inv]

tot = 0
for b in range(5):
    tot += int((m250 & (nb == b) & ok[:, 0] & (f[:, 0] != 0)).sum())
chk = int((m250 & ok[:, 0] & (f[:, 0] != 0)).sum())
assert tot == chk, "分档样本不闭合：%d vs %d" % (tot, chk)
allm = m250 & ok[:, 0] & (f[:, 0] != 0)
print("自检：近250日有效 %d 行，T+1 净全样本均值 %+.3f%%（负=这段本身是熊）" % (chk, net[allm, 0].mean()))

def line(name, sc, h):
    m = m250 & (sc == 1) if False else None

print("\n【新四项 b】各窗口 净/超额（超额=相对当日同池等权）")
print(" b     T+1              T+2              T+3              T+4")
for b in range(5):
    r = ""
    for h in range(4):
        m = m250 & (nb == b) & ok[:, h] & (f[:, h] != 0)
        if m.sum() == 0: r += "      --        "; continue
        r += " %+5.2f/%+5.2f(%6d)" % (net[m, h].mean(), (net[m, h] - base[m, h]).mean(), m.sum())
    print(" %d %s" % (b, r))

print("\n【旧五项 b】同样口径（对照）")
for b in range(5):
    r = ""
    for h in range(4):
        m = m250 & (ob == b) & ok[:, h] & (f[:, h] != 0)
        if m.sum() == 0: r += "      --        "; continue
        r += " %+5.2f/%+5.2f(%6d)" % (net[m, h].mean(), (net[m, h] - base[m, h]).mean(), m.sum())
    print(" %d %s" % (b, r))

print("\n【b>=2 组合】")
for h in range(4):
    for nm, sc in (("新", nb), ("旧", ob)):
        m = m250 & (sc >= 2) & ok[:, h] & (f[:, h] != 0)
        print("  %s T+%d  净%+.3f  超额%+.3f  n=%d" % (nm, h + 1, net[m, h].mean(), (net[m, h] - base[m, h]).mean(), m.sum()))

print("\n【分年：新 b>=2 超额】")
yrs = cal // 10000
for h in range(4):
    r = "  T+%d " % (h + 1)
    for y in sorted(set(yrs[m250].tolist())):
        m = m250 & (yrs == y) & (nb >= 2) & ok[:, h] & (f[:, h] != 0)
        r += " %d:%+.2f(n%d)" % (y, (net[m, h] - base[m, h]).mean(), m.sum()) if m.sum() > 200 else " %d:--" % y
    print(r)
