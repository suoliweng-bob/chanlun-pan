package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 扫描条件优化器：每天收盘后按“当天市场温度 + 近 10 个交易日快照”算一档建议阈值，
 * 只提建议、不自动生效；用户点“采用”才写进生效参数，点“忽略”当天不再打扰。
 */
public class Opt {
    static final String K_CHG_MIN = "opt_chg_min", K_CHG_MAX = "opt_chg_max";
    static final String K_TURN_MIN = "opt_turn_min", K_TURN_MAX = "opt_turn_max";
    static final String K_AMT = "opt_amt";           // 成交额门槛（亿）
    static final String K_SUG = "opt_sug";           // 最近一次建议（JSON）
    static final String K_ACT = "opt_act";           // 今天是否已处理：applied / ignored
    static final String K_LOG = "opt_log";           // 建议与处理流水
    static final String K_MH = "mkt_hist";           // 近 10 日市场快照
    static final String K_BONUS = "opt_bonus_min";   // 加分门槛（回收学习可建议改）
    static final String K_SUGL = "opt_sug_learn", K_ACL = "opt_act_learn";

    static final double D_CHG_MIN = 2.0, D_CHG_MAX = 7.5, D_TURN_MIN = 2.0, D_TURN_MAX = 18.0, D_AMT = 0.8;
    static final double D_BONUS = 2;

    /** 当前生效的参数：{涨幅下限, 涨幅上限, 换手下限, 换手上限, 成交额(亿)} */
    public static double[] cur(Context c) {
        return new double[]{
                Store.dbl(c, K_CHG_MIN, D_CHG_MIN),
                Store.dbl(c, K_CHG_MAX, D_CHG_MAX),
                Store.dbl(c, K_TURN_MIN, D_TURN_MIN),
                Store.dbl(c, K_TURN_MAX, D_TURN_MAX),
                Store.dbl(c, K_AMT, D_AMT),
                Store.dbl(c, K_BONUS, D_BONUS)
        };
    }

    /** 加分门槛：自动候选/手动扫描的第三道过滤（默认 2，回收学习建议过才会变） */
    public static int bonusMin(Context c) {
        return (int) Math.round(Store.dbl(c, K_BONUS, D_BONUS));
    }

    static String today() { return Fmt.now().substring(0, 10); }

