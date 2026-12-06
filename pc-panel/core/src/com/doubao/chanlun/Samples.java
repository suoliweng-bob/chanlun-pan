package com.doubao.chanlun;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 胜率样本台账（端上自学习）：
 *  1) 每个交易日收盘后，把池内每只票当时的结构档(t1)、加分(bonus)、收盘价记一条；
 *  2) 之后每天刷新时，用历史价格把到期的样本回填成“涨/跌”，T+1..T+4 各算一次；
 *  3) 按 结构档 × 加分 × 窗口 统计本地胜率，样本够 10 条才给，不够就放宽到同加分档。
 * 面板内置的 winrate.json 是历史大样本先验，这里的是“你这套池子自己的实测”，两者并列显示。
 */
public class Samples {

    static final String K = "samples";
    static final int MAX = 600;

    static JSONArray load(Context c) {
        try { return new JSONArray(Store.prefs(c).getString(K, "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    static void save(Context c, JSONArray a) { Store.prefs(c).edit().putString(K, a.toString()).apply(); }

    /** 收盘后记账：同一天同票只留一条（后写的覆盖价格） */
    public static void record(Context c, JSONArray rows, String date) {
        if (date == null || date.length() < 10) return;
        JSONArray a = load(c);
        for (int i = 0; i < rows.length(); i++) {
            JSONObject o = rows.optJSONObject(i);
            if (o == null || o.has("err")) continue;
            double p = o.optDouble("price", 0);
            if (p <= 0) continue;
            String code = o.optString("code", "");
            if (code.isEmpty()) continue;
            boolean hit = false;
            for (int k = a.length() - 1; k >= 0; k--) {
                JSONObject s = a.optJSONObject(k);
                if (s == null) continue;
                if (code.equals(s.optString("c")) && date.equals(s.optString("d"))) {
                    try {
                        s.put("p", p);
                        s.put("t", o.optString("t1", "C"));
                        s.put("b", o.optInt("bonus", 0));
                    } catch (Exception ignore) { }
                    hit = true;
                    break;
                }
            }
            if (!hit) {
                try {
                    JSONObject s = new JSONObject();
                    s.put("d", date);
                    s.put("c", code);
                    s.put("t", o.optString("t1", "C"));
                    s.put("b", o.optInt("bonus", 0));
                    s.put("p", p);
                    a.put(s);
                } catch (Exception ignore) { }
            }
        }
        if (a.length() > MAX) {
            JSONArray nb = new JSONArray();
            for (int i = a.length() - MAX; i < a.length(); i++) {
                JSONObject s = a.optJSONObject(i);
                if (s != null) nb.put(s);
            }
            a = nb;
        }
        save(c, a);
    }

    /** 回填：用 Store.hist 里样本日之后第 k 个交易日的价格，判 T+k 涨跌 */
    public static void backfill(Context c) {
        JSONArray a = load(c);
        int changed = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            if (s == null || s.optInt("done", 0) >= 4) continue;
            String code = s.optString("c"), d = s.optString("d");
            double p0 = s.optDouble("p", 0);
            if (p0 <= 0) continue;
            java.util.List<String[]> seq = new java.util.ArrayList<String[]>();
            for (String x : Store.histOf(c, code).split("\\|")) {
                String[] f = x.split(",");
                if (f.length >= 3 && !f[0].isEmpty()) seq.add(f);
            }
            int idx = -1;
            for (int k = 0; k < seq.size(); k++) if (seq.get(k)[0].equals(d)) { idx = k; break; }
            if (idx < 0) continue;
            for (int w = 1; w <= 4; w++) {
                if (s.optInt("done", 0) >= w) continue;
                int j = idx + w;
                if (j >= seq.size()) break;
                double pw = 0;
                try { pw = Double.parseDouble(seq.get(j)[2]); } catch (Exception ignore) { }
                if (pw <= 0) break;
                try {
                    s.put("w" + w, pw > p0 ? 1 : -1);
                    s.put("done", w);
                    changed++;
                } catch (Exception ignore) { }
            }
        }
        if (changed > 0) save(c, a);
    }

    /** 本地校准：[T+1胜率, T+2, T+3, T+4, 样本数]（0 表示样本不够不给） */
    public static int[] local(Context c, String t1, int bonus) {
        JSONArray a = load(c);
        int[] win = new int[4], cnt = new int[4], win2 = new int[4], cnt2 = new int[4];
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            if (s == null || s.optInt("b", -99) != bonus) continue;
            String t = s.optString("t", "");
            for (int w = 1; w <= 4; w++) {
                int v = s.optInt("w" + w, 0);
                if (v == 0) continue;
                cnt2[w - 1]++;
                if (v > 0) win2[w - 1]++;
                if (t.equals(t1)) {
                    cnt[w - 1]++;
                    if (v > 0) win[w - 1]++;
                }
            }
        }
        int[] out = new int[5];
        for (int w = 0; w < 4; w++) {
            if (cnt[w] >= 10) out[w] = (int) Math.round(win[w] * 100.0 / cnt[w]);
            else if (cnt2[w] >= 10) out[w] = (int) Math.round(win2[w] * 100.0 / cnt2[w]);
        }
        int n = 0;
        for (int w = 0; w < 4; w++) n = Math.max(n, cnt[w]);
        if (n == 0) for (int w = 0; w < 4; w++) n = Math.max(n, cnt2[w]);
        out[4] = n;
        return out;
    }

    /** 台账概况：样本条数 / 已回填条数 / 最早日期 */
    public static String stat(Context c) {
        JSONArray a = load(c);
        int done = 0, all = a.length();
        String first = "";
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            if (s == null) continue;
            if (s.optInt("done", 0) >= 4) done++;
            String d = s.optString("d", "");
            if (first.isEmpty() || (d.length() == 10 && d.compareTo(first) < 0)) first = d;
        }
        return "样本 " + all + " 条 · 回填完成 " + done + " 条" + (first.isEmpty() ? "" : " · 起于 " + first);
    }
}
