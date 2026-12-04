package com.doubao.chanlun;

/**
 * 龙头族冻结参数（7.35.0）。
 *
 * 来源：2026-11-28 用 nfq_samples.npz（2,547,598 笔、5,189 只）做的族体检，
 * 口径固定为「次日开盘买、当日收盘卖（T+1）、扣 0.15% 双边成本」。
 * 三族的期望都是净溢价（已扣成本），不是毛收益。
 *
 * 改动约束：这些数字是回测产物，不允许随手改；要改必须重跑 tools/dragon.py 与
 * dragon2.py 并写进迭代日志，同时版本号递增。
 *
 * 注意：本文件是 tests/suite/jvm 下的副本（JVM 单测直接编译它，不编 src 的版本，
 * 因为 src 的 line() 依赖 Fmt）。每次改 src/DragonTac.java 必须同步这里，
 * 否则单测测的是旧参数。11.0.0 同步时补齐了 10.7.31 之后的 CAP/TOTAL_CAP/UNFAM。
 */
public class DragonTac {

    /**
     * 11.0.0（DRG-20261204T）：空间板排序键上线。
     * 断板族加第三键 top（昨日连板高度 == 昨日全市场最高连板），但只在高位（≥4 板）当首键。
     * 依据：断板×最高板 n=154 +1.80（t3.03）；×最高且≥4 板 n=119 +1.97（t2.88）；
     *       ×非最高且≥4 板 n=192 +0.79（t1.61）；3 板空间板无独立样本，不提权。
     * 首阴族方向相反（×非最高且≥4 板 +2.19 > ×最高 +1.31），只标 top 不改排序。
     */
    public static final String VER = "DRG-20261205A";

    public static final double COST = 0.15;        // 双边成本 %
    public static final double HOT = 5.0;          // 沪深300 20 日 >+5% 视为强涨，龙头族整体关闭
    public static final int TOTAL_CAP = 3;         // 只留强格后合计最多只数（1板/2板首阴全退）

    public static final int SHOU = 0;              // 龙头首阴
    public static final int BROKEN = 1;            // 断板次日
    public static final int LOWOPEN = 2;           // 二板+次日深低开
    // 8.43.1：不属三族的票不再在候选阶段丢掉，打这个标签进候选池排后面。
    public static final int UNFAM = 3;

    public static final String[] ID = {"shouyin", "broken", "lowopen", "unfam"};
    public static final String[] NAME = {"龙头首阴", "断板次日", "二板+深低开", "未归族"};
    public static final String[] RULE = {
            "昨日连板≥3、今日未涨停、今日跌幅≤−4%（与断板互斥）",
            "昨日连板≥3、今日未封、−4%<今日涨幅≤+6%（跌≤−4% 归首阴，两族互斥）",
            "样本库无涨停日行情，暂不出票（CAP=0）",
            "不满足上面三族的形态，只进候选、不参与纸面记录"
    };
    /** 净期望（%/笔，已扣 0.15%） */
    public static final double[] EXP = {0.850, 0.550, 1.500};
    public static final double[] WR = {44.2, 49.6, 46.0};
    public static final double[] PAY = {1.73, 1.31, 2.14};
    /** 名额：首阴 1 / 断板 2 / 低开 0。只看高位强格，1 板与 2 板首阴全部出局 */
    public static final int[] CAP = {1, 2, 0};
    public static final int CAP_B1 = 0;
    public static final int[] SAMPLES = {2202, 30396, 8};
    /** 2024 / 2025 / 2026 各年净溢价，三条全正才收进表 */
    public static final double[][] YEARS = {
            {0.23, 0.85, 1.08},
            {0.28, 0.58, 0.43},
            {0.86, 1.54, 2.13}
    };
    /** 分市场档（深跌/跌/平/涨/强涨）净溢价，仅用于页面解释 */
    public static final double[][] BY_MKT = {
            {1.59, 0.74, 0.42, 0.90, 0.16},
            {0.65, 0.37, 0.56, 0.53, 0.28},
            {1.44, 1.65, 2.07, 2.62, 0.60}
    };
    public static final String[] MKT_LB = {"深跌<-3%", "跌-3~-1%", "平-1~+1%", "涨+1~+3%", "强涨>+3%"};

