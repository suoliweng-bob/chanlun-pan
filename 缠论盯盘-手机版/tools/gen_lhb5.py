#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""龙虎榜多日资金追踪产线 → assets/lhb5.json（11.14.0）。

要回答的问题：主力（机构）、游资最近 3 / 5 个交易日，反复做的是哪些票。

数据源与 11.12.0 的 gen_seat.py 相同（东财 datacenter-web 三张榜），
只是聚合口径从「按席位跨 90 日」换成「按票跨 10 日」。

口径红线（页面必须常驻说明，不许只在注释里）：
  1) 这是**上榜口径**。龙虎榜只披露买卖前五席位，真实主力进出可能远大于榜上数字，
     所以 net 是下限，不是全市场主力净额。
  2) **净买不等于建仓**。所以同时给 din（净买为正的天数）与 dout（净卖的天数）：
     三天上榜两次可能是连买，也可能买一天卖一天，只给 net 会被读错。
  3) **席位不等于人**。机构专用 / 沪股通 / 深股通 / 券商总部是通道，同日买卖来自
     不同客户，不参与「游资」统计（这部分单独记 b/o，不并进 y）。
  4) 同一只票同日可能同时挂「当日榜」和「连续三日榜」，金额口径不同。
     按 |BILLBOARD_NET_AMT| 取大的那条当当日净额，把另一种口径的票数记进 bad。
  5) 某日接口无数据（节假日/抖动）→ 该日整天跳过并记进 skipped，**不补 0**。
     补 0 会把「没数据」算成「资金持平」。

用法：
  python3 gen_lhb5.py                 # 从 snapshot_date 起回溯 10 个工作日
  python3 gen_lhb5.py 20261204        # 指定截止日
  python3 gen_lhb5.py 20261204 --days 10
