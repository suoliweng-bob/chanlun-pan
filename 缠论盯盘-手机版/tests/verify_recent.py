# -*- coding: utf-8 -*-
"""v7.28.32 近一年窗口体检表一致性校验（手机 Data.java ↔ tools/wr_live.json）。

只做静态比对，不联网：常量抄错/表没跟上，这里必须先炸。
"""
import io, json, os, re, sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
SRC = os.path.join(ROOT, "src", "com", "doubao", "chanlun", "Data.java")
LIVE = os.path.join(ROOT, "tools", "wr_live.json")

R = []


def ck(name, cond, detail=""):
    R.append((bool(cond), name, detail))
    print(("PASS " if cond else "FAIL ") + name + (" " + detail if detail else ""))


def mat(src, name):
    m = re.search(r"static int\[\]\[\] " + name + r" = \{(.*?)\n    \};", src, re.S)
    if not m:
        return None
    return [[int(x) for x in re.findall(r"-?\d+", row)] for row in m.group(1).split("\n") if "{" in row]


def main():
    src = io.open(SRC, encoding="utf-8").read()
    live = json.load(io.open(LIVE, encoding="utf-8"))
    rg, rgw = mat(src, "RG"), mat(src, "RGW")
    rgn = re.search(r"static int\[\] RGN = \{([^}]*)\}", src)
    rgn = [int(x) for x in re.findall(r"\d+", rgn.group(1))] if rgn else None
    ck("RG 是 5×4", rg is not None and len(rg) == 5 and all(len(r) == 4 for r in rg))
    ck("RGW 是 5×4", rgw is not None and len(rgw) == 5 and all(len(r) == 4 for r in rgw))
    ck("RGN 是 5 个", rgn is not None and len(rgn) == 5)
    ck("RG 与 wr_live 一致", rg == live["rg"], str(rg))
    ck("RGW 与 wr_live 一致", rgw == live["rgw"])
    ck("RGN 与 wr_live 一致", rgn == live["rgn"])
    ck("RGD=250", "static int RGD = 250;" in src)
    ck("RGCUT 有值", 'static String RGCUT = "%s";' % live["rgcut"] in src)

    # 降级门口径：净 = 毛 − COST(15)，<=0 视为窗口老化
    cost = int(re.search(r"static final int COST = (\d+);", src).group(1))
    ck("COST=15", cost == 15, str(cost))
    stale = [(bi, k + 1) for bi in range(5) for k in range(4) if rg[bi][k] - cost <= 0]
    alive = [(bi, k + 1) for bi in range(5) for k in range(4) if rg[bi][k] - cost > 0]
    ck("老化格数 > 0（门真的会触发）", len(stale) > 0, "老化 %d 格 / 有效 %d 格" % (len(stale), len(alive)))
    ck("加分4 近一年 T+4 仍为正", rg[4][3] - cost > 0, "净 %+.2f%%" % ((rg[4][3] - cost) / 100.0))
    ck("加分2 近一年 T+4 已为负", rg[2][3] - cost <= 0, "净 %+.2f%%" % ((rg[2][3] - cost) / 100.0))
    ck("近一年不入净期望（DetailActivity 只做降级）",
       "if (stale) {" in io.open(os.path.join(ROOT, "src", "com", "doubao", "chanlun", "DetailActivity.java"),
                                   encoding="utf-8").read())
    p = sum(1 for okk, _, _ in R if okk)
    print("\n合计：PASS %d / FAIL %d" % (p, len(R) - p))
    return 0 if p == len(R) else 1


if __name__ == "__main__":
    sys.exit(main())
