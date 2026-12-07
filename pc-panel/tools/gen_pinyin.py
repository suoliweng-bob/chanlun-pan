#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
把 assets/names.json 转成 assets/pinyin.json（code -> 大写拼音首字母串）。

为什么要离线生成：
  Java 端不想为了取首字母背一个拼音库（体积 + classpath 变动），
  股票名一年也就变几十次，生成一次存进仓库比运行时算更省。
  产线只读 pinyin.json，不依赖本脚本；只有名表更新后才需要重跑。

依赖：pypinyin（pip install pypinyin）。没装就直接报错退出，不静默降级——
  静默降级会让"首字母搜不到"变成玄学问题，不如在生成这步就断掉。

多音字：用 pypinyin 的默认短语模式，'平安银行' -> payh、'重庆啤酒' -> cqpj、
  '厦门钨业' -> xmwy、'长江电力' -> cjdl，都对。它靠内置词组表判断读音，
  比按单字查表准得多。
"""
import io
import json
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "assets", "names.json")
DST = os.path.join(ROOT, "assets", "pinyin.json")

KEEP = set("ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789")


def main():
    try:
        from pypinyin import lazy_pinyin, Style
    except ImportError:
        sys.stderr.write("缺 pypinyin：python3 -m pip install pypinyin\n")
        return 2

    if not os.path.isfile(SRC):
        sys.stderr.write("找不到 %s\n" % SRC)
        return 2

    names = json.load(io.open(SRC, encoding="utf-8"))["n"]
    out, empty = {}, []
    for code, name in names.items():
        # errors 让非汉字原样返回（TCL、*ST、数字都留着），最后统一过一遍白名单
        raw = lazy_pinyin(name or "", style=Style.FIRST_LETTER, errors=lambda x: x)
        py = "".join(raw).upper()
        py = "".join(ch for ch in py if ch in KEEP)
        if not py:
            empty.append(code)
            continue
        out[code] = py

    doc = {
        "v": 1,
        "src": "pypinyin",
        "n": len(out),
        "p": out,
    }
    with io.open(DST, "w", encoding="utf-8") as f:
        f.write(json.dumps(doc, ensure_ascii=False, sort_keys=True, separators=(",", ":")))
    sys.stdout.write("写出 %s：%d 条（名表 %d，空 %d）\n" % (DST, len(out), len(names), len(empty)))
    for code in empty[:10]:
        sys.stdout.write("  无法取首字母：%s %s\n" % (code, names[code]))
    return 0


if __name__ == "__main__":
    sys.exit(main())
