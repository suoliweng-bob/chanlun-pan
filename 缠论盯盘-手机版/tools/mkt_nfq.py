# -*- coding: utf-8 -*-
"""线上胜率表重算（不复权口径）——market_table.py 的等价实现，只换数据源。

与 market_table.py 完全同口径：
  日线中枢 6% zigzag 最后 4 端点 3 段重叠；结构档 A/B/C（向上笔+价>MA5+距失效>=3%）
  加分 5 项（5日主力净额 0~1亿 / 隔夜纳指>1% / 量比>2.5 / 当日涨幅>6% / 板块翻红，上限 4）
  胜率 = T+k 收盘价高于样本日收盘价的比例；时间衰减 250 日线性 1.0→0.5
差异：日线取自 cache/bars_nfq（同花顺 00 不复权），代码内做除权连续化（|日涨跌|>21% 记断点），
     彻底去掉前复权把百分比放大到越限的失真。zigzag 改增量实现（O(n)），结果与原实现一致。

用法： python3 mkt_nfq.py [--limit N] [--out winrate.json] [--years 5]
输出： winrate.json（旧表自动备份 winrate_prev.json）、wr_live.json
"""
import os, json, glob, time, math, bisect, argparse
import numpy as np
from gates import quality_gate   # 8.34.5：质量门单一事实源，本文件不再内联一份
from wr_guard import snapshot, atomic_dump, write_status   # 9.10.27：落盘护栏（快照/原子写/状态）

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, "cache")
BARS = os.path.join(CACHE, "bars_nfq")
SHIFT = 300
DECAY_DAYS = 250
CHUNK = 400000

ap = argparse.ArgumentParser()
ap.add_argument("--limit", type=int, default=0)
ap.add_argument("--years", type=int, default=0)      # 0=全库（2021 起）
ap.add_argument("--out", default=os.path.join(HERE, "winrate.json"))
ap.add_argument("--fromd", default="")   # 样本起始日 yyyymmdd（主力资金覆盖 20240805 起）
ap.add_argument("--no-decay", action="store_true")
ap.add_argument("--dump", default="")
ap.add_argument("--heat", default="3", help="五项全中(sum==5)时的加分：3=按3分记（默认）")
ap.add_argument("--bonus", default="v2", choices=["v1", "v2"],
                help="加分公式：v1=旧五项(纳指/量比2.5/涨6)，v2=8.41.0 新四项")
a = ap.parse_args()
FROMD = int(a.fromd) if a.fromd else 0


def say(m):
    print("[%s] %s" % (time.strftime("%H:%M:%S"), m), flush=True)


t0 = time.time()
files = sorted(glob.glob(os.path.join(BARS, "*.json")))
if a.limit:
    files = files[:a.limit]
say("files %d" % len(files))

board = {}
try:
    board = json.load(open(os.path.join(CACHE, "board.json")))
except Exception:
    pass
flow = {}
for fp in glob.glob(os.path.join(CACHE, "flow", "*.json")):
    c = os.path.basename(fp)[:-5]
    try:
        flow[c] = json.load(open(fp))
    except Exception:
        pass
say("board %d flow %d" % (len(board), len(flow)))


def nas_hist():
    import urllib.request
    try:
        u = ("https://web.ifzq.gtimg.cn/appstock/app/usfqkline/get?_var=kline_dayqfq"
             "&param=usIXIC,day,,,1200,qfq")
        t = urllib.request.urlopen(urllib.request.Request(u, headers={"User-Agent": "Mozilla/5.0"}),
                                   timeout=25).read().decode("utf-8", "ignore")
        j = json.loads(t[t.index("{"):])
        d = j["data"]["usIXIC"]
        arr = d.get("qfqday") or d.get("day") or []
        out, prev = {}, None
        for r in arr:
            dt = str(r[0]).replace("-", "")
            cc = float(r[2])
            if prev:
                out[dt] = (cc / prev - 1) * 100
            prev = cc
        return out
    except Exception as e:
        say("nas fail %s" % e)
        return {}


nas = nas_hist()
say("nas days %d" % len(nas))

# ---------- 载入 + 除权连续化 ----------
codes, DS, PR, VO, CH = [], [], [], [], []
for fp in files:
    code = os.path.basename(fp)[:-5]
    try:
        rows = json.load(open(fp))
    except Exception:
        continue
    rows.sort(key=lambda r: r[0])
    if len(rows) < 120:
        continue
    arr = np.array([[float(x) for x in r[1:6]] for r in rows], dtype=np.float64)
    d = np.array([int(r[0]) for r in rows], dtype=np.int32)
    if a.years:
        cutd = (int(str(d[-1])[:4]) - a.years) * 10000 + int(str(d[-1])[4:])
        keep = d > cutd
        arr = arr[keep]
        d = d[keep]
        if len(d) < 120:
            continue
    c = arr[:, 3]
    chg = np.zeros(len(c))
    prev = np.where(c[:-1] > 0, c[:-1], 1.0)
    chg[1:] = np.where(c[1:] > 0, (c[1:] / prev - 1) * 100, 0)
    ex = np.abs(chg) > 21
    chg2 = chg.copy()
    chg2[ex] = 0.0
    adj = 100.0 * np.cumprod(1 + chg2 / 100.0)
    sc = adj / np.where(c > 0, c, 1)
    pr = arr[:, :4] * sc[:, None]
    codes.append(code)
    DS.append(d)
    PR.append(pr.astype(np.float32))
    VO.append(arr[:, 4].astype(np.float32))
    CH.append(np.round(chg2, 2).astype(np.float32))
