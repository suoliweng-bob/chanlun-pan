# -*- coding: utf-8 -*-
"""逐股成本模型：显式费用 + 平方根冲击，毛/净分离。

显式费用（创业板，散户参考，单位 %）：
  佣金 万2.5 双边 = 0.025*2；印花税 0.05% 仅卖出；深市无过户费
冲击（平方根定律，单边 %）：
  impact = LAMBDA * sigma * (q / A)^0.5
  sigma 个股日波动(%)，A 个股日均成交额(元)，q 参考单笔金额(元)
LAMBDA 为待前向校准参数，先给文献区间 0.3~0.8，默认 0.5。
"""
import os
import json
import glob
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
COMMISSION_ONE = 0.025   # 万2.5
STAMP = 0.05             # 卖出印花税
LAMBDA = 0.5             # 平方根冲击系数（待前向校准）
Q_REF = 50000.0          # 参考单笔 5 万元


def stock_liq(fp):
    rows = json.load(open(fp, encoding="utf-8"))
    V = np.array([r[5] for r in rows], float)
    C = np.array([r[4] for r in rows], float)
    A = V * C                      # 日成交额(元)
    ret = np.diff(np.log(C)) * 100
    return np.median(A), np.std(ret)


def build():
    out = {}
    for fp in glob.glob(os.path.join(HERE, "cache", "bars_nfq", "*.json")):
        code = os.path.basename(fp)[:-5]
        A, sig = stock_liq(fp)
        impact_one = LAMBDA * sig * (Q_REF / A) ** 0.5
        explicit_rt = COMMISSION_ONE * 2 + STAMP
        cost_rt = explicit_rt + 2 * impact_one   # 双边冲击
        out[code] = dict(
            amt_yi=round(A / 1e8, 2),
            sigma=round(float(sig), 2),
            impact_one=round(float(impact_one), 3),
            cost_rt=round(float(cost_rt), 3),
        )
    return out


if __name__ == "__main__":
    out = build()
    cs = np.array([v["cost_rt"] for v in out.values()])
    print(f"逐股双边总成本(%)：中位 {np.median(cs):.3f} ｜ 25/75 分位 "
          f"{np.percentile(cs, 25):.3f}/{np.percentile(cs, 75):.3f} ｜ 区间 {cs.min():.3f}~{cs.max():.3f}")
    for code in ("300118", "300750"):
        if code in out:
            print(code, json.dumps(out[code], ensure_ascii=False))
    json.dump(out, open(os.path.join(HERE, "stock_cost.json"), "w", encoding="utf-8"),
              ensure_ascii=False)
    print("已写出 stock_cost.json，共", len(out), "只")
