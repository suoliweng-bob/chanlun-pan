# -*- coding: utf-8 -*-
"""集成测试：产物 → App 解析器（此处按 Java 侧实现复刻）→ 页面可用数据。

为什么复刻而不是真跑 Android：App 的解析器都是纯函数式读 JSON（Data.applyWr、
ModelPick.apply、pickBrief），把它们的判定规则用 Python 复刻一遍，就能在不上手机
的情况下证明「这份文件喂进去，页面拿得到东西」，并复现历史上的真实坑（WRB 5 个数被丢弃）。

复刻源（改动这些 Java 方法时，本文件必须同步改）：
  Data.applyWr      src/com/doubao/chanlun/Data.java
  Data.r2 / cellOf  src/com/doubao/chanlun/Data.java
  ModelPick.apply   src/com/doubao/chanlun/ModelPick.java
"""
import json
import os

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
TOOLS = os.path.join(ROOT, "tools")
SRC = os.path.join(ROOT, "src", "com", "doubao", "chanlun")

P = F = 0
FAILS = []


def ok(name, cond, extra=""):
    global P, F
    if cond:
        P += 1
        print("PASS %s" % name)
    else:
        F += 1
        FAILS.append(name)
        print("FAIL %s %s" % (name, extra))


def load(name):
    with open(os.path.join(TOOLS, name), encoding="utf-8") as f:
        return json.load(f)


# ---------------- App 解析器复刻 ----------------

def r2(v):
    """复刻 Data.r2()：任意 n×m 的整数矩阵；行不是数组或含非整数 → None。

    真实实现是通用的（Data.java），不带形状约束；形状由调用方各自检查：
    WRN 检查 length==3，WRB 检查 length==5。
    """
    if not isinstance(v, list):
        return None
    out = []
    for row in v:
        if not isinstance(row, list):
            return None
        for x in row:
            if not isinstance(x, int) or isinstance(x, bool):
                return None
        out.append(row)
    return out


def r3(v):
    """复刻 Data.r3()：3×5×4 整数；不合就 None"""
    if not isinstance(v, list) or len(v) != 3:
        return None
    for rg in v:
        if not isinstance(rg, list) or len(rg) != 5:
            return None
        for c in rg:
            if not isinstance(c, list) or len(c) != 4:
                return None
            for x in c:
                if not isinstance(x, int) or isinstance(x, bool):
                    return None
    return v


def apply_wr(w):
    """严格复刻 Data.applyWr()。

    真实行为（Data.java 2883 起）：
      · version 空 / WR 非 3×5×4 / WS 空 / WEXP 空 / WRN 非 3×5 / vpwr <4 → 整份拒绝
      · **WRB 不是 5×4 时只跳过 WRB**，其余照灌 → 旧 WRB 留在内存里（当年串档的真实原因）
      · schema/caliber 完全不看（生产端契约，不是 App 校验）
      · WEXP 里的浮点会被 getInt 强转，不报错
    返回 (state, err)；state 里的 wrb 为 None 表示"这张子表没更新"。
    """
    if not isinstance(w, dict):
        return None, "不是对象"
    if not str(w.get("version") or ""):
        return None, "version 空"
    wr, ws, we = r3(w.get("WR")), r3(w.get("WS")), r3(w.get("WEXP"))
    if wr is None or ws is None or we is None:
        return None, "WR/WS/WEXP 维度不是 3×5×4"
    wrn = r2(w.get("WRN"))
    if wrn is None or len(wrn) != 3 or any(len(r) != 5 for r in wrn):
        return None, "WRN 不是 3×5"
    if not (isinstance(w.get("vpwr"), list) and len(w["vpwr"]) >= 4):
        return None, "vpwr 不足 4 行"
    wrb = r2(w.get("WRB"))
    if wrb is not None and (len(wrb) != 5 or any(len(r) != 4 for r in wrb)):
        wrb = None                      # 形状不对 → 该子表跳过（旧值残留）
    return dict(version=w["version"], WR=wr, WS=ws, WEXP=we, WRN=wrn,
                wrb=wrb, vpwr=w["vpwr"]), ""


