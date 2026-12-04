# -*- coding: utf-8 -*-
"""8.41.0 定标：在新四项里搜阈值，要求 0..4 档超额严格单调且 4 分档样本不塌。

只在「前半段样本」上选参数，再拿后半段验证——避免用全样本挑阈值造成的过拟合。
被搜的参数只有三个阈值 + 一个开关，搜索空间 54 组，不做更细的网格。
"""
import numpy as np, itertools

COST = 0.15
z = np.load("nfq_samples.npz", allow_pickle=True)
day = z["day"]; d = z["d"].astype(np.int64); f = z["f"].astype(np.float64); ok = z["ok"].astype(bool)
vr = z["vr"]; ch = z["ch"]; faild = z["faild"]; ma5d = z["ma5d"]; f5v = z["f5v"]; dirup = z["dirup"]
cal = day[np.clip(d, 0, len(day) - 1)]
net = f - COST

_, inv = np.unique(d, return_inverse=True)
base = np.zeros(len(net))
v0 = ok[:, 0] & (f[:, 0] != 0)
s0 = np.bincount(inv, weights=np.where(v0, net[:, 0], 0.0), minlength=inv.max() + 1)
c0 = np.bincount(inv, weights=v0.astype(float), minlength=inv.max() + 1)
base = (np.where(c0 > 0, s0 / np.maximum(c0, 1), 0.0))[inv]
ex = net[:, 0] - base

cu = np.unique(cal)
half = cu[len(cu) // 2]
mA = np.isin(cal, cu[-500:-250])      # 前半段（倒数 500~250 日）
mB = np.isin(cal, cu[-250:])          # 后半段（最近 250 日，验证）
m = v0

fund = (f5v >= 0) & (f5v <= 1)

def run(fd, vh, chh, use_dir, win):
    b = fund.astype(np.int8) + (faild >= fd).astype(np.int8) \
        + ((vr > 0) & (vr < vh) & (ma5d >= 0)).astype(np.int8)
    if use_dir:
        b = b + ((dirup == 1) & (ch < chh)).astype(np.int8)
    b = np.minimum(b, 4)
    out = []
    for k in range(5):
        mm = win & m & (b == k)
        out.append((mm.sum(), ex[mm].mean() if mm.sum() else 0))
    return out

best = []
for fd, vh, chh, ud in itertools.product((3, 5, 7), (1.0, 1.2, 1.5), (4, 5, 6), (0, 1)):
    a = run(fd, vh, chh, ud, mA)
    if a[-1][0] < 3000:
        continue
    seq = [x[1] for x in a]
    mono = all(seq[i] < seq[i + 1] + 0.005 for i in range(4))   # 允许 0.005pp 容差
    gain = seq[4] - seq[2]
    best.append((mono, gain, fd, vh, chh, ud, seq, a[-1][0]))

best.sort(key=lambda x: (not x[0], -x[1]))
print("单调 | 4分档-2分档 | faild vr ch dirup | 前半段超额 b0..b4 | b4样本")
for row in best[:10]:
    mono, gain, fd, vh, chh, ud, seq, n4 = row
    print("%s | %+.3f | %2d %.1f %d %d | %s | %d"
          % ("是" if mono else "否", gain, fd, vh, chh, ud,
             " ".join("%+.2f" % x for x in seq), n4))

if best:
    mono, gain, fd, vh, chh, ud, seq, n4 = best[0]
    print("\n选定：faild>=%d, 0<vr<%.1f 且站上MA5, %s ch<%d" % (fd, vh, "含" if ud else "不含", chh))
    print("后半段（最近250日）验证：")
    for tag, win in (("前半段", mA), ("后半段", mB)):
        r = run(fd, vh, chh, ud, win)
        print("  %s  %s   b4样本=%d" % (tag, "  ".join("b%d %+.3f(n%d)" % (i, v, n) for i, (n, v) in enumerate(r)), r[4][0]))
