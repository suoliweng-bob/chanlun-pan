# -*- coding: utf-8 -*-
"""旧口径胜率表生成器（已废弃，仅留作历史回放）。

⚠ 不要直接运行。本脚本是 8.x 早期的产物，与现在的产线不是同一口径：
  - 输入是 _v2_rows.json / _v2_bars.json，这两个文件早已不再更新；
  - meta.date 硬编码 "2026-11-26"；
  - 加分档用 min(b, 4)（把 4 分与 5 分合并），该口径后来被否决；
  - 不认任何参数，跑起来就整表覆盖 tools/winrate.json，且不带 ints 键。

2026-12-03 有人执行 `python3 gen_winrate.py --help` 想看用法，被它直接覆盖，
正式表（42914 字节 / 2521952 样本 / date=20261201）不可恢复。
因此 9.10.27 起加两道锁：目标已存在时默认拒绝执行；必须显式 --force，
且 --force 也会先按版本备份到 winrate.prev.<ver>.json 再写。

正式表请用：python3 mkt_nfq.py（产线 L2，带质量门、快照与状态文件）。
"""
import json
import os
import sys

from wr_guard import snapshot, atomic_dump

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "winrate.json")
FORCE = "--force" in sys.argv

if os.path.exists(OUT) and not FORCE:
    print("拒绝执行：%s 已存在（%d 字节）。" % (OUT, os.path.getsize(OUT)))
    print("本脚本是旧口径（date 硬编码 2026-11-26、bonus=min(b,4)），运行即整表覆盖且不可恢复。")
    print("正式表请用 mkt_nfq.py；确需旧口径回放请加 --force（会先备份）。")
    sys.exit(2)

rows = json.load(open(os.path.join(HERE, "_v2_rows.json")))
bars = json.load(open(os.path.join(HERE, "_v2_bars.json")))


def fmt(d):
    d = str(d)
    return "%s-%s-%s" % (d[:4], d[4:6], d[6:8]) if len(d) == 8 and d.isdigit() else d


idx = {c: {fmt(x[0]): i for i, x in enumerate(b)} for c, b in bars.items()}
out = []
for r in rows:
    c = r["code"]; b = bars.get(c); i = idx[c].get(fmt(r["date"]))
    if not b or i is None or i + 4 >= len(b):
        continue
    base = b[i][4]
    r["_r"] = {h: (b[i + h][4] / base - 1) * 100 > 0 for h in (1, 2, 3, 4)}
    out.append(r)


def bonus(x):
    b = (1 if 0 <= x["f5"] <= 1 else 0) + (1 if x["nas"] > 1 else 0) + (1 if x["vr"] > 2.5 else 0) \
        + (1 if x["chg"] > 6 else 0) + (1 if x["ind"] > 0 else 0)
    return min(b, 4)


def wr(sub):
    n = len(sub)
    if not n:
        return None
    return dict(n=n, **{str(h): round(sum(1 for x in sub if x["_r"][h]) / n * 100, 1) for h in (1, 2, 3, 4)})


cells = {}; byb = {}; byg = {}
for g in ("A", "B", "C"):
    for bi in range(5):
        s = [x for x in out if x["g"] == g and bonus(x) == bi]
        w = wr(s)
        if w:
            cells["%s|%d" % (g, bi)] = w
for bi in range(5):
    s = [x for x in out if bonus(x) == bi]
    w = wr(s)
    if w:
        byb[str(bi)] = w
for g in ("A", "B", "C"):
    s = [x for x in out if x["g"] == g]
    w = wr(s)
    if w:
        byg[g] = w
tot = wr(out)
tab = dict(cells=cells, byb=byb, byg=byg, overall=tot,
           meta=dict(sample=len(out), stocks=len(bars), date="2026-11-26", legacy=True,
                     note="旧口径历史回放产物，含 legacy=True 标记，不得当作正式表"))
snapshot(OUT)
atomic_dump(tab, OUT)
print("已写入（旧口径，legacy=True）:", OUT)
print("样本", len(out))
print("格子样本量：")
for g in ("A", "B", "C"):
    print(" ", g, [(bi, cells.get("%s|%d" % (g, bi), {}).get("n", 0)) for bi in range(5)])
print("加分行样本：", [(bi, byb.get(str(bi), {}).get("n", 0)) for bi in range(5)])
print("全样本：", tot)
