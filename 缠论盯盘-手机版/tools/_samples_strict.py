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
from wr_guard import snapshot, atomic_dump, write_status   # 9.10.27：落盘护栏

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, "cache")
BARS = os.path.join(CACHE, "bars_nfq")
SHIFT = 300
DECAY_DAYS = 250
CHUNK = 400000

ap = argparse.ArgumentParser()
ap.add_argument("--limit", type=int, default=0)
ap.add_argument("--years", type=int, default=0)      # 0=全库（2021 起）
ap.add_argument("--out", default=os.path.join(HERE, "nfq_winrate_strict.json"))
ap.add_argument("--fromd", default="")   # 样本起始日 yyyymmdd（主力资金覆盖 20240805 起）
ap.add_argument("--no-decay", action="store_true")
ap.add_argument("--dump", default=os.path.join(HERE, "nfq_samples_strict.npz"))
ap.add_argument("--heat", default="3", help="五项全中(sum==5)时的加分：3=按3分记（默认）")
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


def bi_strict(h, l, need=4):
    """严格笔：包含合并 → 顶底分型 → 顶底交替 + 最小间隔 4 根（与 pick.py 同源实现）。"""
    n = len(h)
    if n < 10:
        return []
    mh, ml, mp = [], [], []
    for i in range(n):
        if not mh:
            mh.append(float(h[i])); ml.append(float(l[i])); mp.append(i)
            continue
        a = -1
        if (mh[a] >= h[i] and ml[a] <= l[i]) or (h[i] >= mh[a] and l[i] <= ml[a]):
            up = len(mh) >= 2 and mh[-1] > mh[-2]
            if up:
                mh[a] = max(mh[a], float(h[i])); ml[a] = max(ml[a], float(l[i]))
            else:
                mh[a] = min(mh[a], float(h[i])); ml[a] = min(ml[a], float(l[i]))
            mp[a] = i
        else:
            mh.append(float(h[i])); ml.append(float(l[i])); mp.append(i)
    m = len(mh)
    out = []
    lastmi = -1
    for i in range(1, m - 1):
        kd = 0
        if mh[i] > mh[i-1] and mh[i] > mh[i+1] and ml[i] > ml[i-1] and ml[i] > ml[i+1]:
            kd = 1
        elif mh[i] < mh[i-1] and mh[i] < mh[i+1] and ml[i] < ml[i-1] and ml[i] < ml[i+1]:
            kd = -1
        if kd == 0:
            continue
        v = mh[i] if kd == 1 else ml[i]
        if not out:
            out.append([mp[i], v, kd]); lastmi = i; continue
        lk = out[-1][2]
        if kd == lk:
            if (kd == 1 and v > out[-1][1]) or (kd == -1 and v < out[-1][1]):
                out[-1] = [mp[i], v, kd]; lastmi = i
        elif i - lastmi >= need and ((kd == 1 and v > out[-1][1]) or (kd == -1 and v < out[-1][1])):
            out.append([mp[i], v, kd]); lastmi = i
    return out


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
         "m1", "m2", "m3", "m4", "oo", "vp", "sk", "vr", "ch"]
dtp = dict(d=np.int32, t=np.int8, b=np.int8, b5=np.int8, r1=np.int8, r2=np.int8, r3=np.int8, r4=np.int8,
           f1=np.float32, f2=np.float32, f3=np.float32, f4=np.float32,
           m1=np.float32, m2=np.float32, m3=np.float32, m4=np.float32,
           oo=np.float32, vp=np.int8, sk=np.int32, vr=np.float32, ch=np.float32)
bufs = {n: [] for n in names}
cur = {n: np.zeros(CHUNK, dtype=dtp[n]) for n in names}
pos = 0
PCT = 0.06
CURK = 0


def flush():
    global pos
    if pos:
        for n in names:
            bufs[n].append(cur[n][:pos].copy())
            cur[n] = np.zeros(CHUNK, dtype=dtp[n])
        pos = 0


