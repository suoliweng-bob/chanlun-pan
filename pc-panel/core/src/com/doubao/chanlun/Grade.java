package com.doubao.chanlun;

import java.util.List;

/**
 * 选票判定层（9.10.29 起）：五维等权打分 → 收缩期望 → 四级分流。
 *
 * 五维分值与电脑端 tools/score5.py 同源；10.0.1 增加买点/精算门槛和同窗口期望约束。
 * 调整五维阈值必须两端同改，否则同一只票会在两端得到不同分数。
 *
 * 五维（各 0/1/2，满分 10）：
 *   形态 = 结构档 A 给 2、B 给 1、C 给 1（C 档给分但门槛更严）
 *   量能 = 量比 1.2~3.0 给 2、0.8~1.2 给 1、其余 0
 *   强度 = 同池超额（T+4）≥+0.5% 给 2、≥0 给 1、<0 给 0
 *   位置 = (价−ZD)/ATR，0~2 给 2、2~4 给 1、其余 0
 *   分桶 = 分桶超额 >0 且显著给 2、>0 给 1、其余 0
 *
 * 门槛：A/B 档够分 6、C 档够分 7；A/B 观察线 4、C 观察线 5；
 *       硬前提：强度必须 ≥1（同池超额 ≥0），跑输同池的不进可做。
 *
 * 收缩：es = (n·e + 1000·prior) / (n + 1000)
 *       e 取该格 T+4 净期望，n 取该格样本量，prior 取同加分档三结构档的样本量加权均值。
 *
 * 分流：够分且 es>0 = 可做(0)；够分且 es≤0 = 相对最优(1)；够观察线 = 观察(2)；其余 剔除(3)。
 */
class Grade {

    static final int[] CUT = {6, 6, 7};   // 可做线（A/B/C）
    static final int[] OBS = {4, 4, 5};   // 观察线（A/B/C）
    static final int K = 1000;            // 收缩强度：相当于 1000 笔虚拟样本
    static final int HOLD = 3;            // T+4（与 pick.py 的 _ki 一致）

    static int gi(String t1) { return "A".equals(t1) ? 0 : ("B".equals(t1) ? 1 : 2); }

    static int bi(int bonus) { return bonus < 0 ? 0 : (bonus > 4 ? 4 : bonus); }

    /** 五维打分，返回 {形态,量能,强度,位置,分桶}；任一维缺数据给 0 分，绝不当满分放行 */
    static int[] s5(Data.Row r) {
        int g = gi(r.t1), b = bi(r.bonus);
        int[] s = new int[5];

        s[0] = g == 0 ? 2 : 1;

        double vr = r.vr;
        s[1] = (vr >= 1.2 && vr <= 3.0) ? 2 : (vr >= 0.8 && vr < 1.2 ? 1 : 0);

        // alphaOf 单位是 0.01%，score5 的阈值是按 % 写的，先换算
        double alp = Data.alphaStale() ? Double.NaN : Data.alphaOf(r.t1, b, "T+4") / 100.0;
        s[2] = Double.isNaN(alp) ? 0 : (alp >= 0.5 ? 2 : (alp >= 0 ? 1 : 0));

        if (r.atr > 0 && r.zd > 0 && r.price > 0) {
            double d = (r.price - r.zd) / r.atr;
            s[3] = (d >= 0 && d <= 2) ? 2 : (d > 2 && d <= 4 ? 1 : 0);
        }

        double ba = Data.bucketAlpOf(vr, r.chgp, HOLD);
        if (!Double.isNaN(ba)) {
            int sig = Data.bucketBhOf(vr, r.chgp, HOLD);
            s[4] = (ba > 0 && sig >= 1) ? 2 : (ba > 0 ? 1 : 0);
        }
        return s;
    }

    /** 判定只读当前样本窗；缺数据绝不退回 250 日或全样本。 */
    static int[] currentExp(int g, int b) {
        if (Data.W6E == null || Data.W6N == null || Data.WIN < 0 || Data.WIN >= Data.W6E.length
                || Data.WIN >= Data.W6N.length || g < 0 || g >= 3 || b < 0 || b >= 5) return null;
        int[] e = Data.W6E[Data.WIN][g][b];
        int n = Data.W6N[Data.WIN][g][b];
        return e != null && e.length > HOLD && n > 0 ? e : null;
    }

    static int currentN(int g, int b) {
        if (Data.W6N == null || Data.WIN < 0 || Data.WIN >= Data.W6N.length
                || g < 0 || g >= 3 || b < 0 || b >= 5) return 0;
        return Data.W6N[Data.WIN][g][b];
    }

    /** 同窗口、同加分档的先验：三结构档 T+4 净期望按当前窗样本量加权（0.01%）。 */
    static Integer currentPrior(int b) {
        long sum = 0, w = 0;
        for (int g = 0; g < 3; g++) {
            int[] e = currentExp(g, b);
            int n = currentN(g, b);
            if (e == null || n <= 0) continue;
            sum += (long) e[HOLD] * n;
            w += n;
        }
        return w > 0 ? Integer.valueOf((int) Math.round((double) sum / w)) : null;
    }

