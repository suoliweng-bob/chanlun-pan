package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 扫描台账（10.3.0）：
 *
 * 一天一条 —— 当天哪一轮扫描先跑成，就记那一轮；自动 15:05 和手动扫描都算，
 * 后来再扫成功就覆盖同一天（保留最新一轮，页面标「自动 / 手动」）。
 * 失败轮只在当天还没有成功记录时才留一条，绝不把失败写成「扫了 0 只」。
 *
 * 每天存：时点、来源、大盘档、候选/合格池/可做/达线、当轮名单（代码+等级+名称+当时价）。
 * 单票另记「被记过几天 / 首次 / 最近」，键独立，避免每次扫描整块读写。
 *
 * 只记账，不判好坏：出现次数与超额都不进任何打分、排序或推荐文案。
 */
public class ScanLog {

    static final String K = "scan_log_";      // + yyyyMM，按月分键，单键不至于过大
    static final int KEEP_MONTH = 4;          // 保留最近 4 个自然月（约 120 天）
    static final String HIT = "scan_hit_";    // + code，值 "天数|首次|最近"

    // ---------------- 写 ----------------

    /** 扫描成功后调用：同一天重跑只覆盖，不追加第二条。auto 只影响「自动/手动」标注 */
    public static void record(Context c, ScanEngine.Result r, boolean auto) {
        if (r == null) return;
        String now = Fmt.now();                       // yyyy-MM-dd HH:mm:ss
        String day = now.substring(0, 10);
        try {
            JSONObject d = new JSONObject();
            d.put("day", day);
            d.put("t", now.substring(11, 16));
            d.put("src", auto ? "自动" : "手动");
            d.put("mkt", mktName());
            d.put("nCand", r.nCand);
            d.put("nPass", r.nPass);
            d.put("nOk", r.nOk);
            d.put("nRel", r.nRel);
            d.put("nObs", r.nObs);
            d.put("nRow", r.rows.size());
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < r.rows.size(); i++) {
                Data.Row x = r.rows.get(i);
                if (x == null) continue;
                if (sb.length() > 0) sb.append(",");
                sb.append(x.code).append("|").append(x.grade).append("|")
                        .append(x.name == null ? "" : x.name).append("|")
                        .append(String.format(java.util.Locale.CHINA, "%.2f", x.price));
            }
            d.put("codes", sb.toString());
            d.put("fail", "");
            putDay(c, day, d);
            touchHits(c, day, r);
            prune(c);
        } catch (Throwable ignore) { }
    }

    /** 扫描失败也留一条：写 fail 与原因。当天已有成功记录则不覆盖（成功优先） */
    public static void recordFail(Context c, String why, boolean auto) {
        String now = Fmt.now();
        String day = now.substring(0, 10);
        try {
            if (okToday(c, day)) return;
            JSONObject d = new JSONObject();
            d.put("day", day);
            d.put("t", now.substring(11, 16));
            d.put("src", auto ? "自动" : "手动");
            d.put("codes", "");
            d.put("fail", why == null || why.isEmpty() ? "扫描未完成" : why);
            putDay(c, day, d);
            prune(c);
        } catch (Throwable ignore) { }
    }

    /** 当天是否已有一条成功记录 */
    static boolean okToday(Context c, String day) {
        JSONObject o = dayOf(c, day);
        return o != null && o.optString("fail", "").isEmpty();
    }

    /** 按日写进对应月份键；同日已有则替换 */
    static void putDay(Context c, String day, JSONObject d) {
        String k = K + day.substring(0, 7).replace("-", "");
        JSONArray a = readArr(c, k);
        int at = -1;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && day.equals(o.optString("day"))) { at = i; break; }
        }
        try {
            if (at >= 0) a.put(at, d); else a.put(d);
        } catch (Throwable ignore) { }
        Store.prefs(c).edit().putString(k, a.toString()).apply();
    }

    /** 逐票出现天数与首末日期；一天只加一次（一天只有一条台账） */
    static void touchHits(Context c, String day, ScanEngine.Result r) {
        android.content.SharedPreferences.Editor e = Store.prefs(c).edit();
        for (int i = 0; i < r.rows.size(); i++) {
            Data.Row x = r.rows.get(i);
            if (x == null || x.code == null || x.code.isEmpty()) continue;
            hitPut(e, c, x.code, day);
        }
        e.apply();
    }

    /** 单票存档加一天（同一天只加一次） */
    static void hitPut(android.content.SharedPreferences.Editor e, Context c, String code, String day) {
        String key = HIT + code;
        String v = Store.prefs(c).getString(key, "");
        String[] p = v.split("\\|", -1);
        int n = 1;
        String first = day;
        if (p.length >= 3 && !p[1].isEmpty()) {
            if (day.equals(p[2])) return;              // 当天已记过，别重复加
            try { n = Integer.parseInt(p[0]) + 1; } catch (Exception ignore) { n = 1; }
            first = p[1];
        }
        e.putString(key, n + "|" + first + "|" + day);
    }

    /** 只保留最近 KEEP_MONTH 个自然月的键，更早的整键删除 */
    static void prune(Context c) {
        try {
            java.util.Calendar now = java.util.Calendar.getInstance();
            java.text.SimpleDateFormat sf = new java.text.SimpleDateFormat("yyyyMM", java.util.Locale.CHINA);
            String floor = sf.format(new java.util.Date(
                    now.getTimeInMillis() - (long) KEEP_MONTH * 31L * 24 * 3600 * 1000));
            android.content.SharedPreferences.Editor e = null;
            for (String k : Store.prefs(c).getAll().keySet()) {
                boolean drop = false;
                if (k.startsWith(K)) {
                    drop = Prune.older(k.substring(K.length()), floor);
                } else if (k.startsWith(HIT)) {
                    // 10.7.27（P2-10）：单票累计键原来只增不减，跟「保留 4 个月」根本不对账。
                    // 判据取「最近一次被扫到」的日期，跟台账同一条下限。
                    drop = Prune.hitOlder(Store.prefs(c).getString(k, ""), floor);
                }
                if (drop) {
                    if (e == null) e = Store.prefs(c).edit();
                    e.remove(k);
                }
            }
            if (e != null) e.apply();
        } catch (Throwable ignore) { }
    }

    // ---------------- 读 ----------------

    static JSONArray readArr(Context c, String k) {
        try { return new JSONArray(Store.prefs(c).getString(k, "[]")); }
        catch (Throwable e) { return new JSONArray(); }
    }

    /** 全部日记录，按日期升序（末尾最新） */
    public static JSONArray load(Context c) {
        java.util.List<JSONObject> all = new java.util.ArrayList<JSONObject>();
        try {
            for (String k : Store.prefs(c).getAll().keySet()) {
                if (!k.startsWith(K)) continue;
                JSONArray a = readArr(c, k);
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.optJSONObject(i);
                    if (o != null) all.add(o);
                }
            }
        } catch (Throwable ignore) { }
        java.util.Collections.sort(all, new java.util.Comparator<JSONObject>() {
            @Override public int compare(JSONObject x, JSONObject y) {
                return x.optString("day").compareTo(y.optString("day"));
            }
        });
        JSONArray out = new JSONArray();
        for (int i = 0; i < all.size(); i++) out.put(all.get(i));
        return out;
    }

    /** 指定某一天的一条记录；没有返回 null（只读当月键，给页面反查用） */
    public static JSONObject dayOf(Context c, String day) {
        if (day == null || day.length() < 7) return null;
        JSONArray a = readArr(c, K + day.substring(0, 7).replace("-", ""));
        for (int i = a.length() - 1; i >= 0; i--) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && day.equals(o.optString("day"))) return o;
        }
        return null;
    }

    /** 单票：{天数, 首次, 最近}；没被记过返回 null */
    public static String[] hit(Context c, String code) {
        String v = Store.prefs(c).getString(HIT + code, "");
        String[] p = v.split("\\|", -1);
        if (p.length < 3 || p[0].isEmpty()) return null;
        return p;
    }

    /** 当天有没有记到（供观察区顶部一行判断是否显示「今日未扫描」） */
    public static JSONObject today(Context c) {
        return dayOf(c, Fmt.now().substring(0, 10));
    }

    // ---------------- 展示口径 ----------------

    /** 大盘档：跌<-2% / 平-2~+2% / 涨>+2%。取不到快照返回「—」 */
    public static String mktName() {
        try {
            int b = MktEnv.mktBucket();
            if (b < 0 || b > 2) return "--";
            return Data.MKT2LB[b];
        } catch (Throwable e) { return "--"; }
    }

    /**
     * 当日超额：该日名单里已结算部分的平均净收益（%，含双边成本，来自 PickTrack）。
     * 还没结算就返回空串——不拿未结算的样本充数，页面显示「—」。
     */
    public static String net(Context c, String day) {
        try {
            JSONArray a = PickTrack.load(c);
            for (int i = a.length() - 1; i >= 0; i--) {
                JSONObject d = a.optJSONObject(i);
                if (d == null || !day.equals(d.optString("day"))) continue;
                JSONArray ls = d.optJSONArray("list");
                if (ls == null) return "";
                double s = 0; int n = 0;
                for (int k = 0; k < ls.length(); k++) {
                    JSONObject x = ls.optJSONObject(k);
                    if (x != null && x.has("ret")) { s += x.optDouble("ret", 0); n++; }
                }
                if (n == 0) return "";
                double m = s / n;
                return (m >= 0 ? "+" : "") + String.format(java.util.Locale.CHINA, "%.2f", m) + "%";
            }
        } catch (Throwable ignore) { }
        return "";
    }
}
