# -*- coding: utf-8 -*-
"""扫描产线：把「全市场清单 + π 召回候选」做成手机内置资产。

设计依据《选股五模块算法设计》模块一（扫描管召回）：
  - 不再依赖东财 clist / 新浪列表（手机端解析不到，第一步必败）；
  - 股票清单与 π 候选随 APK 内置，手机只做实时价过滤与渲染；
  - 实时价走腾讯批量（qt.gtimg.cn），本脚本只负责离线部分。

输出（assets/）：
  universe.json   全市场清单 [code, name, board]
  scan_cand.json  π 召回候选（π/基准 ≥ 1.3，按 π 降序，上限 800）
"""
import glob
import io
import json
import os

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
CACHE = os.path.join(HERE, "cache", "bars_nfq")
ASSETS = os.path.join(ROOT, "assets")
PREFIX = ("60", "00", "30")
LIFT_MIN = 1.0          # 扫描管召回：π 不低于全池基准即可（1.3 实测只剩 27 只，区分度不足，见模块六校准）
# 注：四维 π 表最大提升度仅 1.51、中位 1.16，1.3 门槛全市场只命中 27 只；
# 召回阶段放宽到 1.0，真正的硬过滤（换手/成交额/量比）在手机实时价环节与后续模块完成。
CAND_CAP = 800
PRICE_LO, PRICE_HI = 3.0, 150.0
CH_LO, CH_HI = -3.0, 5.5


def load_names():
    d = json.load(io.open(os.path.join(HERE, "cache", "names.json"), encoding="utf-8"))
    return d if isinstance(d, dict) else {}


def feats(bars):
    """末根（已收盘）的 涨幅 / ATR比 / 60日位置，口径与 label_build_full 完全一致。"""
    m = len(bars)
    if m < 60:
        return None
    o = [float(x[1]) for x in bars]
    h = [float(x[2]) for x in bars]
    l = [float(x[3]) for x in bars]
    c = [float(x[4]) for x in bars]
    px = c[-1]
    if px <= 0:
        return None
    ch = (px / c[-2] - 1.0) * 100.0 if c[-2] > 0 else 0.0
    # TR20 / C
    tr = []
    for j in range(m - 20, m):
        prev_c = c[j - 1]
        tr.append(max(h[j] - l[j], abs(h[j] - prev_c), abs(l[j] - prev_c)))
    atr = (sum(tr) / len(tr)) / px
    win = bars[-60:]
    mn = min(float(x[3]) for x in win)
    mx = max(float(x[2]) for x in win)
    pos = (px - mn) / (mx - mn) if mx > mn else -1
    return px, ch, atr, pos


def main():
    nm = load_names()
    pi = json.load(io.open(os.path.join(HERE, "pi_full.json"), encoding="utf-8"))
    base_up = float(pi["base_up"])
    pimap = {}
    for c in pi["cells"]:
        b = 1 if c["board"] == "cyb" else 0
        pimap[(b, int(c["ch"]), int(c["atr"]), int(c["pos"]))] = (
            float(c["p_up"]), float(c["p_dn"]), int(c["n"]))
    ch_edges = (-3.0, 0.0, 2.0, 5.5, 9.5)

    def ch_band(x):
        for i, e in enumerate(ch_edges):
            if x < e:
                return i
        return len(ch_edges)

    def pos_band(x):
        if x < 0:
            return 1
        return 0 if x < 0.34 else (1 if x < 0.67 else 2)

    universe, cand = [], []
    skipped = 0
    for fp in sorted(glob.glob(os.path.join(CACHE, "*.json"))):
        code = os.path.basename(fp)[:-5]
        if code[:2] not in PREFIX:
            continue
        name = str(nm.get(code, ""))
        if not name or "ST" in name or "退" in name or name[0] in ("N", "C"):
            skipped += 1
            continue
        board = 1 if code.startswith("30") else 0
        universe.append([code, name, board])
        try:
            bars = json.load(io.open(fp, encoding="utf-8"))
        except Exception:
            continue
        f = feats(bars)
        if f is None:
            continue
        px, ch, atr, pos = f
        if not (PRICE_LO <= px <= PRICE_HI) or not (CH_LO <= ch <= CH_HI):
            continue
        key = (board, ch_band(ch), 1 if atr >= 0.035 else 0, pos_band(pos))
        cell = pimap.get(key)
        if not cell:
            continue
        p_up, p_dn, n_cell = cell
        if n_cell < 30 or p_up * 100.0 < LIFT_MIN * base_up:
            continue
        cand.append({
            "code": code, "name": name, "b": board,
            "pi": round(p_up * 100.0, 1), "pd": round(p_dn * 100.0, 1),
            "ch": round(ch, 2), "pos": key[3], "atr": key[2], "n": n_cell})

    cand.sort(key=lambda x: (-x["pi"], x["code"]))
    cand = cand[:CAND_CAP]

    uj = {"v": pi["panel"][1], "u": universe}
    cj = {"v": pi["panel"][1], "base_up": base_up, "lift": LIFT_MIN,
          "up_th": pi["up_th"], "dn_th": pi["dn_th"], "hor": pi["hor"],
          "n": len(cand), "cand": cand}
    json.dump(uj, io.open(os.path.join(ASSETS, "universe.json"), "w", encoding="utf-8"),
              ensure_ascii=False, separators=(",", ":"))
    json.dump(cj, io.open(os.path.join(ASSETS, "scan_cand.json"), "w", encoding="utf-8"),
              ensure_ascii=False, separators=(",", ":"))
    print("universe %d 只（跳过 %d）；π 候选 %d 只，基准 π %.1f%%，门槛 %.1f%%"
          % (len(universe), skipped, len(cand), base_up, LIFT_MIN * base_up))
    print("assets:",
          "universe.json %d B" % os.path.getsize(os.path.join(ASSETS, "universe.json")),
          "scan_cand.json %d B" % os.path.getsize(os.path.join(ASSETS, "scan_cand.json")))
    return 0


if __name__ == "__main__":
    raise SystemExit(main() or 0)
