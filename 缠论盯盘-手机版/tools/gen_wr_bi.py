#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""格子表 → 手机端判定表（wr.json 格式）。

为什么需要这一层：
  服务端算出来的是「格子表」：结构档×加分档 → 各窗口的胜率/期望/样本（cells 15 格）。
  手机端吃的是「数组表」：WR/WS/WEXP/WRN 三维整数数组 + 量价形态档三张表。
  两种格式字段完全不同，直接把格子表塞给手机会解析失败（applyWr 返回 null），
  表现就是"拉了但没生效"。所以中间必须有这层转换。

关键规矩（不许违反）：
  1. 只允许用**同一口径**的格子表生成，不许拿全市场表或另一套口径的表凑数。
  2. 该口径没有的档（量价形态 vp、市场状态 rg、开盘买入口径 OWR/OEXP）一律**留白**，
     并在文件里写 vpflat=1 之类的标记。宁可少一张表，不许混两套数字。
  3. 样本 <200 的格子做贝叶斯收缩（k=200，收缩到该加分档的整体胜率），
     收缩结果写进 WS，原始胜率保留在 WR。手机端样本不足时读 WS。

用法：
  python3 gen_wr_bi.py zigzag
  python3 gen_wr_bi.py strict
  python3 gen_wr_bi.py strict --src winrate_strict.json --out wr_strict.json
