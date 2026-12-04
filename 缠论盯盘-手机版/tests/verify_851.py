# -*- coding: utf-8 -*-
"""8.5.1：统计依据分两层（今天 / 回顾与体检折叠），内容不丢"""
import io, os, sys
P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ok = fail = 0
def ck(n, c, e=""):
    global ok, fail
    if c: ok += 1; print("PASS", n)
    else: fail += 1; print("FAIL", n, e)
def rd(p): return io.open(os.path.join(P, p), encoding="utf-8").read()

b = rd("build.sh")
ck("版本 166", "--version-code 166" in b)
ck("版本名 8.5.1", '"8.5.1"' in b)

m = rd("src/com/doubao/chanlun/MainActivity.java")
ck("有「今天」首层", "Tint.of(\"今天" in m)
ck("首层只含状态+明细", "PickLocal.statusTxt(this) + \"\\n\\n\" + Data.pickDetail()" in m)
ck("折叠区默认隐藏", "below.setVisibility(View.GONE)" in m)
ck("可展开/收起", "open ? View.GONE : View.VISIBLE" in m)
ck("展开文案 展开›", "展开\\u203a" in m)
ck("收起文案 收起⌣", "收起\\u2303" in m)
for seg in ("PickTrack.execTxt", "PickLocal.reviewTxt", "PickTrack.txt",
            "PickLocal.healthTxt", "GapLocal.txt", "DragonLocal.txt"):
    ck("折叠区仍含 " + seg, seg in m)
ck("样例入口保留", "sampleDialog" in m)
ck("标题仍是统计依据", '"统计依据"' in m)

d = rd("src/com/doubao/chanlun/Data.java")
ck("第三块 dipBlock 仍在", "static void dipBlock" in d)
ck("预判定稿字段仍在", "PKPROV" in d)
print("\n8.5.1：%d PASS / %d FAIL" % (ok, fail))
sys.exit(1 if fail else 0)
