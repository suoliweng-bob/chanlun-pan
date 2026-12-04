package com.doubao.chanlun;

/**
 * 四态 x 加分档 的日级体检（S4B-20261128）
 * 口径：当日收盘买、次日收盘卖、扣 0.15%%；一天一个等权组合观测。
 * 用途：主名单每票必须过这一关——t<1.0 一律降为观察，不再给执行指令。
 */
final class GateB {
    static final String VER = "S4B-20261128";
    /** [态*6+加分档] = {日级均值x100, t x10, 日级观测天数, 单年主导} */
    static final int[][] R = {
            {-4, -3, 78, 1}, {-7, -3, 90, 1}, {2, 1, 90, 1}, {28, 10, 90, 1}, {20, 5, 84, 0}, {0, 0, 0, 1},
            {-26, -8, 40, 1}, {-6, -2, 57, 1}, {4, 1, 57, 1}, {24, 8, 56, 1}, {64, 17, 54, 1}, {0, 0, 0, 1},
            {-12, -10, 179, 1}, {-7, -6, 215, 1}, {-5, -5, 215, 1}, {5, 4, 215, 1}, {10, 6, 210, 0}, {0, 0, 0, 1},
            {-35, -25, 150, 1}, {-13, -12, 195, 1}, {-5, -5, 195, 1}, {-1, -1, 195, 1}, {11, 6, 188, 1}, {0, 0, 0, 1}
    };

    static int[] of(int st, int b) {
        if (st < 0 || st > 3 || b < 0 || b > 5) return null;
        return R[st * 6 + b];
    }

    /** 弱信号线：日均 > 0 且 t >= 1.0（|t|<2 仍不算显著，只能小仓验证） */
    static boolean weak(int st, int b) {
        int[] r = of(st, b);
        return r != null && r[0] > 0 && r[1] >= 10;
    }

    static String why(int st, int b) {
        int[] r = of(st, b);
        if (r == null) return "该状态与加分档无样本，降为观察";
        return "该格日级 " + Data.fmt(r[0] / 100.0, 2) + "%/日、t " + Data.fmt(r[1] / 10.0, 1)
                + "（" + r[2] + " 个交易日" + (r[3] == 1 ? "，单年主导" : "") + "），不显著，降为观察";
    }

    /** 观察行用的最紧凑写法：t1.0 +0.28% */
    static String briefS(int st, int b) {
        int[] r = of(st, b);
        if (r == null) return "";
        return "t" + Data.fmt(r[1] / 10.0, 1) + " " + (r[0] >= 0 ? "+" : "") + Data.fmt(r[0] / 100.0, 2) + "%";
    }

    static String brief(int st, int b) {
        int[] r = of(st, b);
        if (r == null) return "无样本";
        return "日级 " + Data.fmt(r[0] / 100.0, 2) + "%/日 t " + Data.fmt(r[1] / 10.0, 1)
                + " " + r[2] + "日";
    }
}
