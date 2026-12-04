# -*- coding: utf-8 -*-
"""个股股性画像 + 贝叶斯收缩修正胜率（P1+P2）

输入：cache/bars_nfq（不复权日线）、nfq_samples.npz（含 sk 股票索引）
输出：prof.json（每股一行：股性 6 维 + 收缩后 A/B/C 各档胜率 + 可信度）

数学口径：
  p_i = (n_i * p_i_hat + kappa * p_g) / (n_i + kappa)      n_i 为时间衰减后的有效样本
  期望同理用 kappa 收缩（正态-正态近似）
  kappa=250 表示“该股在该档要有 250 条有效样本，才和自己的历史五五开”
"""
import argparse, glob, json, os, time
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, "cache")
BARS = os.path.join(CACHE, "bars_nfq")
DECAY_DAYS = 250
t0 = time.time()


def say(m):
    print("[%s] %s" % (time.strftime("%H:%M:%S"), m), flush=True)


ap = argparse.ArgumentParser()
ap.add_argument("--npz", default=os.path.join(HERE, "nfq_samples.npz"))
ap.add_argument("--out", default=os.path.join(HERE, "prof.json"))
ap.add_argument("--kappa", type=float, default=250.0)
ap.add_argument("--cut", default="20251130", help="样本外切点：训练 <=cut，测试 >cut")
ap.add_argument("--years", type=int, default=5)
a = ap.parse_args()

# ---------------- 1. 日线层面：β / 回撤 / 流动性 / 涨停质量 / 放量真实性 ----------------
files = sorted(glob.glob(os.path.join(BARS, "*.json")))
say("files %d" % len(files))

codes, DS, CL, VO, RET, CHG = [], [], [], [], [], []
for fp in files:
    code = os.path.basename(fp)[:-5]
    c6 = code[-6:]
    if c6[:1] in ("4", "8") or c6[:2] == "92":
        continue  # 剔除北交所
    try:
        rows = json.load(open(fp))
    except Exception:
        continue
    rows.sort(key=lambda r: r[0])
    if a.years:
        cutd = (int(str(rows[-1][0])[:4]) - a.years) * 10000 + int(str(rows[-1][0])[4:])
        rows = [r for r in rows if int(r[0]) > cutd]
    if len(rows) < 120:
        continue
    arr = np.array([[float(x) for x in r[1:6]] for r in rows], dtype=np.float64)
    d = np.array([int(r[0]) for r in rows], dtype=np.int32)
    c = arr[:, 3]
    # 除权连续化：|日涨跌|>21% 视为断点置 0（与 mkt_nfq 一致）
    chg = np.zeros(len(c))
    prev = np.where(c[:-1] > 0, c[:-1], 1.0)
    chg[1:] = np.where(c[1:] > 0, (c[1:] / prev - 1) * 100, 0)
    chg[np.abs(chg) > 21] = 0.0
    codes.append(code); DS.append(d); CL.append(c); VO.append(arr[:, 4]); CHG.append(chg)
say("stocks %d (%.0fs)" % (len(codes), time.time() - t0))

allD = np.unique(np.concatenate(DS))
dix = {int(x): i for i, x in enumerate(allD)}
ND = len(allD)

# 全市场等权日收益
MSUM = np.zeros(ND); MCNT = np.zeros(ND)
for k in range(len(codes)):
    dd = np.array([dix[int(x)] for x in DS[k]], dtype=np.int32)
    np.add.at(MSUM, dd, CHG[k])
    np.add.at(MCNT, dd, 1)
MKT = np.where(MCNT > 0, MSUM / np.maximum(MCNT, 1), 0.0)
# 沪深300 日收益（%），β 统一基准；缺失则现场拉取并缓存
HSP = os.path.join(CACHE, "hs300_ret.json")
HS300 = {}
try:
    HS300 = json.load(open(HSP))
except Exception:
    HS300 = {}
_hsmax = max(HS300) if HS300 else "0"
if HS300 and _hsmax < str(int(time.strftime("%Y%m%d")) - 10):
    say("hs300 缓存偏旧(%s)，重拉" % _hsmax)
    HS300 = {}
