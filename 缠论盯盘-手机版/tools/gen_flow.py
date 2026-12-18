# -*- coding: utf-8 -*-
"""板块主力净额产线 → assets/boardflow.json（11.10.0）。

为什么单开一个文件而不塞进 boardhot.json：
  boardhot 是「热度」口径（涨幅/额/占比/涨停四项百分位），跨天可比；
  主力净额是「当日资金」口径，**不能进热度分**（用户明确否过：只有当日值的指标不凑日产榜单）。
  两套口径放两个文件，谁的字段谁能用一目了然，产线也互不拖累。

口径（全部可复算）：
  个股净额 = 新浪 MoneyFlow.ssi_ssfx_flzjtj 的 netamount（当日净额，元；收盘后即全日）
  板块净额 = Σ 成分净额，单位亿元。**会互相抵消**——5 只流入 2 亿、5 只流出 2 亿，加总为 0。
             所以同时给 in（净流入家数）与 n（有数据家数），页面上必须两个一起出现。
  参评门槛 = 板块有数据的成分 >= 5 只（少于 5 只，一个数就能定全局，没有意义）
  主题净额 = 按 board.json 的「个股→板块」唯一归属再映射到主题，不会重复计数
  取不到的票不计入、不补 0（补 0 会把「没数据」算成「资金持平」）

用法：python3 gen_flow.py [YYYYMMDD]
产物：assets/boardflow.json（当日板块净额）、assets/boardflow_hist.json（滚动 20 日板块净额快照）
"""
import concurrent.futures as cf
import io
import json
import os
import sys
import time
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
ASSETS = os.path.join(ROOT, "assets")

MIN_N = 5            # 板块参评门槛（有数据成分数）
HIST_KEEP = 20       # 板块滚动历史保留交易日数（拍板3：统一 20 个交易日，供读取端算进退/节奏/连续）
WORKERS = 8
UA = ("Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) "
      "Chrome/120.0 Mobile Safari/537.36")
URL = ("https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php"
       "/MoneyFlow.ssi_ssfx_flzjtj?daima=%s")


def sym(code):
    c0 = code[:1]
    if c0 in ("6", "9", "5"):
        return "sh" + code
    if c0 in ("4", "8"):
        return "bj" + code
    return "sz" + code


def one(code):
    """→ (code, netamount 元) 或 (code, None)。最多试 2 次，失败就是没有，不猜。"""
    for _ in range(2):
        try:
            req = urllib.request.Request(URL % sym(code), headers={
                "User-Agent": UA,
                "Referer": "https://vip.stock.finance.sina.com.cn/moneyflow/"})
            raw = urllib.request.urlopen(req, timeout=8).read().decode("utf-8", "ignore")
            d = json.loads(raw)
            v = d.get("netamount")
            if v is None:
                return code, None
            return code, float(v)
        except Exception:
            time.sleep(0.05)
    return code, None


def b2c_n(bname, board, got):
    """该板块有资金数据的成分数"""
    return sum(1 for c, b in board.items() if b == bname and c in got)


def update_hist(hist, date, boards, keep):
    """当日板块净额并入滚动历史：同日覆盖、不重复追加，超出 keep 个交易日的旧档剔除。

    只留 mf（净额亿），名次/进退/节奏/连续天数由读取端按序列现算。纯函数，便于离线单测。
    hist: {"ver":..., "days":[{"date":..., "boards":{name: mf}},...]}；返回新 hist。
    """
    if not isinstance(hist, dict) or not isinstance(hist.get("days"), list):
        hist = {"ver": "BOARDFLOW-HIST-1", "days": []}
    snap = {"date": date, "boards": {
        b: v["mf"] for b, v in boards.items()
        if isinstance(v, dict) and "mf" in v}}
    days = [d for d in hist["days"] if d.get("date") != date]
    days.append(snap)
    days.sort(key=lambda d: str(d.get("date", "")))
    hist["days"] = days[-keep:]
    return hist


