# -*- coding: utf-8 -*-
"""龙虎榜席位产线 → assets/lhb.json（11.11.0）。

判什么：一只票上榜当天，买五/卖五席位里「机构 / 北向 / 营业部（游资大户）」各占多少。
判不到什么（写在文档 10 里，代码注释同步）：
  散户没有专用席位，买卖混在普通营业部里，只能用「东财拉萨系」做代理，本版不做；
  私募用机构专用就归机构，用营业部就归营业部，分辨不出；
  只有上榜股有数据（约 1.5%），所以这份表只能做个股的加减分，不能当全市场筛选器。

口径：
  席位性质 = 交易所给的席位名直接判（`机构专用` / `沪股通专用` / `深股通专用` 是字面存在，不是猜）
  其余营业部统一记「游」，是「游资/大户」的合并口径——单看名字分不出是谁，不硬分
  净额 = 该席位 BUY - SELL（万元）；买卖两边同一席位都会出现，聚合时买方表与卖方表各算一次，
         只取「买方表」做性质净额，避免同一笔重复计入
  top1 = 买方最大单席位净买 / 买方净买合计（只在合计 > 0 时有意义，否则 -1）
  prob = 买方净买额加权的 RISE_PROBABILITY_3DAY（该席位历史买后 3 日上涨概率，%）
  取不到就不给（null），不补 0

用法：python3 gen_lhb.py [YYYYMMDD]
产物：assets/lhb.json
"""
import io
import json
import os
import sys
import time
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
ASSETS = os.path.join(ROOT, "assets")

BASE = "https://datacenter-web.eastmoney.com/api/data/v1/get"
RN_TOP = "RPT_DAILYBILLBOARD_DETAILSNEW"
RN_BUY = "RPT_BILLBOARD_DAILYDETAILSBUY"
RN_SELL = "RPT_BILLBOARD_DAILYDETAILSSELL"
UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/120.0 Safari/537.36")
REF = "https://data.eastmoney.com/stock/lhb.html"

# 席位名短化：去掉这些通用词，留下「券商 + 地名」，手机上才放得下一行
DROP = ("证券股份有限公司", "股份有限公司", "有限责任公司", "有限公司",
        "证券营业部", "营业部", "证券", "分公司")


def short(n):
    s = n or ""
    for d in DROP:
        s = s.replace(d, "")
    return s


def kind(n):
    n = n or ""
    if "机构专用" in n:
        return "机"
    if "股通专用" in n:
        return "北"
    return "游"


def get(rn, date, page, size):
    u = ("%s?reportName=%s&columns=ALL&pageNumber=%d&pageSize=%d&source=WEB&client=WEB"
         "&filter=(TRADE_DATE%%3D%%27%s%%27)" % (BASE, rn, page, size, date))
    r = urllib.request.Request(u, headers={"User-Agent": UA, "Referer": REF})
    for k in range(3):
        try:
            b = urllib.request.urlopen(r, timeout=25).read().decode("utf-8", "ignore")
            j = json.loads(b)
            res = j.get("result") or {}
            return res.get("data") or [], int(res.get("count") or 0)
        except Exception as e:
            if k == 2:
                print("  取 %s 失败：%s" % (rn, e))
                return [], 0
            time.sleep(1.5)


def allrows(rn, date, size=500):
    out, page, total = [], 1, None
    while True:
        d, cnt = get(rn, date, page, size)
        if total is None:
            total = cnt
        out += d
        if not d or len(out) >= total or page > 40:
            break
        page += 1
    return out


def w(x):
    """万元，两位"""
    return round((x or 0) / 1e4, 2)



# ===== 11.13.0：连板高度（用日线算，与 gen_seat.py 共用 tools/cache/_kl）=====
# 口径：含当日，从 T 日往前数连续涨停天数；不复权（涨停按当日真实价）。
# 阈值按板块：科创/创业 19.5%、北交所 29.5%、ST 4.8%、其余 9.8%；再留 0.3 个点容差（四舍五入误差）。
KLCACHE = os.path.join(HERE, "cache", "_kl")
IDX = {"000300": "sh000300", "000001": "sh000001", "399001": "sz399001"}
KLINE = "https://web.ifzq.gtimg.cn/appstock/app/kline/kline?param=%s,day,,,340"


def sym(c):
    if c in IDX:
        return IDX[c]
    if c[:1] in "695":
        return "sh" + c
    if c[:1] in "48":
        return "bj" + c
    return "sz" + c


