package com.doubao.chanlun;

/**
 * JVM 单元测试专用替身：只补被纯逻辑类用到的两个静态成员。
 * 真机 Data.java 依赖 Android，不能在 JVM 上跑；这里的 fmt 与线上实现保持同格式
 * （d==2 → "0.00"，d==3 → "0.000"，其余 "0.0"），MKTC 由测试用例按需注入。
 * 本文件只在 tests/suite/jvm 下参与编译，不进 APK。
 */
class Data {
    static int[] MKTC = null;
    static int BID = 0;

    static String fmt(double v, int d) {
        return String.format(java.util.Locale.US, d == 2 ? "%.2f" : (d == 3 ? "%.3f" : "%.1f"), v);
    }
}
