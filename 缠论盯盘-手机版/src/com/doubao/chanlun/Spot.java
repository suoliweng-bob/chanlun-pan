package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONObject;

/**
 * 10.7.33：全站「时点条」。
 *
 * 解决的问题：名单页只说"有 N 只"，不说"这是几点的、多久以前、下次什么时候重算"。
 * 用户要自己推断"现在看到的是 11:32 的旧版还是 15:12 的新版"，跨日更无从判断。
 *
 * 口径：以 pick.json 的 day / ts / batch 为唯一事实源（Data.PKDAY / PKTS / PKBATCH），
 * 不自己记时间、不读系统时钟以外的状态，避免"页面说 15:12、表里是 11:32"。
 */
public class Spot {

    /** 时点槽：与 PickLocal 的 OP/AM/RV/PM 同源，顺序固定 */
    static final int[] T = {PickLocal.OP, PickLocal.AM, PickLocal.RV, PickLocal.PM};
    static final String[] K = {"op", "am", "rv", "pm"};
    static final String[] L = {"09:26", "11:32", "14:45", "15:12"};

    static int hm() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        return c.get(java.util.Calendar.HOUR_OF_DAY) * 100 + c.get(java.util.Calendar.MINUTE);
    }

    /** 下一个还没到的槽；都过了就是明日第一槽 */
    static String nextWord() {
        int t = hm();
        for (int i = 0; i < T.length; i++) {
            if (T[i] > t) return L[i];
        }
        return "明日 " + L[0];
    }

    /** ts 里的时分（"2026-12-03 23:56" → "23:56"）；拿不到就空 */
    static String hhmmOfTs() {
        String s = Data.PKTS;
        if (s == null || s.length() < 16) return "";
        return s.substring(11, 16);
    }

    /** 距今多久：刚刚 / N 分钟前 / N 小时前 / N 天前 */
    static String age() {
        String s = Data.PKTS;
        if (s == null || s.length() < 16) return "";
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm");
            long t0 = f.parse(s.substring(0, 16)).getTime();
            long d = System.currentTimeMillis() - t0;
            if (d < 60L * 1000L) return "刚刚";
            long m = d / 60000L;
            if (m < 60) return m + " 分钟前";
            long h = m / 60;
            if (h < 24) return h + " 小时前";
            return (h / 24) + " 天前";
        } catch (Throwable e) { return ""; }
    }

    /** 名单不是今天的（跨日 / 未更新） */
    static boolean stale() {
        String d = Data.PKDAY;
        return d == null || d.length() != 8 || !d.equals(Data.todayYmd());
    }

    /** 一行时点条：⚠ 不是今天的 · 12-03 23:56 版 · 距今 4 小时前 · 下次 15:12 */
    static String line() {
        StringBuilder b = new StringBuilder();
        if (stale()) b.append("⚠ 不是今天的 · ");
        String dd = Data.PKDAY;
        if (dd != null && dd.length() == 8) {
            b.append(dd.substring(4, 6)).append("-").append(dd.substring(6, 8)).append(" ");
        } else {
            b.append("未同步 ");
        }
        String at = Data.PKBATCH == null ? "" : Data.PKBATCH.trim();
        if (at.isEmpty()) at = hhmmOfTs();
        if (!at.isEmpty()) b.append(at).append(" 版 · ");
        String a = age();
        if (!a.isEmpty()) b.append("距今 ").append(a).append(" · ");
        b.append("下次 ").append(nextWord());
        return b.toString();
    }

    /** 槽位进度：战法槽位 09:26✓ 11:32✕ 14:45· 15:12·（✓跑过 / ✕已过点未跑 / ·未到点） */
    static String slots(Context c) {
        StringBuilder b = new StringBuilder("战法槽位 ");
        int t = hm();
        for (int i = 0; i < T.length; i++) {
            if (i > 0) b.append(" ");
            boolean done = false;
            try { done = PickLocal.done(c, K[i]); } catch (Throwable ignore) { }
            b.append(L[i]).append(done ? "✓" : (T[i] <= t ? "✕" : "·"));
        }
        return b.toString();
    }

    /** 第二行：槽位 + （没出候选时的原因） */
    static String detail(Context c) {
        StringBuilder b = new StringBuilder(slots(c));
        String w = "";
        try { w = DragonLocal.note(c); } catch (Throwable ignore) { }
        if (w != null && !w.isEmpty()) b.append("｜").append(w);
        return b.toString();
    }

    /**
     * 10.7.34：名单名额构成——每只票为什么在名单里、名额卡在哪。
     * 数据只读 Data.PKP（服务端/本机名单同一份），不自己再算一遍判定。
     * 与龙头族候选的重合单独标，因为那两条链路目前仍是分开的（候选不占名单名额）。
     */
    static String quota(Context c) {
        int n = 0, ok = 0, rel = 0, obs = 0, hit = 0, f0 = 0, f1 = 0, f2 = 0;
        java.util.HashMap<String, String> fam = null;
        try { fam = DragonLocal.famToday(c); } catch (Throwable ignore) { }
        for (int i = 0; i < Data.PKP.size(); i++) {
            JSONObject o = Data.PKP.get(i);
            if (o == null) continue;
            n++;
            int g = o.optInt("grade", 2);
            if (g == 0) ok++;
            else if (g == 1) rel++;
            else obs++;
            String cd = o.optString("code", "");
            if (fam != null && !cd.isEmpty() && fam.containsKey(cd)) {
                hit++;
                String f = fam.get(cd);
                if ("首阴".equals(f)) f0++;
                else if ("断板".equals(f)) f1++;
                else f2++;
            }
        }
        StringBuilder b = new StringBuilder();
        b.append("名单 ").append(n).append(" 只：可做 ").append(ok);
        if (rel > 0) b.append(" / 相对最优 ").append(rel);
        b.append(" / 观察 ").append(obs);
        b.append(" ｜ 名额 ").append(PickLocal.TOTAL)
                .append("（同战法格 ≤").append(PickLocal.PER_TAC)
                .append("、同行业 ≤").append(PickLocal.IND_CAP).append("）");
        if (hit > 0) {
            b.append(" ｜ 与战法候选重合 ").append(hit).append(" 只（");
            if (f0 > 0) b.append("首阴 ").append(f0).append(" ");
            if (f1 > 0) b.append("断板 ").append(f1).append(" ");
            if (f2 > 0) b.append("低开 ").append(f2).append(" ");
            b.setLength(b.length() - 1);
            b.append("）");
        }
        return b.toString();
    }
}