    // ---------------- 11.0.0：空间板（全市场最高连板） ----------------
    /** 空间板排序键总开关。false 时行为与 10.7.41 完全一致（排序退回 h → ch）。 */
    public static final boolean TOP_ON = true;
    /** top 只在昨日高度 ≥ 该值时当首键；3 板空间板没有独立样本，不提权。 */
    public static final int TOP_MIN_H = 4;
    /** 空间板识别的池完整性门槛：昨日池 ≥15 只且当日快照 ≥800 只。 */
    public static final int TOP_MIN_POOL = 15;
    public static final int TOP_MIN_SNAP = 800;
    /** 空间板 / 非空间板的断板回测笔均（%/笔，已扣 0.15%），只用于逐笔页并排对照。 */
    public static final double EXP_TOP = 1.80;
    public static final double EXP_TOP_NON = 0.79;

    // ---------------- 11.0.1：成本双档 ----------------
    /** 真实成本口径（%/笔）。0.15 是回测基线，0.40 是加了冲击成本/滑点的保守档。 */
    public static final double COST_REAL = 0.40;
    /** 两档差额（pp）。已结算记录只存 0.15 口径的 ret，真实口径由它减出来。 */
    public static final double COST_GAP = COST_REAL - COST;

    public static double retReal(double ret) {
        return ret - COST_GAP;
    }

    // ---------------- 11.0.2：可成交性 ----------------
    /** 开盘价贴在涨停价上 → 按买不到处理；zt<=0 表示取不到涨停价，不判。 */
    static boolean unbuyable(double open, double zt) {
        return zt > 0 && open > 0 && open >= zt - 0.001;
    }

    /** 11.1.1：某一笔纸面记录对应的回测期望；NaN = 无对照（未归族 / tok=0）。 */
    public static double baseExp(int fam, int top, int tok) {
        if (fam == SHOU) return EXP[SHOU];
        if (fam == LOWOPEN) return EXP[LOWOPEN];
        if (fam == BROKEN) {
            if (tok != 1) return Double.NaN;
            return top == 1 ? EXP_TOP : EXP_TOP_NON;
        }
        return Double.NaN;
    }

    /**
     * 断板族排序（纯函数，便于 JVM 单测）。
     * 返回负数表示 a 应排在 b 前；只在两者完全等价时返回 0。
     *
     * 键序：top 首键（仅 h≥TOP_MIN_H 时提权）→ h 降序 → 今日涨幅 ch 降序。
     */
    static int rankBroken(int topA, int hA, double chA, int topB, int hB, double chB) {
        if (!TOP_ON) {
            if (hA != hB) return hB - hA;
            if (chA != chB) return chA > chB ? -1 : 1;
            return 0;
        }
        int ka = (hA >= TOP_MIN_H && topA == 1) ? 0 : 1;
        int kb = (hB >= TOP_MIN_H && topB == 1) ? 0 : 1;
        if (ka != kb) return ka - kb;
        if (hA != hB) return hB - hA;
        if (chA != chB) return chA > chB ? -1 : 1;
        return 0;
    }

    public static String line(int f) {
        return NAME[f] + "：净 " + Data.fmt(EXP[f], 3) + "%/笔 · 胜 " + Data.fmt(WR[f], 1)
                + "% · 赔 " + Data.fmt(PAY[f], 2) + " · n=" + SAMPLES[f]
                + " · 年 " + Data.fmt(YEARS[f][0], 2) + "/" + Data.fmt(YEARS[f][1], 2) + "/" + Data.fmt(YEARS[f][2], 2);
    }
}