    /** 记录今日市场快照（每天一条，保留 10 条） */
    public static void snap(Context c) {
        try {
            Data.Mk m = Data.marketFromCache(c);
            if (m == null || !m.ok) return;
            JSONArray arr = new JSONArray(Store.str(c, K_MH, "[]"));
            JSONArray out = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                if (today().equals(o.optString("d"))) continue;   // 今天覆盖
                out.put(o);
            }
            JSONObject n = new JSONObject();
            n.put("d", today());
            n.put("up", m.up);
            n.put("dn", m.down);
            n.put("zt", m.zt);
            n.put("dt", m.dt);
            n.put("emo", m.market);
            out.put(n);
            // 只留最近 10 条
            JSONArray keep = new JSONArray();
            for (int i = Math.max(0, out.length() - 10); i < out.length(); i++) keep.put(out.get(i));
            Store.setStr(c, K_MH, keep.toString());
        } catch (Throwable ignore) { }
    }

    /** 算建议（同一天只算一次；返回建议 JSON，失败返回 null） */
    public static JSONObject suggest(Context c) {
        try {
            String ex = Store.str(c, K_SUG, "");
            if (!ex.isEmpty()) {
                JSONObject o = new JSONObject(ex);
                if (today().equals(o.optString("date"))) return o;
            }
            snap(c);
            JSONArray arr = new JSONArray(Store.str(c, K_MH, "[]"));
            double upR = 0, limS = 0, emoS = 0;
            int n = 0;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                int up = o.optInt("up"), dn = o.optInt("dn"), zt = o.optInt("zt"), dt = o.optInt("dt");
                upR += (up + dn > 0) ? (double) up / (up + dn) : 0.5;
                limS += (double) zt / (zt + dt + 1);
                emoS += o.optInt("emo") / 100.0;
                n++;
            }
            if (n == 0) return null;
            upR /= n; limS /= n; emoS /= n;
            double temp = 0.45 * upR + 0.30 * Math.min(1.0, limS) + 0.25 * emoS;

            double cm = D_CHG_MIN, cx = D_CHG_MAX, tm = D_TURN_MIN, tx = D_TURN_MAX, am = D_AMT;
            String tag, why;
            if (temp >= 0.62) {
                tag = "偏强";
                cm = 2.5; cx = 9.0; tm = 2.0; tx = 22.0; am = 0.8;
                why = "近" + n + "日上涨家数占比 " + pct(upR) + "、涨停/跌停 " + String.format("%.1f", limS * 10)
                        + "、情绪均值 " + pct(emoS) + " → 偏强，可放宽追高与换手";
            } else if (temp >= 0.45) {
                tag = "中性";
                why = "近" + n + "日上涨家数占比 " + pct(upR) + "、情绪均值 " + pct(emoS) + " → 维持现有条件";
            } else {
                tag = "偏弱";
                cm = 1.5; cx = 6.0; tm = 3.0; tx = 15.0; am = 1.2;
                why = "近" + n + "日上涨家数占比 " + pct(upR) + "、涨停/跌停 " + String.format("%.1f", limS * 10)
                        + "、情绪均值 " + pct(emoS) + " → 偏弱，收紧涨幅上限、抬高成交额门槛";
            }

            JSONObject s = new JSONObject();
            s.put("date", today());
            s.put("tag", tag);
            s.put("temp", Math.round(temp * 100) / 100.0);
            s.put("chg_min", cm);
            s.put("chg_max", cx);
            s.put("turn_min", tm);
            s.put("turn_max", tx);
            s.put("amt", am);
            s.put("why", why);
            s.put("n", n);
            Store.setStr(c, K_SUG, s.toString());
            // 换了新建议，今天的处理标记清空
            Store.setStr(c, K_ACT, "");
            return s;
        } catch (Throwable e) {
            return null;
        }
    }

    static String pct(double v) { return String.format("%.0f%%", v * 100); }

    /** 今天还有没有待确认的建议 */
    public static JSONObject pending(Context c) {
        try {
            JSONObject ln = pending1(c, K_SUGL, K_ACL);
            if (ln != null) return ln;
            return pending1(c, K_SUG, K_ACT);
        } catch (Throwable e) {
            return null;
        }
    }

    static JSONObject pending1(Context c, String kSug, String kAct) {
        try {
            if (!Store.str(c, kAct, "").isEmpty()) return null;
            String ex = Store.str(c, kSug, "");
            if (ex.isEmpty()) return null;
            JSONObject o = new JSONObject(ex);
            if (!today().equals(o.optString("date"))) return null;
            return o;
        } catch (Throwable e) {
            return null;
        }
    }

    /** 采用建议：写进生效参数，并记流水 */
    public static void accept(Context c) {
        try {
            JSONObject o = pending(c);
            if (o == null) return;
            if ("learn".equals(o.optString("kind"))) {
                Store.setDbl(c, K_BONUS, o.optDouble("bonus", D_BONUS));
                Store.setStr(c, K_ACL, "applied");
                log(c, o, 1);
                return;
            }
            Store.setDbl(c, K_CHG_MIN, o.optDouble("chg_min", D_CHG_MIN));
            Store.setDbl(c, K_CHG_MAX, o.optDouble("chg_max", D_CHG_MAX));
            Store.setDbl(c, K_TURN_MIN, o.optDouble("turn_min", D_TURN_MIN));
            Store.setDbl(c, K_TURN_MAX, o.optDouble("turn_max", D_TURN_MAX));
            Store.setDbl(c, K_AMT, o.optDouble("amt", D_AMT));
            Store.setStr(c, K_ACT, "applied");
            log(c, o, 1);
        } catch (Throwable ignore) { }
    }

    /** 忽略：今天不再提示，并记流水（连续忽略会影响下次是否还推） */
    public static void ignore(Context c) {
        try {
            JSONObject o = pending(c);
            if (o == null) return;
            if ("learn".equals(o.optString("kind"))) {
                Store.setStr(c, K_ACL, "ignored");
                log(c, o, 0);
                return;
            }
            Store.setStr(c, K_ACT, "ignored");
            log(c, o, 0);
        } catch (Throwable ignore) { }
    }

    static void log(Context c, JSONObject o, int applied) {
        try {
            JSONArray arr = new JSONArray(Store.str(c, K_LOG, "[]"));
            JSONObject r = new JSONObject();
            r.put("d", today());
            r.put("tag", o.optString("tag"));
            r.put("temp", o.optDouble("temp", 0));
            r.put("cm", o.optDouble("chg_min", 0));
            r.put("cx", o.optDouble("chg_max", 0));
            r.put("tm", o.optDouble("turn_min", 0));
            r.put("tx", o.optDouble("turn_max", 0));
            r.put("am", o.optDouble("amt", 0));
            r.put("applied", applied);
            arr.put(r);
            JSONArray keep = new JSONArray();
            for (int i = Math.max(0, arr.length() - 40); i < arr.length(); i++) keep.put(arr.get(i));
            Store.setStr(c, K_LOG, keep.toString());
        } catch (Throwable ignore) { }
    }

    /** 建议一句话：涨幅 1.5~6% ｜ 换手 3~15% ｜ 成交额≥1.2亿 */
    public static String line(JSONObject o) {
        if (o == null) return "";
        if ("learn".equals(o.optString("kind")))
            return String.format("加分门槛 %d → %d（%d 条回收样本，T+1 涨 %s）",
                    o.optInt("from", 2), o.optInt("bonus", 2), o.optInt("n", 0),
                    pct(o.optDouble("p1", 0)));
        return String.format("涨幅 %.1f~%.1f%% ｜ 换手 %.0f~%.0f%% ｜ 成交额≥%.1f亿",
                o.optDouble("chg_min", 0), o.optDouble("chg_max", 0),
                o.optDouble("turn_min", 0), o.optDouble("turn_max", 0), o.optDouble("amt", 0));
    }

    /** 当前生效参数一句话（给设置/说明用） */
    public static String curLine(Context c) {
        double[] p = cur(c);
        return String.format("涨幅 %.1f~%.1f%% ｜ 换手 %.0f~%.0f%% ｜ 成交额≥%.1f亿 ｜ 加分≥%d",
                p[0], p[1], p[2], p[3], p[4], bonusMin(c));
    }
}