    /** 向先验收缩（James-Stein 式）：(n·e + k·prior)/(n+k) */
    static double shrink(double e, int n, double prior) {
        if (n <= 0) return prior;
        return (n * e + K * prior) / (n + K);
    }

    static boolean hasBuy(Data.Row r) {
        String buy = r.buy == null ? "无" : r.buy;
        return buy.contains("买") || buy.contains("背驰");
    }

    /** 给一只票打分并写回 Row（s5 / s5tot / grade / eshrink / gwhy） */
    static void one(Data.Row r) {
        int g = gi(r.t1), b = bi(r.bonus);
        int[] s = s5(r);
        int tot = 0;
        for (int v : s) tot += v;
        r.s5 = s;
        r.s5tot = tot;

        double alp = Data.alphaStale() ? Double.NaN : Data.alphaOf(r.t1, b, "T+4");
        boolean strong = !Double.isNaN(alp) && alp >= 0;
        boolean structureOk = hasBuy(r) && r.score >= 0 && r.scanStage == 1;

        int[] cellE = currentExp(g, b);
        int n = currentN(g, b);
        Integer pr = currentPrior(b);
        r.eshrink = Double.NaN;
        if (cellE != null && n > 0 && pr != null) {
            double e = cellE[HOLD] / 100.0;
            r.eshrink = shrink(e, n, pr.intValue() / 100.0);
        }

        if (tot >= CUT[g] && strong && structureOk) {
            if (Double.isNaN(r.eshrink)) {
                r.grade = 1;
                r.gwhy = Data.winName() + "期望或先验缺数据：不按 0 计算，只保留结构相对排序";
            } else if (r.eshrink > 0) {
                r.grade = 0;
                double e = cellE[HOLD] / 100.0;
                r.gwhy = String.format("收缩后期望 %+.2f%%（原值 %+.2f%%，n=%d）", r.eshrink, e, n);
            } else {
                r.grade = 1;
                double e = cellE[HOLD] / 100.0;
                r.gwhy = String.format("收缩后期望 %+.2f%%（原值 %+.2f%%，n=%d）：结构达标，但绝对期望为负，只代表当日相对最好", r.eshrink, e, n);
            }
            return;
        }
        if (tot >= OBS[g]) {
            r.grade = 2;
            StringBuilder lack = new StringBuilder();
            String[] nm = {"形态", "量能", "强度", "位置", "分桶"};
            for (int i = 0; i < 5; i++) if (s[i] == 0) lack.append(lack.length() > 0 ? "、" : "").append(nm[i]);
            if (r.scanStage != 1) {
                r.gwhy = (r.scanIssue == null || r.scanIssue.isEmpty() ? "未完成30分钟精算" : r.scanIssue)
                        + "，不进入可做/相对最优";
            } else if (!hasBuy(r)) {
                r.gwhy = "无明确买点，最高只列观察";
            } else if (r.score < 0) {
                r.gwhy = "结构分为负，最高只列观察";
            } else if (!strong && tot >= CUT[g]) {
                r.gwhy = Double.isNaN(alp) ? "同池超额缺失，不进可做" : "跑输同池（同池超额<0），不进可做";
            } else {
                r.gwhy = lack.length() > 0 ? "缺 " + lack : "分数 " + tot + " 不足";
            }
            return;
        }
        r.grade = 3;
        r.gwhy = "分数 " + tot + " 不足";
    }

    static void apply(List<Data.Row> rows) {
        if (rows == null) return;
        for (Data.Row r : rows) {
            try { one(r); } catch (Throwable ignore) { r.grade = 3; r.gwhy = "判定异常"; }
        }
    }

    static int count(List<Data.Row> rows, int grade) {
        int n = 0;
        for (Data.Row r : rows) if (r.grade == grade) n++;
        return n;
    }

    /** 排序前三键：等级 → 收缩期望 → 总分。返回 0 表示这三项相同，由调用方用分数/成交额决 */
    static int cmp(Data.Row a, Data.Row b) {
        if (a.grade != b.grade) return a.grade - b.grade;
        double ea = Double.isNaN(a.eshrink) ? -99 : a.eshrink;
        double eb = Double.isNaN(b.eshrink) ? -99 : b.eshrink;
        if (ea != eb) return ea > eb ? -1 : 1;
        if (a.s5tot != b.s5tot) return b.s5tot - a.s5tot;
        int pa = a.s5 == null ? 0 : a.s5[3], pb = b.s5 == null ? 0 : b.s5[3];
        if (pa != pb) return pb - pa;
        int va = a.s5 == null ? 0 : a.s5[1], vb = b.s5 == null ? 0 : b.s5[1];
        return vb - va;
    }

    static String lbl(int grade) {
        switch (grade) {
            case 0: return "可做";
            case 1: return "相对最优";
            case 2: return "观察";
            default: return "剔除";
        }
    }

    /** 一行摘要，如「形2 能2 强1 位2 桶0 = 7」 */
    static String brief(Data.Row r) {
        if (r.s5 == null) return "";
        String[] nm = {"形", "能", "强", "位", "桶"};
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 5; i++) sb.append(nm[i]).append(r.s5[i]).append(' ');
        return sb.append("= ").append(r.s5tot).toString();
    }
}
