package com.doubao.chanlun;

/**
 * 11.9.4：数字的显示口径与语义色，全项目唯一入口。
 *
 * 起因：同一个数字在不同页面各写一套——涨跌幅有的带符号有的不带、金额阈值一处 100 一处 10、
 * 更要命的是「5 日 ±x%」下跌时被染成 TXT5（灰），看着跟「没数据」一样。文字颜色本来就承担语义，
 * 散着写就一定会走样。所以把「这个数是多少钱/多少家/多少个点」和「这个数算好算坏」分开：
 *
 * 一、颜色只分五类（不新增色值，弱化档才用 40 透明版）
 *    涨跌   ：Num.c / Num.cw —— 红涨、绿跌、零值中性灰（零不染红绿）
 *    规模   ：TXT0/TXT1 —— 只表示多大，不表示好坏，永不染涨跌色
 *    阈值   ：KEY 金 —— 只给「用户要盯的那条线」，且必须连带阈值本身一起出现
 *    警示   ：WARN/STOP 橙 —— 不达标、需注意
 *    缺失   ：TXT5 + 「--」 —— 与 0 严格分开，缺数据不写 0
 *
 * 二、格式只走这几个函数
 *    涨跌幅 2 位带符号，零写 0.00%；占比 1 位不带符号；家数/天数/只数整数 + 空格 + 单位；
 *    金额按量级给位（≥100 亿不给小数，10–100 给一位，其余两位，小于 0.005 写「<0.01亿」）；
 *    0–100 分整数不带百分号。缺失一律「--」。
 */
final class Num {
    private Num() { }

    static boolean bad(double v) { return Double.isNaN(v) || Double.isInfinite(v); }

    /** 涨跌幅：2 位小数、正数带 +、零不带符号、缺失 -- */
    static String pct(double v) { return pct(v, 2); }

    static String pct(double v, int d) {
        if (bad(v)) return "--";
        double m = Math.pow(10, d);
        double r = Math.round(v * m) / m;
        if (r == 0) return Fmt.fmt(0, d) + "%";
        return (r > 0 ? "+" : "") + Fmt.fmt(r, d) + "%";
    }

    /** 占比（上涨占比、涨占、集中度）：1 位、不带符号 —— 它不是涨跌，别加 + */
    static String share(double v) {
        if (bad(v)) return "--";
        return Fmt.fmt(v, 1) + "%";
    }

    /** 带符号但不带单位的数（pp、倍、档）：+1.20 / -0.35；零不带 +。
     *  pp 是百分点差，不是百分比，套 pct 会多长出一个 % —— 所以要单独一支。 */
    static String sig(double v, int d) {
        if (bad(v)) return "--";
        double m = Math.pow(10, d);
        double r = Math.round(v * m) / m;
        if (r == 0) return Fmt.fmt(0, d);
        return (r > 0 ? "+" : "") + Fmt.fmt(r, d);
    }

    /** 无量性的整数（家数、天数、分数）：不染涨跌色，单位由调用方给 */
    static String cnt(double v) {
        if (bad(v)) return "--";
        return Fmt.fmt(v, 0);
    }

    static String cnt(double v, String unit) { return cnt(v) + " " + unit; }

    /** 金额（入参单位：亿） */
    static String amt(double yi) {
        if (bad(yi)) return "--";
        double a = Math.abs(yi);
        if (a >= 100) return Fmt.fmt(yi, 0) + "亿";
        if (a >= 10) return Fmt.fmt(yi, 1) + "亿";
        if (a >= 0.005) return Fmt.fmt(yi, 2) + "亿";
        if (yi == 0) return "0亿";
        return (yi > 0 ? "" : "-") + "<0.01亿";
    }

    /** 带符号的金额（净流入/净额这类有方向的量）：+3.20亿 / -1.05亿 */
    static String amtSigned(double yi) {
        if (bad(yi)) return "--";
        String a = amt(Math.abs(yi));
        if (yi == 0) return "0亿";
        return (yi > 0 ? "+" : "-") + a;
    }

    /** 涨跌语义色：红涨、绿跌、零中性 */
    static int c(double v) {
        if (bad(v)) return Palette.TXT5;
        if (v > 0) return Palette.UP;
        if (v < 0) return Palette.DOWN;
        return Palette.TXT3;
    }

    /** 弱化档涨跌色（副行、脚注用）：同语义，透明度 40% */
    static int cw(double v) {
        if (bad(v)) return Palette.TXT5;
        if (v > 0) return Palette.UP_40;
        if (v < 0) return Palette.DOWN_40;
        return Palette.TXT5;
    }

    /** 缺失统一灰 */
    static int miss() { return Palette.TXT5; }
}
