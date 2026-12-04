# -*- coding: utf-8 -*-
"""模型线 J：短期反转 + 低波动（第三套候选源，独立于两套缠论口径）

来历：561 天外部模型试验（model_lab.py）里，唯一在全样本上过 +0.30 线的组合是
「五日跌超 3% + 价在 MA60 上方 + ATR 占比最低那一撮」，而且只在沪深300 20 日 > +2%
（涨市）时成立：
    涨市 177 天  净 T+2 +0.35%  胜率 54.2%
    平市 169 天  净 T+2 −0.37%（不出手）
    跌市 150 天  净 T+2 +0.15%（超额 −0.06，属于 beta 不是 alpha，也不出手）

所以这条线是**带市场闸门的**：涨市出票，平市/跌市直接空仓并写明原因。
它跟 zigzag / strict 两条缠论产线并行、互不覆盖，也不参与它们的判定表。

用法：
    python3 pick_model.py                  # 用 cache/bars_nfq 最新一根
    python3 pick_model.py --asof 20261127  # 指定日
"""
import argparse
import datetime
import glob
import json
import os

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
BARS = os.path.join(HERE, "cache", "bars_nfq")
COST = 0.15
MIN_AMT = 0.5
MAX_CH = 9.5
TOP = 10
DECLINE = -3.0      # 五日跌幅门槛（%）
ATR_MULT = 1.0      # 止损 = 收盘 − 1.0×ATR20（用户锁定的 ATR 倍数）


def load_bars(fp, asof):
    rows = json.load(open(fp))
    rows.sort(key=lambda r: r[0])
    if asof:
        rows = [r for r in rows if int(r[0]) <= asof]
    if len(rows) < 120:
        return None
    d = np.array([int(r[0]) for r in rows], np.int64)
    arr = np.array([[float(x) for x in r[1:6]] for r in rows], np.float64)
    c = arr[:, 3]
    chg = np.zeros(len(c))
    prev = np.where(c[:-1] > 0, c[:-1], 1.0)
    chg[1:] = np.where(c[1:] > 0, (c[1:] / prev - 1) * 100, 0)
    ch2 = chg.copy()
    ch2[np.abs(chg) > 21] = 0.0
    adj = 100.0 * np.cumprod(1 + ch2 / 100.0)
    return d, arr, adj, c, ch2


