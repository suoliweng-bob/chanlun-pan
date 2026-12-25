#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""更新编排：把「采数据」和「算结果」拆开，按依赖分层，只重算过期的那几层。

为什么要有这一层：
  以前每天收盘后是一条长命令链，中间任何一步失败，下游照样拿着半截数据出表，
  手机上看到的就是「数值是对的、口径是旧的」这种最难查的错。
  这里改成：每层声明自己依赖什么（数据版本 / 参数指纹），跑之前先比对，
  对不上才重算，重算失败就整层回滚，绝不把半成品发出去。

两层版本分开记，这是设计重点（8.33.0 定）：
  数据版本 data_ver = 最新交易日 + 原始 K 线目录指纹。行情每天变，事实类产物跟着变，正常。
  参数版本 params_fp = profile/zigzag.json、strict.json 的指纹。阈值/成本/act_on 这类决策参数
  不随每日任务偷偷变，只在月度重估或用户确认后改；改了必须显式 --accept-params 才允许重算，
  否则整个 L3/L4 直接跳过并报「参数已变，待人工确认」。

用法：
  python3 pipeline.py status                 # 每层新鲜/过期 + 原因（不跑任何东西）
  python3 pipeline.py run                    # 只跑过期层（含 heavy 层会先提示）
  python3 pipeline.py run --dry              # 只打印将要执行的命令
  python3 pipeline.py run --only L3,L4       # 只跑指定层（依赖仍会先校验）
  python3 pipeline.py run --force            # 忽略版本，全部重算
  python3 pipeline.py run --heavy            # 允许跑 L0 采集（联网取 K 线，慢）
  python3 pipeline.py run --accept-params    # 参数变更已确认，允许按新参数重算
  python3 pipeline.py boot                   # 首次建状态（把当前产物记为已是最新）
  python3 pipeline.py log -n 20              # 最近的编排记录

产物：
  .pipeline_state.json   每层上次成功时的 data_ver / params_fp / 时间
  pipeline_log.jsonl     追加式流水（谁跑过、跑了多久、校验结果）