if len(HS300) < 300:
    import urllib.request
    for attempt in range(10):
        try:
            uu = ("https://web.ifzq.gtimg.cn/appstock/app/fqkline/get?param=sh000300,day,,,1200,qfq"
                  if attempt % 2 == 0 else
                  "https://web.ifzq.gtimg.cn/appstock/app/kline/kline?param=sh000300,day,,,1200")
            rq = urllib.request.Request(uu, headers={"User-Agent": "Mozilla/5.0"})
            tt = urllib.request.urlopen(rq, timeout=25).read().decode("utf-8", "ignore")
            jj = json.loads(tt[tt.index("{"):])
            aa = jj["data"]["sh000300"].get("qfqday") or jj["data"]["sh000300"].get("day") or []
            if len(aa) > 300:
                tmp = {}
                pv = None
                for row in aa:
                    dt = row[0].replace("-", ""); cc = float(row[2])
                    if pv:
                        tmp[dt] = (cc / pv - 1) * 100
                    pv = cc
                HS300 = tmp
                json.dump(HS300, open(HSP, "w"))
                break
        except Exception:
            time.sleep(4)
say("hs300 days %d" % len(HS300))


prof = {}
for k in range(len(codes)):
    code = codes[k]
    d = DS[k]; c = CL[k]; v = VO[k]; chg = CHG[k]
    dd = np.array([dix[int(x)] for x in d], dtype=np.int32)
    hs = np.array([HS300.get(str(x), 0.0) for x in d])
    has = np.array([str(x) in HS300 for x in d])
    n = len(c)
    w0 = max(0, n - 250)
    r = chg[w0:] / 100.0
    m = hs[w0:] / 100.0
    okb = has[w0:]
    if okb.sum() >= 60 and m[okb].var() > 1e-12:
        beta = float(np.cov(r[okb], m[okb])[0, 1] / m[okb].var())
    else:
        beta = 1.0
    beta = float(np.clip(beta, 0.2, 3.0))
    # 回撤（250 日）
    seg = c[w0:]
    peak = np.maximum.accumulate(seg)
    mdd = float(((seg / peak) - 1).min() * 100) if len(seg) > 1 else 0.0
    dn = float(chg[w0:][chg[w0:] < 0].mean()) if (chg[w0:] < 0).any() else 0.0
    vol = float(np.std(chg[w0:]))
    # 流动性：20 日均成交额（亿）
    liq = float(np.mean(c[-20:] * v[-20:]) / 1e8)
    # 涨停质量（20cm 判定按代码）
    lim = 19.0 if (code[-6:][:2] in ("30", "68")) else 9.5
    idx = np.where(chg >= lim)[0]
    idx = idx[(idx >= 1) & (idx <= n - 3)]
    if len(idx) >= 3:
        nxt = np.array([chg[i + 1] for i in idx])
        lq = float(nxt.mean())
        lb = float((nxt >= lim).mean() * 100)
    else:
        lq, lb = 0.0, 0.0
    # 放量真实性：vr>=1.8 后 3 日 vs vr<=0.8 后 3 日
    v5 = np.array([v[max(0, i - 5):i].mean() if i >= 5 else v[i] for i in range(n)])
    vr = np.where(v5 > 0, v / np.maximum(v5, 1e-9), 0)
    f3 = np.zeros(n)
    for i in range(n - 3):
        f3[i] = (c[i + 3] / c[i] - 1) * 100
    hi = (vr >= 1.8) & (np.arange(n) < n - 3) & (np.arange(n) > 5)
    lo = (vr <= 0.8) & (np.arange(n) < n - 3) & (np.arange(n) > 5)
    vt = float(f3[hi].mean() - f3[lo].mean()) if hi.sum() >= 5 and lo.sum() >= 5 else 0.0
    prof[code] = dict(beta=round(beta, 2), vol=round(vol, 2), mdd=round(mdd, 1), dn=round(dn, 2),
                      liq=round(liq, 2), lq=round(lq, 2), lb=round(lb, 1), vt=round(vt, 2),
                      nbar=int(n))
say("bars dims done (%.0fs)" % (time.time() - t0))
_bv = np.array([prof[c]["beta"] for c in prof])
say("beta(hs300) p25 %.2f p50 %.2f p75 %.2f p80 %.2f p90 %.2f"
    % tuple(np.percentile(_bv, [25, 50, 75, 80, 90])))

