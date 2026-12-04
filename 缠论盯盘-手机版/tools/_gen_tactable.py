# -*- coding: utf-8 -*-
"""把战法表压成 Java 常量，供手机端本机选股用。

用法：
  python3 _gen_tactable.py            # tactics.json        → TacTable.java（6% 阈值）
  python3 _gen_tactable.py strict     # tactics_strict.json → TacTableSt.java（严格笔）
每条：mkt,blo,bhi,oo(-1=不限),hold,perday,avg,wr,pay,n,d_t,avg_1y ; 条目间 ;
8.43.0：来源从 passed 改为 rows_all（全量档位）。passed 只是过了质量门的标签子集，
拿它当唯一来源等于让质量门决定"某档战法存不存在"——涨市 b4 就是这么消失的。
"""
import json, io, os, sys

BI = (sys.argv[1] if len(sys.argv) > 1 else "zigzag").strip().lower()
SRC = "tactics.json" if BI == "zigzag" else "tactics_strict.json"
CLS = "TacTable" if BI == "zigzag" else "TacTableSt"

P = "/home/user/Doubao/chats/38454381042666754/缠论盯盘-手机版"
d = json.load(io.open(os.path.join(P, "tools", SRC), encoding="utf-8"))
rows = []
for x in (d.get("rows_all") or d["passed"]):
    oo = -1 if x.get("oo") is None else int(x["oo"])
    rows.append("%d,%d,%d,%d,%d,%.3f,%.2f,%.1f,%.2f,%d,%.2f,%.2f" % (
        int(x["mkt"]), int(x["blo"]), int(x["bhi"]), oo, int(x["hold"]),
        float(x["perday"]), float(x["avg"]), float(x["wr"]), float(x["pay"]), int(x["n"]),
        float(x.get("d_t") or 0), float(x.get("avg_1y") or 0)))
body = ";".join(rows)

# 8.43.0：证据线格均表（15 格 × 4 持有期），格式 mkt|b=a1,a2,a3,a4;...
g = d.get("grid") or {}
gn = d.get("grid_n") or {}
gbody = ";".join("%s=%s" % (k, ",".join("%.2f" % float(x) for x in v)) for k, v in sorted(g.items()))
gnbody = ";".join("%s=%s" % (k, ",".join(str(int(x)) for x in v)) for k, v in sorted(gn.items()))
src = u'''package com.doubao.chanlun;

/** 战法库内置表（由 tools/_gen_tactable.py 从 %s 生成，勿手改）
 *  版本 %s ｜ 样本 %d ｜ 在库 %d 条（全量档位，不再只收过门行）｜ 生成口径：市场档×加分档×次日跳空×持有期
 *  每条：mkt,blo,bhi,oo(-1不限),hold,perday,avg,wr,pay,n,d_t,avg_1y */
public class %s {
    public static final String VER = "%s";
    public static final int SAMP = %d;
    /** 每格该持有期的笔均（%%），mkt|b=T1,T2,T3,T4;... 证据线就靠它 */
    public static final String G =
        "%s";
    /** 同上的样本笔数，用来在页面上说明这一格证据有多厚 */
    public static final String GN =
        "%s";
    public static final String T =
        "%s";
}
''' % (SRC, d["ver"], d["samp"], len(rows), CLS, d["ver"], d["samp"], gbody, gnbody, body)

out = os.path.join(P, "src/com/doubao/chanlun/" + CLS + ".java")
io.open(out, "w", encoding="utf-8", newline="\n").write(src)
print("ok", out, len(rows), "rows,", len(body), "chars")