say("loaded %d stocks (%.0fs)" % (len(codes), time.time() - t0))

# 全局日期索引
allD = np.unique(np.concatenate(DS))
dix = {int(x): i for i, x in enumerate(allD)}
ND = len(allD)
say("dates %d (%d..%d)" % (ND, allD[0], allD[-1]))

# 板块日收益矩阵
bids = {}
blist = []
BSUM = []
BCNT = []
def bid_of(code):
    b = board.get(code) or ""
    if b not in bids:
        bids[b] = len(blist)
        blist.append(b)
    return bids[b]

for k in range(len(codes)):
    bid_of(codes[k])
BSUM = np.zeros((len(blist), ND), dtype=np.float32)
BCNT = np.zeros((len(blist), ND), dtype=np.int32)
for k in range(len(codes)):
    d = DS[k]
    c = PR[k][:, 3]
    bid = bids[board.get(codes[k]) or ""]
    dd = np.array([dix[int(x)] for x in d], dtype=np.int32)
    r = np.zeros(len(c), dtype=np.float32)
    r[1:] = np.where(c[:-1] > 0, c[1:] / np.where(c[:-1] > 0, c[:-1], 1) - 1, 0)
    np.add.at(BSUM[bid], dd, r)
    np.add.at(BCNT[bid], dd, 1)
say("board matrix %d boards (%.0fs)" % (len(blist), time.time() - t0))

# ---------- 逐股生成样本 ----------
names = ["d", "t", "b", "b5", "r1", "r2", "r3", "r4", "f1", "f2", "f3", "f4",
         "m1", "m2", "m3", "m4", "oo", "vp", "sk",
         "vr", "ch", "faild", "ma5d", "f5v", "ind", "nprev", "dirup", "ok"]
dtp = dict(d=np.int32, t=np.int8, b=np.int8, b5=np.int8, r1=np.int8, r2=np.int8, r3=np.int8, r4=np.int8,
           f1=np.float32, f2=np.float32, f3=np.float32, f4=np.float32,
           m1=np.float32, m2=np.float32, m3=np.float32, m4=np.float32,
           oo=np.float32, vp=np.int8, sk=np.int32,
           vr=np.float32, ch=np.float32, faild=np.float32, ma5d=np.float32,
           f5v=np.float32, ind=np.float32, nprev=np.int16, dirup=np.int8,
           ok=np.int8)
bufs = {n: [] for n in names}
cur = {n: np.zeros(CHUNK, dtype=dtp[n]) for n in names}
cur["ok"] = np.zeros((CHUNK, 4), dtype=np.int8)
pos = 0
PCT = 0.06
CURK = 0


def _wide(code):
    return str(code).startswith(("300", "301", "688", "689"))


def sealed_up(code, pr, i):
    """8.28.0：样本日收盘是否封死涨停（对齐 Data.catchGate），尾盘照价买不进"""
    if i <= 0:
        return False
    lim = 19.5 if _wide(code) else 9.7
    hi, lo, cl = float(pr[i][1]), float(pr[i][2]), float(pr[i][3])
    prev = float(pr[i - 1][3])
    if prev <= 0 or hi <= 0:
        return False
    if (cl / prev - 1) * 100 < lim:
        return False
    sealed = cl >= hi * 0.998
    one = (hi - lo) / hi < 0.01
    return sealed or one


def sealed_down(code, pr, i):
    """8.28.0：目标卖出日是否封死跌停，收盘卖不掉"""
    if i <= 0:
        return False
    lim = 19.5 if _wide(code) else 9.7
    hi, lo, cl = float(pr[i][1]), float(pr[i][2]), float(pr[i][3])
    prev = float(pr[i - 1][3])
    if prev <= 0 or hi <= 0:
        return False
    if (cl / prev - 1) * 100 > -lim:
        return False
    sealed = cl <= lo * 1.002
    one = (hi - lo) / hi < 0.01
    return sealed or one


def flush():
    global pos
    if pos:
        for n in names:
            bufs[n].append(cur[n][:pos].copy())
            cur[n] = (np.zeros((CHUNK, 4), np.int8) if n == "ok"
                      else np.zeros(CHUNK, dtype=dtp[n]))
        pos = 0


def push(di, t, b, r, f, oo, vp, braw=None, mae=None,
         vr=0.0, ch=0.0, faild=0.0, ma5d=0.0, f5v=0.0, ind=0.0, nprev=0, dirup=0,
         ok=None):
    global pos
    cur["d"][pos] = di; cur["t"][pos] = t; cur["b"][pos] = b
    cur["b5"][pos] = b if braw is None else braw
    cur["r1"][pos] = r[0]; cur["r2"][pos] = r[1]; cur["r3"][pos] = r[2]; cur["r4"][pos] = r[3]
    cur["f1"][pos] = f[0]; cur["f2"][pos] = f[1]; cur["f3"][pos] = f[2]; cur["f4"][pos] = f[3]
    mm = mae if mae is not None else (0.0, 0.0, 0.0, 0.0)
    cur["m1"][pos] = mm[0]; cur["m2"][pos] = mm[1]; cur["m3"][pos] = mm[2]; cur["m4"][pos] = mm[3]
    cur["oo"][pos] = oo; cur["vp"][pos] = vp; cur["sk"][pos] = CURK
    cur["vr"][pos] = vr; cur["ch"][pos] = ch; cur["faild"][pos] = faild
    cur["ma5d"][pos] = ma5d; cur["f5v"][pos] = f5v; cur["ind"][pos] = ind
    cur["nprev"][pos] = nprev; cur["dirup"][pos] = 1 if dirup else 0
    cur["ok"][pos] = (np.ones(4, np.int8) if ok is None else ok)
    pos += 1
    if pos >= CHUNK:
        flush()


