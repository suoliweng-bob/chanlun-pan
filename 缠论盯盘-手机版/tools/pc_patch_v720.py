# -*- coding: utf-8 -*-
"""电脑端 fetch.py 升级到 v7.20：换不复权新表 + 五项全中按 3 分记。

在 stock-panel 目录执行： python pc_patch_v720.py
依赖同目录的 wr_live.json（由 vm 侧 mkt_nfq.py 生成）。
"""
import io, json, re, os, shutil, sys

HERE = os.path.dirname(os.path.abspath(__file__))
FP = os.path.join(HERE, "fetch.py")
LIVE = os.path.join(HERE, "wr_live.json")

t = json.load(io.open(LIVE, encoding="utf-8"))
s = io.open(FP, encoding="utf-8-sig").read()
if "heat" in s and "五项全中" in s:
    print("already patched")
    sys.exit(0)

shutil.copy(FP, FP + ".bak-v720")

G = ("A", "B", "C")


def d3(key):
    return json.dumps({g: t[key][i] for i, g in enumerate(G)}, ensure_ascii=False)


def setline(name, val):
    global s
    pat = re.compile(r"^%s = .*$" % re.escape(name), re.M)
    if not pat.search(s):
        print("!! missing", name)
        return
    s = pat.sub(lambda m: "%s = %s" % (name, val), s, count=1)


setline("WR", d3("WR"))
setline("WRN", json.dumps({g: t["WRN"][i] for i, g in enumerate(G)}, ensure_ascii=False))
setline("WRB", json.dumps(t["WRB"]))
setline("WS", d3("WS"))
setline("WEXP", d3("WEXP"))
setline("OWR", d3("OWR"))
setline("OEXP", d3("OEXP"))
setline("VPWR", json.dumps(t["vpwr"]))
setline("VPN", json.dumps(t["vpn"]))
setline("VPEX", json.dumps(t["vpex"]))
setline("TBLVER", '"%s"' % t["version"])
setline("BASE_OV", str(t["base"]))
s = re.sub(r"^BASE_30 = .*$", lambda m: "BASE_30 = %d   # 全样本 / 近30日 T+1 基线，单位 0.1pp" % t["base30"], s, count=1, flags=re.M)
# 表版本注释
s = re.sub(r"^# T\+1~T\+4 上涨胜率查表（.*$",
           "# T+1~T+4 上涨胜率查表（%s：2,547,595 条 / 5,189 只，2024-08~2026-11 不复权）" % t["version"],
           s, count=1, flags=re.M)

old = '''        if bchg is not None and bchg > 0:
            bonus += 1
'''
new = '''        if bchg is not None and bchg > 0:
            bonus += 1
        # 五项全中是过热反向信号（次日 35.9% / 净 −1.87%，n=2173）：不加到 4 分，按 3 分记并打标
        heat = 0
        if bonus >= 5:
            bonus = 3
            heat = 1
'''
assert old in s, "找不到加分块"
s = s.replace(old, new, 1)

if '"bonus": bonus' in s:
    s = s.replace('"bonus": bonus', '"bonus": bonus, "heat": heat', 1)
    print("heat 已写进输出字典")
else:
    print("!! 输出字典里没有 \"bonus\": bonus，需手工加 heat")

io.open(FP, "w", encoding="utf-8-sig", newline="\n").write(s)
print("fetch.py patched ->", t["version"], "base", t["base"], "base30", t["base30"])
