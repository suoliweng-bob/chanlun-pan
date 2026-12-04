package com.doubao.chanlun;

/**
 * 「缺口未补」战法冻结参数（7.36.0）。
 *
 * 口径：今日最低价高于昨日收盘（向上跳空不回补）、今日收红、涨幅 1%~9%、尾盘未封板，
 * 以当日收盘价买入（双创走盘后定价 15:05-15:30，主板走 14:50 盘中），次日卖出，扣 0.15%。
 *
 * 来源：2026-11-28 用 nfq_samples.npz 按尾盘买入口径体检，是 15 类战法里唯一
 * 双板块三年全正、且尾盘真能买到的一条。数字改动必须重跑 tools/tail_multi.py 并登记版本日志。
 */
public class GapTac {

    public static final String VER = "GAP-20261128S4D";  // S4D=四态 + 按日聚合重算
    public static final double COST = 0.15;

    /** 双创：300/301/688/689 可走盘后定价，按收盘价成交 */
    public static final int CH_CY = 0;
    /** 主板：只能盘中下单，14:50 前 */
    public static final int CH_MAIN = 1;
    public static final String[] CH_NAME = {"双创·盘后定价", "主板·盘中"};

    /** 净期望（%/笔，已扣 0.15%），[板块][档位] */
    public static final double[][] EXP = {
            {2.12, 0.33, -0.01, 0.31},   // 双创：主升 / 主跌 / 震低 / 震高
            {1.36, 0.28, 0.05, 0.16}     // 主板
    };
    /** 是否允许开仓，[板块][档位]：只在净期望明显高于成本的格子里开 */
    public static final int[][] OPEN = {
            {1, 0, 0, 0},   // 双创：只留主升（日级 +0.10 t0.3，正但不显著，小仓验证）
            {0, 0, 0, 0}    // 主板：日级四态全为负，全关
    };
    /** 按日聚合（一天一个等权组合观测）后的日均净溢价 %，[板块][四态] */
    public static final double[][] DMEAN = {
            {0.10, -0.08, -0.19, -0.23},
            {-0.16, -0.07, -0.27, -0.18}
    };
    /** 日级 t 值（|t|<2 即不显著） */
    public static final double[][] TV = {
            {0.3, -0.2, -1.4, -1.4},
            {-0.7, -0.2, -2.9, -1.8}
    };
    /** 日级观测天数（不是笔数） */
    public static final int[][] ND = {
            {88, 54, 215, 195},
            {90, 56, 215, 195}
    };
    /** 样本量，[板块][档位] */
    /** 三年净期望，[板块] */
    public static final double[][] YEARS = {
            {2.103, 0.225, 0.070},
            {1.424, 0.121, 0.042}
    };
    /** 全样本（跨档平均） */
    public static final double[] ALL = {0.479, 0.350};
    public static final double[] WR = {48.9, 49.8};
    public static final double[] PAY = {1.48, 1.37};
    public static final int[] N = {54719, 73111};

    public static final String[] MKT_LB = {"主升", "主跌", "震荡·低波", "震荡·高波"};

    /** T+1 收盘卖；T+2 可留观察（回测 +1.03/+0.56，但资金周转慢一倍） */
    public static final double[] T2 = {1.031, 0.563};

    public static final double GAP_MIN = 0.10;   // 缺口至少 0.1%
    public static final double CHG_LO = 1.0;     // 涨幅下限
    public static final double CHG_HI = 9.0;     // 涨幅上限（超过按涨停附近处理）
    public static final int PER_CH = 3;          // 每条通道最多 3 只
    public static final int TOTAL = 4;           // 两通道合计最多 4 只

    /** 当日四态 0~3（主升/主跌/震低/震高），由 StateTac 统一判定 */
    public static int mkt5() {
        return StateTac.state(Data.MKTC);
    }

    /** 科创板是否参与：暂不参与（用户 2026-11-28 决定，以后再加）；置 true 即恢复 */
    public static final boolean ALLOW_STAR = false;

    /** -1 = 不参与本战法（当前为科创板） */
    public static int chOf(String code) {
        if (code == null) return CH_MAIN;
        if (code.startsWith("688") || code.startsWith("689")) return ALLOW_STAR ? CH_CY : -1;
        return code.startsWith("30") ? CH_CY : CH_MAIN;
    }

    public static boolean open(int ch, int mk) {
        if (mk < 0 || mk > 3) return false;
        return OPEN[ch][mk] == 1;
    }

    public static String whyClosed(int ch, int mk) {
        return "今天状态是「" + MKT_LB[mk] + "」，" + CH_NAME[ch] + " 这一格按日聚合后只有 "
                + Data.fmt(DMEAN[ch][mk], 2) + "%/日（t " + Data.fmt(TV[ch][mk], 1) + "，"
                + ND[ch][mk] + " 个交易日），不覆盖成本，按规则不开。";
    }

    public static String line(int ch, int mk) {
        double t = TV[ch][mk];
        String sig = Math.abs(t) < 2 ? "不显著，只当小仓验证" : "显著";
        return CH_NAME[ch] + "：" + MKT_LB[mk] + " 日级 " + Data.fmt(DMEAN[ch][mk], 2)
                + "%/日（t " + Data.fmt(t, 1) + "，" + ND[ch][mk] + " 日，" + sig + "）｜笔级 "
                + Data.fmt(EXP[ch][mk], 2) + "%/笔、胜 " + Data.fmt(WR[ch], 1) + "%、赔 "
                + Data.fmt(PAY[ch], 2);
    }
}
