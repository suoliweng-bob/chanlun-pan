# -*- coding: utf-8 -*-
"""T+1 ~ T+3 持有窗口回溯（大样本）：新浪活跃股 300 只 × 约 120 个交易日。

口径与手机 App / 电脑面板一致：日线 6% zigzag 中枢、支撑压力、MA5、方向、T+1 档位。
（30 分钟 ZD 需要逐日的历史分时，这里用日线支撑第一档兜底，和 App 的兜底规则一致。）

输出：按档位（A/B/C）× 持有 1/2/3 天的 胜率 / 平均收益 / +2% 达成率 / 期间最大回撤。
"""
import json, os, sys, time

sys.path.insert(0, ".")
import check_stock as C

HERE = os.path.dirname(os.path.abspath(__file__))
UNIV = os.path.join(HERE, "_univ300.json")


def universe(n_pages=3, per=100):
    if os.path.exists(UNIV):
        try:
            return json.load(open(UNIV))
        except Exception:
            pass
    out = []
    for p in range(1, n_pages + 1):
        u = ("https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php/"
             "Market_Center.getHQNodeData?page=%d&num=%d&sort=amount&asc=0&node=hs_a&symbol=&_s_r_a=page"
             % (p, per))
        try:
            raw = C.get(u, referer="https://finance.sina.com.cn/")
            arr = json.loads(raw)
            for a in arr:
                code = a.get("code") or ""
                if len(code) == 6 and code[0] in "0369":
                    out.append(code)
        except Exception as e:
            print("universe page %d fail %s" % (p, e))
        time.sleep(0.4)
    out = sorted(set(out))
    json.dump(out, open(UNIV, "w"))
    return out


def rows_of(code):
    bars = C.daily(code)
    out = []
    n = len(bars)
    if n < 70:
        return out
    for i in range(60, n - 3):
        bs = bars[: i + 1]
        pts = C.zigzag(bs)
        if not pts:
            continue
        zg, zd = C.zone(pts)
        c, h, l = bs[-1]["c"], bs[-1]["h"], bs[-1]["l"]
        cl = [b["c"] for b in bs]
        ma5 = sum(cl[-5:]) / 5.0
        sup = sorted({round(v, 2) for _, t, v in pts if t == 0 and v < c}, reverse=True)[:2]
        fail = sup[0] if sup else None
        faildist = (c / fail - 1) * 100 if fail else 99
        up = pts[-1][1] == 1
        above = c > ma5
        if up and above and faildist >= 3:
            g = "A"
        elif ((not up) and (not above)) or faildist < 3:
            g = "C"
        else:
            g = "B"
        rec = dict(code=code, date=bs[-1]["d"], g=g, faildist=faildist, up=up, above=above)
        for k in (1, 2, 3):
            seg = bars[i + 1: i + 1 + k]
            if len(seg) < k:
                rec["r%d" % k] = None
                continue
            rec["r%d" % k] = (seg[-1]["c"] / c - 1) * 100
            rec["h%d" % k] = (max(b["h"] for b in seg) / c - 1) * 100
            rec["d%d" % k] = (min(b["l"] for b in seg) / c - 1) * 100
            rec["p%d" % k] = 1 if max(b["h"] for b in seg) / c - 1 >= 2 else 0
        out.append(rec)
    return out


def agg(rs, k):
    rs = [r for r in rs if r.get("r%d" % k) is not None]
    if not rs:
        return None
    n = len(rs)
    win = sum(1 for r in rs if r["r%d" % k] > 0) / n * 100
    ret = sum(r["r%d" % k] for r in rs) / n
    hi = sum(r["h%d" % k] for r in rs) / n
    dd = sum(r["d%d" % k] for r in rs) / n
    p2 = sum(r["p%d" % k] for r in rs) / n * 100
    return dict(n=n, win=win, ret=ret, hi=hi, dd=dd, p2=p2)


def main():
    codes = universe()
    print("候选 %d 只" % len(codes))
    allrows = []
    ok = 0
    for i, c in enumerate(codes):
        try:
            rs = rows_of(c)
            if rs:
                allrows += rs
                ok += 1
        except Exception:
            pass
        if (i + 1) % 50 == 0:
            print("  %d/%d 成功 %d 样本 %d" % (i + 1, len(codes), ok, len(allrows)))
            sys.stdout.flush()
        time.sleep(0.25)
    print("\n有效 %d 只，样本 %d 条\n" % (ok, len(allrows)))

    print("%-14s %3s %6s %7s %9s %9s %9s %8s" % ("分组", "H", "样本", "胜率", "平均收益", "期间最高", "平均回撤", "+2%达成"))
    for g in ("A", "B", "C", "ALL"):
        sub = allrows if g == "ALL" else [r for r in allrows if r["g"] == g]
        for k in (1, 2, 3):
            s = agg(sub, k)
            if s:
                print("%-14s T+%d %6d %6.1f%% %+7.2f%% %+7.2f%% %+7.2f%% %6.1f%%"
                      % (("全部" if g == "ALL" else g + " 档"), k, s["n"], s["win"], s["ret"], s["hi"], s["dd"], s["p2"]))

    # 距失效分层（T+1 / T+3）
    print("\n距失效分层")
    for lab, lo, hi in [("<3%", -99, 3), ("3~8%", 3, 8), (">8%", 8, 99)]:
        for k in (1, 3):
            s = agg([r for r in allrows if lo <= r["faildist"] < hi], k)
            if s:
                print("%-14s T+%d %6d %6.1f%% %+7.2f%% %+7.2f%% %+7.2f%% %6.1f%%"
                      % ("距失效 " + lab, k, s["n"], s["win"], s["ret"], s["hi"], s["dd"], s["p2"]))

    json.dump(allrows, open(os.path.join(HERE, "_bt3.json"), "w"))
    print("\n已存 _bt3.json")


if __name__ == "__main__":
    main()
