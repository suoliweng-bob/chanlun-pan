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
 */
public class DragonTac {

    /**
     * 11.0.0（DRG-20261204T）：空间板排序键上线。
     * 断板族加第三键 top（昨日连板高度 == 昨日全市场最高连板），但只在高位（≥4 板）当首键。
     * 依据：断板×最高板 n=154 +1.80（t3.03）；×最高且≥4 板 n=119 +1.97（t2.88）；
     *       ×非最高且≥4 板 n=192 +0.79（t1.61）；3 板空间板无独立样本，不提权。
     * 首阴族方向相反（×非最高且≥4 板 +2.19 > ×最高 +1.31），只标 top 不改排序。
     */
    /**
     * 11.1.0（DRG-20261205A）：HOT 关闭线 3% → 5%，依据 tools/hot_scan.py（2021~2026-12-03 样本）。
     * 断板+首阴合并、按沪深300 20 日涨幅分档后并不单调：
     *   m20 < -3% +1.87 / +2.25（最好）；-1~0% +0.07（最差）；+2~3% +0.25（次差）；
     *   +3~5% +1.83（t2.73、胜率57.8，这档反而是好档）；≥+5% +0.10 / +0.35（趋零）。
     * 即「越热越该关」只对 ≥5% 成立；旧 3% 线把 +3~5% 这段正期望一起关掉了。
     * walk-forward：全开 +1.04 / 关≥5% +1.33 / 关≥3% +1.22 / 关≥2% +1.38（2026 段 1.59/1.44/1.36）。
     * 关≥5% 保留 77% 样本且三年逐段优于全开 → 采用 5.0；降到 2% 的假设不成立（2026 段被 5% 打败）。
     */
    public static final String VER = "DRG-20261205A";  // 12-05：HOT 关闭线 3%→5% + 连板高度双源自愈
    public static final double COST = 0.15;        // 双边成本 %
    public static final double HOT = 5.0;          // 沪深300 20 日 >+5% 视为强涨，龙头族整体关闭
    public static final int TOTAL_CAP = 3;         // 只留强格后合计最多只数（1板/2板首阴全退）

    public static final int SHOU = 0;              // 龙头首阴
    public static final int BROKEN = 1;            // 断板次日
    public static final int LOWOPEN = 2;           // 二板+次日深低开
    // 8.43.1：不属三族的票不再在候选阶段丢掉，打这个标签进候选池排后面。
    // 它没有战法背书，所以只出现在候选里、不生成纸面记录（结算统计也跳过）。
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
    public static final double[] EXP = {0.850, 0.550, 1.500};   // 低开族无样本支撑，仅留值不参与出票
    public static final double[] WR = {44.2, 49.6, 46.0};
    public static final double[] PAY = {1.73, 1.31, 2.14};
    /** 名额：首阴 1 / 断板 2 / 低开 0。只看高位强格，1 板与 2 板首阴全部出局 */
    public static final int[] CAP = {1, 2, 0};
    /**
     * 2026-12-03 分层体检（tools/dragon_strat.py，28,034 个「昨涨停/连板→今未封」事件，2021-01~2026-12）：
     *   T+1 净（扣 0.15）按昨日连板高度：1 板 +0.49 / 2 板 +0.92 / 3 板 +2.00 / ≥4 板 +3.63，日级 t 6.7~9.6。
     *   1 板再按今日涨跌拆：涨 0~6% +0.71；跌 −4~0% +0.30；跌 <−4% +0.23（2026 年只剩 +0.08）→ 1 板只做「今日未跌」。
     *   同一次体检否掉了「缩量回踩更好」（1 板下跌+缩量<0.8 仅 +0.23、t 0.82）与「高位板只做低开」
     *   （≥4 板首阴形态 +4.35/笔、胜率 68.4%）。
     * 所以：断板族按高度分层排序，1 板最多留 1 只；首阴族按高度降序，不再额外限制高位板。
     *
     * 2026-12-03 二轮（tools/dragon_v2.py，涨跌幅 ≥9.5/19.5/29.5 判涨停，2,527,434 个事件）：
     *   上一轮用「收盘==round(昨收×1.1,2)」判涨停，复权价差几分钱就漏判（000001 六年只认出 2 次），
     *   导致连板高度整体失真。重算后：断板 1 板 +0.29（其中「1 板+跌≤-4%」仅 +0.05、t 0.72）、
     *   2 板 +0.32、3 板 +0.42~+0.60、≥4 板 +1.49~+1.78；首阴 2 板 +0.23、3 板 +0.60、≥4 板 +1.78；
     *   低开族在样本库里只剩 8 个可复算样本（样本行不含涨停日）→ CAP 置 0，暂不出票。
     *   非涨停形态全部 ≈0 或为负（MA5 上+缩量+小涨 -0.11、放量+涨0~3% 仅 +0.13），换血换不掉。
     */
    public static final int CAP_B1 = 0;      // 1 板已整体退出，保留常量仅为兼容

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
    /**
     * 真实成本口径（%/笔）。0.15 是回测基线用的"佣金+印花税"理想值，
     * 没算冲击成本、滑点、买不到的那一分钱。0.40 = 0.15 + 0.25 的保守附加。
     * 页面两个口径并排给：0.15 用于与回测对照，0.40 用于"这策略到实盘还剩多少"。
     */
    public static final double COST_REAL = 0.40;
    /** 两档差额（pp）。已结算记录只存 0.15 口径的 ret，真实口径由它减出来，不落第二份数据。 */
    public static final double COST_GAP = COST_REAL - COST;