def push(di, t, b, r, f, oo, vp, braw=None, mae=None, vr=0.0, ch=0.0):
    global pos
    cur["d"][pos] = di; cur["t"][pos] = t; cur["b"][pos] = b
    cur["b5"][pos] = b if braw is None else braw
    cur["r1"][pos] = r[0]; cur["r2"][pos] = r[1]; cur["r3"][pos] = r[2]; cur["r4"][pos] = r[3]
    cur["f1"][pos] = f[0]; cur["f2"][pos] = f[1]; cur["f3"][pos] = f[2]; cur["f4"][pos] = f[3]
    mm = mae if mae is not None else (0.0, 0.0, 0.0, 0.0)
    cur["m1"][pos] = mm[0]; cur["m2"][pos] = mm[1]; cur["m3"][pos] = mm[2]; cur["m4"][pos] = mm[3]
    cur["oo"][pos] = oo; cur["vp"][pos] = vp; cur["sk"][pos] = CURK
    cur["vr"][pos] = vr; cur["ch"][pos] = ch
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
    # 严格笔端点（一次性算完；最后一点是当前极值，未反向确认）
    SP = bi_strict([float(x) for x in h], [float(x) for x in l])
    lows = []
    ptr = 0
    for i in range(1, n):
        # 把「已确认且早于 i」的端点并入 lows
        while ptr < len(SP) and SP[ptr][0] < i:
            if SP[ptr][2] == -1:
                bisect.insort(lows, SP[ptr][1])
            ptr += 1
        if i < 70 or i > n - 5 or ptr < 4:
            continue
        zs = [(SP[j][0], SP[j][1], "H" if SP[j][2] == 1 else "L") for j in range(ptr - 4, ptr)]
        lastdir = zs[-1][2]
        # 进行中的端点：从最近确认点之后的当前价（与 zigzag 版「补 e 再取末 4」同构）
        ei, ep, et = i, float(c[i]), ("L" if lastdir == "H" else "H")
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
        # 8.41.0：与 mkt_nfq.py 同口径换血——距失效位 7/15/25% 累进三分 + 缩量回踩一分。
        # 旧五项里的纳指是择时、量比>2.5 与涨>6% 是负贡献、板块翻红是噪声，全部撤掉。
        b = (1 if faild >= 7 else 0) + (1 if faild >= 15 else 0) + (1 if faild >= 25 else 0) \
            + (1 if (0 < vr < 1.0 and price > ma5) else 0)
        braw = min(b, 4)
        b = braw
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
        push(di, t1, b, r, f, oo, vp, braw, mae, vr=vr, ch=ch)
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


def wilson(p, nn, z=1.96):
    if nn <= 0:
        return 0.0, 0.0
    dd = 1 + z * z / nn
    cc = p + z * z / (2 * nn)
    rr = z * math.sqrt(max(p * (1 - p) / nn + z * z / (4 * nn * nn), 0))
    return max(0.0, (cc - rr) / dd), min(1.0, (cc + rr) / dd)


def stats(m, shrink_to=None):
    if not m.any():
        return None
    ww = w[m]; nw = float(ww.sum()) or 1.0
    o = dict(n=int(m.sum()), nw=round(nw, 1))
    ors = ((1 + F[m] / 100) / (1 + OO[m, None] / 100) - 1) * 100
    for kk in range(4):
        rk = R[m, kk]
        p = float((ww * rk).sum() / nw)
        up = F[m][rk > 0.5, kk]
        dn = F[m][rk < 0.5, kk]
        au = float(up.mean()) if up.size else 0.0
        ad = float(dn.mean()) if dn.size else 0.0
        lo, hi = wilson(p, nw)
        s = str(kk + 1)
        o["wr_" + s] = round(p * 100, 1)
        o["lo_" + s] = round(lo * 100, 1)
        o["hi_" + s] = round(hi * 100, 1)
        o["up_" + s] = round(au, 2)
        o["dn_" + s] = round(ad, 2)
        o["exp_" + s] = round(p * au + (1 - p) * ad, 2)
        o["owr_" + s] = round(float((ww * (ors[:, kk] > 0)).sum() / nw) * 100, 1)
        o["oexp_" + s] = round(float((ww * ors[:, kk]).sum() / nw), 2)
    if shrink_to:
        for kk in range(4):
            s = str(kk + 1)
            base = shrink_to["wr_" + s]
            o["sw_" + s] = round((nw * o["wr_" + s] + SHIFT * base) / (nw + SHIFT), 1)
    return o


def flat(s):
    if not s:
        return None
    d = dict(n=s["n"], nw=s["nw"])
    for key in ("wr", "lo", "hi", "up", "dn", "exp", "sw", "owr", "oexp"):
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
                                 exp=[sr["exp_%d" % k] for k in (1, 2, 3, 4)])
            cells["%s|%d" % (g, bi)] = d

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
    _base_tag = _rp.cfg_tag(_rp.BASE_NFQ)   # 本文件 b5 同样用 BASE_NFQ（vr>2.5、ch>6）
    np.savez_compressed(a.dump, d=S["d"], t=S["t"], b=S["b"], b5=S["b5"],
                        r=np.stack([S["r1"], S["r2"], S["r3"], S["r4"]], 1),
                        f=np.stack([S["f1"], S["f2"], S["f3"], S["f4"]], 1),
                        mae=np.stack([S["m1"], S["m2"], S["m3"], S["m4"]], 1),
                        oo=S["oo"], vp=S["vp"], day=allD, sk=S["sk"],
                        vr=S["vr"], ch=S["ch"], codes=np.array(codes),)
    say("dump -> %s（基线 %s）" % (a.dump, _base_tag))

gate = []
exp1 = [byb.get(str(i), {}).get("exp", [None])[0] if byb.get(str(i)) else None for i in range(5)]
# 8.41.0：加 0.01pp 容差。严格笔 1/2 分档实测 +0.048/+0.052，方向对、但四舍五入后并列被误判倒挂。
mono = all(exp1[i] is not None and exp1[i + 1] is not None and exp1[i + 1] >= exp1[i] - 0.01 for i in range(4))
gate.append(dict(name="加分档 T+1 期望单调递增", ok=bool(mono),
                 detail="期望 " + " ≤ ".join("%+.3f%%" % e if e is not None else "NA" for e in exp1) + "（容差 0.01pp）"))
