# -*- coding: utf-8 -*-
"""
预研：日线 / 周线上「严格笔」与「阈值折线(zigzag)」差多少。
只读数据、不改任何出票逻辑——pick.py 的 ZG/ZD、止损 ZD-0.3ATR、
「站上 ZG 才可做」全部仍是 zigzag 口径。

用法：python3 预研-严格笔对比.py
"""
import json, urllib.request, datetime

IDX = [("上证", "sh000001", 0.03, 0.006), ("深成", "sz399001", 0.04, 0.008),
       ("创业板", "sz399006", 0.06, 0.012)]
STK = [("东方日升", "sz300118", 0.06, 0.02), ("广立微", "sz301095", 0.06, 0.02),
       ("中金黄金", "sh600489", 0.06, 0.02)]


def fetch(sym, weekly=False, n=400):
    """返回 (high[], low[], 现价)。weekly=True 时把日线按 ISO 周聚合。"""
    u = ("https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData"
         "?symbol=%s&scale=240&ma=no&datalen=%d" % (sym, 1100 if weekly else n))
    r = urllib.request.Request(u, headers={"Referer": "https://finance.sina.com.cn/"})
    a = json.loads(urllib.request.urlopen(r, timeout=20).read().decode("utf-8"))
    if not weekly:
        h = [float(o["high"]) for o in a]
        l = [float(o["low"]) for o in a]
        return h, l, float(a[-1]["close"])
    wk, order = {}, []
    for o in a:
        d = datetime.date(*[int(x) for x in o["day"].split("-")])
        y, w, _ = d.isocalendar()
        hi, lo, c = float(o["high"]), float(o["low"]), float(o["close"])
        if (y, w) not in wk:
            wk[(y, w)] = [hi, lo, c]; order.append((y, w))
        else:
            wk[(y, w)][0] = max(wk[(y, w)][0], hi)
            wk[(y, w)][1] = min(wk[(y, w)][1], lo)
            wk[(y, w)][2] = c
    rows = [wk[k] for k in order]
    return [x[0] for x in rows], [x[1] for x in rows], rows[-1][2]


def merge(h, l):
    """包含关系：向上合并取高高、向下合并取低低"""
    out = []
    for i in range(len(h)):
        if not out:
            out.append([h[i], l[i]]); continue
        a = out[-1]
        if (a[0] >= h[i] and a[1] <= l[i]) or (h[i] >= a[0] and l[i] <= a[1]):
            up = len(out) >= 2 and out[-1][0] > out[-2][0]
            if up:
                a[0] = max(a[0], h[i]); a[1] = max(a[1], l[i])
            else:
                a[0] = min(a[0], h[i]); a[1] = min(a[1], l[i])
        else:
            out.append([h[i], l[i]])
    return out


def bi_strict(m, need=4):
    """严格笔：顶底分型 + 顶底交替 + 最小间隔 need 根（合并后坐标）"""
    fx = []
    for i in range(1, len(m) - 1):
        if m[i][0] > m[i-1][0] and m[i][0] > m[i+1][0] and m[i][1] > m[i-1][1] and m[i][1] > m[i+1][1]:
            fx.append((i, 1))
        elif m[i][0] < m[i-1][0] and m[i][0] < m[i+1][0] and m[i][1] < m[i-1][1] and m[i][1] < m[i+1][1]:
            fx.append((i, -1))
    pts = []
    for i, kd in fx:
        v = m[i][0] if kd == 1 else m[i][1]
        if not pts:
            pts.append((i, kd, v)); continue
        li, lk, lv = pts[-1]
        if kd == lk:
            if (kd == 1 and v > lv) or (kd == -1 and v < lv):
                pts[-1] = (i, kd, v)
        elif i - li >= need and ((kd == 1 and v > lv) or (kd == -1 and v < lv)):
            pts.append((i, kd, v))
    return pts


def zig(h, l, pct):
    pts, mode, ext = [], 1, -1
    for i in range(len(h)):
        if mode == 1:
            if ext < 0 or h[i] > h[ext]:
                ext = i
            elif l[i] < h[ext] * (1 - pct):
                pts.append((ext, 1, h[ext])); mode = -1; ext = i
        else:
            if ext < 0 or l[i] < l[ext]:
                ext = i
            elif h[i] > l[ext] * (1 + pct):
                pts.append((ext, -1, l[ext])); mode = 1; ext = i
    if ext >= 0:
        pts.append((ext, mode, h[ext] if mode == 1 else l[ext]))
    return pts


def band(pts, px, minw):
    if len(pts) < 4:
        return None
    q = pts[-4:]
    zd = max(min(q[0][2], q[1][2]), min(q[1][2], q[2][2]), min(q[2][2], q[3][2]))
    zg = min(max(q[0][2], q[1][2]), max(q[1][2], q[2][2]), max(q[2][2], q[3][2]))
    if zg <= zd or (zg - zd) / px < minw:
        return None
    return round(zg, 2), round(zd, 2)


def pos(b, px):
    if not b:
        return "无"
    return "上方" if px > b[0] else ("下方" if px < b[1] else "内部")


def run(title, rows, weekly):
    print("\n" + title)
    print("%-8s %5s %5s | %-15s %-5s | %-15s %-5s" %
          ("标的", "K线", "笔数", "zigzag中枢", "位置", "严格笔中枢", "位置"))
    flips = 0
    for name, sym, th, mw in rows:
        h, l, px = fetch(sym, weekly)
        m = merge(h, l)
        # 周线的 zigzag 阈值用 App 实际口径（2.2×近 120 周平均振幅，夹 6%~22%），否则对比不公平
        if weekly:
            seg = max(0, len(h) - 120)
            amp = sum((h[i] - l[i]) / px for i in range(seg, len(h))) / max(1, len(h) - seg)
            th = min(0.22, max(0.06, 2.2 * amp))
        pz, ps = zig(h, l, th), bi_strict(m, 4)
        bz, bs = band(pz, px, mw), band(ps, px, mw)
        if pos(bz, px) != pos(bs, px):
            flips += 1
        print("%-8s %5d %5d | %-15s %-5s | %-15s %-5s" % (
            name, len(h), len(ps),
            "%.2f/%.2f" % bz if bz else "无", pos(bz, px),
            "%.2f/%.2f" % bs if bs else "无", pos(bs, px)))
    print("位置判定翻转 %d / %d" % (flips, len(rows)))


if __name__ == "__main__":
    run("【日线 400 根】", IDX + STK, False)
    run("【周线 232 周】", IDX + STK, True)
    print("\n注：只做对比。pick.py 出票仍走 zigzag，未受任何影响。")
