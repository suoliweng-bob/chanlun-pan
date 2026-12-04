# -*- coding: utf-8 -*-
"""近一年（250 个交易日）窗口体检表 —— 给线上一页表补「这个格子现在还灵不灵」。

口径：
  1) 只用最近 250 个交易日（按样本库里出现过的交易日倒数 250 个），不加时间衰减（区间本身就短）。
  2) 收益口径与主表一致：次日开盘买 → T+k 收盘卖，再折（不是收盘买），所以数字可执行。
  3) 按「加分档 × 窗口」出：毛期望（0.01%）、胜率（0.1%）、样本数。股性、结构档一律不参与（锁定规则）。
  4) 只做体检展示与「近一年为负就不做」的降级门，不改主表净期望、不改 ACT_ON。

用法： python3 optwin.py [--npz nfq_samples.npz] [--days 250]
产出： 往 winrate.json / wr_live.json 注入 rg / rgw / rgn / rgdays / rgcut
"""
import os, json, argparse, io
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
ap = argparse.ArgumentParser()
ap.add_argument("--npz", default=os.path.join(HERE, "nfq_samples.npz"))
ap.add_argument("--days", type=int, default=250)
ap.add_argument("--wr", default=os.path.join(HERE, "winrate.json"))
ap.add_argument("--live", default=os.path.join(HERE, "wr_live.json"))
a = ap.parse_args()

z = np.load(a.npz)
d, b, r, f, oo, day = z["d"], z["b"], z["r"], z["f"], z["oo"], z["day"]
F = f.astype(np.float64)
O = oo.astype(np.float64)
# 开盘买口径：把样本日收盘到 T+k 收盘，折成次日开盘到 T+k 收盘
ORS = ((1 + F / 100.0) / (1 + O[:, None] / 100.0) - 1) * 100.0
R = r > 0

dates = np.unique(d)
cut = int(dates[-a.days])
cut_date = int(day[cut])
m_in = d >= cut
print("窗口 %s 起 ~ %s，样本 %d" % (cut_date, int(day[int(dates[-1])]), int(m_in.sum())))

rg = [[0] * 4 for _ in range(5)]
rgw = [[0] * 4 for _ in range(5)]
rgn = [0] * 5
for bi in range(5):
    m = m_in & (b == bi)
    rgn[bi] = int(m.sum())
    for k in range(4):
        if rgn[bi] < 30:
            continue
        rg[bi][k] = int(round(float(ORS[m, k].mean()) * 100))
        rgw[bi][k] = int(round(float(R[m, k].mean()) * 1000))
    print("  档 %d n=%d 毛 %s 胜率 %s" % (bi, rgn[bi], rg[bi], [x / 10.0 for x in rgw[bi]]))

for fn in (a.wr, a.live):
    j = json.load(io.open(fn, encoding="utf-8"))
    j["rg"] = rg
    j["rgw"] = rgw
    j["rgn"] = rgn
    j["rgdays"] = a.days
    j["rgcut"] = str(cut_date)
    with io.open(fn, "w", encoding="utf-8", newline="\n") as fp:
        json.dump(j, fp, ensure_ascii=False, separators=(",", ":"))
    print("inject -> %s" % os.path.basename(fn))
