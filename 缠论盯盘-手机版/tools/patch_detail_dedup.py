# -*- coding: utf-8 -*-
"""详情页胜率行去重：删掉与四档基线重复的“窗口胜率”行，个股自身与本地实测合成一行"""
import io

P = 'src/com/doubao/chanlun/DetailActivity.java'
s = io.open(P, encoding='utf-8').read()

# 1) 两行合一
old = '''        try {
            int[] sw = Data.selfWin(o.optString("code"), t1v);
            if (sw[4] >= 20) {
                line("个股自身（同结构 " + t1v + " 的历史 " + sw[4] + " 次）  T+1 " + sw[0] + "%  ·  T+2 " + sw[1]
                        + "%  ·  T+3 " + sw[2] + "%  ·  T+4 " + sw[3] + "%", 0xFFFFB86B, 12);
            }
        } catch (Throwable ignore) { }
        // 本地实测校准（你这套池子自己的样本，样本够了才显示）
        try {
            int[] lc = Samples.local(this, t1v, bnv);
            if (lc[4] >= 10) {
                line("本地实测（同结构同加分 " + lc[4] + " 条）  T+1 " + (lc[0] > 0 ? lc[0] + "%" : "--")
                        + "  ·  T+2 " + (lc[1] > 0 ? lc[1] + "%" : "--")
                        + "  ·  T+3 " + (lc[2] > 0 ? lc[2] + "%" : "--")
                        + "  ·  T+4 " + (lc[3] > 0 ? lc[3] + "%" : "--"), 0xFF7FC8E8, 11);
            } else {
                line("本地实测  " + Samples.stat(this) + "（同类满 10 条后开始给胜率）", 0xFF7C8B99, 11);
            }
        } catch (Throwable ignore) { }'''
new = '''        // 个股胜率：历史回溯（同结构档）与本地台账（同结构同加分）合到一行，标清来源与样本数
        try {
            int[] sw = Data.selfWin(o.optString("code"), t1v);
            int[] lc = Samples.local(this, t1v, bnv);
            StringBuilder sb = new StringBuilder("个股自身胜率");
            boolean any = false;
            if (sw[4] >= 20) {
                sb.append("  历史 ").append(sw[4]).append(" 次 → T+1 ").append(sw[0]).append("%")
                        .append(" T+2 ").append(sw[1]).append("%");
                any = true;
            }
            if (lc[4] >= 10) {
                sb.append(any ? "  ｜ " : "  ").append("本地 ").append(lc[4]).append(" 条 → T+1 ")
                        .append(lc[0] > 0 ? lc[0] + "%" : "--");
                any = true;
            }
            if (any) line(sb.toString(), 0xFFFFB86B, 12);
            else line("个股自身胜率  " + Samples.stat(this) + "（历史满 20 次 / 本地满 10 条才给数字）", 0xFF7C8B99, 11);
        } catch (Throwable ignore) { }'''
assert old in s
s = s.replace(old, new, 1)

# 2) 删掉末尾重复的“窗口胜率 …（22,407 条回溯）”——与上面四档基线同源
i = s.find('        String mk = "T+1".equals(holdv) ? "★" : "";')
assert i > 0
j = s.index('\n', s.index('line("窗口胜率 "', i))
j = s.index('\n', s.index('（22,407 条回溯）"', i))
s = s[:i] + s[j + 1:]

io.open(P, 'w', encoding='utf-8').write(s)
print('detail ok')