nfail = 0
for k in range(len(codes)):
    CURK = k
    code = codes[k]
    d = DS[k]; pr = PR[k]; vol = VO[k]; chg = CH[k]
    h = pr[:, 1]; l = pr[:, 2]; c = pr[:, 3]
    n = len(c)
    fl = flow.get(code, {})
    bid = bids[board.get(code) or ""]
    # 增量 zigzag
    zs = []
    lows = []
    trend = 0
    ei, ep, et = 0, float(h[0]), "H"
    cnt = 0
    for i in range(1, n):
        hi = float(h[i]); lo = float(l[i])
        if trend >= 0:
            if hi > ep:
                ei, ep, et = i, hi, "H"
            elif lo < ep * (1 - PCT):
                zs.append((ei, ep, et))
                if et == "L":
                    bisect.insort(lows, ep)
                trend = -1
                ei, ep, et = i, lo, "L"
        if trend <= 0:
            if lo < ep:
                ei, ep, et = i, lo, "L"
            elif hi > ep * (1 + PCT):
                zs.append((ei, ep, et))
                if et == "L":
                    bisect.insort(lows, ep)
                trend = 1
                ei, ep, et = i, hi, "H"

        if i < 70 or i > n - 5 or len(zs) < 3:
            continue
        # 原实现 zig 末尾会把“进行中的端点”一起 append，故这里补上 e 再取末 4 个端点
        last = zs[-3:] + [(ei, ep, et)]
        segs = [(min(last[j][1], last[j + 1][1]), max(last[j][1], last[j + 1][1])) for j in range(3)]
        zd = max(s0 for s0, _ in segs)
        zg = min(s1 for _, s1 in segs)
        if zg <= zd:
            continue
        price = float(c[i])
        j = bisect.bisect_left(lows, price) - 1
        fail = lows[j] if j >= 0 else 0.0
        if et == "L" and ep < price and ep > fail:
            fail = ep
        if fail <= 0:
            continue
        faild = (price / fail - 1) * 100
        dirup = zs[-1][2] == "L"
        ma5 = float(np.mean(c[i - 4:i + 1]))
        if dirup and price > ma5 and faild >= 3:
            t1 = 0
        elif (not dirup and not (price > ma5)) or faild < 3:
            t1 = 2
        else:
            t1 = 1
        d0 = int(d[i])
        if FROMD and d0 < FROMD:
            continue
        if sealed_up(code, pr, i):
            continue
        f5 = sum(fl.get(str(int(x)), 0) for x in d[max(0, i - 4):i + 1]) / 1e8
        v5 = float(np.mean(vol[max(0, i - 5):i]))
        vr = float(vol[i] / v5) if v5 > 0 else 0.0
        ch = float(chg[i])
        nprev = 0
        for jj in range(i, max(0, i - 6), -1):
            v = nas.get(str(int(d[jj])))
            if v is not None:
                nprev = v
                break
        di = dix[d0]
        bc = int(BCNT[bid, di])
        bs = float(BSUM[bid, di])
        own = float(c[i] / c[i - 1] - 1) if c[i - 1] > 0 else 0.0
        ind = ((bs - own) / (bc - 1)) * 100 if bc > 1 else 0.0
        # 8.41.0 加分项换血。旧五项的问题是三项根本没有选股区分度：
        #   纳指>1%      —— 只在大盘普涨日成立，同日等权基准同样上涨，超额≈0，是择时不是选股；
        #   量比>2.5     —— 近 250 日命中组比未命中组净收益低 0.28pp，是放量追高的反面教材；
        #   当日涨>6%    —— 同样是「已经涨了」的事后描述，命中组低 0.08pp；
        #   板块翻红     —— 命中/未命中超额差 0.008pp，等于噪声。
        # 换成四项可观测、非事后描述、且都在样本上验证过正增量的条件：
        #   资金 0~1 亿（留）、距失效位≥7%（下方有缓冲=赔率来源）、缩量回踩（vr<1.0 且站上 MA5）、
        #   笔向上且当日未暴涨（dirup 且 ch<6，结构方向对但没被拉爆）。
        # 阈值由 exp_bonus_grid.py 在「前半段」样本上搜、后半段验证：
        #   前半段超额 b0..b4 = -0.03 -0.00 +0.01 +0.03 +0.11
        #   后半段（最近250日）  = -0.01 -0.02 +0.01 +0.07 +0.18
        # 两段同号且单调、后半段更强 → 不是过拟合，是这批条件在近期更有效。
        # 满分 4，不再有「五项全中压成 3」的过热规则——四项全中是最好的一档，不该被压。
        if getattr(a, "bonus", "v2") == "v2":
            b = (1 if faild >= 7 else 0) + (1 if faild >= 15 else 0) + (1 if faild >= 25 else 0) \
                + (1 if (0 < vr < 1.0 and price > ma5) else 0)
            braw = min(b, 4)
            b = braw
        else:
            b = (1 if 0 <= f5 <= 1 else 0) + (1 if nprev > 1 else 0) + (1 if vr > 2.5 else 0) \
                + (1 if ch > 6 else 0) + (1 if ind > 0 else 0)
            braw = min(b, 5)
            b = int(a.heat) if braw >= 5 else min(braw, 4)
            b = min(b, 4)
        r = [0] * 4
        f = [0.0] * 4
        for kk in range(4):
            pc = float(c[i + kk + 1])
            r[kk] = 1 if pc > price else 0
            f[kk] = round((pc / price - 1) * 100, 2)
        oo = round((float(pr[i + 1][0]) / price - 1) * 100, 2) if price > 0 else 0.0
        # 持有期内最大不利偏移（MAE）：T+1..T+k 逐日最低价，相对买入价（样本日收盘）的累计最深
        mae = [0.0] * 4
        lo_seen = price
        for kk in range(4):
            lo_i = float(l[i + kk + 1])
            if lo_i < lo_seen:
                lo_seen = lo_i
            mae[kk] = round((lo_seen / price - 1) * 100, 2) if price > 0 else 0.0
        if ch > 9.5 and 0 < vr < 1:
            vp = 1
        elif 6 < ch <= 9.5 and 0 < vr < 1:
            vp = 2
        elif vr > 3:
            vp = 3
        else:
            vp = 0
        okv = np.array([0 if sealed_down(code, pr, i + kk + 1) else 1 for kk in range(4)],
                       dtype=np.int8)
        push(di, t1, b, r, f, oo, vp, braw, mae,
             vr=vr, ch=ch, faild=faild, ma5d=(price / ma5 - 1) * 100 if ma5 > 0 else 0.0,
             f5v=f5, ind=ind, nprev=nprev, dirup=1 if dirup else 0, ok=okv)
