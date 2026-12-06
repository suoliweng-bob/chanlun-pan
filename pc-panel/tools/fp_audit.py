#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
fp 审计：检查"判定相关常量"有没有漏进 Journal.fpParts()。

为什么要有这个脚本：
    fp 是对外承诺——fp 不变就代表"这一轮和上一轮用的是同一套口径"。
    但 fp 是手写清单，加了新阈值忘了往里塞，承诺就悄悄失效了：
    golden 只锁 3 只票的输出，改一个阈值如果没让这 3 只翻档，一点痕迹都不留。
    所以每次动判定代码后跑一遍，漏项当场报出来。

用法：
    python3 tools/fp_audit.py            # 只审计，问题项 exit 1
    python3 tools/fp_audit.py -v         # 顺带列出已覆盖项

审计范围：
    只审计 JUDGE_FILES 里的常量——这些类的数值会改变池子/判定输出。
    抓取批量、存储上限、界面条数这类（如 PAR、SETTLE_BATCH）不影响结论，
    写进 fp_white.txt 豁免并注明理由。
"""
import io
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)                      # pc-panel
SRC = os.path.join(ROOT, "core", "src", "com", "doubao", "chanlun")
JOURNAL = os.path.join(ROOT, "core", "Journal.java")

# 这些类的数值直接影响"谁能进池子 / 判成什么档"
JUDGE_FILES = [
    "Data.java", "Opt.java", "AutoCand.java", "BiEngine.java",
    "DataPrev.java", "Tech.java", "PickLocal.java", "PickTrack.java",
]

NUM_DECL = re.compile(
    r"static\s+final\s+(?:double|int|long|float)\s+([A-Z][A-Z0-9_]*)\s*=")
# 一行声明多个：static final double A = 1.0, B = 2.0;
MULTI = re.compile(r",\s*([A-Z][A-Z0-9_]*)\s*=")
PUT = re.compile(r'm\.put\(\s*"([^"]+)"\s*,\s*([^;]+?)\)\s*;')


def consts_of(path):
    s = io.open(path, encoding="utf-8").read()
    out = []
    for m in NUM_DECL.finditer(s):
        out.append(m.group(1))
        # 同一行后面跟着的 , NAME =
        tail = s[m.end():s.find(";", m.end())]
        for m2 in MULTI.finditer(tail):
            out.append(m2.group(1))
    # 去重保序
    seen, res = set(), []
    for n in out:
        if n not in seen:
            seen.add(n)
            res.append(n)
    return res


def fp_puts():
    s = io.open(JOURNAL, encoding="utf-8").read()
    i = s.find("fpParts()")
    j = s.find("return m;", i)
    body = s[i:j]
    rows = []
    for m in PUT.finditer(body):
        rows.append((m.group(1), m.group(2).strip()))
    return rows


def whites():
    p = os.path.join(HERE, "fp_white.txt")
    if not os.path.exists(p):
        return {}
    w = {}
    for ln in io.open(p, encoding="utf-8"):
        ln = ln.strip()
        if not ln or ln.startswith("#"):
            continue
        parts = ln.split(None, 1)
        w[parts[0]] = parts[1] if len(parts) > 1 else ""
    return w


def main():
    verbose = "-v" in sys.argv
    puts = fp_puts()
    keys = [k for k, _ in puts]
    dup = sorted({k for k in keys if keys.count(k) > 1})
    # 取值表达式里可能是一串点号（BiEngine.ZzBiEngine.PCT），
    # 必须逐个常量做 ".NAME" 匹配，不能靠 finditer 扫——它匹配完 A.B 后不会再看 B.C。
    allc, _ = [], {}
    for f in JUDGE_FILES:
        p = os.path.join(SRC, f)
        if os.path.exists(p):
            for c in consts_of(p):
                allc.append((c, f))
    covered = set()
    for _, expr in puts:
        for c, _f in allc:
            if re.search(r"\.%s\b" % re.escape(c), expr):
                covered.add(c)
        m = re.match(r"^([A-Z][A-Z0-9_]*)$", expr)
        if m:
            covered.add(m.group(1))

    white = whites()
    total, missing, whited = 0, [], []
    for f in JUDGE_FILES:
        p = os.path.join(SRC, f)
        if not os.path.exists(p):
            print("!! 文件不存在：%s" % f)
            continue
        for c in consts_of(p):
            total += 1
            if c in covered:
                if verbose:
                    print("  ok   %-16s %s" % (c, f))
            elif c in white:
                whited.append((c, f))
            else:
                missing.append((c, f))

    print("fp 覆盖 %d 项常量 / 审计范围内共 %d 项 / 豁免 %d 项"
          % (len(covered), total, len(whited)))
    if dup:
        print("\n!! fpParts 里 key 重复（后写的会覆盖前面的，等于前面的没进 fp）：")
        for k in dup:
            print("   - %s" % k)
    if missing:
        print("\n!! 未进 fp 且未豁免（判定口径会静默变化）：")
        for c, f in missing:
            print("   - %-16s %s" % (c, f))
        print("\n   确认无关 → 加进 tools/fp_white.txt 并写理由；"
              "确实影响判定 → 补进 Journal.fpParts()。")
    if whited and verbose:
        print("\n豁免：")
        for c, f in whited:
            print("   - %-16s %s  # %s" % (c, f, white.get(c, "")))
    if dup or missing:
        return 1
    print("PASS 判定常量无漏项")
    return 0


if __name__ == "__main__":
    sys.exit(main())
