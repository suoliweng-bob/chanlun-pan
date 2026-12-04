# -*- coding: utf-8 -*-
"""8.41.0 预研：加分项换血能不能成立。

旧五项（现网）：5日资金 0~1亿 / 隔夜纳指>1% / 量比>2.5 / 当日涨>6% / 板块翻红
  —— 纳指是外盘不是个股 alpha；量比>2.5 与涨>6% 都是「已经涨了」的事后描述，
     实测放量追高是亏钱的；板块翻红门槛太低，多数交易日都成立。

新五项（候选）：
  N1 资金 0~1亿            （保留，唯一有资金含义）
  N2 距失效位 faild>=5%    （下方有缓冲，赔率的结构来源）
  N3 缩量回踩 vr<1.2 且 站上MA5
  N4 个股跑赢板块 ind>0    （相对强度，比「板块翻红」接近 alpha）
  N5 笔向向上且当日未暴涨 dirup 且 ch<5

判据：新档位在近 250 日子样本上必须①单调（分越高净期望越高）②A 档（b>=2）均值
不低于旧口径 ③样本量不能塌。三条任一不达标就不换。
"""
import numpy as np, json

COST = 0.15
z = np.load("nfq_samples.npz", allow_pickle=True)
day = z["day"]; d = z["d"]; t = z["t"]; b_old = z["b"]; b5 = z["b5"]
f = z["f"].astype(np.float64)
vr = z["vr"]; ch = z["ch"]; faild = z["faild"]; ma5d = z["ma5d"]
f5v = z["f5v"]; ind = z["ind"]; nprev = z["nprev"]; dirup = z["dirup"]
ok = z["ok"]

# 只算可成交（买入侧已剔封板，卖出侧按窗口）与有效未来价
cal = day[np.unique(d).astype(int)]        # d 是日历日序号，day 是序号->YYYYMMDD
last250 = set(cal[-251:].tolist())
m250 = np.isin(day.astype(np.int64)[d.astype(np.int64)], list(last250)) if False else np.array([x in last250 for x in day[np.clip(d,0,len(day)-1)]])

net = f[:, 0] - COST          # T+1 收盘卖，净
valid = (ok[:, 0] == 1) & (f[:, 0] != 0)

# ---- 旧口径 ----
n_old = {"资金": (f5v >= 0) & (f5v <= 1), "纳指>1%": nprev > 1, "量比>2.5": vr > 2.5,
         "涨>6%": ch > 6, "板块翻红": ind > 0}
# ---- 新口径 ----
n_new = {"资金": (f5v >= 0) & (f5v <= 1), "缓冲>=5%": faild >= 5,
         "缩量回踩": (vr > 0) & (vr < 1.2) & (ma5d >= 0),
         "跑赢板块": ind > 0,
         "笔向上未暴涨": (dirup == 1) & (ch < 5)}

def score(tbl, mask):
    s = np.zeros(mask.sum(), dtype=np.int16)
    for v in tbl.values():
        s += v[mask].astype(np.int16)
    raw = s.copy()
    s = np.where(raw >= 5, 3, np.minimum(raw, 4))   # 五项全中按 3 记（过热反向）
    return s, raw

sub = m250 & valid
print("近250日有效样本 %d / 全样本 %d" % (sub.sum(), valid.sum()))

def report(name, s, raw):
    print("\n== %s ==" % name)
    print(" 档   n     T+1净均值  中位   胜率   (与上档差)")
    prev = None
    for k in range(5):
        mm = sub & (s == k)
        n = int(mm.sum())
        if n == 0:
            print("  %d    0        -" % k); continue
        avg = net[mm].mean(); med = float(np.median(net[mm])); wr = (net[mm] > 0).mean() * 100
        dif = "" if prev is None else "%+.2f" % (avg - prev)
        print("  %d %6d   %+7.3f   %+6.2f  %5.1f%%   %s" % (k, n, avg, med, wr, dif))
        prev = avg
    a = sub & (s >= 2)
    print(" A档(b>=2): n=%d 净均值 %+.3f%% 胜率 %.1f%%" % (a.sum(), net[a].mean(), (net[a] > 0).mean() * 100))
    print(" 全中(raw=5)占比 %.1f%%" % (100.0 * (sub & (raw >= 5)).sum() / sub.sum()))

s_old, raw_old = score(n_old, np.ones_like(valid))
s_new, raw_new = score(n_new, np.ones_like(valid))
report("旧五项", s_old, raw_old)
report("新五项", s_new, raw_new)

# 逐项单因子：近250日该单项命中 vs 未命中的净差
print("\n== 单因子增量（近250日 T+1 净，命中-未命中的差值）==")
for tag, tbl in (("旧", n_old), ("新", n_new)):
    for k, v in tbl.items():
        a = sub & v; c = sub & (~v)
        if a.sum() < 200 or c.sum() < 200:
            print("  %s %-12s 样本太小" % (tag, k)); continue
        print("  %s %-12s n=%7d  命中 %+.3f  未中 %+.3f  差 %+.3f"
              % (tag, k, a.sum(), net[a].mean(), net[c].mean(), net[a].mean() - net[c].mean()))