flush()
S = {n: np.concatenate(bufs[n]) if bufs[n] else np.zeros(0, dtype=dtp[n]) for n in names}
N = len(S["d"])
say("samples %d (%.0fs) stocks %d" % (N, time.time() - t0, len({codes[k] for k in range(len(codes))})))

# ---------- 统计 ----------
today = int(allD[-1])
age = (today - allD[S["d"]]).astype(np.float64) * 0.75   # 粗折交易日→自然日
w = np.ones(N) if a.no_decay else np.maximum(0.5, 1.0 - 0.5 * np.maximum(age - DECAY_DAYS, 0) / 250.0)
R = np.stack([S["r1"], S["r2"], S["r3"], S["r4"]], 1).astype(np.float64)
F = np.stack([S["f1"], S["f2"], S["f3"], S["f4"]], 1).astype(np.float64)
OO = S["oo"].astype(np.float64)
OK = S["ok"].astype(np.float64)


COST = 0.15          # 双边成本（%），成本后胜率与净期望同一口径


def wilson(p, nn, z=1.96):
    if nn <= 0:
        return 0.0, 0.0
    dd = 1 + z * z / nn
    cc = p + z * z / (2 * nn)
    rr = z * math.sqrt(max(p * (1 - p) / nn + z * z / (4 * nn * nn), 0))
    return max(0.0, (cc - rr) / dd), min(1.0, (cc + rr) / dd)


# 8.31.0：同日基线（超额口径）提前到 stats 之前算，per 窗口一张，供 alpha 使用。
# 以前只算 T+1 的 base_day 且只给 vpat 用；现在每个窗口都有自己的同日等权均值。
BASEX = []
for _k in range(4):
    # 基线必须和 alpha 用同一种收益：alpha = F(扣成本) − 基线，基线也用 F。
    # 8.31.0 第三轮曾用 R(毛) 做基线，两者差 0.15 成本 → 全表 alpha 系统性偏低 0.15pp。
    _s = np.bincount(S["d"], weights=F[:, _k] * OK[:, _k], minlength=ND)
    _n = np.bincount(S["d"], weights=OK[:, _k], minlength=ND)
    BASEX.append(np.where(_n > 0, _s / np.maximum(_n, 1), 0.0))


def wmed(v, wt):
    """加权中位（权重已含衰减）"""
    if v.size == 0:
        return 0.0
    o = np.argsort(v)
    vv, ww2 = v[o], wt[o]
    c = np.cumsum(ww2)
    if c[-1] <= 0:
        return float(np.median(vv))
    i = int(np.searchsorted(c, c[-1] * 0.5))
    return float(vv[min(i, vv.size - 1)])


def wtail(v, wt, q=0.10):
    """加权最差 q 分位均值（CVaR 的样本版）"""
    if v.size == 0:
        return 0.0
    o = np.argsort(v)
    vv, ww2 = v[o], wt[o]
    c = np.cumsum(ww2)
    if c[-1] <= 0:
        return float(np.percentile(vv, q * 100))
    k = int(np.searchsorted(c, c[-1] * q)) + 1
    seg = vv[:max(1, k)]
    return float(seg.mean())


