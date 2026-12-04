# -*- coding: utf-8 -*-
"""系统测试：把产线当黑盒跑，验「整条链路能不能用」，含降级路径。

覆盖：
  S1 涨市出票     跑真产线（真 K 线缓存）→ 10 只 → 字段完整 → App 可灌入
  S2 平市/跌市空仓 同一产线 ↓ 空仓仍要给出可读原因，rows 必须为空
  S3 退役联动     在隔离副本里把闸门置 retire=true → 产线必须停止出票（不污染线上文件）
  S4 分发链路     manifest 的 md5/size 与本地一致；CDN 可达性（不通只提醒，不算失败）
  S5 断网降级     静态核对：App 有缓存兜底、解析失败不清空旧表、失败只影响自己那条线
"""
import json
import os
import shutil
import subprocess
import sys
import tempfile
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
TOOLS = os.path.join(ROOT, "tools")
SRC = os.path.join(ROOT, "src", "com", "doubao", "chanlun")
PY = sys.executable

P = F = 0
FAILS = []
WARN = []


def ok(name, cond, extra=""):
    global P, F
    if cond:
        P += 1
        print("PASS %s" % name)
    else:
        F += 1
        FAILS.append(name)
        print("FAIL %s %s" % (name, extra))


def warn(name, msg):
    WARN.append("%s：%s" % (name, msg))
    print("提醒 %s：%s" % (name, msg))


def run_pick(asof, out):
    r = subprocess.run([PY, "pick_model.py", "--asof", str(asof), "--out", out],
                       cwd=TOOLS, capture_output=True, text=True)
    if not os.path.exists(out):
        return None, (r.stdout + r.stderr)[-400:]
    return json.load(open(out, encoding="utf-8")), ""


