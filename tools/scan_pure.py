#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
POC-04 纯净层扫描（T-03）。

回答两个问题：
  1. 核心算法里到底有多少 android 依赖？分布在哪些类、用了哪几个 API？
  2. 这些依赖是「直接挡住编译」还是「只在个别叶子类身上」？
     ——换句话：能不能不靠 stub，把大部分算法独立编出来。

做法：类级依赖闭包。A 引用 B、B 引用 android.content.Context，
则 A 也算「间接依赖 android」。然后对「闭包内零 android」的类做真实 javac 验证。

用法（在 pc-panel 目录）：
  python3 ../tools/scan_pure.py [--verify]

输出：
  poc/poc-04/依赖矩阵.csv
  poc/poc-04/可独立编译.json    （闭包纯净的类集合）
"""

import json
import os
import re
import shutil
import subprocess
import sys

SRC = "core/src/com/doubao/chanlun"
OUT = "poc/poc-04"
JDK = None
for c in (os.environ.get("JAVA_HOME"), "/home/user/android/jdk-17.0.9+9"):
    if c and os.path.exists(os.path.join(c, "bin", "javac")):
        JDK = c
        break

ANDROID_API = re.compile(r"android\.[A-Za-z0-9_.]+")
# 注释里的类名不是依赖。先剥注释再匹配，否则「文档里提一句」就会被算成强依赖，
# 依赖图会瞬间膨胀成全连接，扫描结果就没有信息量了。
RE_BLOCK = re.compile(r"/\*.*?\*/", re.S)
RE_LINE = re.compile(r"//[^\n]*")


def strip_comments(text):
    text = RE_BLOCK.sub(" ", text)
    return RE_LINE.sub(" ", text)


def load():
    files = sorted(f for f in os.listdir(SRC) if f.endswith(".java"))
    src = {}
    for f in files:
        src[f[:-5]] = open(os.path.join(SRC, f), encoding="utf-8").read()
    return src


def analyze(src):
    names = set(src)
    rows = {}
    for cls, raw in src.items():
        text = strip_comments(raw)
        api = sorted(set(ANDROID_API.findall(text)))
        deps = set()
        for other in names:
            if other == cls:
                continue
            # 同包类引用：类名作为独立标识符出现（排除注释行会让依赖偏少，宁可多算）
            if re.search(r"\b" + re.escape(other) + r"\b", text):
                deps.add(other)
        rows[cls] = {
            "lines": raw.count("\n") + 1,
            "api": api,
            "direct_android": bool(api),
            "deps": sorted(deps),
        }
    return rows


def closure(rows, start):
    seen, stack = set(), [start]
    while stack:
        c = stack.pop()
        if c in seen or c not in rows:
            continue
        seen.add(c)
        for d in rows[c]["deps"]:
            if d not in seen:
                stack.append(d)
    return seen


def main():
    src = load()
    rows = analyze(src)

    # 反向引用（谁依赖我）
    users = {c: [] for c in rows}
    for c, r in rows.items():
        for d in r["deps"]:
            if d in users:
                users[d].append(c)

    clean_sets = {}
    dirty = 0
    for c in sorted(rows):
        cl = closure(rows, c)
        bad = [x for x in cl if rows[x]["direct_android"]]
        if bad:
            dirty += 1
            rows[c]["clone_clean"] = False
            rows[c]["blockers"] = bad
        else:
            rows[c]["clone_clean"] = True
            rows[c]["blockers"] = []
            clean_sets[c] = sorted(cl)

    os.makedirs(OUT, exist_ok=True)
    with open(os.path.join(OUT, "依赖矩阵.csv"), "w", encoding="utf-8-sig") as f:
        f.write("类,行数,直接android,android_API,依赖类数,闭包纯净,阻断来源\n")
        for c in sorted(rows):
            r = rows[c]
            f.write("%s,%d,%s,%s,%d,%s,%s\n" % (
                c, r["lines"], "是" if r["direct_android"] else "否",
                "|".join(r["api"]), len(r["deps"]),
                "是" if r["clone_clean"] else "否",
                "|".join(r["blockers"][:6])))

    # 可独立编译的最大集合：所有「闭包纯净」的类合在一起（并集）
    union = set()
    for s in clean_sets.values():
        union |= set(s)
    with open(os.path.join(OUT, "可独立编译.json"), "w", encoding="utf-8") as f:
        json.dump({"classes": sorted(union),
                   "count": len(union),
                   "total": len(rows)}, f, ensure_ascii=False, indent=1)

    print("类总数 %d ｜ 直接含 android %d ｜ 闭包不纯净 %d ｜ 闭包纯净 %d" % (
        len(rows), sum(1 for r in rows.values() if r["direct_android"]),
        dirty, len(rows) - dirty))
    print("可直接编译的类集合（并集）%d 个" % len(union))
    print("阻断 android 的叶子类 Top：")
    cnt = {}
    for r in rows.values():
        for b in r["blockers"]:
            if rows[b]["direct_android"]:
                cnt[b] = cnt.get(b, 0) + 1
    for k, v in sorted(cnt.items(), key=lambda x: -x[1])[:8]:
        print("   %-16s 挡住 %3d 个类  %s" % (k, v, ",".join(rows[k]["api"][:3])))

    if "--verify" in sys.argv:
        verify(union)


def verify(classes):
    if not JDK:
        print("跳过编译验证：找不到 JDK")
        return
    tmp = os.path.join(OUT, "_verify")
    if os.path.exists(tmp):
        shutil.rmtree(tmp)
    os.makedirs(tmp)
    for c in classes:
        shutil.copy(os.path.join(SRC, c + ".java"), tmp)
    cmd = [os.path.join(JDK, "bin", "javac"), "-encoding", "UTF-8", "-nowarn",
           "-cp", "core/json.jar", "-d", os.path.join(tmp, "out")]
    cmd += [os.path.join(tmp, c + ".java") for c in classes]
    p = subprocess.run(cmd, capture_output=True, text=True)
    if p.returncode == 0:
        print("编译验证 PASS：%d 个类不依赖 stub 直接过" % len(classes))
    else:
        errs = [l for l in p.stderr.splitlines() if ": error:" in l]
        print("编译验证 FAIL：%d 条错误，前 6 条：" % len(errs))
        for l in errs[:6]:
            print("   " + l)
    shutil.rmtree(tmp)


if __name__ == "__main__":
    main()