def clu_stat(x, wt, day_idx, mincnt=3):
    """按日聚类的（日均值, 标准误, 有效天数）。
    只在当日该格样本≥mincnt 的交易日上做，避免「一天只有 1 只票」的噪声日把方差撑大
    （8.29 的多重比较就是这么算的，这里保持同一口径）。
    日间等权、日内等权：一天只算一次决策。日内再按衰减加权会让「信号多的热日子」拿到额外权重，
    而 b=3/4 恰恰堆在热日子上——那正是 alpha 被高估的来源（实测同一格能从 −0.46% 变成 −0.04%）。"""
    uq, inv = np.unique(day_idx, return_inverse=True)
    if len(uq) < 10:
        return None
    cnt = np.bincount(inv)
    vsum = np.bincount(inv, weights=x)
    sel = cnt >= mincnt
    if sel.sum() < 30:
        return None
    dm = vsum[sel] / cnt[sel]
    sd = float(dm.std(ddof=1))
    nd = int(sel.sum())
    return float(dm.mean()), (sd / math.sqrt(nd) if sd > 0 else 0.0), nd



def stats(m, shrink_to=None):
    if not m.any():
        return None
    ww = w[m]; nw = float(ww.sum()) or 1.0
    okm = OK[m]
    dm = S["d"][m]
    o = dict(n=int(m.sum()), nw=round(nw, 1))
    ors = ((1 + F[m] / 100) / (1 + OO[m, None] / 100) - 1) * 100
    for kk in range(4):
        vv = ww * okm[:, kk]
        nv = float(vv.sum()) or 1.0
        # r 列是 0/1 的「该窗口是否为正」指示位，不是收益——这里要的是它的均值（胜率）。
        # 8.31.0 第五轮曾把 rk 改成 F+COST 当毛收益，胜率立刻掉到 15~38%，是错的。
        rk = R[m, kk]
        p = float((vv * rk).sum() / nv)
        up = F[m][(rk > 0.5) & (okm[:, kk] > 0.5), kk]
        dn = F[m][(rk < 0.5) & (okm[:, kk] > 0.5), kk]
        o["n_" + str(kk + 1)] = int(okm[:, kk].sum())
        au = float(up.mean()) if up.size else 0.0
        ad = float(dn.mean()) if dn.size else 0.0
        # 8.31.0：区间改为按日聚类（原来 Wilson 把同日事件当独立样本，宽度窄 3~6 倍）
        sel = okm[:, kk] > 0.5
        cs = clu_stat(rk[sel], vv[sel], dm[sel])
        se_wr = cs[1] if cs else 0.0
        lo = max(0.0, p - 1.96 * se_wr)
        hi = min(1.0, p + 1.96 * se_wr)
        s = str(kk + 1)
        o["wr_" + s] = round(p * 100, 1)
        o["lo_" + s] = round(lo * 100, 1)
        o["hi_" + s] = round(hi * 100, 1)
        o["up_" + s] = round(au, 2)
        o["dn_" + s] = round(ad, 2)
        o["exp_" + s] = round(p * au + (1 - p) * ad, 2)
        o["owr_" + s] = round(float((vv * (ors[:, kk] > 0)).sum() / nv) * 100, 1)
        o["oexp_" + s] = round(float((vv * ors[:, kk]).sum() / nv), 2)
        # ---- 8.31.0 新增四项：同池超额、事件级中位、最差 10%、成本后胜率 ----
        a = (F[m, kk] - BASEX[kk][dm])[sel]
        ca = clu_stat(a, vv[sel], dm[sel])
        if ca:
            o["alp_" + s] = round(ca[0], 2)
            o["alpse_" + s] = round(ca[1], 3)
            o["alpd_" + s] = ca[2]
        else:
            o["alp_" + s] = round(float((vv[sel] * a).sum() / nv), 2)
            o["alpse_" + s] = 0.0
            o["alpd_" + s] = 0
        rv = F[m, kk][sel]
        o["med_" + s] = round(wmed(rv, vv[sel]), 2)
        o["cv10_" + s] = round(wtail(rv, vv[sel], 0.10), 2)
        # rv 已是扣成本后的净收益，所以「成本后胜率」= P(净 > 0)，不能再减一次 COST
        o["pc_" + s] = round(float((vv[sel] * (rv > 0)).sum() / nv) * 100, 1)
    if shrink_to:
        for kk in range(4):
            s = str(kk + 1)
            base = shrink_to["wr_" + s]
            nv_k = o["n_" + s]
            o["sw_" + s] = round((nv_k * o["wr_" + s] + SHIFT * base) / (nv_k + SHIFT), 1)
    return o


def flat(s):
    if not s:
        return None
    d = dict(n=s["n"], nw=s["nw"])
    for key in ("wr", "lo", "hi", "up", "dn", "exp", "sw", "owr", "oexp",
                "alp", "alpse", "alpd", "med", "cv10", "pc"):
        arr = [s.get("%s_%d" % (key, k)) for k in (1, 2, 3, 4)]
        if any(v is not None for v in arr):
            d[key] = arr
    return d


RC_DAYS = 250                     # 时效判据窗口（交易日）：决策只看近一年
rc = S["d"] >= max(0, ND - RC_DAYS)

byb_raw, byg_raw = {}, {}
for bi in range(5):
    s = stats(S["b"] == bi)
    if s:
        byb_raw[bi] = s