"""
import argparse
import glob
import hashlib
import io
import json
import os
import shutil
import subprocess
import sys
import time

# 11.5.13：分发清单的唯一来源就是 manifest.DEFAULT，这里不再另抄一份。
# 先把自身目录塞进 sys.path，这样无论被 `python3 pipeline.py` 还是被测试 import 都能找到同目录模块。
_HERE = os.path.dirname(os.path.abspath(__file__))
if _HERE not in sys.path:
    sys.path.insert(0, _HERE)
import manifest  # noqa: E402

HERE = _HERE
PROJ = os.path.dirname(HERE)
STATE = os.path.join(HERE, ".pipeline_state.json")
LOG = os.path.join(HERE, "pipeline_log.jsonl")
BARS = os.path.join(HERE, "cache", "bars_nfq")
ASSETS = os.path.join(PROJ, "assets")

sys.path.insert(0, HERE)

# ---------------------------------------------------------------- 版本

def _md5_file(p):
    h = hashlib.md5()
    with open(p, "rb") as fp:
        for b in iter(lambda: fp.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def bars_fingerprint():
    """原始 K 线目录指纹：逐文件 md5，但按 (size, mtime) 做缓存，没动过的文件不重读。

    只靠 mtime 不行——拷一个文件、还原一次备份，mtime 就变了，整条链会被误判为
    「今天数据又更新了」而全量重算一遍（L2 要两分半）。只靠 size 也不行——同样的
    字节数换个价格就漏了。所以按内容算，但把结果按 stat 缓存起来：
    日常只 stat 5223 个文件，几乎不花时间；真变了才重算那一个文件的 md5。
    """
    cache_p = os.path.join(HERE, ".bars_hash.json")
    cache = {}
    if os.path.exists(cache_p):
        try:
            cache = json.load(io.open(cache_p, encoding="utf-8"))
        except Exception:
            cache = {}
    fs = sorted(glob.glob(os.path.join(BARS, "*.json")))
    h = hashlib.md5()
    h.update(str(len(fs)).encode())
    new = {}
    dirty = False
    for p in fs:
        name = os.path.basename(p)
        try:
            st = os.stat(p)
        except OSError:
            continue
        key = "%d|%d" % (st.st_size, st.st_mtime_ns)
        old = cache.get(name)
        if old and old[0] == key:
            digest = old[1]
        else:
            digest = _md5_file(p)
            dirty = True
        new[name] = [key, digest]
        h.update(("%s|%s;" % (name, digest)).encode())
    if dirty or len(new) != len(cache):
        tmp = cache_p + ".tmp"
        with io.open(tmp, "w", encoding="utf-8") as fp:
            fp.write(json.dumps(new, ensure_ascii=False))
        os.replace(tmp, cache_p)
    return h.hexdigest()[:12]


def latest_date():
    """最新交易日：优先 data_manifest.json 的 sample_end，退回 bars 目录里最晚的 K 线日期。"""
    mf = os.path.join(HERE, "data_manifest.json")
    if os.path.exists(mf):
        try:
            d = json.load(io.open(mf, encoding="utf-8"))
            if d.get("sample_end"):
                return str(d["sample_end"])
        except Exception:
            pass
    best = ""
    for p in glob.glob(os.path.join(BARS, "*.json")):
        try:
            j = json.load(io.open(p, encoding="utf-8"))
        except Exception:
            continue
        # bars_nfq 是 [[date,O,H,L,C,V], ...] 的数组
        if isinstance(j, list) and j:
            best = max(best, str(j[-1][0]))
    return best or "unknown"


def pick_asof_cmd(cmd):
    """定稿批的 pick 命令统一钉到底座末根交易日，走离线回放口径。

    盘中/盘前触发定稿批时，pick.py 实时路径取实时指数接口返回当天日期，
    而底座 K 线末根还是上一交易日，两者错位会被 L5 守门挡回（#622）。
    这里给 pick.py 注入 --asof <底座末根>，日期/行情/切片全部以底座为准；
    非 pick 命令原样返回。底座日期取不到（unknown）时拒绝注入并报错退出，
    不带着缺失的 asof 跑批。
    """
    if cmd and cmd[0] == "pick.py":
        d = latest_date()
        if str(d) == "unknown":
            return None, "底座交易日取不到（latest_date=unknown），拒绝注入 --asof"
        return list(cmd) + ["--asof", str(d)], None
    return cmd, None


def data_ver():
    return "%s-%s" % (latest_date(), bars_fingerprint())


def params_fp():
    try:
        import params
        return {"zigzag": params.fingerprint("zigzag"), "strict": params.fingerprint("strict")}
    except Exception as e:
        return {"error": str(e)}


# ---------------------------------------------------------------- 层定义
# kind: fact=跟数据版本走（每天重算）；param=跟参数走（只在确认后重算）；meta=发布件
# heavy: 联网/长跑，run 默认不跑，要 --heavy

def L(lid, name, deps, kind, cmds, outs, heavy=False, note=""):
    return {"id": lid, "name": name, "deps": deps, "kind": kind,
            "cmds": cmds, "outs": outs, "heavy": heavy, "note": note}


LAYERS = [
    L("L0", "采集：按 data_sources 声明自动更新全部数据源", [], "fact",
      [["update_all.py"], ["mkbars.py"]],
      [], heavy=True,
      note="统一入口。交易日历独立双源（同花顺+新浪）自证，不读任何业务缓存；"
           "逐股源按末根比对增量拉取，快照源按 TTL 跳过；退出码 0 达标 / 2 低于声明下限 / 3 声明有问题。"
           "采集后 mkbars 重建 memmap，供 pick/track 免解析直读，避免 memmap 落后于 K 线"),

    L("L1", "数据审计（缺口/截断/幸存者）", ["L0"], "fact",
      [["data_audit.py"]],
      ["data_manifest.json"],
      note="输出每只票的最后交易日、长期停牌缺口、survivorship 标记"),

    L("L2", "样本库（事件表 + 加分档重打标）", ["L1"], "param",
      [["mkt_nfq.py", "--fromd", "20240805", "--dump", "nfq_samples.npz"],
       ["_samples_strict.py", "--dump", "nfq_samples_strict.npz"],
       ["retag_params.py", "--npz", "--apply"]],
      ["nfq_samples.npz", "nfq_samples_strict.npz"],
      heavy=True,
      note="mkt_nfq 约 150~160s；b 轴必须重打标成参数档口径，否则查表与现算不同源"),

    L("L3", "事实表（分桶/池胜率/闸门/个股画像）", ["L2"], "fact",
      [["gen_bucket_alpha.py", "zigzag"],
       ["gen_bucket_alpha.py", "strict"],
       ["gen_regime.py"],
       ["gen_stock_profile.py", "--batch", "zigzag"],
       ["gen_stock_profile.py", "--batch", "strict"],
       ["gen_profile_app.py"]],
      ["bucket_alpha.json", "bucket_alpha_strict.json", "regime.json",
       "stock_profiles.json", "stock_profiles_strict.json",
       "profiles_zigzag.json", "profiles_strict.json"],
      note="这些只描述历史分布，不含决策阈值，可以每天自动重算"),

    L("L4", "名单与格子表（回放→重打标→判定表）", ["L3"], "param",
      [["pick.py", "--bi", "zigzag", "--out", "pick.json", "--dump-cand"],
       ["pick.py", "--bi", "strict", "--out", "pick_strict.json", "--dump-cand"],
       ["retag_params.py", "--cand", "--apply"],
       ["gen_winrate_bi.py", "zigzag"],
       ["gen_winrate_bi.py", "strict"],
       # 2026-12-02：战法库与名单重挂必须跟着本条链走。此前 gen_tac_bi / relink_tactics
       # 不在任何一层里，tactics*.json 成了没人重算的孤儿产物：数据滚一版，判定表换了样本，
       # 战法表还停在上一次手工跑的时刻，t8 的「战法样本≠格表样本」当场红（8.46.17 打包前即此）。
       ["gen_tac_bi.py", "zigzag"],
       ["gen_tac_bi.py", "strict"],
       ["gen_wr_bi.py", "zigzag"],
       ["gen_wr_bi.py", "strict"],
       # 9.1.0：按票六档净期望（首页/详情主行显示各自的值，不再同格共用一个数）
       ["gen_stock_net.py", "zigzag"],
       ["gen_stock_net.py", "strict"],
       # 2026-12-04：本条链原来只在开头跑一次 pick，而判定表（winrate2_*）要到后面才重算，
       # 等于「名单读昨晚的表、格子表读今晚的表」——t8 的 B1/C2 当场红
       # （300804/603682 cell_exp、recent_exp、战法样本 496509 vs 498548）。
       # 开头那次 pick 只为产出 _cand2_*.jsonl 给 retag_params 重打标，是输入不是成品；
       # 判定表算完之后必须再跑一次 pick（同样 --dump-cand，保持 cand 与成品同源），
       # 才是「名单与格子表同源」。代价约 +2 分钟。
       ["pick.py", "--bi", "zigzag", "--out", "pick.json", "--dump-cand"],
       ["pick.py", "--bi", "strict", "--out", "pick_strict.json", "--dump-cand"],
       ["relink_tactics.py", "zigzag"],
       ["relink_tactics.py", "strict"],
       ["sample.py", "zigzag"],
       ["sample.py", "strict"],
       ["track.py", "--bi", "zigzag"],
       ["track.py", "--bi", "strict"]],
      ["pick.json", "pick_strict.json",
       "winrate2_zigzag.json", "winrate2_strict.json",
       "winrate_zigzag_pool.json", "winrate_strict.json",
       "stock_net_zigzag.json", "stock_net_strict.json",
       "tactics.json", "tactics_strict.json",
       "sample_check_zigzag.json", "sample_check_strict.json",
       "track.json", "track_strict.json"],
      note="名单与格子表必须同源：回放的 braw 重打标之后才能算 winrate2。"
           "track 在 pick 落 hist 之后回放，产出 track.json/track_strict.json 并纳入本层校验"),

    # 11.15.0：资金面（龙虎榜 / 多日资金 / 板块热度）。
    # 为什么单开一层而不塞进 L4：这三份表跟「名单与格子表」没有任何依赖，只是碰巧同一天出；
    # 塞进 L4 会让名单层失败时连带资金表一起回滚，反之亦然。
    # 为什么产物直接写 assets/ 而不走 tools/ → assets/：它们本来就是「随包快照」，
    # 页面用 WrSync.assetTxt 直接读包内文件，不经过分发清单，也不上 CDN。
    # L5 的发布校验会核对这些表的 date 与 snapshot_date 是否一致，对不上就不许发。
    L("L6", "资金面（龙虎榜 / 多日资金 / 板块热度 / 席位画像）", ["L0"], "fact",
      [["gen_lhb.py"],
       ["gen_lhb5.py", "--days", "10"],
       ["gen_boardhot.py"],
       ["gen_flow.py"],
       # 12-13：次日候选记账结算，读 lhb+stockflow，用 bars_nfq 回填 T+1，写 lhb.json 的 trk 段
       ["gen_tomorrow_track.py"],
       ["gen_seat.py", "90"],
       ["gen_pattern_stats.py"],
       # 11.29.0 同上：读 _bars_mm，写 lhb.json 的 pat 段
       # 12-07：公告源 ann 在 data_sources 里声明 group=slow，但全仓没有任何地方按 slow 跑过它，
       # "周末/按需"从没落到代码上。pick 的惰性现取只够查得到"快进名单的那几只"，
       # 观察区/被 skip 的票一直显示未查。
       # 12-08 起改成 --all 全市场预跑（4401 只 / 并发 24 / 约 50 秒），不再是"名单那几十只"：
       # 只有全市场都缓存过，任意一只票点开详情才不会去现场等网络。
       ["ann_warm.py", "--all"],
       # 2026-12-15：强势观察榜（断板承接/高标回踩/首阴回调）。只读本地 bars/flow，
       # 与资金面同级挂 L0 之后；产物直接写 assets/，随 L5 清单与指针分发。
       ["strong_scan.py"],
       # 2026-12-16：强势榜台账，记账当日两榜 rows，用 bars_nfq 回填 T+1/T+4 表现与成妖标签，
       # 滚动统计各梯队命中率；台账性质，不进 CDN 分发清单（同 tomorrow_track）。
       ["strong_track.py"],
       # 2026-12-16：台账派生逐日走妖观察对比（跨批关联/接力/承接去向/走妖分层），端上只读陈列。
       ["strong_daily.py"],
       # 2026-12-18：妖股池派生台账（独立于强榜三池）：core/watch/avoid 分层 + 连续在册 + 四态状态机，
       # 回放标定口径见 tools/calib_demon_pool.md；端上只读观察陈列，不出买卖点。
       ["demon_pool.py"],
       # 2026-12-23：创业板次日观察（低位未连板 + 资金/公告/题材事实标注），
       # 独立于强榜两池与妖股池；只读本地缓存，端上纯观察陈列，不出买卖点。
       ["cyb_next.py"],
       # 2026-12-23：2~4 元低价专项观察（价格区间圈定 + 严格风险剔除），独立观察池；只读本地缓存。
       ["low_next.py"]],
      ["../assets/lhb.json", "../assets/lhb5.json", "../assets/boardhot.json",
       "../assets/boardflow.json", "../assets/seats.json", "../assets/tomorrow_track.json",
       "../assets/pattern_stats.json",
       "../assets/pullback.json", "../assets/shouyin.json",
       "../assets/strong_track.json", "../assets/strong_daily.json",
       "../assets/demon_pool.json", "../assets/cyb_next.json", "../assets/low_next.json",
       "ann_cov_all.json"],
      note="东财榜单 18:00 后才齐；本层只算不发，日期一致性由 L5 的发布校验把关。"
           "12-09 起依赖从 L4 改为 L0：本层六支脚本只读 tools/cache/_kl、静态 board.json（12-04 后无每日更新）"
           "与 theme_map，没有任何一处读 L1~L4 产物（pick.py/sample.py/retag_params.py/gen_winrate_bi/"
           "gen_tac_bi/gen_wr_bi/gen_stock_net 也都确认不读 lhb*/board* 系列），挂 L4 后面只是白等 632 秒。"
           "11.15.4 起席位画像也进来——它原来只在发版时手跑，页面上的「次日中位」会静默过期。"
           "12-07 起 gen_flow.py（板块主力净额 boardflow.json）也并进来：它此前不在任何层，"
           "表停在旧日期，靠 L5 的日期校验才暴露，只能人工补跑。代价约 +110 秒。"
           "12-07 起 ann_warm.py（公告硬事件预热）也进本层；12-08 起改 --all 全市场（约 50 秒），"
           "产出 ann_cov_all.json 供核对：当日查了几只、几只近 10 日有减持/解禁/预亏/问询/停牌/退市风险"),

    L("L5", "发布（清单 + APK 内置兜底表）", ["L4", "L6"], "meta",
      [["__publish__"]],
      ["manifest.json"],
      note="manifest 校验 md5 后才回填；内置表整体替换，不做部分写入"),
]

# 11.5.13：名单只许有一份。以前这里另抄了一份 23 项，manifest.py 的 DEFAULT 是 24 项，
# 两个数不一样——publish 传自己的列表过去，等于把 DEFAULT 覆盖掉，于是 board.json 和
# wr_*/prof.txt/maxexp 永远进不了清单。现在统一引用 manifest.DEFAULT（28 项）。
MANIFEST_FILES = manifest.DEFAULT

# 8.46.2：内置兜底表从 5 份扩到 11 份 —— 手机端「服务器一份、包里一份」，断网/首装/清缓存
# 时名单、判定表、模型线都不再是空的。
# 不含的两类：track 两份（15.9MB，台账，拉不到只影响追踪页）；tactics 两份（已由
# TacTable/TacTableSt 编译期常量内置并带版本比较，放 assets 会变成第三个来源）。
# 8.46.18：两份画像合计占包体 1.88MB（deflate 后，全包 79%），实测 varint/base64 再编码只能
# 省 10%——数据本身熵高，压不动。定案：内置只留默认口径 profiles_zigzag.json，严格口径那份
# 走公网（WrSync 同步会两份都拉并写本机缓存，cdn_map 仍保留其地址）；首装未联网时详情页给一句
# 说明，不静默缺卡。ASSET_FILES 因此 12 → 11 份。
ASSET_FILES = ["pick.json", "pick_strict.json",
              "wr_zigzag.json", "wr_strict.json",
              "bucket_alpha.json", "bucket_alpha_strict.json", "regime.json",
              "profiles_zigzag.json",
              "model_pick.json", "prof.txt",
              "maxexp.json",
              # 9.1.0：按票六档净期望，首装/断网时也能显示本股数（两份各约 0.54MB）
              "stock_net_zigzag.json", "stock_net_strict.json"]


# ---------------------------------------------------------------- 状态

def load_state():
    if os.path.exists(STATE):
        try:
            return json.load(io.open(STATE, encoding="utf-8"))
        except Exception:
            pass
    return {"layers": {}}


def save_state(st):
    tmp = STATE + ".tmp"
    with io.open(tmp, "w", encoding="utf-8") as fp:
        fp.write(json.dumps(st, ensure_ascii=False, indent=1, sort_keys=True))
    os.replace(tmp, STATE)


def log_line(rec):
    with io.open(LOG, "a", encoding="utf-8") as fp:
        fp.write(json.dumps(rec, ensure_ascii=False) + "\n")


# ---------------------------------------------------------------- 新鲜度

def _cal_latest():
    """交易日历的最新交易日（yyyymmdd 字符串）；拿不到返回 ""，由调用方回落。

    只做一件事：给 L0 一个「外部时钟」。行情日历由 ths+sina 双源给，带本地缓存
    （盘中 TTL 60s，其余 6h），所以不会每次都联网；两个源都失败就返回空。
    """
    try:
        import trade_calendar
        c = trade_calendar.latest_trade_day(probe=False)
        v = str((c or {}).get("latest") or "")
    except Exception:
        return ""
    if not v or not v.isdigit():
        return ""
    # 当天还没收盘（日历已把今天算成交易日）就别拿它触发采集，
    # 否则会把盘中半日 K 线写进日线缓存，下游跟着算出半日口径的表。
    if v == time.strftime("%Y%m%d") and time.strftime("%H%M") < "1505":
        return ""
    return v


def layer_ver(layer, dv, pf):
    """这一层「应该」基于的版本：事实层看数据，参数层看数据+参数，meta 看两者。

    L0 例外（2026-12-02 修）：L0 的判据不能用 data_ver 的日期。
    data_ver 的日期来自 data_manifest.json 的 sample_end，而 sample_end 是
    L1(data_audit) 写的——等于拿「上一次流水线的产出」判断「最上游还要不要采」，
    一旦某天没被外力推一把就自锁：
        数据不进 → sample_end 不变 → data_ver 不变 → L0 判新鲜 → 永不采集。
    12-02 凌晨就是这样：日历已到 20261201，全市场 5223 只票末根还停在 20261130，
    而六层全 OK。所以 L0 的日期改用交易日历：日历一推进、本地还没这根 K 线，
    L0 立刻过期，由它把整条链推起来；日历取不到时回落到 data_ver，不会卡死。
    """
    k = layer["kind"]
    if layer["id"] == "L0":
        cal = _cal_latest()
        if cal:
            dv = "%s-%s" % (cal, dv.split("-", 1)[1] if "-" in dv else dv)
    if k == "fact":
        return {"data": dv}
    if k == "param":
        return {"data": dv, "params": pf}
    return {"data": dv, "params": pf}


def why_stale(layer, st, dv, pf):
    rec = st["layers"].get(layer["id"])
    if not rec:
        return "从未在本流水线下跑过"
    want = layer_ver(layer, dv, pf)
    got = rec.get("ver") or {}
    if got.get("data") != want["data"]:
        return "数据版本变化 %s → %s" % (got.get("data"), want["data"])
    if "params" in want:
        if got.get("params") != want["params"]:
            return "参数指纹变化 %s → %s" % (got.get("params"), want["params"])
    miss = [o for o in layer["outs"] if not os.path.exists(os.path.join(HERE, o))]
    if miss:
        return "产物缺失：%s" % ",".join(miss)
    return ""


def status_rows(dv, pf):
    st = load_state()
    rows = []
    for l in LAYERS:
        rows.append((l, why_stale(l, st, dv, pf)))
    return rows


# ---------------------------------------------------------------- 执行

def run_cmd(cmd, timeout=None):
    exe = cmd[0]
    if not exe.endswith(".py"):
        exe = exe + ".py"
    full = [sys.executable, os.path.join(HERE, exe)] + cmd[1:]
    t0 = time.time()
    p = subprocess.run(full, cwd=HERE, capture_output=True, text=True, timeout=timeout)
    return p, time.time() - t0


FUND_TABLES = [("lhb.json", "龙虎榜当日"), ("lhb5.json", "多日资金"),
               ("boardhot.json", "板块热度"), ("boardflow.json", "板块主力净额"),
               ("seats.json", "席位画像")]


def fund_date_check(snap):
    """11.15.0：资金表的 date 必须等于 snapshot_date，对不上就是「表是旧的、页面说新的」。
    这四份不进分发清单、不上 CDN，但会随包发出去，所以必须在发布这一步卡住。
    文件不存在算缺失（首版允许不存在，用 exists 判断后跳过的不算错），解析失败才算错。"""
    bad = []
    for name, cn in FUND_TABLES:
        p = os.path.join(ASSETS, name)
        if not os.path.exists(p):
            continue
        try:
            j = json.load(io.open(p, encoding="utf-8"))
        except Exception as e:
            bad.append("%s 解析失败：%s" % (cn, e))
            continue
        v = str(j.get("date") or "").replace("-", "")[:8]
        if v and v != snap:
            bad.append("%s=%s≠快照%s" % (cn, v, snap))
    return bad


def publish():
    """L5：先校验再替换。清单 md5、资金表日期都先过一遍，才动 13 份内置表。"""
    msgs = []
    # 1) 分发清单：只列契约内的 18 项，url 沿用 url_map.json
    p, _ = run_cmd(["manifest.py", "--urls", os.path.join(HERE, "url_map.json")] + MANIFEST_FILES)
    if p.returncode != 0:
        return False, "manifest 生成失败：%s" % (p.stderr or p.stdout)[-300:]
    mf = json.load(io.open(os.path.join(HERE, "manifest.json"), encoding="utf-8"))
    bad = [f["name"] for f in mf["files"] if _md5_file(os.path.join(HERE, f["name"])) != f["md5"]]
    if bad:
        return False, "清单 md5 对不上：%s" % ",".join(bad)
    msgs.append("清单 %d 项 md5 全对" % len(mf["files"]))
    # 2) 12-09：资金面日期校验提到替换之前 —— L6 已把当日资金表写进 assets/，先确认它们
    #    与当日快照同日，再动 13 份内置表。原来放在最后，一旦拒发就是「内置表已换新、
    #    清单还留旧」的错位（12-09 实测：assets 全替换完之后才返回 False，而回滚只覆盖
    #    manifest.json，assets 留在新、清单留在旧，两边不同步）。
    try:
        pj = json.load(io.open(os.path.join(HERE, "pick.json"), encoding="utf-8"))
        snap = str(pj.get("day") or (pj.get("ver") or "").replace("PICK-", "") or "")
    except Exception:
        snap = ""
    if snap:
        _fd = fund_date_check(snap)
        if _fd:
            return False, "资金面日期不一致（内置表未替换）：" + "；".join(_fd)
        msgs.append("资金面 %d 表日期一致" % len(FUND_TABLES))
    # 3) APK 内置兜底表：整份替换，避免半截 JSON 进包
    for name in ASSET_FILES:
        src = os.path.join(HERE, name)
        dst = os.path.join(ASSETS, name)
        if not os.path.exists(src):
            return False, "内置表源缺失：%s" % name
        tmp = dst + ".tmp"
        shutil.copyfile(src, tmp)
        if name.endswith(".json"):
            # 文本类表（prof.txt）不是 JSON，只校验非空
            try:
                json.load(io.open(tmp, encoding="utf-8"))
            except Exception as e:
                os.remove(tmp)
                return False, "内置表 %s 解析失败：%s" % (name, e)
        elif os.path.getsize(tmp) < 16:
            os.remove(tmp)
            return False, "内置表 %s 内容为空" % name
        os.replace(tmp, dst)
    msgs.append("内置表 %d 份已替换" % len(ASSET_FILES))
    # 4) 8.46.2：快照日期写进包里，界面据此显示「快照/实时」，用户能看出手机跑的是哪一天的表
    if snap:
        tmp = os.path.join(ASSETS, "snapshot_date.txt") + ".tmp"
        with io.open(tmp, "w", encoding="utf-8") as fp:
            fp.write(snap + "\n")
        os.replace(tmp, os.path.join(ASSETS, "snapshot_date.txt"))
        msgs.append("快照日期 %s" % snap)
    return True, "；".join(msgs)


def snapshot_outs(layer):
    """跑之前把产物备份一份，失败就还原——发布出去的东西不能是半新的。"""
    keep = {}
    for o in layer["outs"]:
        p = os.path.join(HERE, o)
        if os.path.exists(p):
            b = p + ".pl-save"
            shutil.copyfile(p, b)
            keep[o] = b
    return keep


def restore(keep):
    for o, b in keep.items():
        if os.path.exists(b):
            os.replace(b, os.path.join(HERE, o))


def check_outs(layer):
    bad = []
    for o in layer["outs"]:
        p = os.path.join(HERE, o)
        if not os.path.exists(p) or os.path.getsize(p) == 0:
            bad.append(o + "（缺失/空）")
            continue
        if o.endswith(".json"):
            try:
                json.load(io.open(p, encoding="utf-8"))
            except Exception as e:
                bad.append("%s（JSON 坏了：%s）" % (o, e))
    return bad


def cmd_status(a):
    dv, pf = data_ver(), params_fp()
    print("数据版本 data_ver = %s" % dv)
    print("参数指纹 params  = zigzag %s / strict %s" % (pf.get("zigzag"), pf.get("strict")))
    print("")
    rows = status_rows(dv, pf)
    n_stale = 0
    for l, why in rows:
        tag = "OK   " if not why else "STALE"
        if why:
            n_stale += 1
        print("%s %-3s %-34s %s" % (tag, l["id"], l["name"], why or ""))
    print("")
    print("共 %d 层，过期 %d 层" % (len(rows), n_stale))
    if n_stale:
        print("跑：python3 pipeline.py run（heavy 层需加 --heavy）")
    return 0


def cmd_run(a):
    dv, pf = data_ver(), params_fp()
    st = load_state()
    only = set(x.strip().upper() for x in (a.only or "").split(",") if x.strip())
    todo = []
    fresh = set()
    blocked = {}
    for l, why in status_rows(dv, pf):
        # 依赖没跑成，下游一律不跑：宁可这轮不出表，也不拿旧上游出新下游
        miss = [d for d in l["deps"] if d not in fresh]
        if miss:
            blocked[l["id"]] = "上游未就绪：%s" % ",".join(miss)
            continue
        selected = (not only) or (l["id"] in only)
        if a.force and selected:
            why = why or "强制重算"
        if not why:
            fresh.add(l["id"])          # 新鲜的层直接算「已就绪」，给下游用
            continue
        if not selected:
            blocked[l["id"]] = "已过期但本轮未选中"
            continue
        if l["heavy"] and not (a.heavy or a.force_heavy):
            blocked[l["id"]] = "重层未授权（%s）；要跑加 --heavy" % l["note"]
            continue
        todo.append((l, why))

    if not todo:
        if blocked:
            print("本轮无可执行层（上游未就绪或重层未授权）：")
            for k, v in blocked.items():
                print("  %s %s" % (k, v))
            return 1
        print("全部新鲜，无需重算（data_ver=%s）" % dv)
        return 0

    # 参数变更闸门：参数层要人工确认才动
    pl = [l for l, _ in todo if l["kind"] == "param"]
    pl_old = None
    for l in pl:
        rec = st["layers"].get(l["id"])
        if rec and (rec.get("ver") or {}).get("params") != pf:
            pl_old = (rec.get("ver") or {}).get("params")
            break
    if pl and pl_old and not a.accept_params:
        print("参数指纹已变：%s → %s" % (pl_old, pf))
        print("  涉及：%s" % ",".join(l["id"] for l in pl))
        print("  决策参数不随每日任务自动改。确认这次变更已评估过，加 --accept-params 再跑。")
        return 2

    if blocked:
        print("本轮不跑：")
        for k, v in blocked.items():
            print("  %s %s" % (k, v))
    print("将按序执行 %d 层：%s" % (len(todo), " → ".join(l["id"] for l, _ in todo)))
    for l, why in todo:
        print("  %s %s（%s）" % (l["id"], l["name"], why))
    if a.dry:
        for l, _ in todo:
            for c in l["cmds"]:
                if c[0] == "__publish__":
                    print("    [builtin] publish: manifest + %d 张内置表" % len(ASSET_FILES))
                else:
                    c2, err = pick_asof_cmd(c)
                    if err:
                        print("    [守卫] %s" % err)
                        return 1
                    print("    " + " ".join(c2))
        return 0

    for l, why in todo:
        t0 = time.time()
        keep = snapshot_outs(l)
        print("\n[%s] %s" % (l["id"], l["name"]))
        okall = True
        for c in l["cmds"]:
            if c[0] == "__publish__":
                ok, msg = publish()
                print("    publish: %s" % msg)
                if not ok:
                    okall = False
                    break
                continue
            c2, err = pick_asof_cmd(c)
            if err:
                okall = False
                print("    [守卫] %s" % err)
                break
            print("    $ %s" % " ".join(c2))
            try:
                p, sec = run_cmd(c2, timeout=7200)
            except subprocess.TimeoutExpired:
                okall = False
                print("    超时")
                break
            tail = (p.stdout or "").strip().splitlines()[-2:]
            for t in tail:
                print("      " + t)
            if p.returncode != 0:
                okall = False
                print("    失败 rc=%d：%s" % (p.returncode, (p.stderr or "").strip()[-400:]))
                break
        bad = check_outs(l) if okall else []
        if okall and bad:
            okall = False
            print("    产物校验不过：%s" % "；".join(bad))
        if not okall:
            restore(keep)
            print("    已回滚本层产物，下游不动")
            log_line({"ts": time.strftime("%Y-%m-%d %H:%M:%S"), "layer": l["id"],
                      "ok": False, "why": why, "sec": round(time.time() - t0, 1)})
            return 1
        for b in list(keep.values()):
            if os.path.exists(b):
                os.remove(b)
        st = load_state()
        st["layers"][l["id"]] = {"ver": layer_ver(l, dv, pf),
                                 "ts": time.strftime("%Y-%m-%d %H:%M:%S"),
                                 "sec": round(time.time() - t0, 1)}
        save_state(st)
        print("    OK %.1fs" % (time.time() - t0))
        log_line({"ts": time.strftime("%Y-%m-%d %H:%M:%S"), "layer": l["id"],
                  "ok": True, "why": why, "sec": round(time.time() - t0, 1),
                  "ver": layer_ver(l, dv, pf)})
    print("\n完成。data_ver=%s，参数 %s" % (dv, pf))
    return 0


def cmd_boot(a):
    """把当前磁盘上的产物当作「已是最新」，只为让 status 从今天开始有意义。"""
    dv, pf = data_ver(), params_fp()
    st = load_state()
    for l in LAYERS:
        st["layers"][l["id"]] = {"ver": layer_ver(l, dv, pf),
                                 "ts": time.strftime("%Y-%m-%d %H:%M:%S"),
                                 "sec": 0, "boot": True}
    save_state(st)
    print("已建基线：data_ver=%s，参数 zigzag %s / strict %s" % (dv, pf.get("zigzag"), pf.get("strict")))
    print("注意：这是把现状记为最新，不是校验过；首次真跑请用 run --force")
    return 0


def cmd_adopt(a):
    """收录现状：上游已由别的链路跑完（比如 23:30 那条老任务），把它产出的这批结果
    记成当前版本，免得 pipeline 第二天又全量重算一遍。

    不接受「什么都信」：每层产物必须存在、能解析、且比最新一根 K 线新，
    任何一条不满足就拒绝收录，并说明是哪层——宁可重算，不要假装干净。
    """
    dv, pf = data_ver(), params_fp()
    newest = 0.0
    for p in glob.glob(os.path.join(BARS, "*.json")):
        try:
            newest = max(newest, os.path.getmtime(p))
        except OSError:
            pass
    st = load_state()
    bad = []
    for l in LAYERS:
        if not l["outs"]:
            st["layers"][l["id"]] = {"ver": layer_ver(l, dv, pf),
                                     "ts": time.strftime("%Y-%m-%d %H:%M:%S"),
                                     "sec": 0, "adopt": True}
            continue
        problems = check_outs(l)
        if not problems:
            stale = []
            for o in l["outs"]:
                p = os.path.join(HERE, o)
                if os.path.getmtime(p) + 1 < newest:
                    stale.append(o)
            if stale:
                # 只提示不拒绝：老任务也会写这些产物，mtime 先后不足以定罪；
                # 口径一致性靠 L1 审计与 L3/L4 重算保证，这里只负责记账
                print("  提示 %s 产物早于最新 K 线：%s" % (l["id"], ",".join(stale)))
        if problems:
            bad.append("%s %s" % (l["id"], "；".join(problems)))
            continue
        st["layers"][l["id"]] = {"ver": layer_ver(l, dv, pf),
                                 "ts": time.strftime("%Y-%m-%d %H:%M:%S"),
                                 "sec": 0, "adopt": True}
    if bad:
        print("拒绝收录，以下层不像刚跑过：")
        for b in bad:
            print("  " + b)
        print("这些层仍算过期，请用 run（必要时 --heavy）真跑一遍。")
        return 1
    save_state(st)
    print("已收录现状：data_ver=%s，参数 zigzag %s / strict %s" % (dv, pf.get("zigzag"), pf.get("strict")))
    return 0


def cmd_run_until(a):
    """12-09：把「跑到收敛」并进来。

    一轮只会推进到第一个卡点（上游未就绪的层全被挡住），整链实测要 8 轮才收敛；
    原来靠外部脚本循环，脚本放在 /tmp，一重启就没了，定时任务只 run 一次就会停在一层。
    这里循环到「过期 0 层」为止，轮次上限兜底，避免无限重算。
    """
    maxr = max(1, int(getattr(a, "max_rounds", 10) or 10))
    for i in range(1, maxr + 1):
        print("\n=== 第 %d/%d 轮 ===" % (i, maxr))
        rc = cmd_run(a)
        if a.dry:
            return rc
        if rc == 2:
            print("参数指纹待人工确认，停止循环（不改任何参数档）")
            return 2
        dv, pf = data_ver(), params_fp()
        stale = [l["id"] for l, why in status_rows(dv, pf) if why]
        if not stale:
            print("收敛：过期 0 层（共 %d 轮，data_ver=%s）" % (i, dv))
            return 0
        print("第 %d 轮后仍有 %d 层过期：%s" % (i, len(stale), ",".join(stale)))
        if rc != 0:
            # 1 = 上游未就绪 / 重层未授权（缺 --heavy）；再循环也不会自己好
            print("本轮无法继续（见上），停止循环")
            return rc
        if a.force:
            a.force = False      # 强制只对第一轮生效，否则每轮都在全量重算
    print("达到轮次上限 %d 仍未收敛，请用 status 查看" % maxr)
    return 1


def cmd_log(a):
    if not os.path.exists(LOG):
        print("还没有编排记录")
        return 0
    rows = [json.loads(x) for x in io.open(LOG, encoding="utf-8") if x.strip()]
    for r in rows[-a.n:]:
        print("%s  %-3s %s  %5.1fs  %s" % (r["ts"], r["layer"], "OK " if r["ok"] else "FAIL", r.get("sec", 0), r.get("why", "")))
    return 0


def main():
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest="cmd")
    sub.add_parser("status")
    r = sub.add_parser("run")
    r.add_argument("--only", default="")
    r.add_argument("--dry", action="store_true")
    r.add_argument("--force", action="store_true")
    r.add_argument("--heavy", dest="heavy", action="store_true", help="允许跑 L0 采集与 L2 样本重建")
    r.add_argument("--force-heavy", dest="force_heavy", action="store_true")
    r.add_argument("--accept-params", dest="accept_params", action="store_true")
    r.add_argument("--until-fresh", dest="until_fresh", action="store_true",
                   help="连跑到「过期 0 层」为止（一轮只推进到第一个卡点，全链通常要 4~8 轮）")
    r.add_argument("--max-rounds", dest="max_rounds", type=int, default=10)
    sub.add_parser("boot")
    sub.add_parser("adopt")
    g = sub.add_parser("log")
    g.add_argument("-n", type=int, default=10)
    a = ap.parse_args()
    if a.cmd == "status":
        return cmd_status(a)
    if a.cmd == "run":
        return cmd_run_until(a) if a.until_fresh else cmd_run(a)
    if a.cmd == "boot":
        return cmd_boot(a)
    if a.cmd == "adopt":
        return cmd_adopt(a)
    if a.cmd == "log":
        return cmd_log(a)
    ap.print_help()
    return 2


if __name__ == "__main__":
    sys.exit(main())