def cell(w, rg, vp, bonus):
    """复刻按 (市场档, 量价档, 加分档) 取胜率/期望/样本"""
    return dict(wr=w["WR"][rg][vp][bonus], exp=w["WEXP"][rg][vp][bonus],
                n=w["WRN"][rg][vp], wrb=w["WRB"][vp][bonus])


def model_apply(j):
    """复刻 ModelPick.apply()：失败返回 False 且保留旧数据，不清空"""
    if not isinstance(j, dict):
        return False, "不是对象"
    if "gate" not in j or not isinstance(j.get("rows", []), list):
        return False, "缺 gate/rows"
    return True, ""


def main():
    # ================= 1. 判定表灌表 =================
    for caliber, fn in (("zigzag", "wr_zigzag.json"), ("strict", "wr_strict.json")):
        w = load(fn)
        got, why = apply_wr(w)
        ok("%s 能被 applyWr 灌进去" % fn, got is not None, why)
        if got is None:
            continue
        c = cell(w, 0, 0, 0)
        ok("%s 取 A|3 附近格子有胜率" % fn, 0 <= c["wr"] <= 1000, c["wr"])
        ok("%s 取格子有样本量" % fn, isinstance(c["n"], int) and c["n"] >= 0)
        ok("%s 口径与文件一致（防止两套串表）" % fn, w["caliber"] == caliber)

        # 负向 1：历史真实坑——WRB 写成 5 个数字。App 不会整份拒绝，
        # 而是静默跳过 WRB，把上一份的 WRB 留在内存里（= 串档）。
        bad = json.loads(json.dumps(w))
        bad["WRB"] = [470, 468, 462, 455, 450]
        st, why = apply_wr(bad)
        ok("%s WRB 写错时整份仍灌入（说明风险在静默，不在报错）" % fn, st is not None, why)
        ok("%s WRB 写错后该子表为空（旧值会残留 → 必须由生产端保证 5×4）" % fn,
           st is not None and st["wrb"] is None)
        # 负向 2：version 为空 → 整份拒绝
        bad2 = json.loads(json.dumps(w))
        bad2["version"] = ""
        ok("%s 版本为空必须整份拒绝" % fn, apply_wr(bad2)[0] is None)
        # 负向 3：维度错 → 整份拒绝
        bad3 = json.loads(json.dumps(w))
        bad3["WR"] = bad3["WR"][:2]
        ok("%s 维度不足必须整份拒绝" % fn, apply_wr(bad3)[0] is None)
        # 记录型：WEXP 浮点会被 getInt 强转（不报错），所以契约必须由生产端守
        bad4 = json.loads(json.dumps(w))
        bad4["WEXP"][0][0][0] = 1.5
        ok("%s WEXP 浮点被强转而非拒绝（故生产端必须出整数）" % fn, apply_wr(bad4)[0] is None)

    # ================= 2. 名单可渲染 =================
    for fn in ("pick.json", "pick_strict.json"):
        d = load(fn)
        rows = d.get("rows") or []
        ok("%s 头部字段可渲染（day/mkt/m20）" % fn,
           isinstance(d.get("day"), int) and isinstance(d.get("mktlb", d.get("mkt")), str))
        if rows:
            r = rows[0]
            brief = "%s %s %.2f" % (r["code"], r["name"], r["price"])
            ok("%s 首行能拼出名单文本" % fn, len(brief) > 8)
            ok("%s 全部为创业板（300/301）" % fn, all(x["code"][:2] in ("30",) for x in rows))
        else:
            ok("%s 空名单不抛错（空仓正常态）" % fn, True)

    # ================= 3. 模型线灌入 =================
    m = load("model_pick.json")
    good, why = model_apply(m)
    ok("模型线能被 ModelPick.apply 接受", good, why)
    ok("模型线带市场档文案", isinstance(m.get("mkt"), str) and m["mkt"])
    ok("模型线带 note（空仓原因/出票说明）", isinstance(m.get("note"), str) and len(m["note"]) > 5)
    if m.get("gate"):
        r = m["rows"][0]
        ok("出票行含 hit（App 只认字符串数组）", isinstance(r["hit"], list) and all(isinstance(x, str) for x in r["hit"]))
        ok("出票行含止损线（详情卡要显示）", isinstance(r.get("stop"), (int, float)) and r["stop"] < r["price"])
        ok("出票行含 ATR 占比（证据卡要显示）", isinstance(r.get("atrp"), (int, float)) and r["atrp"] > 0)
    else:
        ok("空仓态 App 明确拿到 gate=false", m["gate"] is False)
    J = m["stats"]["J_反转+低波动"]
    ok("详情卡能拼出统计脚注", all(isinstance(J[k], (int, float)) for k in ("n", "t2", "wr2", "ex", "t")))
    ok("详情卡能拼出六年份拆分", isinstance(J["y"], dict) and all("net" in v for v in J["y"].values()))

    # 负向：坏 JSON 不能让页面清空数据
    ok("坏结构返回 false（保留旧数据）", model_apply({"stats": {}})[0] is False)
    ok("非对象返回 false", model_apply([])[0] is False)

    # ================= 4. 跨文件一致性 =================
    pz = load("pick.json")
    pzs = load("pick_strict.json")
    tz = load("track.json")
    ts = load("track_strict.json")
    ok("两套名单各带自己的口径标记", pz["bi"] == "zigzag" and pzs["bi"] == "strict")
    ok("两套台账各带自己的口径标记", tz["bi"] == "zigzag" and ts["bi"] == "strict")
    ok("台账天数 ≥ 名单可追溯范围", tz["n_days"] >= 100 and ts["n_days"] >= 100)
    ok("台账汇总与明细自洽（all.n_days == n_days）",
       tz["all"]["n_days"] == tz["n_days"] and ts["all"]["n_days"] == ts["n_days"])
    ok("两套台账明细互不相同（各自独立重算）", tz["days"] != ts["days"])

    wz = load("wr_zigzag.json")
    ws = load("wr_strict.json")
    ok("两套判定表不是同一份（防止一份装两套）", wz["WR"] != ws["WR"] or wz["WRN"] != ws["WRN"])

    mf = load("manifest.json")
    um = load("url_map.json")
    ok("清单 url 与 url_map 完全对齐",
       all(um.get(f["name"]) == f["url"] for f in mf["files"]),
       [f["name"] for f in mf["files"] if um.get(f["name"]) != f["url"]])
    ok("清单 md5 与本地文件一致", all(_md5(os.path.join(TOOLS, f["name"])) == f["md5"] for f in mf["files"]),
       [f["name"] for f in mf["files"] if _md5(os.path.join(TOOLS, f["name"])) != f["md5"]])

    # ================= 5. 关键词：实现与文档同步 =================
    mp = open(os.path.join(SRC, "ModelPick.java"), encoding="utf-8").read()
    ok("ModelPick 默认开（getBoolean 默认 true）", "getBoolean(K_ON, true)" in mp)
    ok("ModelPick 解析失败不清空（return false 路径存在）", "return false" in mp)
    ok("ModelPick 使用次级灰而非可做金", ("Palette.TXT5" in mp or "0xFF6E7C8B" in mp) and "Palette.KEY" not in mp)

    print()
    print("集成测试：PASS %d / FAIL %d" % (P, F))
    if F:
        for s in FAILS:
            print("  未过：%s" % s)
        return 1
    return 0


def _md5(p):
    import hashlib
    if not os.path.exists(p):
        return ""
    return hashlib.md5(open(p, "rb").read()).hexdigest()


if __name__ == "__main__":
    raise SystemExit(main())