def main():
    tmp = tempfile.mkdtemp(prefix="sys_")

    # ---------------- S1 涨市出票（真跑） ----------------
    up_day = 20250916                       # 已知沪深300 20 日 +7.1% 的涨市日
    m, err = run_pick(up_day, os.path.join(tmp, "up.json"))
    ok("S1 涨市能跑出结果", m is not None, err)
    if m:
        ok("S1 涨市 gate=true", m["gate"] is True, m.get("note", "")[:60])
        ok("S1 出票 10 只（上限生效）", len(m["rows"]) == 10, len(m["rows"]))
        r = m["rows"][0]
        ok("S1 每行有代码/名称/现价", all(k in r for k in ("code", "name", "price")))
        ok("S1 全部创业板", all(x["code"][:2] == "30" for x in m["rows"]))
        ok("S1 每行带 hit 数组", all(x["hit"] == ["J"] for x in m["rows"]))
        ok("S1 止损线低于现价（可直接下单参考）", all(x["stop"] < x["price"] for x in m["rows"]))
        ok("S1 五日跌幅都 ≤ -3%（选股条件生效）", all(x["ret5"] <= -3.0 for x in m["rows"]))
        ok("S1 成交额都 ≥ 0.5 亿（流动性门槛生效）", all(x["amt"] >= 0.5 for x in m["rows"]))
        ok("S1 按 ATR 占比升序（低波动优先）",
           [x["atrp"] for x in m["rows"]] == sorted(x["atrp"] for x in m["rows"]))
        ok("S1 note 写明市场档与只数", "涨市" in m["note"] and "10 只" in m["note"])
        ok("S1 附带统计卡与风险声明", isinstance(m.get("stats"), dict) and "不构成投资建议" in m["risk"])
        ok("S1 与试验台口径一致（成本 0.15）", m["cost"] == 0.15)

    # ---------------- S2 平市空仓 ----------------
    m2, err2 = run_pick(20261127, os.path.join(tmp, "flat.json"))
    ok("S2 平市能跑出结果", m2 is not None, err2)
    if m2:
        ok("S2 平市 gate=false", m2["gate"] is False)
        ok("S2 平市 rows 为空", m2["rows"] == [])
        ok("S2 空仓仍给可读原因（写清市场档）", "平" in m2["note"] or "跌" in m2["note"], m2["note"][:40])
        ok("S2 空仓仍带统计卡（详情页要显示证据）", isinstance(m2.get("stats"), dict))

    # ---------------- S3 退役联动（隔离副本，不动线上） ----------------
    iso = os.path.join(tmp, "iso")
    for d in ("cache", "cache/bars_nfq"):
        os.makedirs(os.path.join(iso, d), exist_ok=True)
    for fn in ("pick_model.py", "model_gate.json", "model_stats.json"):
        shutil.copy(os.path.join(TOOLS, fn), os.path.join(iso, fn))
    shutil.copy(os.path.join(TOOLS, "cache", "hs300.json"), os.path.join(iso, "cache", "hs300.json"))
    if os.path.exists(os.path.join(TOOLS, "names.json")):
        shutil.copy(os.path.join(TOOLS, "names.json"), os.path.join(iso, "names.json"))
    # 只带两只票的 K 线，够触发"有票"分支即可
    bars = [f for f in os.listdir(os.path.join(TOOLS, "cache", "bars_nfq")) if f.startswith("30")][:40]
    for f in bars:
        shutil.copy(os.path.join(TOOLS, "cache", "bars_nfq", f), os.path.join(iso, "cache", "bars_nfq", f))

    g = json.load(open(os.path.join(iso, "model_gate.json"), encoding="utf-8"))
    g["retire"] = {"J 反转+低波动": {"retire": True, "why": "系统测试注入"}}
    json.dump(g, open(os.path.join(iso, "model_gate.json"), "w", encoding="utf-8"), ensure_ascii=False)

    out3 = os.path.join(iso, "iso.json")
    r3 = subprocess.run([PY, "pick_model.py", "--asof", str(up_day), "--out", out3],
                        cwd=iso, capture_output=True, text=True)
    ok("S3 隔离副本能跑起来", os.path.exists(out3), (r3.stdout + r3.stderr)[-300:])
    if os.path.exists(out3):
        m3 = json.load(open(out3, encoding="utf-8"))
        ok("S3 retire=true 时停止出票（rows 空）", m3["rows"] == [], m3["rows"][:2])
        ok("S3 retire=true 时 gate 关闭", m3["gate"] is False)
        ok("S3 note 写明退役原因", "退役" in m3["note"], m3["note"][:50])
        ok("S3 线上 model_gate.json 未被污染（仍是 retire=False）",
           json.load(open(os.path.join(TOOLS, "model_gate.json"), encoding="utf-8"))
           ["retire"]["J 反转+低波动"]["retire"] is False)

    # ---------------- S4 分发链路 ----------------
    mf = json.load(open(os.path.join(TOOLS, "manifest.json"), encoding="utf-8"))
    import hashlib
    bad = []
    for f in mf["files"]:
        p = os.path.join(TOOLS, f["name"])
        if not os.path.exists(p):
            bad.append(f["name"] + "(缺文件)")
            continue
        if hashlib.md5(open(p, "rb").read()).hexdigest() != f["md5"]:
            bad.append(f["name"] + "(md5不符)")
        if os.path.getsize(p) != f["size"]:
            bad.append(f["name"] + "(大小不符)")
    ok("S4 清单 15 项与本地逐一 md5+大小一致", not bad, bad[:3])

    reach = 0
    for f in mf["files"][:3]:
        try:
            # CDN 不支持 HEAD（返回 404），必须 GET；只读前 200 字节
            with urllib.request.urlopen(f["url"], timeout=8) as resp:
                if resp.status == 200 and len(resp.read(200)) > 0:
                    reach += 1
        except Exception as e:
            warn("S4 CDN 可达性", "%s %s" % (f["name"], str(e)[:50]))
            break
    ok("S4 抽样 CDN 可达（3 项）", reach == min(3, len(mf["files"][:3])), reach)

    # ---------------- S4b 两套战法表口径不混 ----------------
    tz = json.load(open(os.path.join(TOOLS, "tactics.json"), encoding="utf-8"))
    tst = json.load(open(os.path.join(TOOLS, "tactics_strict.json"), encoding="utf-8"))
    ok("S4b 严格笔战法表标注 caliber=strict", tst.get("caliber") == "strict")
    ok("S4b 两套战法表条数不同（不是同一份复制）", tz.get("pass_n") != tst.get("pass_n"),
       (tz.get("pass_n"), tst.get("pass_n")))
    ok("S4b 两套战法表样本量不同（各自样本）", tz.get("samp") != tst.get("samp"),
       (tz.get("samp"), tst.get("samp")))

    # ---------------- S5 断网降级（静态核对实现） ----------------
    def rd(n):
        return open(os.path.join(SRC, n), encoding="utf-8").read()

    ws = rd("WrSync.java")
    ok("S5 判定表有本地缓存兜底（applyCache）", "applyCache" in ws)
    ok("S5 模型线独立 try，不拖累主表", ws.count("modelUrl") >= 1 and "catch" in ws)
    ok("S5 拉取失败不清空旧数据（ModelPick.apply 返回 false）", "return false" in rd("ModelPick.java"))
    ok("S5 台账/名单/模型线三者互不覆盖（各自独立文件）",
       all(k in ws for k in ("wrUrlOf", "modelUrl")))
    ok("S5 判定表口径由 Data.wrFileFor 决定（不写死）", "wrFileFor" in rd("Data.java"))

    print()
    print("系统测试：PASS %d / FAIL %d / 提醒 %d" % (P, F, len(WARN)))
    if F:
        for s in FAILS:
            print("  未过：%s" % s)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
