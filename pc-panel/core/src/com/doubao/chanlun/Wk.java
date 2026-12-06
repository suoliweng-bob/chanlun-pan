package com.doubao.chanlun;

/** 8.38.4：日期→星期中文，从旧 ListActivity 迁出的公共小工具（观察区两页都在用）。 */
final class Wk {
    private Wk() { }
    static String wkCn(String yyyymmdd) {
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyyMMdd");
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.setTime(f.parse(yyyymmdd));
            String[] w = {"周日", "周一", "周二", "周三", "周四", "周五", "周六"};
            return w[c.get(java.util.Calendar.DAY_OF_WEEK) - 1];
        } catch (Exception e) { return ""; }
    }
}