    /** ret 已是「扣 0.15%」的净收益，换成 0.40% 口径就是再减一个差额。 */
    public static double retReal(double ret) {
        return ret - COST_GAP;
    }

    // ---------------- 11.0.2：可成交性 ----------------
    /**
     * 开盘价已经贴在涨停价上 → 按「买不到」处理。
     *
     * 口径是「次日开盘买」。开盘价等于涨停价，意味着要在涨停板上排队，一字板与秒板
     * 基本排不到；就算后来开板，成交价也不是开盘价了。所以不是"少赚"，是"没有这一笔"。
     * zt<=0 表示取不到涨停价（老接口/停牌），此时不判——宁可少判，也不误杀。
     */
    static boolean unbuyable(double open, double zt) {
        return zt > 0 && open > 0 && open >= zt - 0.001;
    }

    // ---------------- 11.1.1：纸面「与回测对不对得上」 ----------------
    /**
     * 某一笔纸面记录对应的回测期望（%，单笔口径）。
     *
     * 用途：把「已结算 N 笔 · 笔均 X%」和回测基线放一起，才能判断是正常波动还是策略失效。
     * 基线必须**按实际笔数加权**，不能按 CAP 名额加权——名额是限制不是分布，按它算出来的
     * 是一个从来没发生过的组合。
     *
     * 返回 Double.NaN 表示这笔没有可对照的回测值（未归族、或 tok=0 的高度未识别期），
     * 调用方遇到 NaN 就不该把这笔计入基线，但它的收益仍计入实际笔均。
     */
    public static double baseExp(int fam, int top, int tok) {
        if (fam == SHOU) return EXP[SHOU];
        if (fam == LOWOPEN) return EXP[LOWOPEN];
        if (fam == BROKEN) {
            if (tok != 1) return Double.NaN;      // 空间板未启用期：分不出档，不给基线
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
    public static final int[] SAMPLES = {2202, 30396, 8};       // 低开族只有 8 个可复算样本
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

    public static String line(int f) {
        return NAME[f] + "：净 " + Fmt.fmt(EXP[f], 3) + "%/笔 · 胜 " + Fmt.fmt(WR[f], 1)
                + "% · 赔 " + Fmt.fmt(PAY[f], 2) + " · n=" + SAMPLES[f]
                + " · 年 " + Fmt.fmt(YEARS[f][0], 2) + "/" + Fmt.fmt(YEARS[f][1], 2) + "/" + Fmt.fmt(YEARS[f][2], 2);
    }
}
