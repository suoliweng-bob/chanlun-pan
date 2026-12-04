package com.doubao.chanlun;

import org.json.JSONObject;

/**
 * 8.39.3：缺数据显示口径（D-09）。
 *
 * 原来大量字段用 optDouble(key) 取值，键缺失时默认 0，界面上显示 0.00，
 * 和「真实的 0」无法区分——比如目标位没算出来，会被读成「目标价 0 元」。
 * 这里统一：键不存在、值为 null/非数字时显示 --，真实 0 照常显示 0.00。
 *
 * 注意：本类依赖 org.json，属于 Android 侧类，不进 behavior.py 的纯 JVM 编译；
 * 纯逻辑格式化仍留在 Fmt。
 */
final class Nz {
    private Nz() { }

    /** 数值显示：键缺失或值非法给 --，否则按 d 位小数格式化（真实 0 显示 0.00） */
    static String d(JSONObject o, String key, int d) {
        if (o == null || !o.has(key)) return "--";
        double v = o.optDouble(key, Double.NaN);
        return v != v ? "--" : Fmt.fmt(v, d);
    }

    /** 带正负号的百分比口径：键缺失给 --，真实 0 给 +0.00% */
    static String pct(JSONObject o, String key) {
        if (o == null || !o.has(key)) return "--";
        double v = o.optDouble(key, Double.NaN);
        if (v != v) return "--";
        return (v >= 0 ? "+" : "") + Fmt.fmt(v, 2) + "%";
    }
}
