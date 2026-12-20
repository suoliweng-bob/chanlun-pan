# -*- coding: utf-8 -*-
"""11:40 每日战法选股（v7.29 起）
口径与 mkt_nfq.py 完全一致：不复权 + 除权连续化、6% zigzag 末4端点3段、结构档 A/B/C、
五项加分（五项全中记3分 heat）、市场档用沪深300 20日。
输出 pick.json：今日战法清单 + 按溢价排序的候选票。
用法：
  python3 pick.py                 # 实时（11:40 定时任务用）
  python3 pick.py --asof 20261127 # 用缓存最后一根K线回放（离线自测）
  python3 pick.py --top 15 --no-live-net
"""
import argparse
import bisect
import json
import os
import sys
import time
import urllib.request

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
# 9.10.28：五项打分卡（同目录 score5.py），只读已有字段，不新增取数
try:
    import score5
except Exception:
    sys.path.insert(0, HERE)
    import score5
try:
    import names as _names          # 8.0.5：本地名称缓存（新浪 403 时兜底）
    NAMES = _names.load()
except Exception:
    _names, NAMES = None, {}
CACHE = os.path.join(HERE, "cache")
PCT = 0.06
LB = ["跌<-2%", "平-2~+2%", "涨>+2%"]

# ---------- 8.16.0 口径参数档：数值从 profile/<口径>.json 读，命令行仍可覆盖 ----------
# 为什么不在代码里硬编码：名额、门槛、ATR 下限这些是「策略偏好」，不是算法。
# 以后要给严格笔单独调名额，改 profile/strict.json 就行，不用碰代码，也不会带歪另一套。
def _bi_argv():
    v = "zigzag"
    for i, x in enumerate(sys.argv):
        if x == "--bi" and i + 1 < len(sys.argv):
            v = sys.argv[i + 1]
        elif x.startswith("--bi="):
            v = x.split("=", 1)[1]
    v = (v or "zigzag").strip().lower()
    return "strict" if v == "strict" else "zigzag"

def _load_profile(bi):
    d = {"top": 8, "act_on": 0.30, "max_ch": 9.5, "min_amt": 0.5, "max_amt": 25.0,
         "min_atr": 3.0, "max_line": 2, "min_amp": 0.0, "pct": 0.06,
         # 8.17.0 结构档/加分项阈值（原本硬编码在 last_state 和五项加分里）
         "st_fail": 3.0, "p_f5": [0, 1], "p_nasp": 1.0, "p_vr": 2.5, "p_ch": [0, 3],
         "vp_ch1": 9.5, "vp_ch2": 6.0, "vp_vr": 3.0}
    p = os.path.join(HERE, "profile", bi + ".json")
    try:
        with open(p, encoding="utf-8") as f:
            d.update({k: v for k, v in json.load(f).items() if not k.startswith("_")})
    except Exception as e:
        say0 = "[ 0.0s] 参数档缺失（%s）→ 用内置默认值，注意两侧参数可能不同步" % e
        try:
            print(say0)
        except Exception:
            pass
    return d

PROF = _load_profile(_bi_argv())

# 8.18.2：结构档/破位/ATR/五项加分改走算法层 engine/score.py。
# 为什么接线：这三段是全系统最容易被改错的地方（一个符号反了整张格子表就反过来），
# 之前只在 score.py 里留了一份纯函数副本、pick.py 仍用内联代码，等于两份判据各走各的。
# 接线后只有一份实现，两套口径靠 SCORE（ZzScore / StScore）+ PROF 分。
from engine.score import atr20 as _atr20, bonus_parts as _bonus_parts, compress as _compress, \
    fail_dist as _fail_dist, make_score as _make_score, stop_line as _stop_line, zhongshu as _zhongshu

SCORE = _make_score(dict(PROF, caliber=_bi_argv()))

a = argparse.ArgumentParser()
a.add_argument("--asof", type=int, default=0)
a.add_argument("--top", type=int, default=PROF["top"])
a.add_argument("--max-ch", type=float, default=PROF["max_ch"], help="涨停/接近涨停不入首选")
a.add_argument("--min-amt", type=float, default=PROF["min_amt"], help="20日均成交额下限（亿元）")
a.add_argument("--max-amt", type=float, default=PROF["max_amt"], help="20日均成交额上限（亿元，0=不设）")
a.add_argument("--min-atr", type=float, default=PROF["min_atr"], help="ATR 占价格百分比下限（0=不设）")
a.add_argument("--max-line", type=int, default=PROF["max_line"], help="同产业线最多几只")
a.add_argument("--no-ev", dest="ev", action="store_false", help="关闭公告硬事件过滤（默认开）")
a.set_defaults(ev=True)
a.add_argument("--act-on", type=float, default=PROF["act_on"], help="可做线（净期望 %%）")
a.add_argument("--min-amp", type=float, default=PROF["min_amp"])
a.add_argument("--out", default=os.path.join(HERE, "pick.json"))
a.add_argument("--no-tactic", action="store_true", help="不自动重算战法库")
a.add_argument("--win-pool", dest="win_pool", action="store_true",
               help="(兼容保留) 判定表用本口径候选池样本；8.13.1 起这就是默认")
a.add_argument("--win-full", dest="win_full", action="store_true",
               help="强制回退全市场表 winrate.json（研究/对比用，不建议线上用）")
a.add_argument("--dump-cand", dest="dump_cand", action="store_true",
               help="把当日全部候选的口径无关明细（结构档/加分档/涨幅/量比）追加到 _cand_<bi>.jsonl，供按口径重算格子表")
a.add_argument("--batch", default="", help="档位时点标签，如 09:31 / 11:32 / 14:45 / 15:05（留空自动推断）")
a.add_argument("--dip-amt", type=float, default=2.0, help="超跌事件：20日均成交额下限（亿元）")
a.add_argument("--dip-top", type=int, default=3, help="超跌事件：每日最多几只（实测 190 天只有 62 天有票）")
a.add_argument("--hist", default=None, help="名单存档路径（回放时指到临时文件，避免污染当日存档）；不给则按口径自动选：zigzag→pick_hist.jsonl，strict→pick_hist_strict.jsonl")
a.add_argument("--nas", type=float, default=None, help="覆盖隔夜纳指（回放必须给，否则会用最新一根，属前视）")
a.add_argument("--bi", default="", choices=["", "zigzag", "strict"],
               help="切笔口径：zigzag=6%%阈值(线上默认) / strict=标准缠论笔(含包含处理+分型+间隔)")
a = a.parse_args()
# 8.31.0：_BIE 原本定义在 130 行之后，但 110 行的 TACJ 已经要用它 → 直接 NameError。
# 挪到 parse_args 之后，后面那处保留（幂等赋值，不重复依赖）。
_BIE = ((a.bi or os.environ.get("CHAN_BI") or "zigzag")).strip().lower()

t0 = time.time()


def say(m):
    print("[%5.1fs] %s" % (time.time() - t0, m), flush=True)


# ---------- 战法表（8.19.3：按口径分家，严格笔不许挂 6% 阈值那张表的名字） ----------
TACJ = os.path.join(HERE, "tactics_strict.json" if _BIE == "strict" else "tactics.json")
SAMP = os.path.join(HERE, "nfq_samples_strict.npz" if _BIE == "strict" else "nfq_samples.npz")
if (not a.no_tactic) and os.path.exists(SAMP) and os.path.exists(TACJ) \
        and os.path.getmtime(TACJ) < os.path.getmtime(SAMP):
    import subprocess
    say("样本库比战法表新 → 先自动重算战法库（算法自升级）")
    # 8.43.1：两套口径统一由 gen_tac_bi.py 生成（它吸收原 tactic.py 的容量线 200 与格均表）。
    # 原来 zigzag 走 tactic.py、strict 走 gen_tac_bi.py，两份脚本各自漂移过
    # （1200 vs 200、有无 grid），严格笔因此长期没有格均、证据线无法生效。
    _gen = "gen_tac_bi.py"
    _args = [sys.executable, "-u", os.path.join(HERE, _gen)]
    if _BIE == "strict":
        _args.append("strict")
    subprocess.run(_args, cwd=HERE, check=False)
tac = json.load(open(TACJ, encoding="utf-8"))
VER = tac["ver"]
BUY = tac.get("buy", "open")
say("tactics %s pass_n %d 买入口径 %s 训练/验证分界 %s（样本 %s）" % (VER, tac["pass_n"], BUY, tac.get("half"), tac.get("samp")))

# ---------- 时效门：战法表是两年等权，加分档的边际在衰减，决策再看一眼近 250 个交易日 ----------
# 依据：创业板 69 万样本四分位切分，加分2 的 T+4 净期望 +1.83/+0.46/+0.33/−0.68，只剩加分3 四段全正。
# 规则：战法净期望达线，但该加分档近 250 日同窗口期望 ≤ 0 → 降为观察（写 recent=0），不改战法表本身。
# 8.13.1（人工确认后切换）：判定表默认用「本口径自己候选池」算出来的那张表——
# 严格笔 → winrate_strict.json，6% 阈值 → winrate_zigzag_pool.json。
# 理由：判定和出票必须同源，拿别的池子的先验判自己的票就是半隔离。
# 代价：两套的池子表近 250 日都几乎没有正期望格，等于承认「近期没多少可下手」，
# 名单会长期大量落在观察档，属预期行为，不是 bug。
# 一键回退：--win-full（强制读全市场 winrate.json）。
_BIE = ((a.bi or os.environ.get("CHAN_BI") or "zigzag")).strip().lower()
WINJ = os.path.join(HERE, "winrate.json")
# 8.19.3：严格笔必须读「判定表同一份来源」——gen_wr_bi.py 优先用 winrate2_strict.json
# （_cand2 未压缩档、当前 st_b_fail 参数档），名单再读 winrate_strict.json 会出现
# B/C 档 331329 行档位不同、同一只票「名单说 +0.48%、详情页说 +0.20%」。两处必须同源。
if _BIE == "strict":
    _pool = os.path.join(HERE, "winrate2_strict.json")
else:
    # 8.31.0：和详情页判定表同读 winrate2_zigzag.json。原来的 winrate_zigzag_pool.json 已经停在旧版
    # （没有 ALPHA/MED/PCOST），名单读它、详情页读 winrate2 → 同一只票两处口径不同源。
    _pool = os.path.join(HERE, "winrate2_zigzag.json")
if getattr(a, "win_full", False):
    say("判定表：全市场版 winrate.json（--win-full 强制回退）")
elif os.path.exists(_pool):
    WINJ = _pool
    say("判定表：%s 口径自算池子版 %s" % (_BIE, os.path.basename(_pool)))
