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
        if (d == null || d.length() != 8) return true;
        String t = Data.todayYmd();
        if (d.equals(t)) return false;
        // 11.6.4：休市日（周末）只要表是「最近一个工作日」的，就不算旧。
        // 周六上午拿着 12-04 收盘表是正常状态，原来一律报橙「不是今天的」，全是假警报。
        // 法定节假日仍按工作日近似（离线拿不到交易所日历），最多多报一天。
        if (!PickLocal.tradeDay() && d.equals(prevWorkday(t))) return false;
        return true;
    }

    /** 上一个工作日（周末回退；节假日近似） */
    static String prevWorkday(String ymd) {
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyyMMdd");
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.setTime(f.parse(ymd));
            for (int i = 0; i < 10; i++) {
                c.add(java.util.Calendar.DAY_OF_MONTH, -1);
                int wd = c.get(java.util.Calendar.DAY_OF_WEEK);
                if (wd != java.util.Calendar.SATURDAY && wd != java.util.Calendar.SUNDAY) break;
            }
            return f.format(c.getTime());
        } catch (Throwable e) { return ""; }
    }

    /** 表生成时刻（pick.json 的 ts）：12-05 00:26；拿不到就空 */
    static String genAt() {
        String s = Data.PKTS;
        if (s == null || s.length() < 16) return "";
        return s.substring(5, 10) + " " + s.substring(11, 16);
    }

    /**
     * 一行时点条。
     *
     * 11.6.4 改口径：原来把「名单日」和「表生成时刻」拼成一句「12-04 00:26 版 · 距今 13 分钟」，
     * 读者会误认为这是一份 12-04 凌晨的旧表；而「距今」其实算的是表的生成时间。现在分两种说法：
     *  · 交易日当天：12-05 15:12 版 · 距今 8 分钟 · 下次 11:32
     *  · 休市日（表=最近交易日）：12-04 收盘版 · 表生成 12-05 00:26 · 周六休市 · 下次 下一交易日 09:26
     *  · 真的落后：⚠ 名单还停在 12-03（12-04 00:26 生成）· 距今 1 天前 · 下次 09:26
     */
    static String line() {
        StringBuilder b = new StringBuilder();
        String dd = Data.PKDAY;
        boolean has = dd != null && dd.length() == 8;
        String md = has ? dd.substring(4, 6) + "-" + dd.substring(6, 8) : "";
        boolean today = has && dd.equals(Data.todayYmd());
        String at = Data.PKBATCH == null ? "" : Data.PKBATCH.trim();
        if (at.isEmpty()) at = hhmmOfTs();
        String g = genAt();

        if (stale()) {
            b.append("⚠ 名单还停在 ").append(has ? md : "未知日");
            if (!g.isEmpty()) b.append("（").append(g).append(" 生成）");
            String a = age();
            if (!a.isEmpty()) b.append(" · 距今 ").append(a);
            b.append(" · 下次 ").append(nextWord());
            return b.toString();
        }
        if (today) {
            b.append(md).append(" ");
            if (!at.isEmpty()) b.append(at).append(" 版 · ");
            String a = age();
            if (!a.isEmpty()) b.append("距今 ").append(a).append(" · ");
            b.append("下次 ").append(nextWord());
            return b.toString();
        }
        // 休市日：表就是最近交易日的收盘结果，属于正常态，不报警
        b.append(md).append(" 收盘版");
        if (!g.isEmpty()) b.append(" · 表生成 ").append(g);
        b.append(" · ").append(Data.todayWeekend() ? "周末休市" : "休市");
        b.append(" · 下次 下一交易日 ").append(L[0]);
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