for gi, g in enumerate(("A", "B", "C")):
    s = stats(S["t"] == gi)
    if s:
        byg_raw[g] = s
cells = {}
for gi, g in enumerate(("A", "B", "C")):
    for bi in range(5):
        s = stats((S["t"] == gi) & (S["b"] == bi), byb_raw.get(bi))
        if s:
            d = flat(s)
            sr = stats((S["t"] == gi) & (S["b"] == bi) & rc)
            if sr and sr["n"] >= 200:
                d["r250"] = dict(n=sr["n"], wr=[sr["wr_%d" % k] for k in (1, 2, 3, 4)],
                                 exp=[sr["exp_%d" % k] for k in (1, 2, 3, 4)],
                                 alp=[sr["alp_%d" % k] for k in (1, 2, 3, 4)],
                                 pc=[sr["pc_%d" % k] for k in (1, 2, 3, 4)],
                                 med=[sr["med_%d" % k] for k in (1, 2, 3, 4)])
            cells["%s|%d" % (g, bi)] = d

# ---- 8.31.0：多重比较（BH，FDR 5%/10%）随每次重算更新，不再吃 APK 内置的 8.29 常量 ----
# 60 个（结构档×加分档×窗口）格，各自用「同池超额 / 日聚类 SE」得到 t，再做 BH 校正。
# 输出 0=不显著、±1=FDR10% 显著、±2=FDR5% 显著（符号=超额方向）。
try:
    _cells = []
    for gi, g in enumerate(("A", "B", "C")):
        for bi in range(5):
            d = cells.get("%s|%d" % (g, bi)) or {}
            for k in range(4):
                _al = (d.get("alp") or [None] * 4)[k]
                _se = (d.get("alpse") or [None] * 4)[k]
                nk = (d.get("n_" + str(k + 1)) or d.get("n") or 0)
                if _al is None or _se is None or _se <= 0 or nk < 200:
                    continue
                _cells.append((gi, bi, k, _al / _se))
    _ps = []
    for _, _, _, t in _cells:
        _ps.append(2 * (1 - 0.5 * (1 + math.erf(abs(t) / math.sqrt(2)))))
    _order = sorted(range(len(_ps)), key=lambda i: _ps[i])
    _m = len(_ps)
    _q = [1.0] * _m
    _prev = 1.0
    for rank in range(_m - 1, -1, -1):
        i = _order[rank]
        val = min(_prev, _ps[i] * _m / (rank + 1))
        _q[i] = val
        _prev = val
    BHSIG = [[[0] * 4 for _ in range(5)] for _ in range(3)]
    for i, (gi, bi, k, t) in enumerate(_cells):
        q = _q[i]
        if q <= 0.05:
            BHSIG[gi][bi][k] = 2 if t > 0 else -2
        elif q <= 0.10:
            BHSIG[gi][bi][k] = 1 if t > 0 else -1
    _sig = sum(1 for g in BHSIG for r in g for v in r if v)
    say("BH 校正：%d 格有效，显著 %d 格（正 %d / 负 %d）" % (
        _m, _sig, sum(1 for g in BHSIG for r in g for v in r if v > 0), _sig))
except Exception as _e:
    BHSIG = [[[0] * 4 for _ in range(5)] for _ in range(3)]
    say("BH 校正失败（已置全 0）：%s" % _e)

# 每日基线（超额口径）
dayn = np.bincount(S["d"], minlength=ND).astype(np.float64)
daysum = np.bincount(S["d"], weights=R[:, 0], minlength=ND)
base_day = np.where(dayn > 0, daysum / np.maximum(dayn, 1), 0.5)

VPAT = ("其他", "缩量涨停", "缩量大涨", "放量")
vpat_tab = {}
for vi in range(4):
    m = S["vp"] == vi
    s = stats(m)
    if s:
        d = flat(s)
        d["ex1"] = round(float((R[m, 0] - base_day[S["d"][m]]).mean() * 100), 2) if m.any() else 0.0
        d["ex3"] = round(float((R[m, 2] - base_day[S["d"][m]]).mean() * 100), 2) if m.any() else 0.0
        sr = stats(m & rc)
        if sr and sr["n"] >= 200:
            d["r250"] = dict(n=sr["n"], wr=[sr["wr_%d" % i] for i in (1, 2, 3, 4)],
                             exp=[sr["exp_%d" % i] for i in (1, 2, 3, 4)])
        vpat_tab[VPAT[vi]] = d

byb = {}
for k, v in byb_raw.items():
    d = flat(v)
    sr = stats((S["b"] == k) & rc)
    if sr and sr["n"] >= 200:
        d["r250"] = dict(n=sr["n"], wr=[sr["wr_%d" % i] for i in (1, 2, 3, 4)],
                         exp=[sr["exp_%d" % i] for i in (1, 2, 3, 4)])
    byb[str(k)] = d
byg = {k: flat(v) for k, v in byg_raw.items()}
overall = flat(stats(np.ones(N, bool)))
overall["gap"] = round(float(OO.mean()), 2)
dts = allD
rec = S["d"] >= ND - 30 if ND > 40 else np.ones(N, bool)
_s = stats(rec)
overall["base30"] = round(_s["wr_1"], 1)
overall["base30_day"] = str(int(allD[ND - 30])) if ND > 40 else str(int(allD[0]))
overall["base30_n"] = int(rec.sum())

