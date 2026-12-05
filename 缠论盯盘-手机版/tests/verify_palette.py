# -*- coding: utf-8 -*-
"""8.6.0 配色闸门：工程里出现的彩色值必须在 Palette 规范内；深色底只允许低亮度。
规则：max(R,G,B) < 0x66 → 视为背景/标签底色，放行；否则必须是规范语义色。"""
import io, os, re, sys
P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(P, "src", "com", "doubao", "chanlun")
ALLOW = {
    "FFFFFF", "CBD7E2", "BCC9D6", "95A3B1", "7E8B99", "9AA9B8",
    "FFC24B", "FF8A65", "FFA83C", "FF6B6B", "35D98A", "3FC773",
    "B48CE8", "6FD0C0", "C89F6A", "4EA6FF", "E06C75",
    # 11.16.0：两个非语义辅助色入册——此前只被 8 位 ARGB 新规则抓到，长期由「低亮度放行」漏过
    "2E7D5B",   # HOLD 持有中到期条（深绿，明确不表示跌，R5 不适用）
    "8FA3C8",   # GRID K 线网格线（半透明灰蓝辅助线，不承载语义）
}
bad = {}
for f in sorted(os.listdir(SRC)):
    if not f.endswith(".java"):
        continue
    s = io.open(os.path.join(SRC, f), encoding="utf-8").read()
    # 8.40.8：连 8 位 ARGB 一起查——以前只抓 0xFF 前缀，半透明色换个 alpha 就能绕过
    for m in re.findall(r"0x(?:[0-9A-Fa-f]{2})?([0-9A-Fa-f]{6})\b", s):
        v = m.upper()
        if v in ALLOW:
            continue
        r, g, b = int(v[0:2], 16), int(v[2:4], 16), int(v[4:6], 16)
        if max(r, g, b) < 0x66:
            continue          # 背景/标签底色
        bad.setdefault(v, []).append(f)
print("规范内语义色 %d 个" % len(ALLOW))
if bad:
    print("FAIL 以下色值不在规范内：")
    for k, v in sorted(bad.items()):
        print("  #%s  ← %s" % (k, ",".join(sorted(set(v)))))
    print("PASS 0 / FAIL 1")
    sys.exit(1)
print("PASS 1 / FAIL 0")
print("PASS 全部彩色值都在 Palette 规范内")
