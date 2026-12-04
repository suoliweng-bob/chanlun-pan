#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把追踪样本的 T+2 真实分布一次性统计落盘，生成
   1) tools/basestat.json      —— 供查阅
   2) src/com/doubao/chanlun/BaseStat.java —— 供 App 只读
口径：入池后第 2 个交易日收益 t2(%)，全池样本（含观察区），非「可做」子集。
n < 30 时 App 端不出数。
用法：python3 tools/base_stat.py
"""
import json
import os
import statistics as st

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def box(rows):
    v = [r["t2"] for r in rows if r.get("t2") is not None]
    if not v:
        return {"n": 0}
    return {"n": len(v), "med": round(st.median(v), 2),
            "win": round(sum(1 for x in v if x > 0) / len(v) * 100)}


def main():
    d = json.load(open(os.path.join(ROOT, "tools/track.json"), encoding="utf-8"))
    rows = [r for x in d["days"] for r in (x.get("rows") or [])]
    out = {
        "as_of": max(x["day"] for x in d["days"]),
        "days": d["n_days"],
        "all": box(rows),
        "do": box([r for r in rows if r.get("tag") == "do"]),
        "watch": box([r for r in rows if r.get("tag") == "watch"]),
    }
    json.dump(out, open(os.path.join(ROOT, "tools/basestat.json"), "w", encoding="utf-8"),
              ensure_ascii=False, indent=1)

    a = out["all"]
    java = os.path.join(ROOT, "src/com/doubao/chanlun/BaseStat.java")
    src = u'''package com.doubao.chanlun;

// 由 tools/base_stat.py 用《追踪样本》一次性统计落盘，之后只读；不在运行时计算。
// 口径：入池后第 2 个交易日收益 t2（%%），全池样本，非「可做」子集。
public class BaseStat {
    public static final String AS_OF = "%s";
    public static final int DAYS = %d;
    public static final int N = %d;
    public static final double MED = %s;
    public static final double WIN = %s;

    // n < 30 不出数，避免小样本误导
    public static String line() {
        if (N < 30) return "";
        String m = (MED >= 0 ? "+" : "\\u2212") + String.format("%%.2f", Math.abs(MED));
        return "\\u3010\\u53c2\\u8003\\u3011\\u8fd1 " + DAYS + " \\u65e5\\u540c\\u6c60 " + N + " \\u4f8b\\uff0cT+2 \\u4e2d\\u4f4d "
                + m + "%%\\u3001\\u80dc\\u7387 " + Math.round(WIN) + "%%\\uff08\\u622a\\u81f3 "
                + AS_OF.substring(4, 6) + "-" + AS_OF.substring(6) + "\\uff09";
    }
}
''' % (out["as_of"], out["days"], a["n"], repr(float(a["med"])), repr(float(a["win"])))
    open(java, "w", encoding="utf-8").write(src)
    print(json.dumps(out, ensure_ascii=False))


if __name__ == "__main__":
    main()
