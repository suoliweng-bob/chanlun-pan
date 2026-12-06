package com.doubao.chanlun;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 11.7.3：板块强度每日落盘（本机样本口径）。
 *
 * 只记「本机有行情的样本 ≥5 只」的板块——没有样本就没有中位数，不能拿 0 充数。
 * 每天记一条：{日期, 样本数, 中位涨幅, 站上MA20占比, 额比}。每板块保留最近 60 个交易日。
 * 有了时序才谈得上「由强转弱」，否则只能看今天一眼。
 *
 * 不做的事：不复权复合、不跨日折算、不预测——就是逐日累计（简单相加，页面写「累计」不写「收益」）。
 */
public class BkHist {

    static final String F = "bkhist.json";
    static final int KEEP = 60;      // 每板块最多 60 条
    static final int MAXBK = 40;     // 最多记 40 个板块（常看的那些够用）

    static JSONObject loadAll(Context c) {
        try {
            java.io.File f = new java.io.File(c.getFilesDir(), F);
            if (!f.exists()) return new JSONObject();
            byte[] b = new byte[(int) f.length()];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            int n = in.read(b);
            in.close();
            if (n <= 0) return new JSONObject();
            return new JSONObject(new String(b, 0, n, "UTF-8"));
        } catch (Throwable t) { return new JSONObject(); }
    }

    static void saveAll(Context c, JSONObject o) {
        try {
            java.io.FileOutputStream fo = new java.io.FileOutputStream(new java.io.File(c.getFilesDir(), F), false);
            fo.write(o.toString().getBytes("UTF-8"));
            fo.close();
        } catch (Throwable ignore) { }
    }

    /** 记一笔。同一天重复进页面只覆盖当天那条，不追加 */
    public static void note(Context c, String bk, String ymd, int n, double med, int above20, int maN, double amtRatio) {
        if (bk == null || bk.trim().isEmpty() || ymd == null || ymd.length() < 8) return;
        if (n < 5) return;                       // 样本不足 5 只：不记，记了就是假强度
        try {
            JSONObject all = loadAll(c);
            JSONArray a = all.optJSONArray(bk);
            if (a == null) a = new JSONArray();
            // 去掉同一天
            JSONArray nb = new JSONArray();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && !ymd.equals(o.optString("d", ""))) nb.put(o);
            }
            JSONObject o = new JSONObject();
            o.put("d", ymd);
            o.put("n", n);
            o.put("m", Math.round(med * 100) / 100.0);
            o.put("w", maN > 0 ? Math.round(above20 * 100.0 / maN) : -1);
            o.put("r", Math.round(amtRatio * 100) / 100.0);
            nb.put(o);
            // 超出保留数从最旧的删
            while (nb.length() > KEEP) {
                JSONArray t = new JSONArray();
                for (int i = 1; i < nb.length(); i++) t.put(nb.optJSONObject(i));
                nb = t;
            }
            all.put(bk, nb);
            // 板块数上限：删最近一条最旧的那些
            if (all.length() > MAXBK) {
                String oldest = null; String od = "99999999";
                java.util.Iterator<String> it = all.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    JSONArray s = all.optJSONArray(k);
                    JSONObject last = s == null || s.length() == 0 ? null : s.optJSONObject(s.length() - 1);
                    String d = last == null ? "" : last.optString("d", "");
                    if (!d.isEmpty() && d.compareTo(od) < 0) { od = d; oldest = k; }
                }
                if (oldest != null) all.remove(oldest);
            }
            saveAll(c, all);
        } catch (Throwable ignore) { }
    }

    /** 某板块的序列（旧 → 新） */
    public static JSONArray series(Context c, String bk) {
        JSONArray a = loadAll(c).optJSONArray(bk);
        return a == null ? new JSONArray() : a;
    }

    /** 最近 k 条中位涨幅的算术和（页面写「累计」，不叫收益） */
    public static double cum(JSONArray s, int k) {
        if (s == null) return Double.NaN;
        int from = Math.max(0, s.length() - k);
        int cnt = 0; double sum = 0;
        for (int i = from; i < s.length(); i++) {
            JSONObject o = s.optJSONObject(i);
            if (o == null) continue;
            sum += o.optDouble("m", 0); cnt++;
        }
        return cnt >= Math.min(k, 3) ? sum : Double.NaN;   // 至少 3 天才有意义
    }

    /**
     * 当日排名：把所有有记录的板块按「最近一条 m」降序，返回 {名次, 总数}；不足 3 个板块不给。
     * 只比本机记过的板块——这是「本机观察池内部的相对位置」，不是全市场排名。
     */
    public static int[] rank(Context c, String bk) {
        try {
            JSONObject all = loadAll(c);
            java.util.ArrayList<Double> ms = new java.util.ArrayList<Double>();
            double mine = Double.NaN;
            java.util.Iterator<String> it = all.keys();
            while (it.hasNext()) {
                String k = it.next();
                JSONArray s = all.optJSONArray(k);
                if (s == null || s.length() == 0) continue;
                double m = s.optJSONObject(s.length() - 1).optDouble("m", 0);
                ms.add(m);
                if (k.equals(bk)) mine = m;
            }
            if (ms.size() < 3 || Double.isNaN(mine)) return null;
            int better = 0;
            for (int i = 0; i < ms.size(); i++) if (ms.get(i) > mine) better++;
            return new int[]{better + 1, ms.size()};
        } catch (Throwable t) { return null; }
    }
}