# ---------------- 2. 样本层面：形态响应 α + 收缩胜率 ----------------
z = np.load(a.npz, allow_pickle=True)
S = {k: z[k] for k in z.keys()}
if "sk" not in S:
    raise SystemExit("npz 缺少 sk（股票索引），请用新版 mkt_nfq.py 重跑")
zcodes = [str(x) for x in S["codes"]]
d = S["d"].astype(np.int64)
b = S["b"].astype(np.int64)
r = S["r"].astype(np.float64)       # (N,4) 0/1
f = S["f"].astype(np.float64)       # (N,4) %
day = S["day"].astype(np.int64)
N = len(d)
say("samples %d codes %d" % (N, len(zcodes)))

# 全市场当日等权 T+1 超额基准
dayn = np.bincount(d, minlength=ND).astype(np.float64)
daysum = np.bincount(d, weights=f[:, 0], minlength=ND)
base_day = np.where(dayn > 0, daysum / np.maximum(dayn, 1), 0.0)
ex = f - base_day[d][:, None]

# 时间衰减权重
age = (int(allD[-1]) - day[d]) * 0.75   # day 是日期表，d 才是逐样本索引
w = np.maximum(0.5, 1.0 - 0.5 * np.maximum(age - DECAY_DAYS, 0) / 250.0)

GR = {0: "C", 1: "C", 2: "B", 3: "A", 4: "A"}   # b=0,1 -> C；2 -> B；3,4 -> A
g_of = np.array([0 if x <= 1 else (1 if x == 2 else 2) for x in b])   # 0=C 1=B 2=A

# 全市场各档基准（加权）
glob_wr = np.zeros((3, 4)); glob_ex = np.zeros((3, 4))
for g in range(3):
    m = g_of == g
    ww = w[m]
    glob_wr[g] = (r[m] * ww[:, None]).sum(0) / ww.sum()
    glob_ex[g] = (ex[m, :] * ww[:, None]).sum(0) / ww.sum()

K = a.kappa
sic = np.array([int(x) if x.isdigit() else -1 for x in [str(y) for y in S["sk"]]])
nstk = int(sic.max()) + 1

# 样本外切点
cutd = int(a.cut)
tr = day[d] <= cutd
va = ~tr
say("train %d valid %d cut=%d" % (tr.sum(), va.sum(), cutd))

# 训练集每股每档：加权胜率、加权超额、有效样本
def fit(mask):
    """返回 per-stock per-grade 的 (n_eff, wr, ex)"""
    ne = np.zeros((nstk, 3)); swr = np.zeros((nstk, 3, 4)); sex = np.zeros((nstk, 3, 4))
    idx = np.where(mask)[0]
    s = sic[idx]; g = g_of[idx]; ww = w[idx]; rr = r[idx]; ee = ex[idx]
    np.add.at(ne, (s, g), ww)
    for h in range(4):
        np.add.at(swr, (s, g, h), rr[:, h] * ww)
        np.add.at(sex, (s, g, h), ee[:, h] * ww)
    with np.errstate(invalid="ignore", divide="ignore"):
        wr = np.where(ne[:, :, None] > 0, swr / np.maximum(ne[:, :, None], 1e-9), 0)
        exm = np.where(ne[:, :, None] > 0, sex / np.maximum(ne[:, :, None], 1e-9), 0)
    return ne, wr, exm

ne_tr, wr_tr, ex_tr = fit(tr)
# 收缩
wr_shr = (ne_tr[:, :, None] * wr_tr + K * glob_wr[None, :, :]) / (ne_tr[:, :, None] + K)
ex_shr = np.where(ne_tr[:, :, None] > 0,
                  (ne_tr[:, :, None] * ex_tr + K * glob_ex[None, :, :]) / (ne_tr[:, :, None] + K),
                  glob_ex[None, :, :])

# 样本外 Brier
def brier(p):
    p = np.clip(p, 0.01, 0.99)
    return float(((p - r[va]) ** 2).mean())

s_va = sic[va]; g_va = g_of[va]
p_base = np.stack([glob_wr[g_va, h] for h in range(4)], axis=1)
p_shr = np.stack([wr_shr[s_va, g_va, h] for h in range(4)], axis=1)
p_raw = np.stack([wr_tr[s_va, g_va, h] for h in range(4)], axis=1)
bb, bs, br = brier(p_base), brier(p_shr), brier(p_raw)
say("Brier 全市场 %.5f | 收缩后 %.5f | 不收缩 %.5f" % (bb, bs, br))

