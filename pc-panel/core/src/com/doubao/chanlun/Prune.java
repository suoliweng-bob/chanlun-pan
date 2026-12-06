package com.doubao.chanlun;

/**
 * 10.7.27（P2-10）：清理判据从 Android 代码里拆出来的纯逻辑，便于 JVM 单测。
 *
 * 背景：台账按月分键 `scan_log_yyyyMM`，prune 只删这一类；单票累计键 `scan_hit_<code>`
 * 的值是 "天数|首次|最近"，从来没被清理过——扫过的票越来越多，这份键只增不减。
 * 判据本身不碰 Android，放在这里才能被 run_java_unit 覆盖。
 */
public final class Prune {

    /** "2026-12-03" / "2026/12/03" / "20261203" / "202612" → "202612"；认不出返回空串 */
    public static String monthOf(String day) {
        if (day == null) return "";
        String d = day.trim();
        if (d.length() < 6) return "";
        if (d.length() >= 7 && (d.charAt(4) == '-' || d.charAt(4) == '/')) {
            if (!digits(d, 0, 4) || !digits(d, 5, 7)) return "";
            return d.substring(0, 4) + d.substring(5, 7);
        }
        if (digits(d, 0, 6)) return d.substring(0, 6);
        return "";
    }

    /** 月份是否早于保留下限。月份认不出来按「过期」处理——宁可删掉一条统计，也不留永久垃圾 */
    public static boolean older(String month, String floorMonth) {
        if (month == null || month.length() != 6 || floorMonth == null || floorMonth.length() != 6) return true;
        return month.compareTo(floorMonth) < 0;
    }

    /** 单票累计值 "天数|首次|最近" 判过期：最近日期所在月早于下限就整键删掉 */
    public static boolean hitOlder(String val, String floorMonth) {
        if (val == null) return true;
        String[] p = val.split("\\|", -1);
        String last = p.length >= 3 ? p[2] : "";
        return older(monthOf(last), floorMonth);
    }

    static boolean digits(String s, int from, int to) {
        for (int i = from; i < to && i < s.length(); i++) if (s.charAt(i) < '0' || s.charAt(i) > '9') return false;
        return to <= s.length();
    }

    private Prune() { }
}
