package com.doubao.chanlun;

// 由 tools/base_stat.py 用《追踪样本》一次性统计落盘，之后只读；不在运行时计算。
// 口径：入池后第 2 个交易日收益 t2（%），全池样本，非「可做」子集。
public class BaseStat {
    public static final String AS_OF = "20261127";
    public static final int DAYS = 20;
    public static final int N = 341;
    public static final double MED = -0.8;
    public static final double WIN = 44.0;

    // n < 30 不出数，避免小样本误导
    public static String line() {
        if (N < 30) return "";
        String m = (MED >= 0 ? "+" : "\u2212") + String.format("%.2f", Math.abs(MED));
        return "\u3010\u53c2\u8003\u3011\u8fd1 " + DAYS + " \u65e5\u540c\u6c60 " + N + " \u4f8b\uff0cT+2 \u4e2d\u4f4d "
                + m + "%\u3001\u80dc\u7387 " + Math.round(WIN) + "%\uff08\u622a\u81f3 "
                + AS_OF.substring(4, 6) + "-" + AS_OF.substring(6) + "\uff09";
    }
}