def kline(code):
    p = os.path.join(KLCACHE, code + ".json")
    if os.path.exists(p):
        try:
            return json.load(io.open(p, encoding="utf-8"))
        except Exception:
            pass
    out = {}
    try:
        r = urllib.request.Request(KLINE % sym(code), headers={"User-Agent": UA})
        j = json.loads(urllib.request.urlopen(r, timeout=15).read().decode("utf-8", "ignore"))
        dd = (j.get("data") or {}).get(sym(code)) or {}
        for x in (dd.get("day") or []):
            if len(x) >= 5:
                out[x[0]] = [float(x[1]), float(x[2]), float(x[3]), float(x[4])]
    except Exception:
        out = {}
    if out:
        if not os.path.isdir(KLCACHE):
            os.makedirs(KLCACHE)
        io.open(p, "w", encoding="utf-8").write(json.dumps(out))
    return out


def limit_pct(code, name):
    if "ST" in (name or ""):
        return 4.8
    if code[:2] == "30" or code[:3] == "688":
        return 19.5
    if code[:1] in "48" or code[:2] == "92":
        return 29.5
    return 9.8


def lianban(code, name, d):
    """连板数；无日线或当日不在序列里 → -1（页面显示 --，不写 0）"""
    k = kline(code)
    ds = sorted(k.keys())
    if d not in k or len(ds) < 2:
        return -1
    i = ds.index(d)
    L = limit_pct(code, name)
    n = 0
    j = i
    while j > 0:
        pc = k[ds[j - 1]][1]
        cc = k[ds[j]][1]
        if pc > 0 and (cc / pc - 1) * 100 >= L - 0.3:
            n += 1
            j -= 1
        else:
            break
    return n



def ma20(code, d):
    """11.14.1：收盘相对 MA20 的偏离（%）。战法判定里 MA20 是结构线，
    列表页看不到就得逐只点进去，所以在这里一次算好。
    不足 20 根返回 None（页面显示 --，不当成 0）。"""
    k = kline(code)
    ds = sorted(k.keys())
    if d not in k or len(ds) < 20:
        return None
    i = ds.index(d)
    if i < 19:
        return None
    s = 0.0
    for j in range(i - 19, i + 1):
        s += k[ds[j]][1]
    if s <= 0:
        return None
    return round((k[ds[i]][1] / (s / 20.0) - 1) * 100, 2)

