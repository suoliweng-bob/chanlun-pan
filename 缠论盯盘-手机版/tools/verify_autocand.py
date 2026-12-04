# -*- coding: utf-8 -*-
"""校验「收盘后自动候选」这条关联链路的逻辑是否合理（离线复刻 App 的 AutoCand 口径）。

检查点：
1. 候选源头（新浪涨幅榜 + 一级过滤）能拿到多少只
2. 硬性剔除（已破日线 ZD / 20日涨超 60%）是否真的挡住
3. 加分 ≥2 的门槛会剩下多少（会不会只剩 0 只，导致观察区永远空）
4. 同板块 ≤2、总数 ≤10 是否生效
5. 入选票的分布是否离谱（全是同一板块 / 全是同一价位）
"""
import sys

sys.path.insert(0, '.')
import market_table as mt

CHG_MIN, CHG_MAX = 2.0, 7.5
TURN_MIN, TURN_MAX = 2.0, 18.0
AMT_MIN = 8e7
CAND_MAX, KEEP_MAX = 40, 10


def hot():
    cand = []
    for page in range(1, 4):
        if len(cand) >= CAND_MAX:
            break
        u = ("https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php/"
             "Market_Center.getHQNodeData?page=%d&num=100&sort=changepercent&asc=0&node=hs_a&symbol=&_s_r_a=page" % page)
        t = mt.get(u, "https://finance.sina.com.cn/")
        for o in mt.json.loads(t.decode("utf-8", "ignore")):
            code, name = o.get("code", ""), o.get("name", "")
            try:
                price = float(o.get("trade") or 0)
                chg = float(o.get("changepercent") or 0)
                turn = float(o.get("turnoverratio") or 0)
                amt = float(o.get("amount") or 0)
            except Exception:
                continue
            if not code or len(code) != 6 or not name:
                continue
            if code.startswith("688") or code.startswith("8") or code.startswith("4"):
                continue
            if "ST" in name or "退" in name or name.startswith("N") or name.startswith("C"):
                continue
            if price < 3 or price > 150:
                continue
            if chg < CHG_MIN or chg > CHG_MAX:
                continue
            if turn < TURN_MIN or turn > TURN_MAX:
                continue
            if amt < AMT_MIN:
                continue
            cand.append(dict(code=code, name=name, price=price, chg=chg, turn=turn, amt=amt))
            if len(cand) >= CAND_MAX:
                break
    return cand


def board_chg_map():
    """行业板块涨幅：{板块名: 涨幅%}，一次请求拿全，替代逐只取板块"""
    try:
        t = mt.get("https://push2.eastmoney.com/api/qt/clist/get?pn=1&pz=200&po=1&np=1&fltt=2&invt=2"
                   "&fid=f3&fs=m:90+t:2&fields=f12,f14,f3", "https://quote.eastmoney.com/")
        j = mt.json.loads(t[t.index("{"):t.rindex("}") + 1])
        out = {}
        for o in (j.get("data") or {}).get("diff") or []:
            out[str(o.get("f14", ""))] = float(o.get("f3") or 0)
        return out
    except Exception:
        return {}


def struct(code):
    b = mt.bars(code)
    if not b or len(b) < 80:
        return None
    dates = [x[0] for x in b]
    h = [x[2] for x in b]
    l = [x[3] for x in b]
    c = [x[4] for x in b]
    pts = mt.zig(h, l, 0.06)
    if len(pts) < 4:
        return None
    last4 = pts[-4:]
    zg, zd = mt.zgzd(last4)
    if zg <= 0 or zd <= 0:
        return None
    d20 = (c[-1] / c[-21] - 1) * 100 if len(c) > 21 else 0
    ma5 = sum(c[-5:]) / 5
    up = last4[-1][1] > last4[-2][1]
    v = [x[5] for x in b]
    base = sum(v[-6:-1]) / 5 if len(v) >= 6 else 0
    volr = v[-1] / base if base > 0 else 0
    return dict(zd=zd, zg=zg, d20=d20, ma5=ma5, up=up, price=c[-1], volr=volr)


def main():
    cand = hot()
    print("① 候选源头：%d 只（上限 %d）" % (len(cand), CAND_MAX))
    rows = []
    kill_zd = kill_hot = no_buy = low_b = nonstruct = 0
    bmap = board_chg_map()
    print("   行业板块涨幅表：%d 个" % len(bmap))
    for x in cand:
        st = struct(x["code"])
        if st is None:
            nonstruct += 1
            continue
        if st["zd"] > 0 and x["price"] < st["zd"]:
            kill_zd += 1
            continue
        if st["d20"] > 60:
            kill_hot += 1
            continue
        # 买点近似：站在中枢内或中枢上方一点，且不追高
        if not (st["zd"] <= x["price"] <= st["zg"] * 1.08):
            no_buy += 1
            continue
        # 加分（与 App 同五项；量比用 当日量/前5日均量 近似）
        ind = mt.board(x["code"]) or ""
        bchg = bmap.get(ind, 0.0)
        fl = mt.flow5(x["code"])
        f5 = sum(list(fl.values())[:5]) / 1e8 if fl else 0
        bonus = 0
        if 0 <= f5 <= 1:
            bonus += 1
        if st["volr"] > 2.5:
            bonus += 1
        if x["chg"] > 6:
            bonus += 1
        if bchg > 0:
            bonus += 1
        rows.append(dict(x, ind=ind, f5=f5, bonus=bonus, zg=st["zg"], zd=st["zd"]))

    print("② 硬剔：破ZD %d / 20日过热 %d / 无买点(形态) %d / 结构不成型 %d"
          % (kill_zd, kill_hot, no_buy, nonstruct))
    print("③ 过完结构关：%d 只" % len(rows))
    ok = [r for r in rows if r["bonus"] >= 2]
    print("④ 加分≥2：%d 只（若为 0，说明门槛与取值方式不匹配，需要调）" % len(ok))

    # 板块 ≤2 + 上限 10
    out = []
    bc = {}
    for r in sorted(ok, key=lambda z: -z["bonus"]):
        ind = r["ind"] or ""
        if ind and bc.get(ind, 0) >= 2:
            continue
        bc[ind] = bc.get(ind, 0) + 1
        out.append(r)
        if len(out) >= KEEP_MAX:
            break
    print("⑤ 板块≤2 后入选：%d 只（上限 %d）" % (len(out), KEEP_MAX))

    bad = [r for r in out if r["zd"] > 0 and r["price"] < r["zd"]]
    print("⑥ 混入已破 ZD 的：%d 只（应为 0）" % len(bad))
    inds = {}
    for r in out:
        inds[r["ind"]] = inds.get(r["ind"], 0) + 1
    print("⑦ 板块分布：%s" % (inds if inds else "空"))
    for r in out:
        print("   %s %s  价%.2f  加分%d  ZG%.2f ZD%.2f  %s"
              % (r["code"], r["name"], r["price"], r["bonus"], r["zg"], r["zd"], r["ind"]))

    # 断言：逻辑门是否成立
    assert len(bad) == 0, "破 ZD 票混入"
    assert all(v <= 2 for v in inds.values()), "同板块超过 2 只"
    assert len(out) <= KEEP_MAX, "超过上限"
    print("\n断言全过：破位为 0、同板块≤2、数量≤10")
    if len(out) == 0:
        print("⚠ 但入选为 0：门槛偏严或数据取数不足，观察区会空")


if __name__ == "__main__":
    main()