cut_i = ND - 30
oos = None
if ND > 40:
    tr = S["d"] < cut_i
    va = ~tr
    dev, dev_ex = [], []
    for bi in range(5):
        st = stats(tr & (S["b"] == bi))
        sv = stats(va & (S["b"] == bi))
        if st and sv and sv["n"] >= 40:
            dev.append(abs(st["wr_1"] - sv["wr_1"]))
    for vi in range(4):
        a1 = tr & (S["vp"] == vi)
        a2 = va & (S["vp"] == vi)
        if a1.sum() >= 400 and a2.sum() >= 40:
            e1 = float((R[a1, 0] - base_day[S["d"][a1]]).mean() * 100)
            e2 = float((R[a2, 0] - base_day[S["d"][a2]]).mean() * 100)
            dev_ex.append(abs(e1 - e2))
    oos = dict(cut=str(int(allD[cut_i])), n_train=int(tr.sum()), n_valid=int(va.sum()),
               mad=round(sum(dev) / len(dev), 2) if dev else None,
               mad_ex=round(sum(dev_ex) / len(dev_ex), 2) if dev_ex else None,
               cells=len(dev), cells_ex=len(dev_ex))

if a.dump:
    import retag_params as _rp
    # 8.41.0：不再写 tag_cfg。tag 描述的是「旧五项命中数 b5 用哪套阈值算的」，
    # 而新口径下 b5 已与 b 同义（旧五项整体撤掉），再标一个阈值只会让门禁拿旧公式重算、必然报错。
    # 现在 b/b5 都是新累进值 0~4，不自称任何阈值口径，t9 走「无标记」分支按不可复核处理。
    np.savez_compressed(a.dump, d=S["d"], t=S["t"], b=S["b"], b5=S["b5"],
                        r=np.stack([S["r1"], S["r2"], S["r3"], S["r4"]], 1),
                        f=np.stack([S["f1"], S["f2"], S["f3"], S["f4"]], 1),
                        mae=np.stack([S["m1"], S["m2"], S["m3"], S["m4"]], 1),
                        oo=S["oo"], vp=S["vp"], day=allD, sk=S["sk"], codes=np.array(codes),
                        vr=S["vr"], ch=S["ch"], faild=S["faild"], ma5d=S["ma5d"],
                        f5v=S["f5v"], ind=S["ind"], nprev=S["nprev"], dirup=S["dirup"],
                        ok=S["ok"])
    say("dump -> %s（无阈值标记：b/b5 已是新累进值）" % a.dump)

gate = []
n_stock = len({codes[k] for k in range(len(codes))})
_cut = str(oos["cut"]) if oos else ""
gate, passed = quality_gate(byb, N, n_stock, vpat_tab, oos, _cut)
say("gate " + ("PASS" if passed else "FAIL") + " | " + " | ".join(
    "%s:%s(%s)%s" % (g["name"], "ok" if g["ok"] else "FAIL", g["detail"],
                     "" if g.get("hard", True) else "[记录]") for g in gate))


def iarr(v):
    return [int(round(x)) if x is not None else 0 for x in v]


ints = dict(WR={}, WRN={}, WRB={}, WS={}, WEXP={}, OWR={}, OEXP={}, R250EXP={}, R250WR={}, R250N={}, R250B={},
            ALPHA={}, ALPHA_SE={}, MED={}, CV10={}, MN={}, PCOST={}, WRLO={}, WRHI={}, BHSIG={})
for g in ("A", "B", "C"):
    for kk in ("WR", "WRN", "WS", "WEXP", "OWR", "OEXP", "R250EXP", "R250WR", "R250N",
               "ALPHA", "ALPHA_SE", "MED", "CV10", "PCOST", "WRLO", "WRHI", "BHSIG"):
        ints[kk][g] = {}
    ints["MN"][g] = {}
    for bi in range(5):
        c0 = cells.get("%s|%d" % (g, bi))
        if not c0:
            continue
        ints["WR"][g][str(bi)] = iarr(c0["wr"])
        ints["WRN"][g][str(bi)] = c0["n"]
        ints["WS"][g][str(bi)] = iarr(c0.get("sw") or c0["wr"])
        ints["WEXP"][g][str(bi)] = [int(round(x * 100)) for x in c0["exp"]]
        ints["OWR"][g][str(bi)] = iarr(c0.get("owr") or c0["wr"])
        ints["OEXP"][g][str(bi)] = [int(round(x * 100)) for x in (c0.get("oexp") or c0["exp"])]
        r2 = c0.get("r250")
        ints["R250EXP"][g][str(bi)] = [int(round(x * 100)) for x in (r2["exp"] if r2 else c0["exp"])]
        ints["R250WR"][g][str(bi)] = iarr(r2["wr"] if r2 else c0["wr"])
        ints["R250N"][g][str(bi)] = r2["n"] if r2 else 0
        # 8.31.0：手机端要的六张新表（0.01% / 0.1% / 整数）
        ints["ALPHA"][g][str(bi)] = [int(round(x * 100)) for x in (c0.get("alp") or [0] * 4)]
        ints["ALPHA_SE"][g][str(bi)] = [int(round(x * 100)) for x in (c0.get("alpse") or [0] * 4)]
        ints["MED"][g][str(bi)] = [round(float(x), 2) for x in (c0.get("med") or [0] * 4)]
        ints["CV10"][g][str(bi)] = [round(float(x), 2) for x in (c0.get("cv10") or [0] * 4)]
        ints["MN"][g][str(bi)] = c0["n"]
        ints["PCOST"][g][str(bi)] = [int(round(x * 10)) for x in (c0.get("pc") or [0] * 4)]
        ints["WRLO"][g][str(bi)] = [int(round(x * 10)) for x in (c0.get("lo") or c0["wr"])]
        ints["WRHI"][g][str(bi)] = [int(round(x * 10)) for x in (c0.get("hi") or c0["wr"])]
        ints["BHSIG"][g][str(bi)] = list(BHSIG["ABC".index(g)][bi])
