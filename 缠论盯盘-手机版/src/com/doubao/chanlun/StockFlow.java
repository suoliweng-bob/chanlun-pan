package com.doubao.chanlun;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;

/**
 * 12-10（P1）：产线逐票主力净额表 stockflow.json。
 *
 * 这张表一直在产线上生成（5194 只 + 按细分行业聚合 b 段），但手机端从来没拉过，
 * 所以板块页只能说「板块整体净流入 314 亿」，说不了「这 314 亿里有多少是一只票的」。
 * 本类只读不推：把 s（code→净额，亿元）与 b（板块→合计/流入只数/前三）解码出来，
 * 供板块页做「资金点名」——净流入高度集中在 1—2 只票时，板块的强不是板块性的强。
 *
 * 结构与产线 tools/gen_flow.py 输出一致，字段含义：
 *   s[code] = 当日主力净额（亿元，正=净流入）
 *   b[板块] = {mf 合计净额, in 净流入只数, n 成分只数, tot, top:[[code, 净额] x3]}
 */
public final class StockFlow {

    static boolean ok = false;
    static String date = "", src = "", ver = "";
    static int n = 0;
    /** 逐票净额（亿元） */
    static final HashMap<String, Double> S = new HashMap<String, Double>();
    /** 板块聚合：0=mf 合计 / 1=in 流入只数 / 2=n 成分只数，top 另存 */
    static final HashMap<String, double[]> B = new HashMap<String, double[]>();
    static final HashMap<String, String[][]> BTOP = new HashMap<String, String[][]>();

    public static boolean ok() { return ok; }
    public static String date() { return date; }
    public static String src() { return src; }
    public static int n() { return n; }

    /** 单票当日主力净额（亿元）；取不到返回 NaN，绝不补 0 */
    public static double net(String code) {
        if (code == null) return Double.NaN;
        Double v = S.get(code);
        return v == null ? Double.NaN : v.doubleValue();
    }

    /** 板块合计净额（亿元）；无该板块返回 NaN */
    public static double mf(String bk) {
        if (bk == null) return Double.NaN;
        double[] a = B.get(bk);
        return a == null ? Double.NaN : a[0];
    }

    public static int inN(String bk) { double[] a = B.get(bk); return a == null ? 0 : (int) a[1]; }

    public static int totN(String bk) { double[] a = B.get(bk); return a == null ? 0 : (int) a[2]; }

    /** 板块内净流入前三：{{code, 净额字符串}}，无数据返回 null */
    public static String[][] top(String bk) { return bk == null ? null : BTOP.get(bk); }

    public static boolean load(Context c) {
        if (ok) return true;
        String s = null;
        try { s = WrSync.assetText(c, "stockflow.json"); src = WrSync.srcOf(c, "stockflow.json"); }
        catch (Throwable ignore) { }
        if (s == null || s.length() < 20) return false;
        try {
            JSONObject r = new JSONObject(s);
            ver = r.optString("ver", "");
            date = r.optString("d", "");
            n = r.optInt("n", 0);
            S.clear(); B.clear(); BTOP.clear();
            JSONObject so = r.optJSONObject("s");
            if (so != null) {
                java.util.Iterator<String> it = so.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    double v = so.optDouble(k, Double.NaN);
                    if (!Double.isNaN(v)) S.put(k, v);
                }
            }
            JSONObject bo = r.optJSONObject("b");
            if (bo != null) {
                java.util.Iterator<String> it = bo.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    JSONObject g = bo.optJSONObject(k);
                    if (g == null) continue;
                    B.put(k, new double[]{g.optDouble("mf", Double.NaN), g.optDouble("in", 0), g.optDouble("n", 0)});
                    JSONArray t = g.optJSONArray("top");
                    if (t != null && t.length() > 0) {
                        String[][] a = new String[t.length()][];
                        for (int i = 0; i < t.length(); i++) {
                            JSONArray p = t.optJSONArray(i);
                            if (p == null || p.length() < 2) continue;
                            a[i] = new String[]{p.optString(0, ""), String.valueOf(p.optDouble(1, Double.NaN))};
                        }
                        BTOP.put(k, a);
                    }
                }
            }
            ok = !S.isEmpty();
            return ok;
        } catch (Throwable e) {
            ok = false;
            return false;
        }
    }
}
