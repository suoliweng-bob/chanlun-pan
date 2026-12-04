# -*- coding: utf-8 -*-
"""7.43.0：① 一买×主升滚动 250 日复核结论写进页面；② 空仓段补「状态变化自动恢复」；③ 缺口 20 笔停用线由文案变代码。"""
import io

R = "/home/user/Doubao/chats/38454381042666754/缠论盯盘-手机版/src/com/doubao/chanlun/"

# ---------- 1) StateTac：一买复核结论 ----------
p = R + "StateTac.java"
s = io.open(p, encoding="utf-8").read()
old = '''                + "只有「一买·超跌首阳放量」在主升态 +0.73（t 1.9，69 日，2024 单年主导）看着可用，但它是 2024 一段行情撑起来的，近 250 日 +0.36，不足以当常规战法，暂不上执行。";'''
new = '''                + "「一买·超跌首阳放量」在主升态全样本 +0.73（t 1.9，69 日），"
                + "经滚动 250 日复核：10 个窗口日均全为正，但日胜率只有 50%、最近窗口日均 +0.01%（t 0.02），"
                + "2026 已转负——靠少数大赢家撑赔率、不靠胜率，仍不上执行。";'''
assert old in s, "onlySig 一买句未找到"
s = s.replace(old, new, 1)
io.open(p, "w", encoding="utf-8").write(s)
print("StateTac ok")

# ---------- 2) Data：空仓段补自动恢复提示 ----------
p = R + "Data.java"
s = io.open(p, encoding="utf-8").read()
old = '''            b.append("\\n\\n【今日空仓】没有一只过日级门槛。空仓是结论，不是漏跑；"
                    + "下面观察区只给位置与日级 t，不下手。");'''
new = '''            b.append("\\n\\n【今日空仓】没有一只过日级门槛。空仓是结论，不是漏跑；"
                    + "下面观察区只给位置与日级 t，不下手。"
                    + "状态一变（四态任一格门槛转正）会自动恢复出票，不用手动开闸；"
                    + "每天 11:40 出表、15:05 复算，隔几天再看也行。");'''
assert old in s, "空仓段未找到"
s = s.replace(old, new, 1)
io.open(p, "w", encoding="utf-8").write(s)
print("Data ok")

# ---------- 3) GapLocal：20 笔停用线 ----------
p = R + "GapLocal.java"
s = io.open(p, encoding="utf-8").read()

old_scan = '''    static void scan(Context c, String slot) throws Exception {
        String day = today();'''
new_scan = '''    static void scan(Context c, String slot) throws Exception {
        if (stopped(c)) {                       // 停用线：满 20 笔且滚动为负，今天不出票
            stage = "缺口未补：已按停用线自动停（最近 20 笔累计为负）";
            return;
        }
        String day = today();'''
assert old_scan in s, "scan 头未找到"
s = s.replace(old_scan, new_scan, 1)

# 在 settle 之前插入 roll20 / stopped
anchor = '''    // ---------------- 结算（次日 15:05） ----------------'''
add = '''    // ---------------- 停用线（页面声明变代码） ----------------
    /** 最近 20 笔已结算：返回 {笔数, 累计收益, 其中赢的笔数}；台账末尾最新，从后往前取 */
    static double[] roll20(Context c) {
        double n = 0, sum = 0, win = 0;
        try {
            JSONArray tr = arr(c, K_TRACK);
            java.util.List<Double> rs = new java.util.ArrayList<Double>();
            for (int i = tr.length() - 1; i >= 0 && rs.size() < 20; i--) {
                JSONObject o = tr.optJSONObject(i);
                if (o == null || !o.has("ret")) continue;
                rs.add(o.optDouble("ret", 0));
            }
            n = rs.size();
            for (int i = 0; i < rs.size(); i++) {
                sum += rs.get(i);
                if (rs.get(i) > 0) win++;
            }
        } catch (Throwable ignore) { }
        return new double[]{n, sum, win};
    }

    /** 连续 20 笔滚动为负 → 自动停用；不满 20 笔不判，避免样本不足误停 */
    static boolean stopped(Context c) {
        double[] r = roll20(c);
        return r[0] >= 20 && r[1] < 0;
    }

''' + anchor
assert anchor in s, "settle 锚点未找到"
s = s.replace(anchor, add, 1)

old_txt = '''            b.append("停用线：连续 20 笔滚动为负就自动停，页面会标「已停用」。\\n");'''
new_txt = '''            double[] r20 = roll20(c);
            if (r20[0] >= 20) {
                b.append("停用线：最近 ").append((int) r20[0]).append(" 笔已结算累计 ")
                        .append(Data.fmt(r20[1], 2)).append("%，赢 ").append((int) r20[2]).append(" 笔 → ")
                        .append(r20[1] < 0 ? "已停用，今天不出票（等状态或滚动转正再恢复）" : "未触发，正常出票")
                        .append("\\n");
            } else {
                b.append("停用线：满 20 笔才判（已结算 ").append((int) r20[0])
                        .append(" 笔），暂不触发。\\n");
            }'''
assert old_txt in s, "停用线文案未找到"
s = s.replace(old_txt, new_txt, 1)
io.open(p, "w", encoding="utf-8").write(s)
print("GapLocal ok")
