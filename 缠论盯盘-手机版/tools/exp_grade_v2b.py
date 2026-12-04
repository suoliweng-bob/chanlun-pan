# -*- coding: utf-8 -*-
"""8.41.0 预研第二版：拆清「选股因子」和「择时因子」，一律看相对基准的超额。

第一版发现：近 250 日全样本 T+1 净均值本身是负的（约 -0.22%），直接看档位均值
会把市场 beta 当成选股能力。纳指>1% 的 +1.32% 差值就是典型——它只在大涨日成立，
是择时不是选股，塞进 b 等于「普涨日给所有票一起加分」。
"""
import numpy as np

COST = 0.15
z = np.load("nfq_samples.npz", allow_pickle=True)
day = z["day"]; d = z["d"].astype(np.int64); t = z["t"]; b_old = z["b"]
f = z["f"].astype(np.float64)
vr = z["vr"]; ch = z["ch"]; faild = z["faild"]; ma5d = z["ma5d"]
f5v = z["f5v"]; ind = z["ind"]; nprev = z["nprev"]; dirup = z["dirup"]
ok = z["ok"]

net = f[:, 0] - COST
valid = (ok[:, 0] == 1) & (f[:, 0] != 0)
cal = day[np.clip(d, 0, len(day) - 1)]
sub = valid & np.isin(cal, cal[np.unique(d)][-251:])

# 每日基准（同日全体有效样本的等权均值）——超额必须相对它算，否则会把 beta 当 alpha
base = np.zeros(len(net))
uniq_d, inv = np.unique(d, return_inverse=True)
daily = np.bincount(inv, weights=np.where(valid, net, 0), minlength=len(uniq_d))
cnt = np.bincount(inv, weights=valid.astype(float), minlength=len(uniq_d))
with np.errstate(invalid="ignore", divide="ignore"):
    avg = np.where(cnt > 0, daily / np.maximum(cnt, 1), 0)
base = avg[inv]
ex = net - base                     # 超额

print("近250日有效样本 %d；同日等权基准 T+1 净均值 %+.3f%%" % (sub.sum(), net[sub].mean()))

def tab(name, s, mask):
    print("\n== %s ==" % name)
    print(" 档      n      净均值     超额     胜率   超额胜率")
    for k in range(5):
        mm = mask & (s == k)
        if mm.sum() == 0: continue
        print("  %d %7d   %+7.3f  %+7.3f  %5.1f%%   %5.1f%%"
              % (k, mm.sum(), net[mm].mean(), ex[mm].mean(),
                 (net[mm] > 0).mean() * 100, (ex[mm] > 0).mean() * 100))

tab("旧五项（现网 b）", b_old, sub)

OLD = {"资金": (f5v >= 0) & (f5v <= 1), "纳指>1%": nprev > 1, "量比>2.5": vr > 2.5,
       "涨>6%": ch > 6, "板块翻红": ind > 0}
NEW4 = {"资金": (f5v >= 0) & (f5v <= 1), "缓冲>=5%": faild >= 5,
        "缩量回踩": (vr > 0) & (vr < 1.2) & (ma5d >= 0),
        "笔向上未暴涨": (dirup == 1) & (ch < 5)}
NEW5 = dict(NEW4); NEW5["跑赢板块"] = ind > 0

def sc(tbl, mask):
    s = np.zeros(len(mask), dtype=np.int16)
    for v in tbl.values(): s += v.astype(np.int16)
    return np.minimum(s, 4)          # 四项/五项全中也压到 4，档位定义不变（0..4）

tab("新四项（资金/缓冲/缩量/笔向）", sc(NEW4, sub), sub)
tab("新五项（+跑赢板块）", sc(NEW5, sub), sub)

print("\n== 分年稳定性（超额，T+1）==")
yrs = (cal // 10000).astype(int)
for y in sorted(set(yrs[sub].tolist())):
    m = sub & (yrs == y)
    line = "  %d  n=%7d 基准%+.2f  旧b3 %+.2f  新b3 %+.2f  新b4 %+.2f" % (
        y, m.sum(), net[m].mean(),
        ex[m & (b_old == 3)].mean() if (m & (b_old == 3)).sum() > 50 else float("nan"),
        ex[m & (sc(NEW4, sub) == 3)].mean() if (m & (sc(NEW4, sub) == 3)).sum() > 50 else float("nan"),
        ex[m & (sc(NEW4, sub) == 4)].mean() if (m & (sc(NEW4, sub) == 4)).sum() > 50 else float("nan"))
    print(line)

print("\n== 择时因子：纳指>1% 到底在赚什么 ==")
for k, v in (("纳指>1%", nprev > 1), ("纳指<=1%", nprev <= 1)):
    m = sub & v
    print("  %-8s n=%6d  净%+.3f  超额%+.3f  当日基准%+.3f" % (k, m.sum(), net[m].mean(), ex[m].mean(), base[m].mean()))