def latest_kline_day():
    """默认取数日＝当日最新 K 线日（tools/data_manifest.json 的 sample_end，由 L1 写）。

    12-09 定案：这里原来读 assets/snapshot_date.txt，而该文件只有 L5 发布成功才写，
    于是同一个进程里「取数日期」等「发布」，而「发布」又等「取数日期」——12-08、12-09
    连续两天卡在同一个环上，必须手工强制重跑 L6 才推得动。sample_end 与发布状态无关，
    改读它即可断环；取不到再回退 snapshot_date，行为与旧版一致。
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
    date = sys.argv[1] if len(sys.argv) > 1 else ""
    if not date:
        date = latest_kline_day()
    d = "%s-%s-%s" % (date[:4], date[4:6], date[6:8])

    top = allrows(RN_TOP, d)
    buy = allrows(RN_BUY, d)
    sell = allrows(RN_SELL, d)
    print("%s：上榜 %d / 买方席位 %d / 卖方席位 %d" % (d, len(top), len(buy), len(sell)))

    meta = {}
    for x in top:
        c = x.get("SECURITY_CODE") or ""
        if not c:
            continue
        meta.setdefault(c, []).append({
            "nm": x.get("SECURITY_NAME_ABBR") or "",
            "chg": round(x.get("CHANGE_RATE") or 0, 2),
            "net": w(x.get("BILLBOARD_NET_AMT")),
            "amt": w(x.get("BILLBOARD_DEAL_AMT")),
            "why": (x.get("EXPLANATION") or x.get("EXPLAIN") or "")[:40],
        })

    bs, ss = {}, {}
    for x in buy:
        bs.setdefault(x.get("SECURITY_CODE") or "", []).append(x)
    for x in sell:
        ss.setdefault(x.get("SECURITY_CODE") or "", []).append(x)

    def dedup(bl, sl):
        """东财：同一席位既进买五又进卖五时，两边各列一条且买卖金额完全相同。
        不按金额去重就会把这一笔算两次（000158 深股通就是这样，凭空多出 +1.5 亿）。
        键用「名 + 席位码 + 买额 + 卖额」，机构专用即使同名也不会被误合并。"""
        seen, nb, ns = set(), [], []
        for x in bl:
            k = (x.get("OPERATEDEPT_NAME"), x.get("OPERATEDEPT_CODE"),
                 x.get("BUY"), x.get("SELL"))
            if k in seen:
                continue
            seen.add(k)
            nb.append(x)
        for x in sl:
            k = (x.get("OPERATEDEPT_NAME"), x.get("OPERATEDEPT_CODE"),
                 x.get("BUY"), x.get("SELL"))
            if k in seen:
                continue
            seen.add(k)
            ns.append(x)
        return nb, ns

    def side(rows, desc):
        """一侧席位（买五或卖五）按性质聚合；返回 (机,北,游) 净额+条数、席位明细"""
        agg = {"机": [0.0, 0], "北": [0.0, 0], "游": [0.0, 0]}
        seats = []
        for x in rows:
            k = kind(x.get("OPERATEDEPT_NAME"))
            net = (x.get("BUY") or 0) - (x.get("SELL") or 0)
            agg[k][0] += net
            agg[k][1] += 1
            seats.append([short(x.get("OPERATEDEPT_NAME")), k, w(net)])
        seats.sort(key=lambda a: -a[2] if desc else a[2])
        return agg, seats

    out = {}
    bad = 0
    for c, ms in meta.items():
        bl = bs.get(c) or []
        sl = ss.get(c) or []
        if not bl and not sl:
            continue
        bl, sl = dedup(bl, sl)
        ba, bseats = side(bl, True)
        sa, sseats = side(sl, False)
        # 买侧加权胜率：只算净买为正的席位
        probs = pos = 0.0
        for x in bl:
            net = (x.get("BUY") or 0) - (x.get("SELL") or 0)
            pv = x.get("RISE_PROBABILITY_3DAY")
            if pv is not None and net > 0:
                probs += float(pv) * net
                pos += net
        bnet = sum(v[0] for v in ba.values())
        top1 = -1.0
        if bnet > 0 and bseats:
            top1 = round(max(0.0, bseats[0][2]) * 1e4 / bnet, 2)
        # 同一只票可能同时挂「当日榜」和「连续三日榜」两条记录，金额口径不同。
        # 席位表是当日口径，所以挑与该票席位合计最接近的那条做展示字段。
        chk = w(sum(v[0] for v in ba.values()) + sum(v[0] for v in sa.values()))
        m = min(ms, key=lambda z: abs(z["net"] - chk))
        if abs(chk - m["net"]) > max(2.0, abs(m["net"]) * 0.02):
            bad += 1
        out[c] = {
            "nm": m["nm"], "chg": m["chg"], "net": m["net"], "amt": m["amt"], "why": m["why"],
            "org": w(ba["机"][0]), "north": w(ba["北"][0]), "brk": w(ba["游"][0]),
            "orgs": w(sa["机"][0]), "norths": w(sa["北"][0]), "brks": w(sa["游"][0]),
            "orgn": ba["机"][1], "northn": ba["北"][1], "brkn": ba["游"][1],
            "top1": top1,
            "prob": round(probs / pos, 1) if pos > 0 else None,
            "lb": lianban(c, m["nm"], d),
            "m20": ma20(c, d),
            "b": bseats[:5], "s": sseats[:5],
        }
    if bad:
        print("  净额自检偏差 %d 只（买五+卖五 ≠ 榜单净额，超过 2%%）" % bad)

    if not out:
        print("当日无上榜数据，不写文件（避免把空表当成「零上榜」）")
        return 1

    res = {"ver": "11.11.0", "date": d, "src": "eastmoney-lhb", "n": len(out), "stocks": out}
    p = os.path.join(ASSETS, "lhb.json")
    io.open(p, "w", encoding="utf-8").write(json.dumps(res, ensure_ascii=False, separators=(",", ":")))
    print("写出 %s：%d 只 / %d 字节" % (p, len(out), os.path.getsize(p)))

    for c, v in sorted(out.items(), key=lambda kv: -abs(kv[1]["net"]))[:3]:
        print("  %s %s 净%+.2f亿 机%+.2f 北%+.2f 游%+.2f top1=%.2f 胜率%s"
              % (c, v["nm"], v["net"] / 1e4, v["org"] / 1e4, v["north"] / 1e4,
                 v["brk"] / 1e4, v["top1"], v["prob"]))
    return 0


if __name__ == "__main__":
    sys.exit(main())
