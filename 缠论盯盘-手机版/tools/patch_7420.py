# -*- coding: utf-8 -*-
"""7.42.0：观察行压缩成四项（代码名/价幅/结构加分/t 与日均），去掉 why 长句与净期望。"""
import io, re, sys

R = "/home/user/Doubao/chats/38454381042666754/缠论盯盘-手机版/src/com/doubao/chanlun/"

# 1) GateB：加紧凑 brief
p = R + "GateB.java"
s = io.open(p, encoding="utf-8").read()
if "briefS" not in s:
    old = '''    static String brief(int st, int b) {'''
    new = '''    /** 观察行用的最紧凑写法：t1.0 +0.28% */
    static String briefS(int st, int b) {
        int[] r = of(st, b);
        if (r == null) return "";
        return "t" + Data.fmt(r[1] / 10.0, 1) + " " + (r[0] >= 0 ? "+" : "") + Data.fmt(r[0] / 100.0, 2) + "%";
    }

    static String brief(int st, int b) {'''
    assert old in s
    s = s.replace(old, new, 1)
    io.open(p, "w", encoding="utf-8").write(s)
    print("GateB ok")

# 2) PickLocal：输出 dts
p = R + "PickLocal.java"
s = io.open(p, encoding="utf-8").read()
if '"dts"' not in s:
    old = '''                o.put("dt", GateB.brief(st, b));'''
    new = '''                o.put("dt", GateB.brief(st, b));
                o.put("dts", GateB.briefS(st, b));'''
    assert old in s
    s = s.replace(old, new, 1)
    io.open(p, "w", encoding="utf-8").write(s)
    print("PickLocal ok")

# 3) Data：观察行独立拼装
p = R + "Data.java"
s = io.open(p, encoding="utf-8").read()
old = '''                if (o.optInt("ok") == 1) {
                    PKROW_OK.add(line);
                } else {
                    int cut = line.indexOf("\\n    ");   // 观察票不带买法/持有期
                    PKROW_W.add(cut > 0 ? line.substring(0, cut) : line);
                }'''
new = '''                if (o.optInt("ok") == 1) {
                    PKROW_OK.add(line);
                } else {
                    // 7.42.0 观察行压成四项：位置 / 结构档 / 日级 t 与日均；不写净期望、不写 why 长句
                    int t2 = o.optInt("t1"), b2 = o.optInt("b");
                    String c2 = t2 == 0 ? "A" : (t2 == 1 ? "B" : "C");
                    String bf = o.optString("dts", "");
                    if (bf.isEmpty()) bf = o.optString("dt", "");
                    PKROW_W.add(o.optString("code") + " " + o.optString("name")
                            + " " + fmt(o.optDouble("price"), 2) + " " + pctTxt(o.optDouble("ch"))
                            + " ｜ " + c2 + b2 + " ｜ " + (bf.isEmpty() ? "无日级样本" : bf) + " ？");
                }'''
assert old in s, "applyPick block not found"
s = s.replace(old, new, 1)

old2 = '''            b.append("\\n\\n【观察 ").append(PKROW_W.size()).append(" 只】日级不显著，只列位置，不给买卖指令");'''
new2 = '''            b.append("\\n\\n【观察 ").append(PKROW_W.size()).append(" 只】日级不显著，只列位置与 t 值；"
                    + "标「？」为不确定，不给买卖指令；单只原因见该票详情");'''
assert old2 in s
s = s.replace(old2, new2, 1)

old3 = '''            for (int i = 0; i < PKROW_W.size(); i++) b.append("\\n").append(i + 1).append(". ").append(PKROW_W.get(i));'''
new3 = '''            int wmax = Math.min(PKROW_W.size(), 12);
            for (int i = 0; i < wmax; i++) b.append("\\n").append(i + 1).append(". ").append(PKROW_W.get(i));
            if (PKROW_W.size() > wmax) b.append("\\n…另有 ").append(PKROW_W.size() - wmax).append(" 只，见详情页");'''
assert old3 in s
s = s.replace(old3, new3, 1)
io.open(p, "w", encoding="utf-8").write(s)
print("Data ok")