"""
import argparse
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
G = ("A", "B", "C")
K_SHRINK = 200


def pick_src(bi, forced=""):
    """优先用新表（schema=3，braw 18 格），没有就退回池子表（15 格）"""
    if forced:
        return forced
    cands = ["winrate2_%s.json" % bi, "winrate_%s_pool.json" % bi, "winrate_%s.json" % bi]
    for c in cands:
        if os.path.exists(os.path.join(HERE, c)):
            return c
    return ""


def cell_of(cells, g, b):
    """取一格。新表有 cells（压缩档 0..4），老表同构。缺格返回 None。"""
    return cells.get("%s|%d" % (G[g], b))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("bi", choices=["zigzag", "strict"])
    ap.add_argument("--src", default="")
    ap.add_argument("--out", default="")
    a = ap.parse_args()
    bi = a.bi
    src = pick_src(bi, a.src)
    if not src or not os.path.exists(os.path.join(HERE, src)):
        print("找不到 %s 的格子表（试过 winrate2_%s.json / winrate_%s_pool.json）" % (bi, bi, bi))
        return 1

    t = json.load(open(os.path.join(HERE, src), encoding="utf-8"))
    cells = t.get("cells") or {}
    overall = t.get("overall") or {}
    byb = t.get("byb") or {}
    if not cells:
        print("%s 里没有 cells，格式不对" % src)
        return 1

    # 每个加分档的基准胜率（四个窗口），用于收缩和补缺格
    base_b = {}
    for b in range(5):
        row = byb.get(str(b)) or {}
        wr = row.get("wr") or []
        base_b[b] = [(wr[i] if i < len(wr) else 46.0) for i in range(4)]

    WR, WS, WEXP, WRN, R250 = [], [], [], [], []
    filled, shrunk = [], []
    for g in range(3):
        wr_g, ws_g, we_g, wn_g, r2_g = [], [], [], [], []
        for b in range(5):
            c = cell_of(cells, g, b)
            if not c or not c.get("wr"):
                wr = list(base_b[b])
                exp = [0.0, 0.0, 0.0, 0.0]
                n = 0
                filled.append("%s|%d" % (G[g], b))
                r250 = [0.0, 0.0, 0.0, 0.0]
            else:
                wr = list(c["wr"])
                exp = list(c.get("exp") or [0, 0, 0, 0])
                n = int(c.get("n") or 0)
                r250 = list((c.get("r250") or {}).get("exp") or [0, 0, 0, 0])
            # 贝叶斯收缩：样本越小越靠近该加分档基准
            ws = []
            for h in range(4):
                v = (n * wr[h] + K_SHRINK * base_b[b][h]) / (n + K_SHRINK) if (n + K_SHRINK) else wr[h]
                if abs(v - wr[h]) >= 0.05:
                    shrunk.append("%s|%d T+%d %.1f→%.1f" % (G[g], b, h + 1, wr[h], v))
                ws.append(int(round(v * 10)))          # 0.1% 单位
            wr_g.append([int(round(x * 10)) for x in wr])
            ws_g.append(ws)
            we_g.append([int(round(x * 100)) for x in exp])   # 0.01% 单位
            wn_g.append(n)
            r2_g.append([int(round(x * 100)) for x in r250])
        WR.append(wr_g)
        WS.append(ws_g)
        WEXP.append(we_g)
        WRN.append(wn_g)
        R250.append(r2_g)

    # 加分档整体（T+1 主键用）：byb 的四窗口胜率。
    # 手机里 WRB 是 5×4 的二维表，写成 5 个数字会被 r2() 判成 null 直接忽略，
    # 结果就是「本口径的表」里混着另一套口径的加分档数字，必须按二维写。
    WRB = [[int(round(base_b[b][h] * 10)) for h in range(4)] for b in range(5)]

    # 8.19.4：加分档「近 250 日、当日收盘买」毛期望（0.01%，5×4）——手机端体检门用这张。
    # 以前不写这个字段，App 只能落到 APK 内置常量：既不分口径，也永远停在打包那天。
    R250B = []
    for b in range(5):
        r250b = ((byb.get(str(b)) or {}).get("r250") or {}).get("exp") or [0, 0, 0, 0]
        R250B.append([int(round(x * 100)) for x in r250b])

    # 量价形态档：该口径没有 vp 细分样本 → 四行都用整池 overall，明确标记 vpflat
    ov_wr = overall.get("wr") or [46.0, 46.0, 46.0, 46.0]
    ov_n = int(overall.get("n") or 0)
    vpwr = [[int(round(x * 10)) for x in ov_wr] for _ in range(4)]
    vpn = [ov_n] * 4
    vpex = [0] * 4

    # 参数指纹：这张表是用哪组参数跑出来的。参数一改，表就过期，指纹对不上就能当场发现。
    try:
        import params as _pp
        psha = _pp.fingerprint(bi)
        pv = _pp.load(bi)
        pcore = {k: pv.get(k) for k in ("st_fail", "st_b_fail", "p_f5", "p_nasp", "p_vr", "p_ch")}
    except Exception:
        psha, pcore = "", {}

    # 8.23.0：开盘相关的两张表从「APK 内置常量」改为直算入表。
    #   旧 OWR/OEXP 语义是「错过尾盘、次日开盘追」，但从来没写进表，手机一直读打包那天的常量；
    #   实测真值：zigzag 全池 T+1 −0.02%、C|4 却 +0.20%，与内置的 −59 差得远，属于必须换掉的过期数字。
    #   新增 OOWR/OOEXP 是隔夜口径（当日收盘买 → 次日开盘卖）：全池 −0.21% / 胜率 31.3%，
    #   15 个格子无一为正，用来回答「第二天开盘能不能直接走」——答案是不能。
    oo = {}
    oop = os.path.join(HERE, "oo_%s.json" % bi)
    if os.path.exists(oop):
        oo = json.load(open(oop, encoding="utf-8"))
    c4 = oo.get("cells4") or {}
    b4 = oo.get("byb4") or {}
    ov4 = oo.get("overall4") or {}
    co = oo.get("cells") or {}
    byo = oo.get("byb") or {}
    ovo = oo.get("overall") or {}
    OWR, OEXP, OOWR, OOEXP = [], [], [], []
    for g in range(3):
        ow_g, oe_g, ow2_g, oe2_g = [], [], [], []
        for b in range(5):
            k = "%s|%d" % (G[g], b)
            s4 = c4.get(k) or b4.get(str(b)) or ov4
            wr4 = (s4 or {}).get("wr") or [0, 0, 0, 0]
            ex4 = (s4 or {}).get("exp") or [0, 0, 0, 0]
            ow_g.append([int(round(x * 10)) for x in wr4])
            oe_g.append([int(round(x * 100)) for x in ex4])
            so = co.get(k) or byo.get(str(b)) or ovo or {}
            wro = float(so.get("wr") or 0)
            exo = float(so.get("exp") or 0)
            ow2_g.append([int(round(wro * 10)), 0, 0, 0])
            oe2_g.append([int(round(exo * 100)), 0, 0, 0])
        OWR.append(ow_g)
        OEXP.append(oe_g)
        OOWR.append(ow2_g)
        OOEXP.append(oe2_g)

    # 8.31.0：六张新表随每日表下发，手机/面板不再吃打包那天的硬编码常量。
    #   ALPHA/ALPHA_SE 同池超额与其按日聚类 SE（0.01%）；MED/CV10 事件级中位与最差 10%（%）；
    #   PCOST 成本后胜率（0.1%）；WRLO/WRHI 胜率的按日聚类 95% 区间（0.1%）。
    #   缺字段时写 0 并在 note 里标 stale，App 端 alphaStale() 会显示「待刷新」。
    ALPHA, ALPSE, MED, CV10, MN, PCOST, WRLO, WRHI = [], [], [], [], [], [], [], []
    _miss = []
    for g in range(3):
        al_g, as_g, md_g, cv_g, mn_g, pc_g, lo_g, hi_g = [], [], [], [], [], [], [], []
        for b in range(5):
            c = cell_of(cells, g, b) or {}
            for f_ in ("alp", "alpse", "med", "cv10", "pc", "lo", "hi"):
                if f_ not in c:
                    _miss.append("%s|%d.%s" % (G[g], b, f_))
            al = (c.get("alp") or [0, 0, 0, 0])[:4]
            as_ = (c.get("alpse") or [0, 0, 0, 0])[:4]
            md = (c.get("med") or [0, 0, 0, 0])[:4]
            cv = (c.get("cv10") or [0, 0, 0, 0])[:4]
            pc = (c.get("pc") or c.get("wr") or [0, 0, 0, 0])[:4]
            lo = (c.get("lo") or c.get("wr") or [0, 0, 0, 0])[:4]
            hi = (c.get("hi") or c.get("wr") or [0, 0, 0, 0])[:4]
            al_g.append([int(round(x * 100)) for x in al])
            as_g.append([int(round(x * 100)) for x in as_])
            md_g.append([round(float(x), 2) for x in md])
            cv_g.append([round(float(x), 2) for x in cv])
            mn_g.append(int(c.get("n") or 0))
            pc_g.append([int(round(x * 10)) for x in pc])
            lo_g.append([int(round(x * 10)) for x in lo])
            hi_g.append([int(round(x * 10)) for x in hi])
        ALPHA.append(al_g); ALPSE.append(as_g); MED.append(md_g); CV10.append(cv_g)
        MN.append(mn_g); PCOST.append(pc_g); WRLO.append(lo_g); WRHI.append(hi_g)

    # 8.31.0：多重比较（BH）在转换层统一算，两条口径都拿同一套规则，
    # 不再各吃各的旧常量。60 格 = 3 结构档 × 5 加分档 × 4 窗口，n<200 的格不参与。
    BHSIG = [[[0] * 4 for _ in range(5)] for _ in range(3)]
    _rows = []
    for g in range(3):
        for b in range(5):
            for k in range(4):
                # 同样别叫 a：a 是 argparse 的 namespace，覆盖后 a.out 会炸
                _al = ALPHA[g][b][k] / 100.0
                se = ALPSE[g][b][k] / 100.0
                if MN[g][b] >= 200 and se > 0:
                    _rows.append((g, b, k, _al / se))
    if _rows:
        import math as _m
        ps = [2 * (1 - 0.5 * (1 + _m.erf(abs(_x) / _m.sqrt(2)))) for _, _, _, _x in _rows]
        order = sorted(range(len(ps)), key=lambda i: ps[i])
        mm_ = len(ps)
        q = [1.0] * mm_
        prev = 1.0
        for rank in range(mm_ - 1, -1, -1):
            i = order[rank]
            prev = min(prev, ps[i] * mm_ / (rank + 1))
            q[i] = prev
        # 循环变量别叫 t：t 是上面的表对象，被覆盖后 ver = t.get("version") 直接炸
        for i, (g, b, k, _tv) in enumerate(_rows):
            if q[i] <= 0.05:
                BHSIG[g][b][k] = 2 if _tv > 0 else -2
            elif q[i] <= 0.10:
                BHSIG[g][b][k] = 1 if _tv > 0 else -1

    ver = t.get("version") or "unknown"
    meta = t.get("meta") or {}
    span = meta.get("span") or []
    # 8.46.19：六档样本窗口。9.0.0 起不再只是展示——APP 侧 WIN 开关选中哪档，
    # 判定/体检/持有期/排序就取哪档的数（同一套逻辑，只换样本窗）。
    # 字段：e=净期望4档 w=胜率4档 n=笔数 d=覆盖交易日 s=日聚类SE4档
    #       a=同池超额4档 as=其SE4档 m=中位4档（9.0.0 新增，旧包忽略不认的键）。
    def _num(x, nd=2):
        """JSON 里不能出现 NaN（Java 端虽能读，但会污染下游对账）——取不到就写 0。"""
        try:
            v = float(x)
        except Exception:
            return 0.0
        return 0.0 if v != v else round(v, nd)

    CSL = ["r10", "r22", "r66", "r130", "r250", "all"]
    CS = {}
    for _k, _c in cells.items():
        _w = _c.get("win") or {}
        if not _w:
            continue
        _o = {}
        for _wn in CSL:
            _d = _w.get(_wn)
            if not _d:
                continue
            _o[_wn] = dict(e=[_num(x, 2) for x in _d.get("exp") or [0, 0, 0, 0]],
                           w=[_num(x, 1) for x in _d.get("wr") or [0, 0, 0, 0]],
                           n=int(_d.get("n") or 0), d=int(_d.get("wd") or 0),
                           s=[_num(x, 2) for x in _d.get("se") or [0, 0, 0, 0]],
                           a=[_num(x, 3) for x in _d.get("alp") or [0, 0, 0, 0]],
                           ase=[_num(x, 3) for x in _d.get("alpse") or [0, 0, 0, 0]],
                           m=[_num(x, 2) for x in _d.get("med") or [0, 0, 0, 0]])
        if _o:
            CS[_k] = _o
    if CS:
        print("  六档窗口：%d 格 × %d 档" % (len(CS), len(CSL)))

    out = {
        "schema": "wr-app",
        "version": "%s-%s" % (ver, bi),
        "caliber": bi,
        "buy": "close",
        "vpflat": 1,
        "rgflat": 1,
        "WR": WR, "WS": WS, "WEXP": WEXP, "WRN": WRN, "WRB": WRB,
        "OWR": OWR, "OEXP": OEXP, "OOWR": OOWR, "OOEXP": OOEXP,
        "R250EXP": R250,
        "R250B": R250B,
        "ALPHA": ALPHA, "ALPHA_SE": ALPSE, "MED": MED, "CV10": CV10, "MN": MN,
        "PCOST": PCOST, "WRLO": WRLO, "WRHI": WRHI, "BHSIG": BHSIG,
        "CSL": CSL, "CS": CS,
        "cost": 0.15,
        "vpwr": vpwr, "vpn": vpn, "vpex": vpex,
        "base": int(round(ov_wr[0] * 10)), "base30": int(round(ov_wr[0] * 10)),
        "baseday": (span[-1] if span else ""),
        "params_sha": psha,
        "params": pcore,
        "source": src,
        "span": span,
        "note": "由 %s 生成；OWR/OEXP 为次日开盘追（open 买→T+N 收盘卖），OOWR/OOEXP 为隔夜（收盘买→次日开盘卖，只写 T+1）；"
                "两者均由 tools/gen_oo_bi.py 直算（%s），不再沿用 APK 内置常量；"
                "vpwr/vpn 为整池平板（该口径暂无量价形态细分）" % (src, oo.get("built") or "缺失"),
    }

    outp = a.out or ("wr_%s.json" % bi)
    json.dump(out, open(os.path.join(HERE, outp), "w", encoding="utf-8"), ensure_ascii=False, indent=1)

    # 硬校验，模拟手机 applyWr 的接受条件
    ok = (len(WR) == 3 and all(len(x) == 5 and all(len(y) == 4 for y in x) for x in WR)
          and len(WS) == 3 and len(WEXP) == 3 and len(WRN) == 3
          and all(len(x) == 5 for x in WRN) and len(vpwr) >= 4 and len(vpn) >= 4
          and len(ALPHA) == 3 and len(MED) == 3 and len(PCOST) == 3
          and len(WRLO) == 3 and len(WRHI) == 3 and len(BHSIG) == 3)
    print("%s ← %s" % (outp, src))
    print("  版本 %s｜口径 %s｜买入 %s｜样本 %d｜区间 %s" % (out["version"], bi, out["buy"], ov_n, span))
    print("  手机接受条件：%s｜参数指纹 %s（%s）" % ("通过" if ok else "不通过", psha, pcore))
    print("  A|3 全样本 WR %s  WEXP %s  n=%d" % (WR[0][3], WEXP[0][3], WRN[0][3]))
    print("  C|1 近250  R250EXP %s" % (R250[2][1],))
    if filled:
        print("  [补缺] 无样本的格子用该加分档基准填充：%s" % ", ".join(filled))
    if shrunk:
        print("  [收缩] %d 处样本<200 已向加分档基准收缩，例如 %s" % (len(shrunk), shrunk[0]))
    print("  [留白] vpwr 为整池平板")
    _sig = sum(1 for g in BHSIG for r in g for v in r if v)
    print("  [新表] ALPHA/MED/PCOST/WRLO-WRHI/BHSIG 已写入｜BH 显著 %d 格｜A|2 T+1 超额 %d（0.01%%）"
          % (_sig, ALPHA[0][2][0]))
    if _miss:
        print("  [缺字段] %d 处（该口径表未算新指标，App 会显示「待刷新」）：%s"
              % (len(_miss), ", ".join(_miss[:4])))
    print("  [开盘] 次日追 OEXP A|0 %s  C|4 %s｜隔夜 OOEXP B|3 %s（0.01%%）"
          % (OEXP[0][0], OEXP[2][4], OOEXP[1][3]))
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
