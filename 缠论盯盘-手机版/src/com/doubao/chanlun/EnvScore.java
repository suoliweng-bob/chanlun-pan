package com.doubao.chanlun;

/**
 * 8.44.0：环境分（ENV-20261201）——把原来散在三个地方的「今天该不该出手」合成一个数。
 *
 * 以前这三个判定各写一套、互相不知道：
 *   MktEnv.mktEnvGate    市场档 × 加分档的白名单，返回「禁 / 放」
 *   StateTac.exec/obs    四态里只有主升和高波算能执行
 *   PickLocal.obsOnly    震荡·低波 = 只看不动
 * 结果是同一只票在选股页被判「能出」，在详情页被判「环境不做」，日报又按第三种口径写。
 *
 * 现在只有一个分：四维相加，范围 -6 ~ +3，越高越适合出手。
 *   市场档（沪深300 20 日动量）  跌 +1 / 平 -1 / 涨 +2
 *   状态  （四态机）             主升 +1 / 高波 0 / 低波 -2 / 主跌 -2
 *   宽度  （regimeWeak）         正常 0 / 弱 -2
 *   情绪  （涨停<30 且 连板<=2且 中证2000<-1.5%）  正常 0 / 冰点 -3
 *
 * 这个分不决定「能不能出现」，只决定「排在多后面」：每 1 分在排序键里等值 0.05，
 * net/ATR% 的常见量级是 0.1~0.4，所以 -6 分约等于让出 0.3 的排序位，弱环境自然退到名单尾部，
 * 而不是从名单里消失。
 */
final class EnvScore {
    private EnvScore() { }

    static final String VER = "ENV-20261201";

    /** 每 1 分在排序键（net/ATR%）里的等值权重 */
    static final double W = 0.05;

    /** 中证2000 当日涨幅%，PickLocal 每轮扫描前灌入；页面侧没灌就按 0（不触发冰点） */
    static double idxChg = 0;

    static int mkt() {
        int k = MktEnv.mktBucket();
        if (k < 0) return 0;
        return k == 0 ? 1 : (k == 1 ? -1 : 2);
    }

    static int state() {
        switch (StateTac.state(Data.MKTC)) {
            case StateTac.UP: return 1;
            case StateTac.HI: return 0;
            case StateTac.DN: return -2;
            default: return -2;         // 震荡·低波
        }
    }

    static int width() {
        return Data.regimeWeak() ? -2 : 0;
    }

    static int emo() {
        int zt = Data.mktZt(), lb = Data.mktMaxLb();
        if (zt < 0 || lb < 0) return 0;
        return (zt < 30 && lb <= 2 && idxChg < -1.5) ? -3 : 0;
    }

    static int[] parts() {
        return new int[]{mkt(), state(), width(), emo()};
    }

    static int total() {
        int[] p = parts();
        return p[0] + p[1] + p[2] + p[3];
    }

    private static String nm(String s, int v) {
        return s + " " + (v > 0 ? "+" : "") + v;
    }

    /** 一行拆开四维，详情页和选股页共用同一句，避免两处口径又长歪 */
    static String note() {
        int[] p = parts();
        int t = p[0] + p[1] + p[2] + p[3];
        return nm("市场", p[0]) + "｜" + nm("状态", p[1]) + "｜" + nm("宽度", p[2])
                + "｜" + nm("情绪", p[3]) + " ＝ " + (t > 0 ? "+" : "") + t
                + "（排序 " + Fmt.fmt(t * W, 2) + "）";
    }

    /** 环境分对当日名单长度的作用：不是「环境差就不出」，是「环境差就少出、只留最硬的那几只」。
     *  日级变量对同一天的所有票是同一个数，塞进个股排序键等于全体加常数、名次一点不变——
     *  所以它只能作用在「今天出几只」上，这也才真的是排序。 */
    static int quota(int base) {
        int t = total();
        if (t >= 0) return base;
        if (t >= -2) return Math.max(3, base - 2);
        if (t >= -4) return Math.max(3, base - 4);
        return 3;
    }

    /** 弱环境提示语：只说明为什么排在后面，不说「不能做」 */
    static String tail() {
        int t = total();
        if (t <= -4) return "环境很弱（" + t + "），名单收缩到 3 只，只留最硬的";
        if (t < 0) return "环境中性偏弱（" + t + "），名单收缩、排序靠后";
        return "环境正常（" + (t > 0 ? "+" : "") + t + "）";
    }
}
