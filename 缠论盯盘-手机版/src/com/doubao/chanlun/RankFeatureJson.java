package com.doubao.chanlun;

import java.util.Locale;

/** 决策特征快照的纯 Java 序列化契约；不依赖 Android，JVM 可直接做黄金用例。 */
final class RankFeatureJson {
    static final String SCHEMA = "rank_features_v1";
    private RankFeatureJson() {}

    /** JSON 不允许 NaN/Infinity；缺失统一为 null，禁止按 0 填充。 */
    static String num(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return "null";
        if (v == 0.0) return "0";
        return Double.toString(v); // Locale 无关，JSON 接受标准 double 与科学计数法
    }

    static String quote(String s) {
        if (s == null) return "null";
        StringBuilder b = new StringBuilder(s.length() + 8).append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                case '\b': b.append("\\b"); break;
                case '\f': b.append("\\f"); break;
                default:
                    if (c < 0x20) b.append(String.format(Locale.US, "\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        return b.append('"').toString();
    }
}
