package com.doubao.chanlun;

import java.text.DecimalFormat;
import java.util.List;

/**
 * 8.39.0：从 Data 拆出的格式化与展示口径（数字格式、日期、标签、配色）。
 *
 * 这些函数全项目 200+ 处调用，但一行状态都不碰。放在 Data 里时，
 * 想确认「-0.00 会不会显示成 0.00」得翻过 5000 行行情代码才找得到。
 * 口径不变：方法体逐字搬移；调用方由 Data.xxx 改为 Fmt.xxx。
 */
final class Fmt {
    private Fmt() { }


    public static String fmt(double v, int d) {
        // N5 缺数兜底：NaN/Inf 不落到 DecimalFormat 出 "NaN"，显 --，与 Num.bad 口径一致
        if (Double.isNaN(v) || Double.isInfinite(v)) return "--";
        String pattern;
        // 11.9.8：d<=0 原来落进 "0.0"，于是「涨停 3 家」被印成「3.0 家」、「成分 43」成「43.0」、
        // 热度 85 成 85.4——整屏都是 x.0。整数就该是整数：d<1 用 "0"。
        if (d <= 0) {
            pattern = "0";
        } else if (d == 1) {
            pattern = "0.0";
        } else {
            StringBuilder sb = new StringBuilder("0.");
            for (int i = 0; i < d; i++) sb.append('0');
            pattern = sb.toString();
        }
        DecimalFormat f = new DecimalFormat(pattern);
        String s = f.format(v);
        // 8.39.0：-0.001 会被格式化成 "-0.00"，界面上等于说「负的超额」，其实是零。
        // 四舍五入后为 0 时去掉负号；真实负数（-0.01）不受影响。
        if (s.startsWith("-") && s.matches("-0\\.0+")) s = s.substring(1);
        return s;
    }

    static String now() {
        java.text.SimpleDateFormat s = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        return s.format(new java.util.Date());
    }

    static double num(String s) {
        try { return Double.parseDouble(s); } catch (Exception e) { return 0; }
    }

    static double s2d(String v) {
        try { return Double.parseDouble(v.trim()); } catch (Exception e) { return 0; }
    }

    static String join(List<String> l, String sep) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < l.size(); i++) { if (i > 0) b.append(sep); b.append(l.get(i)); }
        return b.toString();
    }

    public static int peColor(double pe) {
        if (pe <= 0) return Palette.BAD;
        if (pe < 15) return Palette.DOWN;
        if (pe < 30) return Palette.KEY;
        if (pe < 60) return Palette.WARN;
        return Palette.BAD;
    }

    public static String peTag(double pe) {
        if (pe <= 0) return "亏损";
        if (pe < 15) return "低估";
        if (pe < 30) return "合理";
        if (pe < 60) return "偏贵";
        return "高估";
    }

    static double clampW(double v) { return Math.max(10, Math.min(90, v)); }
}