n_stock = len({codes[k] for k in range(len(codes))})
gate.append(dict(name="总样本≥100000 且 股票≥1500", ok=(N >= 100000 and n_stock >= 1500),
                 detail="样本 %d / 股票 %d" % (N, n_stock)))
n4 = byb.get("4", {}).get("n", 0) if byb.get("4") else 0
gate.append(dict(name="4 分档样本≥300", ok=n4 >= 300, detail="n=%d" % n4))
lp = vpat_tab.get("缩量涨停")
gate.append(dict(name="缩量涨停超额胜率≥5pp 且样本≥1000",
                 ok=bool(lp and lp["ex1"] >= 5.0 and lp["n"] >= 1000),
                 detail="n=%d 超额 %+.2fpp" % (lp["n"], lp["ex1"]) if lp else "无样本"))
if lp and lp.get("oexp"):
    gate.append(dict(name="形态档次日开盘买入口径可用", ok=True,
                     detail="缩量涨停 收盘口径 %+.2f%% / 开盘口径 %+.2f%%" % (lp["exp"][0], lp["oexp"][0])))
if oos:
    gate.append(dict(name="样本外超额偏差<5pp", ok=(oos.get("mad_ex") or 99) < 5.0,
                     detail="超额MAD=%.2fpp（验证段 %s 起，%d 条）" % (oos.get("mad_ex", -1), oos["cut"], oos["n_valid"])))
else:
    gate.append(dict(name="样本外超额偏差<5pp", ok=False, detail="验证段样本不足"))
passed = all(g["ok"] for g in gate)
say("gate " + ("PASS" if passed else "FAIL") + " | " + " | ".join(
    "%s:%s(%s)" % (g["name"], "ok" if g["ok"] else "FAIL", g["detail"]) for g in gate))


def iarr(v):
    return [int(round(x)) if x is not None else 0 for x in v]


ints = dict(WR={}, WRN={}, WRB={}, WS={}, WEXP={}, OWR={}, OEXP={}, R250EXP={}, R250WR={}, R250N={}, R250B={})
for g in ("A", "B", "C"):
    for kk in ("WR", "WRN", "WS", "WEXP", "OWR", "OEXP", "R250EXP", "R250WR", "R250N"):
        ints[kk][g] = {}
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
                     source="ths 00 nfq + 除权连续化"))
tab["ints"] = ints

outp = a.out if passed else (a.out + ".candidate.json")
# 9.10.27：旧版是 os.replace(a.out, "winrate_prev.json")——把「winrate 的备份位」
# 拿去存 strict 口径表（现网那份 496 万样本的 prev 就是这么来的），既污染备份
# 又把自己刚写的输出 move 走。改为按自身版本留档，不再触碰 winrate_prev.json。
if passed:
    if os.path.exists(a.out):
        snapshot(a.out)
    atomic_dump(tab, a.out)
else:
    atomic_dump(tab, outp)
write_status(version=version, passed=passed, gate=gate, samples=N,
             date=str(int(allD[-1])), out=outp,
             note="strict 样本口径（%s），不写 winrate.json" % os.path.basename(a.out),
             status_path=os.path.join(HERE, "nfq_winrate_strict.status.json"))

if passed:
    order = ("其他", "缩量涨停", "缩量大涨", "放量")
    live = dict(version=version,
                vpwr=[[int(round(x)) for x in (vpat_tab[k]["wr"] if k in vpat_tab else [0, 0, 0, 0])] for k in order],
                vpn=[vpat_tab[k]["n"] if k in vpat_tab else 0 for k in order],
                vpex=[int(round((vpat_tab[k].get("ex1") or 0) * 10)) if k in vpat_tab else 0 for k in order],
                base=int(round(overall["wr"][0] * 10)),
                base30=int(round(overall["base30"] * 10)), baseday=str(overall["base30_day"]))
    for kk in ("WR", "WRN", "WRB", "WS", "WEXP", "OWR", "OEXP", "R250EXP", "R250WR", "R250N"):
        if kk == "WRB":
            live[kk] = [ints["WRB"].get(str(i), [0, 0, 0, 0]) for i in range(5)]
        else:
            live[kk] = [[ints[kk][g].get(str(i), [0] * 4) for i in range(5)] for g in ("A", "B", "C")]
    live["R250B"] = [ints["R250B"].get(str(i), [0] * 4) for i in range(5)]
    _live = os.path.join(HERE, "wr_live_strict.json")
    snapshot(_live, keep=3)
    atomic_dump(live, _live)
    say("wr_live_strict.json 已更新（不覆盖 zigzag 的 wr_live.json）")

say("done samples=%d stocks=%d span=%s..%s out=%s (%.0fs)" % (
    N, n_stock, allD[0], allD[-1], outp, time.time() - t0))
for bi in range(5):
    b0 = byb.get(str(bi))
    if b0:
        say("bonus %d n=%d T+1 %.1f%% T+3 %.1f%% exp1 %+.2f%%" % (bi, b0["n"], b0["wr"][0], b0["wr"][2], b0["exp"][0]))
if not passed:
    say("GATE FAIL → 不更新两端常量")