产物：assets/lhb5.json（体积约 250KB）
"""
import datetime
import io
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
ASSETS = os.path.join(ROOT, "assets")
sys.path.insert(0, HERE)

import gen_lhb as G  # noqa: E402  复用 get/allrows/w/short/kind/lianban（同一套 UA/重试）

RN_TOP = "RPT_DAILYBILLBOARD_DETAILSNEW"
RN_BUY = "RPT_BILLBOARD_DAILYDETAILSBUY"
RN_SELL = "RPT_BILLBOARD_DAILYDETAILSSELL"

CHANNEL = ("机构专用", "沪股通专用", "深股通专用", "券商总部")


def plan_days(last, need):
    """从 last 往前取 need 个工作日（节假日靠「当天无数据就跳过」兜住，不另接日历）"""
    d = datetime.date(int(last[:4]), int(last[4:6]), int(last[6:8]))
    out = []
    while len(out) < need:
        if d.weekday() < 5:
            out.append(d.strftime("%Y%m%d"))
        d -= datetime.timedelta(days=1)
    return out[::-1]


def load_board():
    p = os.path.join(ASSETS, "board.json")
    try:
        return json.load(io.open(p, encoding="utf-8"))
    except Exception:
        return {}


def cls(name):
    n = G.short(name)
    if "机构专用" in n:
        return "o"
    if "股通专用" in n:
        return "b"
    if "总部" in n:
        return "o"          # 券商总部并入机构通道：都是聚合口径，不是单个客户
    return "y"


def zh(d):
    return "%s-%s-%s" % (d[:4], d[4:6], d[6:8])


def one_day(d, board):
    """返回 {code: {"nm","net","chg","o","y","b","lb"}}，无数据返回 {}"""
    top = G.allrows(RN_TOP, zh(d))
    if not top:
        return {}
    buy = G.allrows(RN_BUY, zh(d))
    sell = G.allrows(RN_SELL, zh(d))

    out = {}
    bad = 0
    for x in top:
        c = x.get("SECURITY_CODE") or ""
        if not c:
            continue
        net = G.w(x.get("BILLBOARD_NET_AMT"))
        cur = out.get(c)
        if cur is None:
            out[c] = {"nm": x.get("SECURITY_NAME_ABBR") or "",
                      "net": net,
                      "chg": round(x.get("CHANGE_RATE") or 0, 2),
                      "o": 0.0, "y": 0.0, "b": 0.0}
        else:
            # 同票多榜：取金额更大的那条口径，另一条只计数
            bad += 1
            if abs(net) > abs(cur["net"]):
                cur["net"] = net
                cur["chg"] = round(x.get("CHANGE_RATE") or 0, 2)

    for src in (buy, sell):
        for x in src:
            c = x.get("SECURITY_CODE") or ""
            v = out.get(c)
            if v is None:
                continue
            nv = G.w((x.get("BUY") or 0) - (x.get("SELL") or 0))
            v[cls(x.get("OPERATEDEPT_NAME") or "")] += nv

    # 拆分之和不等于榜单净额时，把差额并进 y（其他营业部），保证三个数加起来 = net
    for c, v in out.items():
        diff = round(v["net"] - (v["o"] + v["y"] + v["b"]), 2)
        if abs(diff) > max(2.0, abs(v["net"]) * 0.02):
            v["y"] = round(v["y"] + diff, 2)
            bad += 1
        else:
            v["y"] = round(v["y"] + diff, 2)

    for c, v in out.items():
        v["o"] = round(v["o"], 2)
        v["y"] = round(v["y"], 2)
        v["b"] = round(v["b"], 2)
        v["lb"] = G.lianban(c, v["nm"], zh(d))
        v["bk"] = board.get(c, "")
    return out, bad


def latest_kline_day():
    """默认取数日＝当日最新 K 线日（tools/data_manifest.json 的 sample_end，由 L1 写）。

    12-09 定案：原来读 assets/snapshot_date.txt，而该文件只有 L5 发布成功才写，取数日期
    于是等发布、发布又等取数日期，每天必须手工强制重跑 L6 才推得动。改读 sample_end 断环，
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
    # 11.15.0：原先按「去掉 -- 开头」取位置参数，`--days 10` 里的 10 会被当成日期，
    # 于是 L6 层第一次跑就报「需要 8 位日期」。改成显式扫描，--days 吃掉它的值。
    argv = sys.argv[1:]
    need = 10
    last = ""
    i = 0
    while i < len(argv):
        a = argv[i]
        if a == "--days" and i + 1 < len(argv):
            need = int(argv[i + 1])
            i += 2
            continue
        if a.startswith("--days="):
            need = int(a.split("=")[1])
            i += 1
            continue
        if not a.startswith("--") and not last:
            last = a
        i += 1
    if not last:
        last = latest_kline_day()
    if len(last) != 8:
        print("需要 8 位日期（或 tools/data_manifest.json 里没有 sample_end、assets/snapshot_date.txt 也缺失）")
        return 2

    days = plan_days(last, need)
    board = load_board()
    print("回溯窗口：%s ~ %s（%d 个工作日）" % (days[0], days[-1], len(days)))

    st = {}
    used = []
    skipped = []
    bad_total = 0
    for d in days:
        got, bad = one_day(d, board)
        if not got:
            skipped.append(d)
            print("  %s 无数据，跳过" % d)
            continue
        used.append(d)
        bad_total += bad
        for c, v in got.items():
            cur = st.get(c)
            if cur is None:
                cur = {"nm": v["nm"], "bk": v["bk"], "n": 0, "net": 0.0,
                       "o": 0.0, "y": 0.0, "b": 0.0, "din": 0, "dout": 0, "lb": -1, "d": []}
                st[c] = cur
            cur["n"] += 1
            cur["net"] = round(cur["net"] + v["net"], 2)
            cur["o"] = round(cur["o"] + v["o"], 2)
            cur["y"] = round(cur["y"] + v["y"], 2)
            cur["b"] = round(cur["b"] + v["b"], 2)
            if v["net"] > 0:
                cur["din"] += 1
            elif v["net"] < 0:
                cur["dout"] += 1
            if v["lb"] > cur["lb"]:
                cur["lb"] = v["lb"]
            cur["d"].append([d, v["net"], v["o"], v["b"], v["y"], v["lb"], v["chg"]])
        print("  %s：上榜 %d 只" % (d, len(got)))

    # 席位侧：谁在这几天反复出现（只留出现 >= 2 次的）
    seat = {}
    for d in used:
        for x in G.allrows(RN_BUY, zh(d)):
            nm = G.short(x.get("OPERATEDEPT_NAME") or "")
            if not nm:
                continue
            v = seat.get(nm)
            if v is None:
                v = {"n": 0, "net": 0.0, "st": []}
                seat[nm] = v
            v["n"] += 1
            v["net"] = round(v["net"] + G.w((x.get("BUY") or 0) - (x.get("SELL") or 0)), 2)
            c = x.get("SECURITY_CODE") or ""
            if c and c not in v["st"]:
                v["st"].append(c)
    seat = {k: v for k, v in seat.items() if v["n"] >= 2}
    for v in seat.values():
        v["st"] = v["st"][:12]

    out = {
        "date": used[-1] if used else last,
        "days": used,
        "skipped": skipped,
        "n": len(st),
        "bad": bad_total,
        "st": st,
        "seat": seat,
        "note": "上榜口径：只有进买卖前五的席位才看得见，net 是下限不是全量；净买不等于建仓",
    }
    p = os.path.join(ASSETS, "lhb5.json")
    io.open(p, "w", encoding="utf-8").write(json.dumps(out, ensure_ascii=False, separators=(",", ":")))
    sz = os.path.getsize(p)
    print("写出 %s：%d 只 / %d 席位 / %.1f KB" % (p, len(st), len(seat), sz / 1024.0))
    top = sorted(st.items(), key=lambda kv: -kv[1]["net"])[:5]
    for c, v in top:
        print("  %s %s 上榜%d次 净%+.2f亿 机%.2f 游%.2f 北%.2f" %
              (c, v["nm"], v["n"], v["net"] / 1e4, v["o"] / 1e4, v["y"] / 1e4, v["b"] / 1e4))
    return 0


if __name__ == "__main__":
    sys.exit(main())