def latest_kline_day():
    """默认取数日＝当日最新 K 线日（tools/data_manifest.json 的 sample_end，由 L1 写）。

    12-09 定案：原来读 assets/snapshot_date.txt，而该文件只有 L5 发布成功才写，取数日期
    于是等发布、发布又等取数日期，每天必须手工强制重跑才推得动。改读 sample_end 断环，
    取不到再回退 snapshot_date，与旧版行为一致。
    """
    p = os.path.join(HERE, "data_manifest.json")
    try:
        j = json.load(io.open(p, encoding="utf-8"))
        d = str(j.get("sample_end") or "").replace("-", "")[:8]
        if len(d) == 8:
            return d
    except Exception:
        pass
    p = os.path.join(ASSETS, "snapshot_date.txt")
    raw = io.open(p, encoding="utf-8").read().strip() if os.path.exists(p) else ""
    return raw.replace("-", "")[:8]


def main():
    date = sys.argv[1] if len(sys.argv) > 1 else None
    board = json.load(io.open(os.path.join(ASSETS, "board.json"), encoding="utf-8"))
    tmap = json.load(io.open(os.path.join(HERE, "theme_map.json"), encoding="utf-8"))
    b2t = tmap.get("map", {}) if isinstance(tmap, dict) else {}
    if date is None:
        date = latest_kline_day() or time.strftime("%Y%m%d")

    codes = sorted(board.keys())
    cdir = os.path.join(HERE, "cache")
    if not os.path.isdir(cdir):
        os.makedirs(cdir)
    cf_ = os.path.join(cdir, "flow_%s.json" % date)
    got = {}
    if os.path.isfile(cf_):
        try:
            got = {k: float(v) for k, v in json.load(io.open(cf_, encoding="utf-8")).items()}
            print("复用当日明细缓存 %s（%d 只）" % (cf_, len(got)))
        except Exception:
            got = {}
    print("成分 %d 只，开始取净额（%d 线程）…" % (len(codes), WORKERS))
    t0 = time.time()
    done = 0
    with cf.ThreadPoolExecutor(WORKERS) as ex:
        for c, v in ex.map(one, codes if len(got) < len(codes) * 0.9 else []):
            done += 1
            if v is not None:
                got[c] = v
            if done % 500 == 0:
                print("  %d/%d 命中 %d  %.0fs" % (done, len(codes), len(got), time.time() - t0))
        pass
    if got:
        io.open(cf_, "w", encoding="utf-8").write(json.dumps(got, ensure_ascii=False))
    print("取数完成：%d/%d 命中，%.1fs（明细已缓存 %s）"
          % (len(got), len(codes), time.time() - t0, os.path.basename(cf_)))

    # 板块聚合（个股→板块唯一归属）。按板块预先分组，避免逐板块扫全表
    b2c = {}
    for c, bname in board.items():
        b2c.setdefault(bname, []).append(c)

    bsum, bin_, btop, btot = {}, {}, {}, {}
    for bname, cs in b2c.items():
        btot[bname] = len(cs)
        s = 0.0
        n = 0
        pos = 0
        topx = 0.0
        for c in cs:
            v = got.get(c)
            if v is None:
                continue
            n += 1
            s += v
            if v > 0:
                pos += 1
            if abs(v) > topx:
                topx = abs(v)
        if n < MIN_N:
            continue
        bsum[bname] = s
        bin_[bname] = pos
        btop[bname] = topx

    # 额（亿）来自 boardhot，用于算「净额 / 成交额」这个可比口径——小板块按绝对额永远排不上
    amt = {}
    try:
        bh = json.load(io.open(os.path.join(ASSETS, "boardhot.json"), encoding="utf-8"))
        for o in bh.get("boards", []):
            if o.get("name") and o.get("amt"):
                amt[o["name"]] = float(o["amt"])
    except Exception as e:
        print("boardhot 读取失败（mfr 将缺席）：%s" % e)

    boards = {}
    for bname, s in bsum.items():
        mf = round(s / 1e8, 4)
        d = {"mf": mf, "in": bin_[bname], "n": b2c_n(bname, board, got), "tot": btot[bname]}
        # top1：单只最大净额的绝对值 / 板块净额绝对值。>=0.6 说明这板块的钱基本是一只票的，
        # 加总排名会被这一只带偏——页面上必须标出来，否则「板块资金第一」其实是「一只票资金第一」。
        if abs(s) > 1e-6:
            d["top1"] = round(min(1.0, btop[bname] / abs(s)), 3)
        if bname in amt and amt[bname] > 0:
            d["mfr"] = round(mf / amt[bname], 2)
        boards[bname] = d

    # T-74：把「个股明细」也落一份，PC 端才能回答「这钱在哪些票里」。
    # 板块净额本来就是 Σ 成分算出来的，明细落盘后 Σ成分 == mf 就是恒等式，
    # 界面上两个数相加不相等就是 bug，可以直接当断言。
    # 体积：5194 只 × ~20B + 189 个板块的 top3 ≈ 130KB，整包能接受。
    out = {"ver": "STOCKFLOW-1", "d": date, "n": len(got), "s": {}, "b": {}}
    for c, v in got.items():
        out["s"][c] = round(v / 1e8, 4)
    for bname, cs in b2c.items():
        if bname not in bsum:
            continue
        r = sorted([(c, got[c]) for c in cs if c in got], key=lambda x: -x[1])
        out["b"][bname] = {
            "top": [[c, round(v / 1e8, 3)] for c, v in r[:3]],
            "in": bin_[bname], "n": len(r), "tot": btot[bname],
            "mf": round(bsum[bname] / 1e8, 4)}
    io.open(os.path.join(ASSETS, "stockflow.json"), "w", encoding="utf-8").write(
        json.dumps(out, ensure_ascii=False, separators=(",", ":")))
    print("个股明细 -> assets/stockflow.json（%d 只 / %d 板块）" % (len(out["s"]), len(out["b"])))

    # 主题聚合：板块 → 主题（theme_map 的 map），不会重复计数
    tsum, tin, tn = {}, {}, {}
    for bname, s in bsum.items():
        t = b2t.get(bname)
        if not t:
            continue
        tsum[t] = tsum.get(t, 0.0) + s
        tin[t] = tin.get(t, 0) + bin_[bname]
        tn[t] = tn.get(t, 0) + boards.get(bname, {}).get("n", 0)
    themes = {t: {"mf": round(tsum[t] / 1e8, 4), "in": tin.get(t, 0), "n": tn.get(t, 0)}
              for t in tsum}

    out = {"ver": "11.10.0", "date": date, "src": "sina", "stocks": len(codes),
           "got": len(got), "min_n": MIN_N, "boards": boards, "themes": themes}
    p = os.path.join(ASSETS, "boardflow.json")
    io.open(p, "w", encoding="utf-8").write(json.dumps(out, ensure_ascii=False, separators=(",", ":")))
    print("写出 %s：板块 %d / 主题 %d / %d 字节"
          % (p, len(boards), len(themes), os.path.getsize(p)))

    # 滚动板块历史：供读取端算名次进退 / 净额节奏 / 连续天数（与 PC boardhist 同口径）。
    # 同日覆盖不重复追加，超出 HIST_KEEP 日的旧档剔除；写历史失败不影响当日主产物。
    try:
        hist_p = os.path.join(ASSETS, "boardflow_hist.json")
        old = json.load(io.open(hist_p, encoding="utf-8")) if os.path.exists(hist_p) else {}
        hist = update_hist(old, date, boards, HIST_KEEP)
        io.open(hist_p, "w", encoding="utf-8").write(
            json.dumps(hist, ensure_ascii=False, separators=(",", ":")))
        print("板块滚动历史 -> assets/boardflow_hist.json（%d 个交易日）" % len(hist["days"]))
    except Exception as e:
        print("板块滚动历史写出失败（已跳过，不影响主产物）：%s" % e)

    top = sorted(boards.items(), key=lambda kv: -kv[1]["mf"])[:5]
    bot = sorted(boards.items(), key=lambda kv: kv[1]["mf"])[:5]
    print("净流入前 5：", "、".join("%s %+.2f亿(%d/%d)" % (k, v["mf"], v["in"], v["n"]) for k, v in top))
    print("净流出前 5：", "、".join("%s %+.2f亿(%d/%d)" % (k, v["mf"], v["in"], v["n"]) for k, v in bot))


if __name__ == "__main__":
    main()