else:
    say("池子表缺失（先跑 gen_winrate_bi.py %s）→ 回退全市场表 winrate.json，注意口径不同源" % _BIE)
RECENT = {}
try:
    _wj = json.load(open(WINJ, encoding="utf-8"))
    for _b, _row in (_wj.get("byb") or {}).items():
        _r = _row.get("r250")
        if _r:
            RECENT[int(_b)] = _r.get("exp") or []
    say("时效门 近250日 加分档 T+4 期望 " + " ".join("%d:%+.2f%%" % (k, v[3]) for k, v in sorted(RECENT.items())))
except Exception as _e:
    say("时效门跳过（%s）" % _e)

# ---------- 统一判定表（v9.0.0）：结构档×加分档 格子，近 250 日优先 ----------
CELL = {}
try:
    for _k, _v in (_wj.get("cells") or {}).items():
        CELL[_k] = {"n": _v.get("n"), "exp": _v.get("exp") or [], "wr": _v.get("wr") or [],
                    "r250": _v.get("r250") or {},
                    "win": _v.get("win") or {},
                    "alp": _v.get("alp") or [], "alpse": _v.get("alpse") or [],
                    "med": _v.get("med") or [], "cv10": _v.get("cv10") or [],
                    "pc": _v.get("pc") or [], "lo": _v.get("lo") or [], "hi": _v.get("hi") or []}
    say("格子表 %d 格 " % len(CELL) + " ".join("%s:%+.2f" % (k, (v["r250"].get("exp") or v["exp"])[-1])
          for k, v in sorted(CELL.items()) if v["exp"]))
except Exception as _e2:
    CELL = {}
    say("格子表缺失（%s）→ 回退战法表口径" % _e2)

# ---------- 9.10.28：收缩先验（各结构档内所有格的 T+4 净期望，按样本量加权） ----------
# 用它的理由：格期望是 250 日点估计，n≈8000 时标准误约 0.05pp，
# A|2 的 -0.06 与 A|0 的 -0.25 在置信区间上未必分得开。向同档均值收缩后，
# 小样本格（B|4 n=49、C|4 n=976）被拉回，大样本格（A|2 n=17525）几乎不动。
PRIOR = {}
try:
    for _g in ("A", "B", "C"):
        _num = _den = 0.0
        for _k, _v in CELL.items():
            if not _k.startswith(_g + "|"):
                continue
            _r = _v.get("r250") or {}
            _ex = _r.get("exp") or _v.get("exp") or []
            _nn = _r.get("n") or _v.get("n") or 0
            if len(_ex) < 4 or not _nn:
                continue
            _num += float(_ex[3]) * float(_nn)
            _den += float(_nn)
        if _den > 0:
            PRIOR[_g] = _num / _den
    say("收缩先验(T+4) " + " ".join("%s:%+.3f" % (k, v) for k, v in sorted(PRIOR.items())))
except Exception as _e3:
    PRIOR = {}
    say("收缩先验跳过（%s）" % _e3)

# ---------- 8.32.0：分桶实测超额表（量比5档×涨幅5档），做次级排序键 ----------
# 格 alpha 只有 15 个离散值，同格内必然同分；分桶 alpha 提供同格内的可观察差异。
BUCKET = {}
_bfile = os.path.join(HERE, "bucket_alpha.json" if _BIE == "zigzag" else "bucket_alpha_strict.json")
try:
    _bt = json.load(open(_bfile, encoding="utf-8"))
    BUCKET = dict(alp=_bt.get("alp"), med=_bt.get("med"), bh=_bt.get("bh"),
                  vr_edges=_bt["meta"]["vr_edges"], ch_edges=_bt["meta"]["ch_edges"],
                  vr_labels=_bt["meta"]["vr_labels"], ch_labels=_bt["meta"]["ch_labels"])
    say("分桶表 %s（%d 桶，BH 显著 %d 正 %d）" % (
        os.path.basename(_bfile), len(_bt["alp"]) * len(_bt["alp"][0]),
        _bt["meta"]["bh"]["sig"], _bt["meta"]["bh"]["pos"]))
except Exception as _e3:
    say("分桶表缺失（%s）→ 次级排序跳过" % _e3)

# ---------- 8.32.0 弱市判定（市场宽度<40%；8.45.1 起只扣分+收缩配额，不再清空名单） ----------
REGIME = {}
try:
    REGIME = json.load(open(os.path.join(HERE, "regime.json"), encoding="utf-8"))
    say("市场宽度：%.1f%% 阈值 %d%% → %s" % (
        float(REGIME.get("breadth", 0)) * 100,
        int(float(REGIME.get("threshold", 0.4)) * 100),
        "弱市（扣 2 分 + 收缩配额）" if REGIME.get("weak") else "正常"))
except Exception as _e4:
    say("宽度表缺失（%s）→ 不扣分" % _e4)


# ---------- 基础表 ----------
board = json.load(open(os.path.join(CACHE, "board.json"), encoding="utf-8"))

# flow 也是每天解析 5188 个小 JSON（实测 10 秒以上）。mkflow.py 打成矩阵后只读切片。
# 矩阵里缺数=0，与原 fl.get(date, 0) 完全同义。
_FM = os.path.join(HERE, "_flow_mm.npy")
_FMM = os.path.join(HERE, "_flow_mm.json")
_FA = None
_FI = None
_FDI = None
try:
    if os.path.exists(_FM) and os.path.exists(_FMM) and \
            os.path.getmtime(_FM) >= os.path.getmtime(os.path.join(CACHE, "flow")):
        _FA = np.load(_FM, mmap_mode="r")
        _fm = json.load(open(_FMM, encoding="utf-8"))
        _FI = {c: i for i, c in enumerate(_fm["codes"])}
        _FDI = {dt: j for j, dt in enumerate(_fm["dates"])}
except Exception:
    _FA = None

FLOW = {}
if _FA is None:
    fdir = os.path.join(CACHE, "flow")
    for fn in os.listdir(fdir):
        try:
            FLOW[fn[:-5]] = json.load(open(os.path.join(fdir, fn)))
        except Exception:
            pass
say("board %d flow %d%s" % (len(board), len(FLOW) if _FA is None else _FA.shape[0],
                            "" if _FA is None else "（矩阵命中）"))


def flow5(code, d, n):
    """近 5 个交易日主力净额合计，单位亿；缺数按 0（与原口径一致）。"""
    if _FA is not None:
        i = _FI.get(code)
        if i is None:
            return 0.0
        ssum = 0.0
        for x in d[max(0, n - 5):n]:
            j = _FDI.get(str(int(x)))
            if j is not None:
                ssum += float(_FA[i, j])
        return ssum / 1e8
    fl = FLOW.get(code, {})
    return sum(fl.get(str(int(x)), 0) for x in d[max(0, n - 5):n]) / 1e8

# ---------- 沪深300 20日 → 市场档 ----------
hs = json.load(open(os.path.join(CACHE, "hs300.json"), encoding="utf-8"))
hc = [float(r["close"]) for r in hs]
hd = [str(r["day"]).replace("-", "") for r in hs]

# 回放（--asof）：沪深300 也只用当日及之前，否则市场档会看未来
if a.asof:
    _pf = [i for i, x in enumerate(hd) if int(x) <= a.asof]
    if _pf:
        hc = hc[: _pf[-1] + 1]
        hd = hd[: _pf[-1] + 1]


def mkt_bucket(closes, dates, today_row=None):
    c = list(closes)
    d = list(dates)
    if today_row and int(d[-1]) < today_row[0]:
        c.append(today_row[1])
        d.append(str(today_row[0]))
    m20 = (c[-1] / c[-21] - 1) * 100
    mi = 0 if m20 < -2 else (1 if m20 <= 2 else 2)
    return mi, round(m20, 2), d[-1]


# ---------- 实时快照 ----------
def sina_batch(codes):
    out = {}
    hdr = {"User-Agent": "Mozilla/5.0", "Referer": "https://finance.sina.com.cn"}
    for i in range(0, len(codes), 300):
        part = codes[i:i + 300]
        q = ",".join(("sh" if c[0] in "569" else "sz") + c for c in part)
        u = "https://hq.sinajs.cn/list=" + q
        t = None
        for att in range(3):
            try:
                t = urllib.request.urlopen(urllib.request.Request(u, headers=hdr), timeout=25) \
                    .read().decode("gbk", "ignore")
                break
            except Exception as e:
                say("sina fail(%d/3) %s" % (att + 1, e))
                time.sleep(1.5)
        if t is None:
            # 8.46.15：新浪对这台机器时通时 403（同一 URL 50 只 200、100 只 403、300 只 200），
            # 不是长度问题也不是头部问题，纯粹风控抽风。一批取不到就整批换腾讯补，否则覆盖率掉到 0。
            out.update(tx_batch(part))
            continue
        for line in t.split(";"):
            if "hq_str_" not in line:
                continue
            key = line.split("hq_str_")[1].split("=")[0]
            body = line.split('"')
            if len(body) < 3 or not body[1]:
                continue
            f = body[1].split(",")
            if len(f) < 33:
                continue
            try:
                out[key[2:]] = dict(name=f[0], o=float(f[1]), pc=float(f[2]), p=float(f[3]),
                                    hi=float(f[4]), lo=float(f[5]), vol=float(f[8]),
                                    amt=float(f[9]), d=f[30], tm=f[31])
            except Exception:
                pass
        time.sleep(0.3)
    return out


def tx_batch(codes):
    """腾讯快照兜底（8.46.15）。字段位置与新浪不同，只取我们真正用的十个：
       名称/开/昨收/现价/高/低/量/额/日期/时间。腾讯量是「手」、新浪是「股」，统一乘 100；
       腾讯额是「万元」，乘 1e4 还原成元。"""
    out = {}
    for i in range(0, len(codes), 60):
        part = codes[i:i + 60]
        q = ",".join(("sh" if c[0] in "569" else "sz") + c for c in part)
        u = "https://qt.gtimg.cn/q=" + q
        t = None
        for att in range(2):
            try:
                t = urllib.request.urlopen(urllib.request.Request(
                    u, headers={"User-Agent": "Mozilla/5.0"}), timeout=20).read().decode("gbk", "ignore")
                break
            except Exception as e:
                say("tx fail(%d/2) %s" % (att + 1, e))
                time.sleep(1.0)
        if t is None:
            continue
        for line in t.split(";"):
            if '"' not in line:
                continue
            body = line.split('"')
            if len(body) < 3 or not body[1]:
                continue
            f = body[1].split("~")
            if len(f) < 38:
                continue
            try:
                tm = f[30]
                out[f[2]] = dict(
                    name=f[1], o=float(f[5]), pc=float(f[4]), p=float(f[3]),
                    hi=float(f[33]), lo=float(f[34]),
                    vol=float(f[6]) * 100, amt=float(f[37]) * 1e4,
                    d=("%s-%s-%s" % (tm[0:4], tm[4:6], tm[6:8])) if len(tm) >= 8 else "",
                    tm=("%s:%s:%s" % (tm[8:10], tm[10:12], tm[12:14])) if len(tm) >= 14 else "15:00:00")
            except Exception:
                pass
        time.sleep(0.2)
    return out


