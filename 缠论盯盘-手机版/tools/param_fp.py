# -*- coding: utf-8 -*-
"""参数指纹（P2-13）：把「会改变净期望表内容」的参数抽出来算一个短指纹。

为什么需要：参数散在 Data.java / PickLocal.java / gen_stock_net.py 三处，
改了参数却忘了重算表，页面上看不出来——表还是旧参数的数，界面显示得像新的。
指纹进表、构建闸门比对，就能在打包前把这种静默不一致挡掉。

只抽「改了必须重算表」的参数。纯展示参数（字号、颜色）不进指纹，
否则每次改 UI 都会让所有表失效。
"""
import hashlib
import io
import json
import os
import re
import time

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
SRC = os.path.join(ROOT, "src", "com", "doubao", "chanlun")

# (名字, 文件, 正则, 组号)。正则必须唯一命中，抽不到就报错——宁可不抽，不能抽错。
SPECS = [
    ("act_on", "Data.java", r"static final int ACT_ON = (\d+);", 1),
    ("cost", "Data.java", r"static final int COST = (\d+);", 1),
    ("cost_pct", "Data.java", r"static final double COST_PCT = ([0-9.]+);", 1),
    ("atr_stop_mul", "Data.java", r"static final double ATR_STOP_MUL = ([0-9.]+);", 1),
    ("atr_tgt_mul", "Data.java", r"r\.atrTgt = Tech\.round2\(pxSt \+ ([0-9.]+) \* r\.atr\);", 1),
    ("div_q", "Data.java", r"if \(r\.divr < ([0-9.]+) && newExtreme\) r\.div = \(down", 1),
    ("div_weak", "Data.java", r"else if \(r\.divr < ([0-9.]+) && newExtreme\) r\.div", 1),
    ("act_on_def", "PickLocal.java", r"ACT_ON_DEF = ([0-9.]+)", 1),
]
SCRIPT_SPECS = [
    ("net_pen", "gen_stock_net.py", r"^PEN\s*=\s*float\(os\.environ\.get\(\"NET_PEN\",\s*\"(-?[0-9.]+)\"\)", 1),
    ("net_maxgap", "gen_stock_net.py", r"^MAXGAP\s*=\s*int\(os\.environ\.get\(\"NET_MAXGAP\",\s*\"(\d+)\"\)", 1),
    ("tier_lo", "gen_stock_net.py", r"cost_i = 0\.50 if amt < ([0-9.]+)", 1),
    ("tier_hi", "gen_stock_net.py", r"else \(0\.30 if amt < ([0-9.]+)", 1),
    # 两个开关也算参数：关掉分档 / 不剔封板，表内容就变了，指纹必须跟着变
    ("tier_on", "gen_stock_net.py", r'os\.environ\.get\("NET_TIER",\s*"([01]?)"\)\s*==\s*"1"', 1),
    ("skip_limit", "gen_stock_net.py", r'os\.environ\.get\("NET_SKIP_LIMIT",\s*"([01]?)"\)\s*==\s*"1"', 1),
]


def _grab(path, pat, grp):
    s = io.open(path, encoding="utf-8").read()
    m = re.search(pat, s, re.M)
    if not m:
        raise RuntimeError("参数抽取失败：%s / %s" % (os.path.basename(path), pat))
    return m.group(grp)


def items():
    out = {}
    for name, fn, pat, grp in SPECS:
        out[name] = _grab(os.path.join(SRC, fn), pat, grp)
    for name, fn, pat, grp in SCRIPT_SPECS:
        out[name] = _grab(os.path.join(HERE, fn), pat, grp)
    return out


def pfp():
    it = items()
    raw = json.dumps(it, sort_keys=True, separators=(",", ":"))
    return hashlib.sha1(raw.encode("utf-8")).hexdigest()[:12], it


def main():
    p, it = pfp()
    out = {"pfp": p, "items": it, "ts": time.strftime("%Y-%m-%d %H:%M")}
    dst = os.path.join(ROOT, "assets", "param_fp.json")
    with io.open(dst, "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False, indent=1)
    print("参数指纹 %s → %s" % (p, dst))
    for k in sorted(it):
        print("  %-12s %s" % (k, it[k]))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
