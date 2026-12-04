# -*- coding: utf-8 -*-
"""把 winrate.json 的整数表同步进两端常量。

  python3 sync_wr.py --java ../src/com/doubao/chanlun/Data.java
  python3 sync_wr.py --py "C:/Users/www/Doubao/stock-panel/fetch.py"
  python3 sync_wr.py --emit wr_ints.json      # 只导出整数表，给另一台机器用
"""
import argparse, json, os, re, sys

HERE = os.path.dirname(os.path.abspath(__file__))
G = ("A", "B", "C")


def load(path=None):
    t = json.load(open(path or os.path.join(HERE, "winrate.json")))
    ints = t["ints"]
    out = dict(WR=[], WRN=[], WRB=[], WS=[], WEXP=[], OWR=[], OEXP=[])
    for g in G:
        out["WR"].append([ints["WR"][g][str(i)] for i in range(5)])
        out["WRN"].append([ints["WRN"][g][str(i)] for i in range(5)])
        out["WS"].append([ints["WS"][g][str(i)] for i in range(5)])
        out["WEXP"].append([ints["WEXP"][g][str(i)] for i in range(5)])
        out["OWR"].append([ints.get("OWR", {}).get(g, ints["WR"][g])[str(i)] for i in range(5)])
        out["OEXP"].append([ints.get("OEXP", {}).get(g, ints["WEXP"][g])[str(i)] for i in range(5)])
    out["WRB"] = [ints["WRB"][str(i)] for i in range(5)]
    return out, t["version"]


def vpat_ints(t):
    """形态档整数表：VPWR[4][4] 胜率、VPN[4] 样本、VPEX[4] 超额(T+1, 0.1pp)"""
    order = ("其他", "缩量涨停", "缩量大涨", "放量")
    wr, n, ex = [], [], []
    for k in order:
        d = t["vpat"].get(k) or {}
        wr.append([int(round(x)) for x in (d.get("wr") or [0, 0, 0, 0])])
        n.append(int(d.get("n", 0)))
        ex.append(int(round((d.get("ex1") or 0) * 10)))
    return wr, n, ex


def java_block(v, version):
    def rows3(name, data, cmt):
        s = "    /** %s（表 %s） */\n    static int[][][] %s = {\n" % (cmt, version, name)
        for gi, g in enumerate(G):
            s += "        {   // %s 档\n" % g
            for row in data[gi]:
                s += "            {%s},\n" % ", ".join(str(x) for x in row)
            s += "        },\n"
        return s + "    };\n"
    s = rows3("WR", v["WR"], "按 (结构档, 加分) 的 T+1~T+4 历史上涨胜率")
    s += "    static int[][] WRN = {\n"
    for gi, g in enumerate(G):
        s += "        {%s},   // %s\n" % (", ".join(str(x) for x in v["WRN"][gi]), g)
    s += "    };\n"
    s += "    static int[][] WRB = {\n"
    for row in v["WRB"]:
        s += "        {%s},\n" % ", ".join(str(x) for x in row)
    s += "    };\n"
    s += rows3("WS", v["WS"], "收缩后胜率（向加分档收缩，样本 <200 的格子用这张）")
    s += rows3("WEXP", v["WEXP"], "同格子期望收益（收盘口径），单位 0.01%（63 = +0.63%）")
    s += rows3("OWR", v.get("OWR", v["WR"]), "次日开盘买入口径的上涨胜率：这才是能成交的价")
    s += rows3("OEXP", v.get("OEXP", v["WEXP"]), "次日开盘买入口径的期望收益，单位 0.01%，排序主键")
    return s


def java_vpat(vp, version):
    wr, n, ex = vp
    s = "    /** 量价形态档 T+1~T+4 胜率（表 %s）：0 其他 / 1 缩量涨停 / 2 缩量大涨 / 3 放量 */\n" % version
    s += "    static int[][] VPWR = {\n"
    names = ("其他", "缩量涨停", "缩量大涨", "放量")
    for i, row in enumerate(wr):
        s += "        {%s},   // %s\n" % (", ".join(str(x) for x in row), names[i])
    s += "    };\n"
    s += "    static int[] VPN = {%s};\n" % ", ".join(str(x) for x in n)
    s += "    /** 相对同日全市场基线的超额胜率 T+1，单位 0.1pp（180 = +18.0pp） */\n"
    s += "    static int[] VPEX = {%s};\n" % ", ".join(str(x) for x in ex)
    return s