def hs300_live():
    hdr = {"User-Agent": "Mozilla/5.0", "Referer": "https://finance.sina.com.cn"}
    u = "https://hq.sinajs.cn/list=sh000300"
    for att in range(4):
        try:
            t = urllib.request.urlopen(urllib.request.Request(u, headers=hdr), timeout=20) \
                .read().decode("gbk", "ignore")
            f = t.split('"')[1].split(",")
            return int(f[30].replace("-", "")), float(f[3])
        except Exception as e:
            say("指数快照失败(%d/4) %s" % (att + 1, e))
            time.sleep(2.0 * (att + 1))
    return 0, 0.0


# ---------- 逐票 ----------
files = sorted(os.listdir(os.path.join(CACHE, "bars_nfq")))

# 8.12.1 回放加速：5223 个 JSON 每天解析一次约 18 秒，561 天 × 2 套要 5 小时以上。
# mkbars.py 把全部 K 线打成 memmap（tools/_bars_mm.npy，330MB），读时只切片、不解析、
# 不常驻内存（纯 pickle 缓存整个 list 实测在 4GB 机器上 OOM）。索引缺失或比数据源旧时
# 自动退回 JSON 路径，两条路的计算结果完全一致。
_MM = os.path.join(HERE, "_bars_mm.npy")
_MMM = os.path.join(HERE, "_bars_mm.json")
_MMA = None
_MMI = None
_MMO = None
try:
    if os.path.exists(_MM) and os.path.exists(_MMM) and \
            os.path.getmtime(_MM) >= os.path.getmtime(os.path.join(CACHE, "bars_nfq")):
        _MMA = np.load(_MM, mmap_mode="r")
        _meta = json.load(open(_MMM, encoding="utf-8"))
        _MMO = _meta["offsets"]
        _MMI = {c: i for i, c in enumerate(_meta["codes"])}
except Exception:
    _MMA = None
say("bars %d%s" % (len(files), "（mmap 命中）" if _MMA is not None else "（JSON 解析）"))

ROWS = []
for fp in files:
    code = fp[:-5]
    if code.startswith(("4", "8", "9")) or code[:2] in ("43", "83", "87", "92"):
        continue  # 剔北交所/老三板
    if code.startswith(("688", "689")):
        continue  # 科创板暂不参与（与手机端 GapTac.ALLOW_STAR=false 一致，用户 2026-11-28 拍板）
    if _MMA is not None:
        _i = _MMI.get(code)
        if _i is None:
            continue
        blk = _MMA[_MMO[_i]:_MMO[_i + 1]]
        if blk.shape[0] < 1:
            continue
        d = blk[:, 0].astype(np.int64)
        if a.asof:
            _k = int(np.searchsorted(d, a.asof, side="right"))
            d = d[:_k]
            blk = blk[:_k]
        if len(d) < 120:
            continue
        arr = np.ascontiguousarray(blk[:, 1:6])
    else:
        try:
            rows = json.load(open(os.path.join(CACHE, "bars_nfq", fp)))
        except Exception:
            continue
        rows.sort(key=lambda r: r[0])
        if a.asof:
            rows = [r for r in rows if int(r[0]) <= a.asof]   # 回放：只用当日及之前的K线，不许看未来
        if len(rows) < 120:
            continue
        arr = np.array([[float(x) for x in r[1:6]] for r in rows], dtype=np.float64)
        d = np.array([int(r[0]) for r in rows], dtype=np.int64)
    c = arr[:, 3]
    chg = np.zeros(len(c))
    prev = np.where(c[:-1] > 0, c[:-1], 1.0)
    chg[1:] = np.where(c[1:] > 0, (c[1:] / prev - 1) * 100, 0)
    ex = np.abs(chg) > 21
    ch2 = chg.copy()
    ch2[ex] = 0.0
    adj = 100.0 * np.cumprod(1 + ch2 / 100.0)
    sc = adj / np.where(c > 0, c, 1)
    ROWS.append((code, d, arr[:, :4] * sc[:, None], arr[:, 4], ch2, arr[:, 3], float(sc[-1])))
say("loaded %d" % len(ROWS))

snap = {}
today_int = 0
hsrow = None
if a.asof:
    today_int = a.asof
else:
    snap = sina_batch([r[0] for r in ROWS])
    hsrow = hs300_live()
    today_int = hsrow[0]
    if not hsrow[1]:
        hsrow = None  # 指数取不到 → 用缓存末根（记为昨收档）
    say("snapshot %d 只 今日 %d" % (len(snap), today_int))