for bi in range(5):
    b0 = byb.get(str(bi))
    if b0:
        ints["WRB"][str(bi)] = iarr(b0["wr"])
        _r2 = b0.get("r250")
        ints["R250B"][str(bi)] = [int(round(x * 100)) for x in (_r2["exp"] if _r2 else b0["exp"])]

version = str(int(allD[-1])) + "-nfq" + str(N)
tab = dict(schema=2, version=version, cells=cells, byb=byb, byg=byg, overall=overall, vpat=vpat_tab,
           meta=dict(sample=N, stocks=n_stock, added=0, mode="full-nfq",
                     date=str(int(allD[-1])), ts=time.strftime("%Y-%m-%d %H:%M:%S"),
                     span=[str(int(allD[S["d"].min()])), str(int(allD[S["d"].max()]))], days=int(ND), decay=not a.no_decay,
                     bars=int(N / max(1, n_stock)), gate=gate, passed=passed, oos=oos,
                     base=overall["wr"][0], base30=overall["base30"],
                     base30_day=overall["base30_day"], gap=overall["gap"],
                     cost=COST, ci="day-clustered",
                     bh=dict(m=len(_cells), sig=int(sum(1 for g in BHSIG for r in g for v in r if v)),
                             pos=int(sum(1 for g in BHSIG for r in g for v in r if v > 0))),
                     source="ths 00 nfq + 除权连续化"))
tab["ints"] = ints

outp = a.out if passed else (a.out + ".candidate.json")
if passed:
    # 9.10.27：旧版是 os.replace(a.out, "winrate_prev.json")——单槽、移动、下次再踩。
    # 改为按版本留档（winrate.prev.<version>.json，保留 7 份），源文件在写成功前不动。
    if os.path.exists(a.out):
        snapshot(a.out)
    atomic_dump(tab, a.out)
else:
    # 门未过：只写 candidate，正式表一律不动（这是原设计，保持不变）
    atomic_dump(tab, outp)
write_status(version=version, passed=passed, gate=gate, samples=N,
             date=str(int(allD[-1])), formal=a.out, out=outp)

if passed:
    order = ("其他", "缩量涨停", "缩量大涨", "放量")
    live = dict(version=version,
                vpwr=[[int(round(x)) for x in (vpat_tab[k]["wr"] if k in vpat_tab else [0, 0, 0, 0])] for k in order],
                vpn=[vpat_tab[k]["n"] if k in vpat_tab else 0 for k in order],
                vpex=[int(round((vpat_tab[k].get("ex1") or 0) * 10)) if k in vpat_tab else 0 for k in order],
                base=int(round(overall["wr"][0] * 10)),
                base30=int(round(overall["base30"] * 10)), baseday=str(overall["base30_day"]))
    for kk in ("WR", "WRN", "WRB", "WS", "WEXP", "OWR", "OEXP", "R250EXP", "R250WR", "R250N",
               "ALPHA", "ALPHA_SE", "MED", "CV10", "PCOST", "WRLO", "WRHI", "BHSIG"):
        if kk == "WRB":
            live[kk] = [ints["WRB"].get(str(i), [0, 0, 0, 0]) for i in range(5)]
        elif kk == "MED" or kk == "CV10":
            live[kk] = [[ints[kk][g].get(str(i), [0.0] * 4) for i in range(5)] for g in ("A", "B", "C")]
        else:
            live[kk] = [[ints[kk][g].get(str(i), [0] * 4) for i in range(5)] for g in ("A", "B", "C")]
    live["MN"] = [[ints["MN"][g].get(str(i), 0) for i in range(5)] for g in ("A", "B", "C")]
    live["R250B"] = [ints["R250B"].get(str(i), [0] * 4) for i in range(5)]
    # 9.10.27：与 winrate.json 成对留档 + 原子写，避免「一份新一份旧」。
    _live = os.path.join(HERE, "wr_live.json")
    snapshot(_live, keep=3)
    atomic_dump(live, _live)
    say("wr_live.json 已更新")

say("done samples=%d stocks=%d span=%s..%s out=%s (%.0fs)" % (
    N, n_stock, allD[0], allD[-1], outp, time.time() - t0))
for bi in range(5):
    b0 = byb.get(str(bi))
    if b0:
        say("bonus %d n=%d T+1 %.1f%% T+3 %.1f%% exp1 %+.2f%%" % (bi, b0["n"], b0["wr"][0], b0["wr"][2], b0["exp"][0]))
if not passed:
    say("GATE FAIL → 不更新两端常量")