def patch_java(path, v, version, vp=None, meta=None):
    import re as _re
    s = open(path, encoding="utf-8").read()
    blk = java_block(v, version)
    chunks = _re.split(r"(?m)^    static int", blk)[1:]
    done = 0
    for ch in chunks:
        nm = ch.split()[1]
        body = ch[ch.index("{") + 1: ch.rindex("\n    };")]
        pat = _re.compile(r"(static int(?:\[\]){2,3} %s = \{)(.*?)(\n    \};)" % nm, _re.S)
        if not pat.search(s):
            print("!! missing", nm)
            continue
        s = pat.sub(lambda m, b=body: m.group(1) + b + m.group(3), s, count=1)
        done += 1
    s = _re.sub(r"（表 \d{8}-nfq\d+）", "（表 %s）" % version, s)
    if meta:
        import re as _re
        for k, val in (("TBL_VER", '"%s"' % version), ("BASE_OV", str(int(round(meta.get("base", 47.7) * 10)))),
                       ("BASE_30", str(int(round(meta.get("base30", 41.3) * 10)))),
                       ("BASE_DAY", '"%s"' % str(meta.get("base30_day", "")))):
            s = _re.sub(r'(static \w+\[?\]?\s*%s\s*=\s*)([^;]+);' % k,
                        lambda m: m.group(1) + val + ";", s, count=1)
    if vp:
        # 形态档表插在 winRate() 之后（winExp() 之前）
        blk = java_vpat(vp, version)
        if "static int[][] VPWR" in s:
            i = s.index("    /** 量价形态档 T+1~T+4 胜率")
            j = s.index("static int[] VPEX", i)
            j = s.index("\n", j) + 1
            s = s[:i] + blk + s[j:]
        else:
            anchor = "    /** 同格子的 T+1~T+4 期望收益"
            s = s.replace(anchor, blk + "\n" + anchor, 1)
    open(path, "w", encoding="utf-8").write(s)
    return len(v["WR"])


def patch_py(path, v, version):
    s = open(path, encoding="utf-8-sig").read()
    b = s.find("WR = {")
    if b < 0:
        raise SystemExit("fetch.py 里找不到 WR 常量")
    start = s.rfind("\n", 0, b) + 1
    # 结束位置：WEXP 或 WS 块之后的第一个空行
    m = re.search(r"\n(WS|WEXP)\s*=\s*", s[b:])
    if not m:
        raise SystemExit("fetch.py 里找不到 WS/WEXP 常量块")
    end = b + m.start()
    blk = ("WR = %s\nWRN = %s\nWRB = %s\nWS = %s\nWEXP = %s\n# 表 %s 由 sync_wr.py 生成\n"
           % (json.dumps(v["WR"]), json.dumps(v["WRN"]), json.dumps(v["WRB"]),
              json.dumps(v["WS"]), json.dumps(v["WEXP"]), version))
    s = s[:start] + blk + s[end:]
    open(path, "w", encoding="utf-8").write(s)


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--json", default=None)
    ap.add_argument("--java", default=None)
    ap.add_argument("--py", default=None)
    ap.add_argument("--emit", default=None)
    a = ap.parse_args()
    v, ver = load(a.json)
    tab = json.load(open(a.json or os.path.join(HERE, "winrate.json")))
    vp = vpat_ints(tab)
    if a.emit:
        wr, n, ex = vp
        mt = tab.get("meta", {})
        json.dump(dict(version=ver, vpwr=wr, vpn=n, vpex=ex,
                       base=int(round(mt.get("base", 47.7) * 10)), base30=int(round(mt.get("base30", 41.3) * 10)),
                       baseday=str(mt.get("base30_day", "")), **v),
                  open(a.emit, "w"), ensure_ascii=False, indent=1)
        print("emit", a.emit)
    if a.java:
        patch_java(a.java, v, ver, vp, tab.get("meta"))
        print("java patched", a.java)
    if a.py:
        patch_py(a.py, v, ver)
        print("py patched", a.py)
    if not (a.emit or a.java or a.py):
        print(json.dumps(dict(version=ver, **v), ensure_ascii=False))