def mkt_state(asof):
    """沪深300 20 日涨跌 → 涨市/平市/跌市（与 App 的 rg 档同一分法）"""
    hs = json.load(open(os.path.join(HERE, "cache", "hs300.json"), encoding="utf-8"))
    rows = [(int(r["day"].replace("-", "")), float(r["close"])) for r in hs]
    rows.sort()
    if asof:
        rows = [r for r in rows if r[0] <= asof]
    if len(rows) < 21:
        return 0, "数据不足"
    m20 = (rows[-1][1] / rows[-21][1] - 1) * 100
    tag = "涨>+2%" if m20 > 2 else ("跌<-2%" if m20 < -2 else "平-2~+2%")
    return m20, tag


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--asof", type=int, default=0)
    ap.add_argument("--top", type=int, default=TOP)
    ap.add_argument("--out", default=os.path.join(HERE, "model_pick.json"))
    a = ap.parse_args()

    names = {}
    try:
        names = json.load(open(os.path.join(HERE, "cache", "names.json"), encoding="utf-8"))
    except Exception:
        pass

    m20, mtag = mkt_state(a.asof)
    stats = {}
    try:
        stats = json.load(open(os.path.join(HERE, "model_stats.json"), encoding="utf-8"))
    except Exception:
        stats = {}
    # 上屏身份以 model_gate_check.py 的闸门结论为准（缺该文件时沿用统计卡里的 trust）
    try:
        g = json.load(open(os.path.join(HERE, "model_gate.json"), encoding="utf-8"))
        gv = (g.get("models") or {}).get("J 反转+低波动") or {}
        for k, v in stats.items():
            if k.startswith("J") and gv.get("verdict"):
                v["trust"] = gv["verdict"]
                if gv.get("fails"):
                    base = (v.get("trust_note") or "").strip()
                    tail = "闸门：" + "；".join(gv["fails"])
                    v["trust_note"] = (base + "（" + tail + "）") if base else tail
    except Exception:
        pass
    out = {"model": "J 反转+低波动", "ver": "M-" + (str(a.asof) if a.asof else "live"),
           "stats": stats,
           "day": 0, "mkt": mtag, "mkt20": round(m20, 2), "gate": False,
           # runat = 本次计算发生的时间，与行情日无关。
           # 目的是让「今天没票」和「表停更了好几天」在页面上一眼可分——
           # 平市本来就不出票，空表是正确输出，不该被看成链路断了。
           "runat": datetime.datetime.now().strftime("%Y%m%d-%H%M"),
           "rows": [], "note": "", "cost": COST,
           "risk": "仅为信息整理与历史统计，不构成投资建议，不指导实盘买卖。"}

    if mtag != "涨>+2%":
        out["note"] = ("市场档 " + mtag + "（沪深300 20日 " + ("%+.2f" % m20) + " 个百分点）："
                       "本线只在涨市出票。平市净期望为负、跌市超额为负，历史上都是不该做的时候。")
        json.dump(out, open(a.out, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
        print("市场档 %s → 空仓（%s）" % (mtag, a.out))
        return

    cand = []
    for fp in sorted(glob.glob(os.path.join(BARS, "300*.json")) + glob.glob(os.path.join(BARS, "301*.json"))):
        try:
            got = load_bars(fp, a.asof)
        except Exception:
            continue
        if got is None:
            continue
        d, arr, adj, c, chg = got
        o, h, l, cl = arr[:, 0], arr[:, 1], arr[:, 2], arr[:, 3]
        n = len(cl)
        vol = arr[:, 4]
        if n < 65:
            continue
        # 复权尺度：只用最后一天的比例把当日价格换算成连续化，特征都在连续化序列上算
        sc = adj[-1] / cl[-1] if cl[-1] > 0 else 1.0
        A = adj
        ma60 = A[-60:].mean()
        ret5 = (A[-1] / A[-6] - 1) * 100
        tr = np.maximum((h - l) * sc,
                        np.maximum(np.abs(h * sc - np.r_[A[0], A[:-1]]), np.abs(l * sc - np.r_[A[0], A[:-1]])))
        atr = tr[-20:].mean()
        amt20 = float(np.mean(vol[-20:] * cl[-20:])) / 1e8
        if not (A[-1] > ma60 and ret5 <= DECLINE):
            continue
        if amt20 < MIN_AMT or A[-1] <= 2 or abs(chg[-1]) >= MAX_CH:
            continue
        code = os.path.basename(fp)[:-5]
        cand.append(dict(code=code, name=names.get(code, code), day=int(d[-1]), hit=["J"],
                         price=round(float(cl[-1]), 2), ret5=round(float(ret5), 2),
                         atrp=round(float(atr / A[-1] * 100), 2),
                         atr=round(float(atr / sc), 3),
                         stop=round(float(cl[-1] - ATR_MULT * atr / sc), 2),
                         amt=round(amt20, 2)))
    if not cand:
        out["note"] = "涨市但今日没有符合条件的票（跌超 3% 且仍在 MA60 上方）"
    else:
        cand.sort(key=lambda x: x["atrp"])
        out["rows"] = cand[:a.top]
        out["gate"] = True
        out["day"] = cand[0]["day"]
        out["note"] = ("涨市（沪深300 20日 %+.2f%%）：反转+低波动 %d 只。"
                       "买入=当日收盘照价，持有 T+2（也给出 T+1/T+3 供对照），"
                       "收盘跌破止损线次日开盘清。" % (m20, len(out["rows"])))
    # 退役闸门：model_gate_check.py 判 retire=true 时停止出票（不改判据，只关出口）
    try:
        g2 = json.load(open(os.path.join(HERE, "model_gate.json"), encoding="utf-8"))
        rv = (g2.get("retire") or {}).get("J 反转+低波动") or {}
        if rv.get("retire"):
            out["rows"] = []
            out["gate"] = False
            out["note"] = ("模型线已进入退役观察，不再出票：" + (rv.get("why") or "")
                           + "。恢复须人工清理 model_gate_hist.json 后重新评估。")
    except Exception:
        pass
    json.dump(out, open(a.out, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    print("涨市 → %d 只（%s）" % (len(out["rows"]), a.out))
    for r in out["rows"][:5]:
        print("   %s %s %.2f 五日在 %.1f%% ATR %.2f%%" % (r["code"], r["name"][:6], r["price"], r["ret5"], r["atrp"]))


if __name__ == "__main__":
    main()
