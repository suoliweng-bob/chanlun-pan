package com.doubao.chanlun;

/**
 * 8.39.0：从 Data 拆出的大盘环境判定（冷热档、环境闸门、动态阈值、加分口径）。
 *
 * 这些是「今天该不该出手」的判据，是 APP 里最需要反复调参的一块，
 * 却和取数、K 线、筛选混在同一个 5000 行文件里。现在单独成文件：
 * 只读 Data.MKTC（当前市场快照）与分档表，不写任何状态，输出档位/文字/加分。
 *
 * 口径不变：方法体逐字搬移，没有一行判定改动。
 */
final class MktEnv {
    private MktEnv() { }

    static double[] mktAdj() {
        int[] st = Data.MKTC;
        if (st == null) return null;
        int[] row = Data.mktRow();
        if (row == null) return null;
        double[] out = new double[4];
        for (int k = 0; k < 4; k++) {
            double dd = row[k] / 10.0 - Data.BASE_WIN[k] / 100.0;
            if (dd > 8) dd = 8;
            if (dd < -8) dd = -8;
            out[k] = dd;
        }
        return out;
    }

    static int[] mktNetAdj() {
        int[] st = Data.MKTC;
        if (st == null) return null;
        int row = (st[0] * 3 + st[1]) * 2 + st[4];
        int row9 = st[0] * 3 + st[1];
        int[] src;
        if (Data.MKTD[row] >= 30) src = Data.MKTN[row];
        else if (Data.MKTD9[row9] >= 30) src = Data.MKTN9[row9];
        else return new int[]{0, 0, 0, 0};   // 9 格也不足 30 天：直接不计，不拿 3 天的格子定价
        int[] out = new int[4];
        for (int k = 0; k < 4; k++) {
            int v = src[k];
            if (v > 150) v = 150;
            if (v < -150) v = -150;
            out[k] = v;
        }
        return out;
    }

    static boolean mktNet18() {
        int[] st = Data.MKTC;
        if (st == null) return false;
        return Data.MKTD[(st[0] * 3 + st[1]) * 2 + st[4]] >= 30;
    }

    static int mktBucket() {
        int[] st = Data.MKTC;
        if (st == null) return -1;
        double m = st[2] / 10000.0;
        return m < -2.0 ? 0 : (m > 2.0 ? 2 : 1);
    }

    /** 市场档总闸：按 市场环境 × 加分档 决定「这个环境里这一档还出不出手」。
     *
     *  8.41.0 的第一版是「平市全停」。那一版的依据是四格均值，把整格一起判负了；
     *  8.43.0 重算并逐格看之后：平市 0~3 分确实为负，4 分是为正的一格（扣 0.15% 成本后
     *  T+2 笔均 +0.20%、近一年 +0.41%），所以总闸开口到「平市只做 4 分」，不是「平市一律不做」。
     *
     *  涨市仍只留 1~2 分：0 分近一年归零（纯 beta），3 分全样本 −0.46。
     *  跌市仍只留 0~1 分：2 分以上历史为负，且 b4 样本不足（n 66）。
     *
     *  8.42.2 当时说「b4 在 mapTac 就匹配不到战法」，8.43.0 起战法表已输出全量档位、
     *  mapTac 改为按槽位直取，这句前提已经不存在。 */
    /** 8.44.0：总闸退场。原来这里返回 0/1 决定「这个环境这档能不能出」，
     *  但它和 StateTac 的四态、PickLocal 的 obsOnly 各判一套，同一只票在三个页面三种结论。
     *  现在环境只剩一个分（EnvScore，-6~+3），分低只意味着排后面，不再有「禁」这个返回值。 */

    static String mktEnvTxt(int bi) {
        int k = mktBucket();
        if (k < 0 || bi < 0 || bi > 4) return "";
        int v = Data.MKT2[k][bi];
        String s = "市场 " + Data.MKT2LB[k] + "（沪深300 20日 " + Fmt.fmt(Data.MKTC[2] / 10000.0, 2) + "%）｜ 本档 加分"
                + bi + " 同环境历史 T+4 " + (v >= 0 ? "+" : "") + Fmt.fmt(v / 100.0, 2)
                + "%（n=" + Data.MKT2N[k][bi] + "）";
        if (!Data.MKT2F[k][bi]) return s + "　→ 前后半段符号不稳，只看不改动作";
        int es = EnvScore.total();
        if (es < 0) return s + "　→ 环境分 " + es + "，这档在同环境历史偏负，名单里排后面";
        if (v >= 40) return s + "　→ 这个环境反而最认这一档（顺风，可正常持到 T+4）";
        return s + "　→ 环境中性，按原动作词走";
    }

    static int regimeState() {
        int[] st = Data.MKTC;
        if (st == null) return -1;
        if (st[1] == 2) return 1;
        if (st[0] == 0 && st[1] == 0) return 2;
        return 0;
    }

    static Object[] regimeFit(double vm, double m20, double vr) {
        int s = regimeState();
        if (s < 0) return null;
        if (s == 1) {
            if (vr > 2.0) return new Object[]{-1, "高波市里放量追高，历史 −0.31pp（前后同号）"};
            if (vm >= 1.2) return new Object[]{1, "高波市偏好高波动，本票波动 ×" + Fmt.fmt(vm, 2) + "；分界 1.1/1.2/1.3 都试过，1.3 就翻负，只当倾向不当硬条件"};
            if (vm <= 0.85) return new Object[]{0, "高波市里低波动票，低波规则历史超额只有 +0.03pp≈0，不算逆风"};
            return new Object[]{0, "高波市，本票波动不突出"};
        }
        if (s == 2) return new Object[]{-1, "低波市：全池历史 −0.15%、六套规则全负，宁可空仓"};
        if (m20 > 30) return new Object[]{-1, "中波上行市追已涨透的（20日 +" + Fmt.fmt(m20 / 100.0, 1) + "%），历史 −1.06pp"};
        if (vr > 2.0) return new Object[]{-1, "中波上行市放量追高，历史 −0.40pp"};
        if (vr < 0.8) return new Object[]{0, "中波上行市缩量横盘，历史 +0.14pp 但 t 只有 1.2、后半已归零，不算顺风"};
        return new Object[]{0, "中波上行市，本票不在显著区间"};
    }

    static String mktQual() {
        int[] st = Data.MKTC;
        if (st == null) return null;
        int row = (st[0] * 3 + st[1]) * 2 + st[4];
        return (Data.MKTD[row] >= 30 ? "18 格" : "9 格回落") + "（该格 " + Data.MKTD[row] + " 个交易日）";
    }

    static String mktLabel() {
        int[] st = Data.MKTC;
        if (st == null) return null;
        String[] TR = {"跌", "平", "涨"}, VB = {"低波", "中波", "高波"};
        return TR[st[0]] + "+" + VB[st[1]] + "+" + (st[4] == 1 ? "量放" : "量缩")
                + "（20日 " + (st[2] >= 0 ? "+" : "") + Fmt.fmt(st[2] / 100.0, 1) + "%，波动 " + st[3]
                + " 分位，量能 " + st[5] + " 分位）";
    }
}
