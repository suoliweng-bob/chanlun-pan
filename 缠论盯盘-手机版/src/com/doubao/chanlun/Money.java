package com.doubao.chanlun;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;

/**
 * 11.14.0：龙虎榜多日资金（近 3 / 5 个交易日谁在反复做哪些票）。
 *
 * 数据来自 assets/lhb5.json（tools/gen_lhb5.py 回溯 10 个工作日的产物）。
 * 包里只存一份 10 日明细，3 日 / 5 日窗口在 App 端按日期过滤重算 —— 不打三份表。
 *
 * 口径必须跟着数据走，页面上要能说清三件事：
 *  1) 上榜口径：只有进买卖前五的席位才看得见，net 是下限，不是全市场主力净额；
 *  2) 净买不是建仓：同时给 din（买过几天）与 dout（卖过几天）；
 *  3) 席位不是人：机构专用 / 股通 / 总部是通道，单独记，不并进「游资」。
 */
public final class Money {

    public static final class F {
        public String code = "";
        public String nm = "";
        public String bk = "";
        public int lb = -1;                  // 窗口内最高连板
        public int n = 0;                    // 窗口内上榜次数
        public double net = 0;               // 窗口内累计净买（万元）
        public double o = 0, y = 0, b = 0;   // 机构 / 游资营业部 / 股通（万元）
        public int din = 0, dout = 0;        // 净买为正的天数 / 净卖的天数
        public double chg = 0;               // 最近一次上榜日的涨幅
        public final ArrayList<double[]> d = new ArrayList<double[]>();
    }                                        // d 的每项：{日序, 净额, 机构, 股通, 游资, 板, 涨幅}

    static boolean ok = false;
    /** 12-10：这份表是远端拉到的还是包内兜底，页面表头标来源用 */
    public static String src = "";
    static String date = "";
    static String note = "";
    static int n = 0;
    static final ArrayList<String> DAYS = new ArrayList<String>();   // 升序
    static final ArrayList<F> ALL = new ArrayList<F>();
    /** 席位短名 -> {窗口内出现次数, 累计净买（万元）}，来自 lhb5.json 的 seat 段 */
    static final java.util.HashMap<String, double[]> SEAT = new java.util.HashMap<String, double[]>();

    public static boolean ok() { return ok; }
    public static String date() { return date; }
    public static String note() { return note; }
    public static int n() { return n; }
    public static int dayCount() { return DAYS.size(); }
    public static String day(int i) { return i >= 0 && i < DAYS.size() ? DAYS.get(i) : ""; }
    public static ArrayList<F> all() { return ALL; }

    public static String mmdd(String d) {
        if (d == null || d.length() < 8) return "--";
        return d.substring(4, 6) + "-" + d.substring(6, 8);
    }

    public static boolean load(Context c) {
        if (ok) return true;
        String s = null;
        try { s = WrSync.assetText(c, "lhb5.json"); src = WrSync.srcOf(c, "lhb5.json"); } catch (Throwable ignore) { }
        if (s == null || s.length() < 20) return false;
        try {
            JSONObject j = new JSONObject(s);
            date = j.optString("date", "");
            note = j.optString("note", "");
            n = j.optInt("n", 0);
            DAYS.clear();
            JSONArray da = j.optJSONArray("days");
            for (int i = 0; da != null && i < da.length(); i++) DAYS.add(da.optString(i));
            ALL.clear();
            SEAT.clear();
            JSONObject se = j.optJSONObject("seat");
            Iterator<String> si = se == null ? null : se.keys();
            while (si != null && si.hasNext()) {
                String k = si.next();
                JSONObject o = se.optJSONObject(k);
                if (o == null) continue;
                SEAT.put(k, new double[]{o.optInt("n", 0), o.optDouble("net", 0)});
            }
            JSONObject st = j.optJSONObject("st");
            Iterator<String> it = st == null ? null : st.keys();
            while (it != null && it.hasNext()) {
                String code = it.next();
                JSONObject o = st.optJSONObject(code);
                if (o == null) continue;
                F f = new F();
                f.code = code;
                f.nm = o.optString("nm", "");
                f.bk = o.optString("bk", "");
                f.lb = o.optInt("lb", -1);
                JSONArray dd = o.optJSONArray("d");
                for (int i = 0; dd != null && i < dd.length(); i++) {
                    JSONArray a = dd.optJSONArray(i);
                    if (a == null || a.length() < 7) continue;
                    int di = idx(a.optString(0));
                    if (di < 0) continue;
                    f.d.add(new double[]{di, a.optDouble(1), a.optDouble(2),
                            a.optDouble(3), a.optDouble(4), a.optDouble(5), a.optDouble(6)});
                }
                ALL.add(f);
            }
            ok = ALL.size() > 0;
            return ok;
        } catch (Throwable e) { return false; }
    }

    static int idx(String d) {
        for (int i = 0; i < DAYS.size(); i++) if (DAYS.get(i).equals(d)) return i;
        return -1;
    }

    /**
     * 按最后 lastN 个交易日重算一只票的窗口统计。
     * 窗口外的日明细一律不计入 —— 否则「近 3 日」会把 5 天的事算进去。
     */
    public static F win(F f, int lastN) {
        if (f == null) return null;
        int from = DAYS.size() - Math.max(1, lastN);
        if (from < 0) from = 0;
        F r = new F();
        r.code = f.code;
        r.nm = f.nm;
        r.bk = f.bk;
        r.lb = -1;
        for (double[] a : f.d) {
            if (a[0] < from - 0.5) continue;
            r.n++;
            r.net += a[1];
            r.o += a[2];
            r.b += a[3];
            r.y += a[4];
            if ((int) a[5] > r.lb) r.lb = (int) a[5];
            r.chg = a[6];
            r.d.add(a);
            if (a[1] > 0) r.din++;
            else if (a[1] < 0) r.dout++;
        }
        r.net = round(r.net);
        r.o = round(r.o);
        r.y = round(r.y);
        r.b = round(r.b);
        return r.n > 0 ? r : null;
    }

    static double round(double v) { return Math.round(v * 100.0) / 100.0; }

    /** 席位在这几个交易日出现了几次、合计净买多少（万元）。查不到返回 null，页面不画这一节。 */
    public static double[] seat(String name) {
        if (name == null || name.isEmpty()) return null;
        return SEAT.get(name);
    }

    /** 按代码取一只票的 10 日聚合（不是窗口重算，页面上要标明口径） */
    public static F byCode(String code) {
        if (code == null) return null;
        for (F f : ALL) if (code.equals(f.code)) return f;
        return null;
    }

    /** 窗口内上榜 >= minN 次的票，按累计净买降序 */
    public static ArrayList<F> list(int lastN, int minN) {
        ArrayList<F> out = new ArrayList<F>();
        for (F f : ALL) {
            F w = win(f, lastN);
            if (w != null && w.n >= minN) out.add(w);
        }
        java.util.Collections.sort(out, new java.util.Comparator<F>() {
            @Override public int compare(F a, F b) { return Double.compare(b.net, a.net); }
        });
        return out;
    }
}