# 按可信度分桶看改善
cr_va = np.stack([ne_tr[s_va, g_va] / (ne_tr[s_va, g_va] + K) for h in range(4)], axis=1)
q = np.quantile(cr_va[:, 0], [0.2, 0.4, 0.6, 0.8])
bins = np.digitize(cr_va[:, 0], q)
rows = []
for qq in range(5):
    m = bins == qq
    if m.sum() < 100:
        continue
    eb = ((np.clip(p_base[m], .01, .99) - r[va][m]) ** 2).mean()
    es = ((np.clip(p_shr[m], .01, .99) - r[va][m]) ** 2).mean()
    rows.append(dict(bucket=qq + 1, n=int(m.sum()), cred=round(float(cr_va[m, 0].mean()), 3),
                     brier_base=round(float(eb), 5), brier_shrunk=round(float(es), 5),
                     delta=round(float(es - eb), 5)))
    say("桶%d 可信%.2f n=%d  Brier %.5f→%.5f  Δ%+.5f" %
        (qq + 1, cr_va[m, 0].mean(), m.sum(), eb, es, es - eb))

passed = bs < bb
say("GATE %s | 收缩后必须优于全市场" % ("PASS" if passed else "FAIL"))

# ---------------- 3. 输出 ----------------
# 实测结论（见 迭代日志 第21轮）：
#   stock×grade 收缩 OOS Brier +0.0010（更差）→ 不用
#   个股整体收缩      OOS Brier -0.0013（更好）→ 用，但幅度极小（±1pp 量级）
#   历史超额不可外推（TR→TE 相关 -0.125）→ 禁止按“历史超额高”选票
full_ne, full_wr, full_ex = fit(np.ones(N, bool))
# 个股整体（跨档）胜率
sw = np.zeros(nstk); swr_s = np.zeros((nstk, 4))
np.add.at(sw, sic, w)
for h in range(4):
    np.add.at(swr_s[:, h], sic, r[:, h] * w)
with np.errstate(invalid="ignore", divide="ignore"):
    wr_s = swr_s / np.maximum(sw[:, None], 1e-9)
p0 = float((r[:, 0] * w).sum() / w.sum())
p_stock = (sw * np.where(sw > 0, wr_s[:, 0], p0) + K * p0) / (sw + K)
dev = (p_stock - p0) * 100

rows_out = {}
for i, code in enumerate(zcodes):
    p = prof.get(code, {})
    rows_out[code] = dict(
        beta=p.get("beta", 1.0), vol=p.get("vol", 0), mdd=p.get("mdd", 0),
        liq=p.get("liq", 0), lq=p.get("lq", 0), lb=p.get("lb", 0), vt=p.get("vt", 0),
        n=int(round(sw[i])), wr=round(float(p_stock[i]) * 100, 1), dev=round(float(dev[i]), 2))

out = dict(schema=3, version=time.strftime("%Y%m%d") + "-prof-hs3",
           beta_basis="hs300:250d", bands=dict(A=1.24, B=0.84, C=0.57),
           kappa=K, cut=cutd, span=[str(int(allD[0])), str(int(allD[-1]))],
           base=round(p0 * 100, 2),
           glob=dict(C=[int(round(x * 100)) for x in glob_wr[0]],
                     B=[int(round(x * 100)) for x in glob_wr[1]],
                     A=[int(round(x * 100)) for x in glob_wr[2]]),
           glob_ex=dict(C=[round(float(x), 2) for x in glob_ex[0]],
                        B=[round(float(x), 2) for x in glob_ex[1]],
                        A=[round(float(x), 2) for x in glob_ex[2]]),
           valid=dict(brier_base=round(bb, 5), brier_shrunk=round(bs, 5), brier_raw=round(br, 5),
                      passed=bool(passed), n=int(va.sum()), buckets=rows),
           stocks=rows_out)
json.dump(out, open(a.out, "w"), ensure_ascii=False, separators=(",", ":"))
say("-> %s  %.0fKB  stocks=%d" % (a.out, os.path.getsize(a.out) / 1024, len(rows_out)))
