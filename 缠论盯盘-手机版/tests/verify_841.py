# -*- coding: utf-8 -*-
"""8.4.1 回归：每日块同日对照柱（手机）+ 存档 T+1~T+4 完整性 + 版本闸门"""
import io, json, os, sys, math
P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ok = fail = 0
def ck(name, cond, extra=""):
    global ok, fail
    if cond: ok += 1; print("PASS", name)
    else: fail += 1; print("FAIL", name, extra)
def rd(p): return io.open(os.path.join(P, p), encoding="utf-8").read()

b = rd("build.sh")
ck("版本 164", "--version-code 164" in b)
ck("版本名 8.4.1", '"8.4.1"' in b)

t = rd("src/com/doubao/chanlun/TrackActivity.java")
ck("同日对照柱文案", "同日对照" in t)
ck("超额差值展示", "超额" in t)
ck("超额按正负取色", "x >= 0 ? UP : DN" in t)
ck("无 T+2 时不硬造 0", 'bn.isNull("t2")' in t)
ck("逐笔 T+1~T+4 仍在", "seq(r, " in t and '"t4"' in t)
ck("超跌区未被覆盖", "8.4.0" in t and "u8d85\\u8dcc" in t)

d = json.load(io.open(os.path.join(P, "tools/track.json"), encoding="utf-8"))
ck("20 个交易日", d.get("n_days") == 20 and len(d["days"]) == 20)
nb = sum(1 for x in d["days"] if (x.get("bench") or {}).get("t2") is not None)
ck("bench.t2 覆盖 >=15 天", nb >= 15, nb)
nq = sum(1 for x in d["days"] if (x.get("qual") or {}).get("t2") is not None)
ck("qual.t2 覆盖 >=15 天", nq >= 15, nq)
nrow = sum(len(x.get("rows") or []) for x in d["days"])
ck("名单条数 379", nrow == 379, nrow)
ndo = sum(1 for x in d["days"] for r in (x.get("rows") or []) if r.get("tag") == "do")
ck("可做 18 只", ndo == 18, ndo)
# 越界补值检查：bars>4 时 t4 必须为空（已过持有期不补）
# bars 是截至今天走过的交易日数：<4 时 t4 必须空（宁缺不补），>=4 时 t4 必须有值
bad = [r["code"] for x in d["days"] for r in (x.get("rows") or [])
       if (r.get("bars") or 0) < 4 and r.get("t4") is not None]
ck("不足 T+4 不补值", len(bad) == 0, bad[:3])
bad2 = [r["code"] for x in d["days"] for r in (x.get("rows") or [])
        if (r.get("bars") or 0) >= 4 and r.get("t4") is None]
ck("满 T+4 有值", len(bad2) == 0, bad2[:3])
bad3 = [r["code"] for x in d["days"] for r in (x.get("rows") or [])
        if (r.get("bars") or 0) >= 4 and "已过持有期" not in (r.get("status") or "")]
ck("满 T+4 标已过持有期", len(bad3) == 0, bad3[:3])
# 逐笔首格与 base_close 一致：t1 有值时 t1b 不晚于 t1
ck("双口径字段齐", all(k in (d["days"][0]["rows"][0]) for k in ("t1","t1b","t2","t2b","t3","t3b","t4","t4b","last","lastb")))
ck("dip 组仍在", (d["all"].get("n_dipc") or 0) == 14)

p = rd("tools/pick.py")
ck("超跌规则未回滚", "dip_amt" in p and "sealed" in p)
v = rd("tools/verlog.py")
ck("verlog 可调用", "def cmd_end" in v)

print("\n8.4.1：%d PASS / %d FAIL" % (ok, fail))
sys.exit(1 if fail else 0)