# 8.46.15：yyyyMMdd 是十进制数，不能直接减 6——20261201-6=20261195，比 11 月任何一天都大，
# 于是 12 月第一个交易日起「长期停牌」闸门会把全市场判成停牌、候选恒为 0。改成真日期减 6 天。
import datetime as _dtm
try:
    _t0 = _dtm.date(today_int // 10000, today_int // 100 % 100, today_int % 100)
    _t6 = _t0 - _dtm.timedelta(days=6)
    CUT6 = _t6.year * 10000 + _t6.month * 100 + _t6.day
except Exception:
    CUT6 = 0   # 日期取不到就别拦，宁可放过也不整市场清零

mi, m20, mday = mkt_bucket(hc, hd, hsrow)
if hsrow is None and not a.asof:
    today_int = int(mday)
if mday != str(today_int):
    say("警告：沪深300 日线 %s 与快照日期 %d 不一致" % (mday, today_int))
say("市场档 %s (m20 %.2f%%)" % (LB[mi], m20))

# 隔夜纳指（回放时由 --nas 指定当晚实际涨跌，不能用最新一根）
NASP = 0.0
try:
  if a.nas is not None:
    NASP = float(a.nas)
    raise StopIteration

    import importlib.util
    spec = importlib.util.spec_from_file_location("mn", os.path.join(HERE, "mkt_nfq.py"))
    # 直接照抄取数，避免执行整脚本
    u = ("https://web.ifzq.gtimg.cn/appstock/app/usfqkline/get?_var=kline_dayqfq"
         "&param=usIXIC,day,,,60,qfq")
    t = urllib.request.urlopen(urllib.request.Request(u, headers={"User-Agent": "Mozilla/5.0"}),
                               timeout=20).read().decode("utf-8", "ignore")
    j = json.loads(t[t.index("{"):])
    dd = j["data"]["usIXIC"]
    arr = dd.get("qfqday") or dd.get("day") or []
    last, prev = float(arr[-1][2]), float(arr[-2][2])
    NASP = (last / prev - 1) * 100
except StopIteration:
    pass
except Exception as e:
    say("纳指取数失败 %s（该项记 0 分，偏保守）" % e)
say("隔夜纳指 %.2f%%" % NASP)

# 今日战法总表（当前市场档下过门的战法）
# 今日战法总表（当前市场档下过门的战法）
TODAY = [r for r in tac["passed"] if r["mkt"] == mi]
TODAY.sort(key=lambda r: -r["perday"])

# ==== 8.9.56：日线笔口径 ====
# zigzag：价格穿过固定阈值就记转折点（旧口径，含进行中的端点）
# strict ：包含关系合并 → 顶底分型 → 顶底交替 + 最小间隔（严格笔）
# 环境变量 CHAN_BI 切换，**缺省 zigzag（线上口径不变）**；要用严格笔显式设 CHAN_BI=strict 回放对比
BI = ((a.bi or os.environ.get("CHAN_BI") or "zigzag")).strip().lower()
BI_NEED = 4   # 新笔：两个分型之间至少隔 4 根合并后的 K


def bi_strict(h, l, need=BI_NEED):
    """严格笔。返回 [[原始下标, 价格, 1=顶/-1=底]]，最后一点是当前极值（尚未被反向确认）。"""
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


def last_state(cl, n, zs, ei, ep, et, lows):
    """用最后 4 个笔点（3 已确认 + 1 进行中）算中枢与 t1。两种口径共用同一段逻辑。

    8.18.2：实现搬到 engine/score.py（zhongshu / fail_dist / structure_grade），这里只做参数适配。
    口径差异不再写两份 if：st_fail / st_b_fail 由 SCORE 从 PROF 取（strict 的 st_b_fail=10 也在这里生效）。
    """
    z = _zhongshu(list(zs[-3:]) + [(ei, ep, et)])
    if z is None:
        return None
    zg, zd = z
    price = float(cl[n - 1])
    faild, _fail = _fail_dist(price, lows, et, ep)
    if faild is None:
        return None
    ma5 = float(np.mean(cl[n - 5:n]))
    t1 = SCORE.struct_grade(dict(price=price, ma5=ma5, faild=faild, dirup=(zs[-1][2] == "L")), {})
    if t1 is None:
        return None
    return t1, faild, zg, zd


CAND = []
for code, d, pr, vol, chg, rawc, SCL in ROWS:
    o, h, l, cl = pr[:, 0], pr[:, 1], pr[:, 2], pr[:, 3]
    n = len(cl)
    s = None
    if snap:
        s = snap.get(code)
        if not s or s["p"] <= 0:
            continue
        if int(str(s["d"]).replace("-", "")) != today_int:
            continue
        # 追加今日（盘中）一根：以今日涨跌幅对齐连续化价格
        if CUT6 and int(d[-1]) < CUT6:
            continue  # 长期停牌，价格是旧值，不进名单
        if int(d[-1]) < today_int:
            base = cl[-1]
            k = 1 + s["p"] / s["pc"] - 1 if s["pc"] > 0 else 1.0
            o = np.append(o, s["o"] * (cl[-1] / s["pc"]) if s["pc"] > 0 else s["o"])
            hh = s["hi"] * (cl[-1] / s["pc"]) if s["pc"] > 0 else s["hi"]
            ll = s["lo"] * (cl[-1] / s["pc"]) if s["pc"] > 0 else s["lo"]
            pp = s["p"] * (cl[-1] / s["pc"]) if s["pc"] > 0 else s["p"]
            h = np.append(h, hh)
            l = np.append(l, ll)
            cl = np.append(cl, pp)
            d = np.append(d, today_int)
            vol = np.append(vol, s["vol"])
            n = len(cl)
        ch = (s["p"] / s["pc"] - 1) * 100 if s["pc"] > 0 else 0.0
        vr_fix = None
    else:
        if int(d[-1]) != today_int:
            continue
        ch = float(chg[-1])
        vr_fix = 1.0
    # 8.9.56：先切笔（两种口径），再用同一段逻辑算最后一天的中枢与 t1
    ZG = None; ZD = None   # v7.53：每只票重置，避免跳到上一只票的陈旧中枢
    zs, lows, trend = [], [], 0
    ei, ep, et = 0, float(h[0]), "H"
    t1 = -1
    if BI == "strict":
        _pts = bi_strict(h, l, BI_NEED)
        if len(_pts) < 5:
            continue
        zs = [(int(x[0]), float(x[1]), "H" if x[2] > 0 else "L") for x in _pts[:-1]]
        ei, ep, et = int(_pts[-1][0]), float(_pts[-1][1]), ("H" if _pts[-1][2] > 0 else "L")
        trend = 1 if et == "H" else -1
        lows = sorted([x[1] for x in _pts[:-1] if x[2] < 0])
    else:
        for i in range(1, n):
            hi, lo = float(h[i]), float(l[i])
            if trend >= 0:
                if hi > ep:
                    ei, ep, et = i, hi, "H"
                elif lo < ep * (1 - PCT):
                    zs.append((ei, ep, et))
                    if et == "L":
                        bisect.insort(lows, ep)
                    trend, ei, ep, et = -1, i, lo, "L"
            if trend <= 0:
                if lo < ep:
                    ei, ep, et = i, lo, "L"
                elif hi > ep * (1 + PCT):
                    zs.append((ei, ep, et))
                    if et == "L":
                        bisect.insort(lows, ep)
                    trend, ei, ep, et = 1, i, hi, "H"
    if n < 71 or len(zs) < 3:
        continue
    _st = last_state(cl, n, zs, ei, ep, et, lows)
    if _st is None:
        continue
    t1, FAIL, ZG, ZD = _st
    if t1 < 0:
        continue
    if ZG is None or ZD is None:
        continue  # v7.53：最后一根没算出中枢 → 判不了破位/距加位，不进池
    # v7.53 止损口径（用户 2026-11-28 拍板，依据 23 万入场样本实测）：
    # 收盘确认 + 日线 ZD − 0.3×ATR20；盘中插针不动（盘中破止损的假摔率 67%，收盘确认后为 0）
    ATR20 = _atr20(h, l, cl, n)
    ZD_RAW = ZD / SCL if SCL else ZD
    ZG_RAW = ZG / SCL if SCL else ZG
    ATR_RAW = ATR20 / SCL if SCL else ATR20
    STOPV = _stop_line(ZD_RAW, ATR_RAW)
    # 五项加分
    f5 = flow5(code, d, n)
    v5 = float(np.mean(vol[max(0, n - 6):n - 1])) if n >= 6 else 0.0
    if vr_fix is None:
        tm = s["tm"] if s else "15:00:00"
        mins = 240.0 if tm >= "15:00" else (120.0 if tm >= "11:30" else 60.0)
        vr = (float(vol[-1]) / mins) / (v5 / 240.0) if v5 > 0 else 0.0
    else:
        vr = float(vol[-1]) / v5 if v5 > 0 else 0.0
    _ps, _braw0 = _bonus_parts(f5, NASP, vr, ch, 0.0, PROF)   # p5 板块翻红要等横截面，先占 0；返回 (p1..p5, braw)
    p1, p2, p3, p4 = _ps[0], _ps[1], _ps[2], _ps[3]
    ind = 0.0
    b = -1
    m5 = (float(cl[-1]) / float(cl[-6]) - 1) * 100 if n >= 6 and cl[-6] > 0 else 0.0
    if ch > 7 or m5 > 10:
        flag, adj = 1, -0.30
    elif ch < -7 or m5 < -10:
        flag, adj = -1, 0.20
    else:
        flag, adj = 0, 0.0
    amt20 = float(np.mean(vol[-20:] * rawc[-20:])) / 1e8 if n >= 20 else 0.0
    PX = float(s["p"]) if s else float(rawc[-1])
    # 超跌反转（8.4.0）：跌停价、20日高点回撤、前一日涨跌
    _prev = float(cl[-2]) if n >= 2 and cl[-2] > 0 else 0.0
    _lim = 20.0 if str(code)[:3] in ("300", "301", "688", "689") else (30.0 if str(code)[0] in ("8", "4") else 10.0)
    # 跌停判定必须用「未复权」价：复权价和交易所跌停价不是同一把尺子
    _prexp = float(s["pc"]) if (s and s.get("pc")) else (float(rawc[-2]) if len(rawc) >= 2 else 0.0)
    _lasexp = float(s["p"]) if s else float(rawc[-1])
    _limp = round(_prexp * (1 - _lim / 100.0), 2) if _prexp > 0 else 0.0
    _sealed = bool(_prexp > 0 and _lasexp <= _limp + 0.005)
    _hh20 = float(np.max(h[-20:])) if n >= 20 else 0.0
    _dd = round((float(cl[-1]) / _hh20 - 1) * 100, 1) if _hh20 > 0 else 0.0
    _pch = round((float(cl[-2]) / float(cl[-3]) - 1) * 100, 2) if n >= 3 and cl[-3] > 0 else 0.0
    CAND.append(dict(code=code, name=(s["name"] if (s and s.get("name")) else NAMES.get(code, code)), price=round(PX, 3),
                     ch=round(ch, 2), t1=t1, f5=round(f5, 3), vr=round(vr, 2),
                     p=[p1, p2, p3, p4, 0], nd=n, faild=round(FAIL, 2),
                     m5=round(m5, 2), flag=flag, adj=adj, amt=round(amt20, 2),
                     zg=round(ZG_RAW, 3), zd=round(ZD_RAW, 3),
                     atr=round(ATR_RAW, 3), stop=round(STOPV, 3),
                     prev=round(_prexp, 3), limp=_limp, sealed=_sealed, dd=_dd, pch=_pch,
                     lim=_lim))

# 板块翻红（用当日横截面自算，剔自身）
bid = {}
for c in CAND:
    bid[c["code"]] = board.get(c["code"]) or ""
agg = {}
for c in CAND:
    k = bid[c["code"]]
    s0 = agg.setdefault(k, [0.0, 0])
    s0[0] += c["ch"]
    s0[1] += 1
for c in CAND:
    k = bid[c["code"]]
    s0, ct = agg[k]
    other = ((s0 - c["ch"]) / (ct - 1)) if ct > 1 else 0.0
    c["ind"] = round(other, 2)
    c["bname"] = k if k else "未分类"
    c["p"][4] = 1 if other > 0 else 0
    braw = sum(c["p"])
    c["braw"] = braw
    c["b"] = _compress(braw)   # 五项全中按 3 记（v7.20 锁定），只在 compress() 一处做
cov = len(CAND) / max(1, len(ROWS))
say("候选 %d 只（快照覆盖 %.0f%%）" % (len(CAND), cov * 100))

# 8.12.1：候选明细落盘。为什么要：格子表（结构档×加分档→净期望）必须用「全部候选」统计，
# 只用入选的 12 只是被旧表筛过的样本，有选择偏差。落盘内容与口径无关的字段，收益由
# gen_winrate_bi.py 事后从 bars 算。默认关闭，只在回放时用 --dump-cand 打开。
if getattr(a, "dump_cand", False):
    _cf = os.path.join(HERE, "_cand2_%s.jsonl" % BI)
    _tday = int(a.asof) if a.asof else int(today_int)
    with open(_cf, "a", encoding="utf-8") as _f:
        for _c in CAND:
            # 8.17.0：第 4 列改写「未压缩的 5 项分 braw(0~5)」。原来写压缩后的 b，
            # braw=5 和 braw=3 都被记成 3，格子表建出来是同名不同物，两套都判不准。
            _f.write("%d\t%s\t%d\t%d\t%.2f\t%.2f\n"
                     % (_tday, _c["code"], int(_c["t1"]), int(_c.get("braw", _c["b"])),
                        float(_c["ch"]), float(_c.get("vr") or 0)))
    say("候选明细 → %s（%d 只）" % (os.path.basename(_cf), len(CAND)))

# 8.1.1：名称缓存按天自动刷新——不再依赖「新浪有没有 403」，也不再需要额外定时任务。
# 只在缓存超过 20 小时或为空时补，且只补 CAND 里缺的那些（约 3600 只 / 46 批，约 60-90 秒）。
if _names is not None:
    try:
        _stale = True
        if NAMES:
            _old = (time.time() - os.path.getmtime(_names.FP)) > 20 * 3600
            _thin = len(NAMES) < 0.8 * len(CAND)      # 缓存覆盖率不足 80% 也算过期
            _stale = _old or _thin
        if _stale:
            _codes = [c["code"] for c in CAND if c["code"] not in NAMES]
            _got = _names.refresh(_codes)
            NAMES.update(_got)
            say("名称缓存刷新：新增 %d 只（缓存共 %d 只）" % (len(_got), len(NAMES)))
        else:
            say("名称缓存当日有效（%d 只），跳过刷新" % len(NAMES))
    except Exception as e:
        say("名称缓存刷新失败（继续跑，用旧名字）%s" % e)
if snap and cov < 0.6:
    say("快照覆盖不足 60%，本次不出名单（不覆盖 pick.json）")
    sys.exit(2)

# ---------- 战法匹配 ----------
def gaps():
    gs = set()
    for r in tac["passed"]:
        gs.add((r["blo"], r["bhi"]))
    return gs


GAPS = gaps()


def match(bv, oo_cap=None, hold=0):
    """给加分档找战法：先精确档，再最窄档，最后按日均溢价。

    8.19.3：hold 必须一起匹配——名单的主窗口由格子表 argmax 定，战法名却来自另一张表，
    历史上出现过「战法名写持T+2、实际 hold=1」的名数不同源；同窗口没有过门战法就返回 None，
    页面宁可显示「格子表」，也不许挂一条没对上窗口的战法名。
    """
    cand = [r for r in tac["passed"] if r["mkt"] == mi and r["blo"] <= bv <= r["bhi"]]
    if hold:
        cand = [r for r in cand if r["hold"] == hold]
    if not cand:
        return None
    exact = [r for r in cand if r["blo"] == r["bhi"] == bv]
    pool = exact or sorted(cand, key=lambda r: (r["bhi"] - r["blo"], -r["perday"]))[:4]
    best = {}
    for r in pool:
        k = r["hold"]
        if k not in best or r["perday"] > best[k]["perday"]:
            best[k] = r
    r = sorted(best.values(), key=lambda x: (-x["perday"], x["hold"]))[0]
    return r


def envbad(bv):
    if mi == 2 and bv >= 3:
        return "涨市+加分≥3：环境门判不做（高开接货风险）"
    if mi == 1 and bv <= 1:
        return "平市+加分≤1：环境门判不做（低分档平市为负）"
    return ""


PICK, SKIP = [], []
for c in CAND:
    e = envbad(c["b"])
    if e:
        SKIP.append((c["code"], c["b"], e))
        continue
    # 统一判定（v9.0.0）：净期望只认「结构档×加分档」格子，近 250 日优先、缺则全样本。
    # 战法表降级为战术名 + 次日开盘条件，不再参与净值——旧口径里同一条战法样本只多 1657 笔，
    # avg 就从 0.00 跳到 0.30，把 b=4 的票从"不做"翻成"可做"，而 b=4 的 T+2 全样本是 −0.14。
    _ck = "ABC"[c["t1"]] + "|" + str(c["b"])
    _cell = CELL.get(_ck) or {}
    _cur = (_cell.get("r250") or {}).get("exp") or _cell.get("exp") or []
    _hist = _cell.get("exp") or []
    if not _cur:
        continue
    # 8.46.9：持有窗口统一 T+4，不再按格子 argmax、也不再按 b 档分叉。
    # 520 万条全样本每笔净收益 T+1 −0.009% / T+2 +0.085% / T+3 +0.137% / T+4 +0.259%；
    # 每日 top8 按该窗口期望选票、再按同窗口结算：T+1 +0.014% / T+4 +0.294%。
    # 逐格 argmax 只有 +0.173%——250 日单格样本噪声吃掉 0.09pp，且会让同一只票今天 T+1 明天 T+4。
    _ki = min(3, len(_cur) - 1)
    _hold = _ki + 1
    _net = round(_cur[_ki], 3)
    r = match(c["b"], hold=_hold) or {}
    cond = "" if r.get("oo") is None else "次日开盘≤0%（不低开就不做）" if r["oo"] == 0 \
        else "次日开盘≤+1%（高开超1%就不做）"
    c.update(tac_name=(r.get("name") or "格子表"), hold=_hold, tac_avg=_net,
             tac_perday=round(_net / _hold, 3), tac_wr=round((_cell.get("wr") or [0] * 4)[_ki], 1),
             tac_pay=None, tac_n=_cell.get("n"), cond=cond, oo_cap=r.get("oo"),
             cell=_ck, cell_exp=[round(x, 2) for x in _hist],
             recent_exp=[round(x, 2) for x in _cur])
    # 多时间窗口格子期望标注（纯展示，不参与入选判定/分级）：250/130/66/22/10 日窗口 T+4 净期望
    _win = _cell.get("win") or {}
    _we = {}
    for _wk, _lab in (("r250", "250"), ("r130", "130"), ("r66", "66"), ("r22", "22"), ("r10", "10")):
        _wv = _win.get(_wk) or {}
        _ex = _wv.get("exp") or []
        _e4 = _ex[3] if len(_ex) >= 4 else None
        _we[_lab] = dict(e=(round(_e4, 2) if _e4 is not None else None),
                         n=int(_wv.get("n") or 0), thin=int(_wv.get("thin") or 0))
    c["win_exp"] = _we
    c["net"] = _net
    # 8.45.1：净期望从「入选闸」改成「排序主键」，与手机端 8.44.0 同一口径。
    # 原来这里是 net >= act_on 且 b >= 2 才 ok=1，等于一道闸同时管两件事：
    # 既决定这只票能不能出现，又决定它算不算「可做」。
    # 手机端 8.44.0 已经拆了（离线对照：那条线只放出 0.3% 样本、笔均 -0.37%；
    # 放到 net > 0 放开 22.9%、笔均 -0.14%），服务端没跟着改，于是同一天
    # 本地扫描说「在名单」，详情页读 pick.json 的 ok 又说「观察」。
    # 现在两端一致：ok 只表示「净期望为正」，名次交给 score。
    c["ok"] = 0          # 9.10.28：占位，稍后由五项打分卡覆盖（原为 net>0 一刀切）
    c["pens"] = []
    # 8.31.0：排序键从「绝对净期望」换成「同池超额」。
    # 原因：净期望随加分档单调上升，而加分五项的截面 IC 全为负（b 的 IC −0.010 t=−2.65、
    # 量比 −0.029 t=−7.4、5日主力 −0.030 t=−7.9），于是 Top12 的平分 b 达到 3.4，
    # 样本内相对同池超额 −0.262%/笔（t=−3.94）。换成超额排序后回到 0 附近，等于不再主动扣分。
    # 8.45.1：门槛已拆（见上），入选只看 net > 0；act_on 降级为展示刻度，不再参与判定。
    # 排序键仍是同池超额 alp（手机端 8.44.0 起用 net/ATR，两端排序不同源，待裁决）。
    _cell_r2 = _cell.get("r250") or {}
    # 近一年样本薄（<300 笔）时 r250 超额噪声比信号大（A|4 只有 127 笔，r250 直接是 0.000），退回全样本
    _alp_src = (_cell_r2.get("alp") if int(_cell_r2.get("n") or 0) >= 300 else None) \
        or _cell.get("alp") or []
    _alp = _alp_src[_ki] if len(_alp_src) > _ki and _alp_src[_ki] is not None else None
    c["alp"] = _alp
    c["alp250"] = bool(_alp_src is _cell_r2.get("alp") and _cell_r2.get("alp"))
    # 8.32.0：分桶超额（量比档×涨幅档，与 gen_bucket_alpha 同阈值），同格内的次级排序依据
    c["balp"] = None
    c["balp_sig"] = 0
    if BUCKET:
        import bisect as _bisect
        # 与 gen_bucket_alpha 的 np.digitize 同口径：index = 边数 ≤ 值（边界值归右档）
        _bvi = _bisect.bisect_right(BUCKET["vr_edges"], float(c.get("vr") or 0.0))
        _bgi = _bisect.bisect_right(BUCKET["ch_edges"], float(c.get("ch") or 0.0))
        _ba = BUCKET["alp"][_bvi][_bgi][_ki]
        if _ba is not None:
            c["balp"] = round(float(_ba), 3)
            c["balp_sig"] = int(BUCKET["bh"][_bvi][_bgi][_ki])
            c["bucket_lbl"] = "量比%s·涨幅%s" % (
                BUCKET["vr_labels"][_bvi], BUCKET["ch_labels"][_bgi])
    # 量能档（与样本库 vp 同定义：vr = 今日量 / 前 5 日均量）。近一年同一格内 vr>3 的放量档 T+1..T+4 全部为负
    # （A|3 −0.01/−0.13/−0.32/−0.34，C|3 −0.29/−0.58/−0.67/−0.88，A|2 −0.88/−1.39/−1.77/−1.98），
    # 差距比加分档之间还大，所以单独加一道否决：不改净值口径，只把放量票从可做降为观察。
    # 8.33.0 说明：max_ch=5.5 后，涨幅 >5.5% 的票在 bad() 就被追高否决，vp 的 1/2 两档
    # （缩量涨停/缩量大涨）在主选里已不可达；实测缩量大涨各涨幅档绝对 T+1 均为负，
    # 只有相对同日池的超额为正，被否决并不损失绝对收益。这里保留计算供追踪页标注，
    # 但不再作为「可做」依据；若后续 max_ch 上调，两档会自动恢复。
    _vr = float(c.get("vr") or 0)
    _v1, _v2, _vv = float(PROF.get("vp_ch1", 11.0)), float(PROF.get("vp_ch2", 5.5)), float(PROF.get("vp_vr", 3.0))
    _vp = 1 if (c["ch"] > _v1 and 0 < _vr < 1) else (2 if (_v2 < c["ch"] <= _v1 and 0 < _vr < 1) else (3 if _vr > _vv else 0))
    c["vp"] = _vp
    # 8.45.1：放量档不再否决，改扣 2 分（同格近一年 T+1~T+4 全负，力度按态档最重档取）
    if _vp == 3:
        c["pens"].append(("放量档", -2, "量比 %.1f 超过 3 倍，同格近一年 T+%d 为负" % (_vr, _hold)))
    # 8.46.0：排序键从「同池超额 alp」换成「净期望 / ATR%」，与手机端 8.44.0 同一主项。
    # 裁决（bt_key.py，520 万笔 / 严格笔样本，每日配额组合）：
    #   zigzag A 档 net/ATR −0.395% vs alp −0.609% vs 纯 net −0.638%
    #   zigzag B 档 −0.573% / −0.764% / −0.770%
    #   strict A 档 +0.637% / −0.011% / +0.918%
    #   strict B 档 +0.094% / +0.131% / +0.068%
    # net/ATR 四组里两第一一第二一第三、从不垫底；alp 在 strict/A 垫底且差距 0.65pp。
    # alp 不再参与排序，只留作展示（格超额仍能说明「这一格相对同池多赚多少」）。
    _atrp = (c.get("atr") or 0) / max(c["price"], 0.01) * 100
    if _atrp <= 0:
        _atrp = 3.0          # ATR 取不到就按全样本中位数当分母，不让缺数据变成「必进名单」
    c["atrpct"] = round(_atrp, 2)
    # 扣分在排序键里显式体现（每 1 分 = 0.10 个「净期望/ATR」单位，与手机端 W_GB/W_HB 同量级）
    c["score"] = _net / max(0.30, _atrp) + 0.10 * sum(p[1] for p in c["pens"])
    c["score_alpha"] = _alp
    c["score_key"] = "net/atr"
    c["pn"] = "".join(str(x) for x in c["p"])
    # ---------- 9.10.28：五项打分卡 + 期望收缩，替换「net>0」单一闸 ----------
    # 为什么换：同格票的 net 完全相同（今天 8 只全 A|2、全 -0.06），一刀切之后
    # 名单只剩同格拷贝，截面没有区分度；且「赢面」和「涨幅」被揉进一个 net，看不出谁撑的。
    # 五维等权各 0~2 分：形态(N)、量能(S)、强度(RS)、位置(趋势模板)、分桶(风格中性)。
    # 分级：可做（分数达标且收缩后仍 >0）/ 相对最优（达标但绝对期望为负）/ 观察 / 剔除。
    _parts, _s5, _tier = score5.score5(c)
    c["s5"] = [p[1] for p in _parts]
    c["s5tot"] = _s5
    c["s5why"] = [p[2] for p in _parts]
    _gname, _gwhy = score5.grade_of(
        c, _parts, _s5, _tier, e=_net,
        n=((_cell.get("r250") or {}).get("n") or _cell.get("n")),
        prior=PRIOR.get(_tier))
    c["gradelbl"] = _gname
    c["grade"] = {"可做": 0, "相对最优": 1, "观察": 2, "剔除": 3}.get(_gname, 3)
    c["ok"] = 1 if _gname == "可做" else 0
    c["gwhy"] = _gwhy
    if not c["ok"]:
        c["why_no"] = "%s（%d分）：%s" % (_gname, _s5, _gwhy)
    if BUY == "close":
        c["how"] = "".join([
            "今收", ("%.2f" % c["price"]), "，结构%s，加分%d/5" % ("ABC"[c["t1"]], c["b"]),
            "；当日收盘买（尾盘照价），T+%d 收盘卖" % _hold,
            "；收盘跌破 %.2f（日线ZD−0.3ATR）次日开盘清，盘中插针不动" % c["stop"],
            "；%s 格近一年 T+%d 净 %+.2f%%（全样本 %+.2f%%，n=%s）" % (
                _ck, _hold, _net, (_hist[_ki] if len(_hist) > _ki else float("nan")), _cell.get("n")),
            ("；同池超额 %+.2f%%" % _alp) if _alp is not None else "",
            ("；分桶超额（%s）%+.2f%%%s" % (
                c.get("bucket_lbl", ""), c["balp"],
                {2: "（BH5%显著）", 1: "（BH10%显著）", -1: "（BH10%显著更差）", -2: "（BH5%显著更差）"}.get(
                    c["balp_sig"], ""))) if c.get("balp") is not None else "",
        ])
    else:
        c["how"] = "".join([
            "今收", ("%.2f" % c["price"]), "，结构%s，加分%d/5" % ("ABC"[c["t1"]], c["b"]),
            "；", ("低开≤%d%%才买，" % r["oo"]) if r.get("oo") is not None else "",
            "T+1 开盘买，T+%d 收盘卖" % _hold,
            "；%s 格近一年 T+%d 净 %+.2f%%" % (_ck, _hold, _net),
        ])
    PICK.append(c)

# 名称必须先补全再做避雷：ST 是靠名称判断的，名称还没取到时（name == code）ST 会整只漏过
_need = [c["code"] for c in PICK if c["name"] == c["code"]]
if _need:
    _hit = [c for c in PICK if c["name"] == c["code"] and c["code"] in NAMES]
    for c in _hit:
        c["name"] = NAMES[c["code"]]
    _need = [c["code"] for c in PICK if c["name"] == c["code"]]
if _need:
    try:
        _nm = sina_batch(_need)
        for c in PICK:
            if c["name"] == c["code"] and c["code"] in _nm:
                c["name"] = _nm[c["code"]]["name"]
        say("补名称 %d 只，仍缺 %d 只" % (len(_need) - sum(1 for c in PICK if c["name"] == c["code"]), 
                                   sum(1 for c in PICK if c["name"] == c["code"])))
    except Exception as e:
        say("名称补取失败 %s" % e)
if _names is not None:
    # 把这次学到的名字（含新浪补的）回写缓存，缓存越跑越全
    _learn = {c["code"]: c["name"] for c in PICK if c["name"] != c["code"]}
    if _learn:
        NAMES.update(_learn)
        _names.save(NAMES)
_need = [c["code"] for c in PICK if c["name"] == c["code"]]
if _need and _names is not None:
    try:
        _nm2 = _names.refresh(_need)
        for c in PICK:
            if c["name"] == c["code"] and c["code"] in _nm2:
                c["name"] = _nm2[c["code"]]
        NAMES.update(_nm2)
        say("东财补名称 %d 只，仍缺 %d 只" % (len(_need) - sum(1 for c in PICK if c["name"] == c["code"]),
                                       sum(1 for c in PICK if c["name"] == c["code"])))
    except Exception as e:
        say("东财补名称失败 %s" % e)

# 同净期望的格子内按 20 日均额排（只看能不能进出，不代表强弱；结构档/股性不进排序）
# 8.0.5：同分同额再按代码升序——否则 set/dict 的哈希顺序会让「每跑一次名单差几只」
# 同净期望的格子内：先按量能档（放量已否决，此处把 vp2 排后），再按位置（冲高位置 adj=−0.30 实测、超跌 +0.20），再按 20 日均额
# 8.46.0：score 是「净期望 / ATR%」，已含波动归一，不再是同格同分，主键本身就能分出先后；
# 后面的次键只在同分（同一只票不会）或分数并列时起作用，仍保留作兜底。
# 次键加「当日涨幅小者优先」：涨幅截面 IC −0.029（t=−4.08），且 >6% 组隔夜 +0.27%/日内 +0.05%，
# 当天已经冲高的票，次日可赚的部分在隔夜就兑现完了（本系统是次日开盘卖，吃不到日内）。
def _s5i(c, i):
    """取五项第 i 项的分（0=形态 1=量能 2=强度 3=位置 4=分桶）"""
    a = c.get("s5") or []
    try:
        return int(a[i]) if len(a) > i else 0
    except Exception:
        return 0


def _ordkey(x):
    """9.10.28 统一排序键（两处排序共用，避免前面排完、后面又被 score 覆盖）。

    为什么第四级不用 net/ATR：净期望为负时它偏好高波动票。今天 8 只 net 全是 -0.06，
    ATR 9.55 的那只排第一、ATR 5.17 的排最后——排名完全由波动决定，跟票好坏无关。
    改成：收缩期望并列 → 先比位置（离 ZD 近=回撤空间小）→ 再比量能（温和放量）。
    """
    return (int(x.get("grade", 3)),
            -(x["eshrink"] if x.get("eshrink") is not None else -9.0),
            -int(x.get("s5tot", 0)),
            -_s5i(x, 3),
            -_s5i(x, 1),
            -x["score"],
            x.get("balp") is None, -(x.get("balp") or 0.0),
            x.get("vp", 0), x.get("ch", 0.0), -x.get("adj", 0.0),
            -x["amt"], -x.get("ind", 0.0), str(x["code"]))


PICK.sort(key=_ordkey)
# 8.9.30 位次：追踪页要说清「达线但没进名单」是因为排到几号、卡在哪条规则，
# 光给个 net 用户分不清是「没过线」还是「过了但名额满了」
for _i, _c in enumerate(PICK):
    _c["rk"] = _i + 1
# 当日涨幅超过 max_ch 不入首选（用户否决项，v7.29）
# 8.33.0 起口径校正：这不是「涨停买不到」——创业板涨停 20%，5.5% 完全买得到。
# 真实依据是实测：创业板 T+1 日等权按当日涨幅分组，(4,5.5] −0.10、(5.5,8] −0.13、
# (8,11] −0.30、(11,15] −0.26、(15,+] −0.70，追高后次日系统性更差，故改为追高否决。
# 避雷：追高（涨幅≥max_ch）、ST/退市风险、20日均额不足 → 一律不入首选
def bad(c):
    nm = c["name"]
    if c["ch"] >= a.max_ch:
        return "当日涨幅 %.2f%% ≥ %.1f%%，追高不入首选" % (c["ch"], a.max_ch)
    if "ST" in nm or "退" in nm:
        return "ST/退市风险股，不入首选"
    if nm == c["code"]:
        return "名称没取到，判断不了是不是 ST/退市，先不入首选"
    if c["amt"] < a.min_amt:
        return "20日均额 %.2f 亿 < %.1f 亿，流动性不足" % (c["amt"], a.min_amt)
    if a.max_amt and c["amt"] > a.max_amt:
        return "20日均额 %.2f 亿 > %.1f 亿，盘子太大弹性不够" % (c["amt"], a.max_amt)
    _atrp = (c.get("atr") or 0) / max(c["price"], 0.01) * 100
    if a.min_atr and _atrp < a.min_atr:
        return "ATR 只占价格 %.2f%% < %.1f%%，波动太小" % (_atrp, a.min_atr)
    # v7.53 硬过滤①（用户拍板）：现价已跌破日线中枢低点 ZD → 结构已坏，一律不进名单
    # 判据用 c["price"]（收盘档＝收盘价、盘中档＝当时价），不用任何预测值
    zd = c.get("zd")
    if zd and c["price"] < zd:
        return "现价 %.2f 已破日线中枢低点 %.2f，结构走坏，不进名单" % (c["price"], zd)
    return ""


# 剔除（ST/涨停/流动性/名称未知）与「合格但没排进名单」必须分开：
# 观察区是给「结构还行、门槛不够」的票看的，把 ST 和成交额不够的也算观察，等于误导。
BAD = [dict(c, why=bad(c)) for c in PICK if bad(c)]
GOOD = [c for c in PICK if not bad(c)]

# v8.0.4：公告硬事件（减持/解禁/预亏/问询/停牌/退市风险）→ 只进观察区
# 缓存由 tools/ann.py 生成（cache/ann/<code>.json），无缓存 = 未查，不阻断（标 evchk=0）
_ANN = os.path.join(HERE, "cache", "ann")
def ann_of(c):
    fp = os.path.join(_ANN, str(c["code"]) + ".json")
    if os.environ.get("DBGANN"):
        print("DBGANN", fp, os.path.exists(fp))
    if not os.path.exists(fp):
        return None
    try:
        d = json.load(open(fp, encoding="utf-8"))
    except Exception:
        return None
    return d

EV_CHK = [0]
def ann_ev(c):
    """先读缓存，没有就现取（失败＝未查，不阻断）"""
    d = ann_of(c)
    if d is not None and str(d.get("asof")) == str(today_int):
        return d
    try:
        sys.path.insert(0, HERE)
        import ann as _ann
        EV_CHK[0] += 1
        return _ann.get(c["code"], today_int, 10)
    except Exception as e:
        say("公告事件取数失败 %s: %s" % (c["code"], e))
        return None

# v7.53 硬过滤②（用户拍板）：离加位（站上 ZG 才买）太远 → 只进观察区，不进可做名单
# 反之 price ≥ ZG 表示已经站在加位上方，可做；没有 zg 的票按可做处理（数据缺失不扩大过滤）
NEAR, FAR = [], []
# 8.46.0：距加位 >3% 从「踢进观察区」改成「扣 1 分、排后、仍在名单里」。
# 这是时点问题不是质量问题——票本身没毛病，只是今天站不上加位；
# 拿它当否决，等于把「今天买贵 3%」判成「这只票不行」，两件事被一道闸混在一起。
# 现在它进名单、但排到后面，前 12 名挤不进去自然落榜，能不能进由价格和分数自己说话。
for c in GOOD:
    zg = c.get("zg")
    if zg and c["price"] < zg and ((zg / c["price"]) - 1) * 100 > 3.0:
        _d = ((zg / c["price"]) - 1) * 100
        c.setdefault("pens", []).append(("距加位", -1, "距加位 +%.1f%%，今天站不上去" % _d))
        c["score"] += 0.10 * (-1)
        c["far"] = round(_d, 1)
        c["why"] = "距加位 +%.1f%%，今天站不上去（扣 1 分排后，仍在名单内）" % _d
        c["why_no"] = "排序第 %d，距加位 +%.1f%%（扣 1 分）" % (c.get("rk", 0), _d)
        NEAR.append(c)
    else:
        NEAR.append(c)
# 扣过分之后名次会变，先按最终的 score 排一遍，再进 FILL 截断
NEAR.sort(key=_ordkey)

FILL, CAP = [], {}
BCAP = {}
LINE_SKIP = 0
EV_SKIP = 0
for c in NEAR:
    k = c["tac_name"]
    # 9.10.28：观察级不进名单。原口径下所有票都进 FILL、只用 ok 区分，
    # 结果是「名单 8 只全在观察栏、可做栏空」；现在名单只收可做与相对最优两级。
    if int(c.get("grade", 3)) >= 2:
        c["why_no"] = c.get("why_no") or ("%s：分数 %d 未达可做线" % (
            c.get("gradelbl") or "观察", int(c.get("s5tot", 0))))
        continue
    if len(FILL) >= a.top:
        # 名单已满后面的一律标位次，不再提前 break——否则 watch 里这些票 why_no 全空，
        # 用户看不出「它是第 13 名落榜」还是「它根本没达线」
        c["why_no"] = c.get("why_no") or ("排序第 %d，可做名单已满 %d 只" % (c.get("rk", 0), a.top))
        continue
    if CAP.get(k, 0) >= 8:
        c["why_no"] = c.get("why_no") or ("排序第 %d，同类战术「%s」已满 8 只" % (c.get("rk", 0), k))
        continue
    if a.ev and c.get("evchk") is None:
        d0 = ann_ev(c)
        if d0 is None:
            c["evchk"] = 0
        else:
            c["evchk"] = 1
            c["ev"] = {"h": [x.get("cat") for x in (d0.get("hard") or [])],
                       "s": [x.get("cat") for x in (d0.get("soft") or [])],
                       "h1": ((d0.get("hard") or [{}])[0].get("t") or "") if d0.get("hard") else "",
                       "h1d": ((d0.get("hard") or [{}])[0].get("d") or "") if d0.get("hard") else ""}
    if (c.get("ev") or {}).get("h"):
        # v8.0.4 硬事件黑名单：近 10 日有减持/解禁/预亏/问询/停牌/退市风险 → 不进可做
        h0 = c["ev"]["h"][0]
        c["why"] = "近 10 日有「%s」公告（%s），降级观察" % (h0, c["ev"]["h1"][:16])
        c["why_no"] = "排序第 %d，近 10 日有「%s」公告" % (c.get("rk", 0), h0)
        c["cap"] = 2
        EV_SKIP += 1
        continue
    bk = c.get("bname") or "未分类"
    if bk != "未分类" and BCAP.get(bk, 0) >= a.max_line:
        # v8.0.3：同一条产业线重复下注 = 一个仓位下 N 次，超额降级观察（不改门槛，只截条数）
        c["why"] = "同产业线「%s」已有 %d 只，限仓降级观察" % (bk, a.max_line)
        c["why_no"] = "排序第 %d，同产业线「%s」已满 %d 只" % (c.get("rk", 0), bk, a.max_line)
        c["cap"] = 1
        LINE_SKIP += 1
        continue
    CAP[k] = CAP.get(k, 0) + 1
    BCAP[bk] = BCAP.get(bk, 0) + 1
    FILL.append(c)
    if len(FILL) >= a.top:
        break
PICK = FILL
# 9.10.28：并列标记。名单里 8 只全 6 分、收缩期望全 -0.061 时，强行排 1~8 名是假精度；
# 标出 tie（同等级同分共有几只），页面可以说「8 只并列 6 分」，名次只作展示顺序。
_grp = {}
for c in PICK:
    _k = (int(c.get("grade", 3)), int(c.get("s5tot", 0)))
    _grp[_k] = _grp.get(_k, 0) + 1
for c in PICK:
    c["tie"] = _grp.get((int(c.get("grade", 3)), int(c.get("s5tot", 0))), 1)
WATCH = [c for c in NEAR if c not in FILL] + FAR
# 被限仓/被硬事件拦下的票排前面：否则 watch[:8] 一截，用户看不到「为什么这只没进」
WATCH.sort(key=lambda c: 0 if c.get("cap") else 1)

# ── 超跌事件名单（8.4.0，与战法并行、互不影响）
# 190 交易日、17678 个「跌>7% 未封死」事件的实测分层：
#   全样本 T+2 +0.19%(胜 48.9%) —— 跌了就买没有优势
#   +前日涨 0~3%(温和被错杀) → +0.94%(52.5%)；前日涨>5%(高位崩) → −0.97%(38.6%)
#   +5日累计跌>18%(跌透)     → +3.21%(58.0%)，305 个样本 / 62 天，次日开盘买 +2.89%
#   放量下跌 −0.57%、巨量 −0.99%；5日仍涨 −0.87%；回撤<10% −0.32%
# 规则即上面三条，每天最多 3 只，无票则空。
DIP = []
for c in CAND:
    if c.get("sealed") is not False:          # 收盘封死跌停：买不到，次日继续杀
        continue
    if float(c.get("ch") or 0) > -7:          # 跌幅不够
        continue
    _pch = float(c.get("pch") or 0)
    if not (0 <= _pch < 3):                   # 只留前一日温和上涨的（被错杀），剔除高位崩
        continue
    if float(c.get("m5") or 0) > -18:         # 5 日必须跌透
        continue
    if float(c.get("amt") or 0) < float(a.dip_amt):
        continue
    if int(c.get("nd") or 0) < 60:            # 次新不做
        continue
    _nm = str(c.get("name") or "")
    if ("ST" in _nm.upper()) or ("退" in _nm):
        continue
    DIP.append(dict(c, dip_score=round(-float(c.get("m5") or 0), 2)))
DIP.sort(key=lambda x: (-x["dip_score"], -float(x.get("amt") or 0), str(x["code"])))
DIP = DIP[:int(a.dip_top)]

_w = [x["code"] for x in WATCH[:12] if x["name"] == x["code"]]
for x in WATCH[:12]:
    if x["name"] == x["code"] and x["code"] in NAMES:
        x["name"] = NAMES[x["code"]]
_w = [x["code"] for x in WATCH[:12] if x["name"] == x["code"]]
if _w:
    try:
        nm = sina_batch(_w)
        for x in WATCH[:12]:
            if x["name"] == x["code"] and x["code"] in nm:
                x["name"] = nm[x["code"]]["name"]
    except Exception as e:
        say("观察区名称补取失败 %s" % e)

BEST = max([c["net"] for c in PICK], default=-9.0)
# 8.45.1 弱市：只降不增，数据缺失默认放行；力度与手机端 EnvScore.width 一致（-2）
REGIME_WEAK = bool(REGIME.get("weak"))
# 8.45.1：弱市不再把整张名单清零，改扣 2 分（与手机端 EnvScore.width 同一力度）。
# 原来这里会把当天所有 ok 改判 0，一个宽度阈值决定「今天一只都不给」；
# 但宽度弱只说明承接资金少，名单照出、整体后退才是有信息量的做法。
_brpct = round(float(REGIME.get("breadth", 0)) * 100, 1) if REGIME_WEAK else 0.0
if REGIME_WEAK:
    for c in PICK:
        if c["ok"]:
            c.setdefault("pens", []).append(("弱市", -2, "市场宽度 %.1f%%（阈值 %d%%）" % (
                _brpct, int(float(REGIME.get("threshold", 0.4)) * 100))))
N_OK = len([c for c in PICK if c["ok"] == 1])
N_REL = len([c for c in PICK if int(c.get("grade", 3)) == 1])

# ── 兜底档（人工拍板 #472）：当天无可做（N_OK=0）时，从合格候选按排序顺序取首只
# 「格子五窗口(250/130/66/22/10)至少一个 T+4 期望为正」的票。硬红线（ST/退市/名称未知/
# 追高/流动性/破位/波动过小）已在 BAD 环节剔除；硬事件（减持/解禁/预亏/问询/停牌）cap=2 同样不取。
# 兜底独立标签 backup，不标 do、ok=0；双轨记台账，不混进可做口径。
def _win_positive(c):
    _we = c.get("win_exp") or {}
    for _lab in ("250", "130", "66", "22", "10"):
        _w = _we.get(_lab)
        if _w and _w.get("e") is not None and _w["e"] > 0:
            return True
    return False

BACKUP = []
if N_OK == 0:
    for c in NEAR:
        if int(c.get("cap", 0)) == 2:   # 硬事件拦下 → 红线，兜底同样不取
            continue
        if not c.get("cell"):
            continue
        if _win_positive(c):
            c["tag"] = "backup"
            c["gradelbl"] = "兜底"
            c["ok"] = 0
            BACKUP.append(c)
            break

if not TODAY:
    # 9.10.28：战法表无过门条目 ≠ 名单为空。原文案一律写「今日空仓等待」，
    # 会让页面顶部与下方相对最优名单打架。
    if N_OK + N_REL > 0:
        CONC = "战法表今日无过门条目；名单按打分卡给出：可做 %d 只、相对最优 %d 只（最高净期望 %+.2f%%）" % (
            N_OK, N_REL, BEST)
    else:
        CONC = "当前市场档无过门战法 → 今日空仓等待"
elif REGIME_WEAK:
    CONC = "弱市：市场宽度 %.1f%%（阈值 %d%%）已扣 2 分、整体排后；名单 %d 只（可做 %d / 相对最优 %d），最高净期望 %+.2f%%" % (
        float(REGIME.get("breadth", 0)) * 100,
        int(float(REGIME.get("threshold", 0.4)) * 100), N_OK + N_REL, N_OK, N_REL, BEST)
elif N_OK == 0 and N_REL > 0:
    CONC = "今日无正期望票；相对最优 %d 只（打分达标、但收缩后期望为负，最高 %+.2f%%）→ 只看不做" % (
        N_REL, BEST)
elif N_OK == 0:
    CONC = "今日名单无净期望为正的票（最高 %+.2f%%）→ 只观察、不下手" % BEST
else:
    CONC = "今日可做 %d 只、相对最优 %d 只（最高净期望 %+.2f%%），战法 %d 条" % (
        N_OK, N_REL, BEST, len(TODAY) if TODAY else 0)

# v7.53 剔除原因分项计数（观察 n_skip_bad 的构成，防止某一类异常膨胀被总额掩盖）
def _whycat(w):
    for key, tag in (("涨停", "涨停"), ("ST", "ST/退市"), ("名称没取到", "名称未知"),
                     ("流动性不足", "流动性"), ("已破日线中枢", "破位"), ("距加位", "距加位")):
        if key in w:
            return tag
    return "其他"


SKIPSTAT = {}
for _b in BAD:
    _k0 = _whycat(_b["why"])
    SKIPSTAT[_k0] = SKIPSTAT.get(_k0, 0) + 1

BATCH = a.batch.strip()   # 档位标签（09:31 / 11:32 / 14:45 / 15:05），由调用方传入；空则不写

# 8.5.0 定稿/预判：盘中拿实时价跑出来的超跌名单只能算「预判」（下午可能拉回、也可能封死跌停），
# 收盘后同一套规则重跑才是「定稿」。回放（--asof）一律按定稿。
PROV = 0
if (not a.asof) and snap:
    _tms = [v.get("tm") or "" for v in snap.values() if v.get("tm")]
    if _tms and max(_tms) < "15:00:00":
        PROV = 1

out = dict(ver="PICK-%d" % today_int, tac_ver=VER, buy=BUY, day=today_int, ts=time.strftime("%Y-%m-%d %H:%M"),
           bi=BI, batch=BATCH, n_far=len([q for q in GOOD if q.get("far")]),
           mkt=mi, mktlb=LB[mi], m20=m20, nas=round(NASP, 2), n_cand=len(CAND),
           n_pick=len(PICK), n_skip=len(SKIP),
           tactics=[{k: r.get(k) for k in ("name", "blo", "bhi", "oo", "hold", "n", "avg", "perday",
                                           "wr", "pay", "n_1y", "avg_1y", "wr_1y", "perday_1y")}
                    for r in TODAY[:8]],
           picks=[{k: v for k, v in c.items() if k != "p"} for c in PICK],
           skip_reason=sorted({x[2] for x in SKIP}),
           act_on=a.act_on, concl=CONC,
           regime=dict(weak=int(REGIME_WEAK),
                      breadth=REGIME.get("breadth"),
                      threshold=REGIME.get("threshold"),
                      date=REGIME.get("date")),
           tactics_live=N_OK,
           watch=[{k: v for k, v in c.items() if k != "p"} for c in WATCH[:8]],
           backup=[{k: v for k, v in c.items() if k != "p"} for c in BACKUP],
           prov=PROV, provtxt=("盘中预判·待收盘确认" if PROV else "收盘定稿"),
           dip=[{k: v for k, v in c.items() if k not in ("p",)} for c in DIP],
           skip=[{"code": c["code"], "name": c["name"], "why": c["why"]} for c in BAD[:12]],
           n_skip_bad=len(BAD), n_watch=len(WATCH), skip_stat=SKIPSTAT,
           max_line=a.max_line, n_line_skip=LINE_SKIP, n_ev_skip=EV_SKIP,
           lines={k: v for k, v in BCAP.items()},
           n_name=sum(1 for c in CAND if c["name"] != c["code"]),
           n_ev_chk=sum(1 for c in CAND if c.get("evchk") == 1),
           n_far_all=len([q for q in GOOD if q.get("far")]) + len(BAD))
json.dump(out, open(a.out, "w", encoding="utf-8"), ensure_ascii=False, indent=1)

# 名单历史存档（8.3.0）：每次落盘追加一份，供 track.py 追踪「入选之后涨了多少 / 跌了多少」
# 同日同档重跑以最后一次为准（覆盖，不重复追加）；只存当天上表的 12+8 只，不存 3000 候选
try:
    # 8.11.1：口径决定存到哪本。strict 不显式给 --hist 时绝不能落到 zigzag 那本（8.11.0 曾因此把一天 zigzag 出票冲掉）
    _hist = a.hist or os.path.join(HERE, "pick_hist_strict.jsonl" if BI == "strict" else "pick_hist.jsonl")
    _rows = []
    for _tag, _lst in (("pick", PICK), ("watch", WATCH[:8]), ("backup", BACKUP)):
        for _c in _lst:
            if _tag == "backup":
                _rtag = "backup"
            elif _tag == "pick" and int(_c.get("ok", 0)) == 1:
                _rtag = "do"
            else:
                _rtag = "watch"
            _lad = _c.get("lad") or {}
            _t2 = (_lad.get("2") or {}).get("tgt")
            _rows.append(dict(code=_c["code"], name=_c["name"], bname=_c.get("bname", ""),
                              tag=_rtag, ok=int(_c.get("ok", 0)),
                              price=round(float(_c["price"]), 2),
                              t2=round(float(_t2), 2) if _t2 else None,
                              stop=round(float(_c["stop"]), 2) if _c.get("stop") else None,
                              net=round(float(_c.get("net", 0)), 2),
                              b=int(_c.get("b", 0)), t1=int(_c.get("t1", 0)),
                              vp=int(_c.get("vp", 0)), hold=int(_c.get("hold", 0) or 0),
                              cell=(_c.get("cell") or ""), rk=int(_c.get("rk", 0) or 0),
                              win_exp=_c.get("win_exp") or {},
                              why_no=(_c.get("why_no") or "")[:60],
                              why=(_c.get("why") or "")[:40]))
    _rec = dict(day=today_int, batch=BATCH, ts=out["ts"], buy=BUY, prov=PROV, mktlb=LB[mi],
                bi=BI,   # 8.11.1：台账要能把两套口径的同日出票分开记，否则同一天两套混成一组
                act_on=a.act_on, n_pick=len(PICK), n_watch=len(WATCH), rows=_rows,
                pool=[[c["code"], c["amt"],
                       round((c.get("atr") or 0) / max(c["price"], 0.01) * 100, 2), c["ch"]]
                      for c in CAND],
                qual=[c["code"] for c in WATCH],
                dip=[dict(code=c["code"], name=c["name"], price=round(float(c["price"]), 2),
                          ch=c["ch"], amt=c.get("amt"), dd=c.get("dd"), pch=c.get("pch"),
                          sc=c.get("dip_score"), why="跌%.1f%% 未封死 回撤%.0f%% %s" % (
                              float(c["ch"]), float(c.get("dd") or 0),
                              ("仅跌1日" if float(c.get("pch") or 0) >= 0 else "连跌")))
                     for c in DIP])
    _keep = []
    if os.path.exists(_hist):
        for _ln in open(_hist, encoding="utf-8"):
            _ln = _ln.strip()
            if not _ln:
                continue
            try:
                _o = json.loads(_ln)
            except Exception:
                continue
            if str(_o.get("day")) == str(today_int) and _o.get("batch") == BATCH:
                continue
            _keep.append(_ln)
    _keep.append(json.dumps(_rec, ensure_ascii=False))
    open(_hist, "w", encoding="utf-8").write("\n".join(_keep) + "\n")
    say("历史存档 %d 天（含本日）" % len(_keep))
except Exception as _e:
    say("历史存档失败 %s" % _e)

print("\n== 今日市场 ==")
print("  %s  m20 %+.2f%%  隔夜纳指 %+.2f%%  候选 %d 只  被环境门拦 %d 只"
      % (LB[mi], m20, NASP, len(CAND), len(SKIP)))
print("\n== 今日战法（当前市场档，按日均净溢价）==")
for r in TODAY[:8]:
    print("  %-34s 笔均%+.2f%% 日均%+.3f%% 胜率%.1f%% 赔率%.2f n=%d"
          % (r["name"], r["avg"], r["perday"], r["wr"], r["pay"], r["n"]))
if not TODAY:
    print("  （当前市场档无过门战法 → 今日空仓等待）")
print("\n== 结论 ==")
print("  " + CONC)
print("\n== 今日候选 %d 只（按净期望排序，已含位置修正）==" % len(PICK))
for c in PICK:
    print("  %s %-6s %7.2f %+6.2f%% 结构%s 加分%d(%s) 位置%s 净%+.2f%%%s | %s"
          % (c["code"], c["name"][:6], c["price"], c["ch"], "ABC"[c["t1"]], c["b"], c["pn"],
             {1: "冲高", 0: "正常", -1: "超跌"}[c["flag"]], c["net"], "" if c["ok"] else "(未达线)",
             c["tac_name"]))
    print("      %s" % c["how"])
if BAD:
    print("  剔除 %d 只：" % len(BAD) + " ".join("%s(%s)" % (x["name"][:5], x["why"][:10]) for x in BAD[:6]))
if WATCH:
    print("  观察 %d 只（合格但没排进名单）：" % len(WATCH)
          + " ".join("%s %s 净%+.2f%%" % (x["code"], x["name"][:5], x["net"]) for x in WATCH[:6]))
print("\nsaved %s  (%.0fs)" % (a.out, time.time() - t0))

# 8.30.0 V2 前向记录：把当日全部候选原样留档（braw 未压缩档，和格子表同源），
# 再触发快照与回填。为什么放这里：V2 只认「当天做的判断 + 之后真实走出来的结果」，
# 任何事后补写都算回测。失败不阻断选股，只在日志里留一行。
try:
    _vday = int(a.asof) if getattr(a, "asof", None) else int(today_int)
    if _vday <= 0:
        raise RuntimeError("拿不到交易日")
    with open(os.path.join(HERE, "_cand_live.jsonl"), "a", encoding="utf-8") as _vf:
        for _c in CAND:
            _vf.write("%d\t%s\t%d\t%d\t%d\t%.2f\t%.2f\n"
                      % (_vday, _c["code"], int(_c["t1"]), int(_c.get("b", 0)),
                         int(_c.get("braw", _c.get("b", 0))), float(_c["ch"]),
                         float(_c.get("vr") or 0)))
    # 只保留最近 60 个交易日，避免无限膨胀（V2 已按日存 v2_fwd，这个文件只是当日中转）
    _lf = os.path.join(HERE, "_cand_live.jsonl")
    if os.path.getsize(_lf) > 80 * 1024 * 1024:
        _keep = sorted({l.split("\t", 1)[0] for l in open(_lf, encoding="utf-8", errors="ignore")})[-60:]
        _ks = set(_keep)
        _tmp = _lf + ".tmp"
        with open(_lf, encoding="utf-8", errors="ignore") as _fi, open(_tmp, "w", encoding="utf-8") as _fo:
            for _l in _fi:
                if _l.split("\t", 1)[0] in _ks:
                    _fo.write(_l)
        os.replace(_tmp, _lf)
    import subprocess as _sp
    for _cmd in (["snap", "--day", str(_vday)], ["fill"]):
        _sp.run([sys.executable, os.path.join(HERE, "v2_forward.py")] + _cmd,
                timeout=600, check=False)
except Exception as _ve:
    say("V2 前向记录跳过：%s" % _ve)
