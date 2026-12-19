package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * 11.10.0：板块当日主力净额（assets/boardflow.json，产线 tools/gen_flow.py 生成）。
 *
 * 为什么单独一个文件、不并进 boardhot：
 *   boardhot 是「热度」口径（涨幅/额/占比/涨停四项百分位，跨天可比）；
 *   这里是「当日资金」口径。两者混在一起，热度分就会被单日资金带偏——用户明确否过这条路。
 *   分开之后谁能用哪个字段一目了然，产线也互不拖累。
 *
 * 口径（产线注释与这里必须一致，改一处等于改两处，请同步）：
 *   个股净额 = 新浪 MoneyFlow 的 netamount（当日，收盘后即全日）
 *   板块净额 = Σ 成分净额（亿元）。**加总会互相抵消**，5 只进 5 只出可能加总为 0，
 *              所以每个板块都带 in（净流入家数）与 n（有数据家数），页面上必须一起出现。
 *   top1     = 单只最大净额 / |板块净额|。>= 0.6 说明这个板块的钱基本是一只票的，
 *              「板块资金第一」其实是「一只票资金第一」——必须标出来，不能让人误读。
 *   mfr      = 板块净额 / 板块成交额（可比口径）。只有 boardhot 参评板块才有。
 *   参评门槛 = 有数据的成分 >= 5 只；不参评的板块不排名，也不显示「第 0 名」。
 *
 * 只读包内文件，不联网。这是收盘快照，与页面上实时取到的净额不是同一时点，界面必须分开写。
 */
public final class BoardFlow {

    public static final class F {
        public double mf;              // 板块净额（亿元）
        public int in, n, tot;         // 净流入家数 / 有数据家数 / 成分总数
        public double top1 = -1;       // 单票占比；-1 = 产线没给
        public double mfr = Double.NaN; // 净额÷成交额

        /** 单票主导：这个板块的资金榜名次基本是一只票撑起来的 */
        public boolean dominance() {
            return top1 >= 0.6;
        }
    }

    static boolean ok = false;
    /** 12-10：这份表是远端拉到的还是包内兜底，页面表头标来源用 */
    public static String src = "";
    static String date = "";
    static int minN = 5, stocks = 0, got = 0;
    static final HashMap<String, F> BM = new HashMap<String, F>();   // 板块名 → F
    static final HashMap<String, F> TM = new HashMap<String, F>();   // 主题 id → F
    static final HashMap<String, Integer> RK = new HashMap<String, Integer>();  // 板块名 → 净额名次
    static int ranked = 0;

    /** T8/G12：板块净额历史序列（boardflow_hist.json，按日期顺序；缺档位 null，不插值）。 */
    static final List<String> histDates = new ArrayList<String>();
    static final HashMap<String, ArrayList<Double>> SER = new HashMap<String, ArrayList<Double>>();
    /** 每日净额名次（1 = 净流入最多），与 SER 日期对齐；供名次 Δ 现算。 */
    static final List<HashMap<String, Integer>> RANK_DAY = new ArrayList<HashMap<String, Integer>>();

    /** T8/G12 节奏派生结果：st 连续同向天数 / sd 方向 1/-1/0 / sn 样本天数 / pool 当日排名池 / dk 名次 Δ（昨−今，正=上升）。 */
    public static final class Rhy {
        public int st = 0, sd = 0, sn = 0, pool = 0;
        public Integer dk = null;
    }

    public static boolean ok() {
        return ok;
    }

    public static String date() {
        return date;
    }

    public static int ranked() {
        return ranked;
    }

    public static F of(String board) {
        return board == null ? null : BM.get(board);
    }

    public static F theme(String id) {
        return id == null ? null : TM.get(id);
    }

    /** 板块在参评板块里的净额名次（1 = 净流入最多）。不参评 → 0，不是「第 0 名」 */
    public static int rankOf(String board) {
        Integer r = board == null ? null : RK.get(board);
        return r == null ? 0 : r.intValue();
    }

    public static boolean load(Context c) {
        if (ok) return true;
        String s = null;
        try { s = WrSync.assetText(c, "boardflow.json"); src = WrSync.srcOf(c, "boardflow.json"); } catch (Throwable ignore) { }
        if (s == null || s.length() < 20) return false;
        try {
            JSONObject j = new JSONObject(s);
            date = j.optString("date", "");
            stocks = j.optInt("stocks", 0);
            got = j.optInt("got", 0);
            minN = j.optInt("min_n", 5);
            BM.clear();
            TM.clear();
            JSONObject bs = j.optJSONObject("boards");
            Iterator<String> it = bs == null ? null : bs.keys();
            while (it != null && it.hasNext()) {
                String k = it.next();
                JSONObject o = bs.optJSONObject(k);
                if (o == null) continue;
                F f = new F();
                f.mf = o.optDouble("mf", Double.NaN);
                if (Double.isNaN(f.mf)) continue;
                f.in = o.optInt("in", 0);
                f.n = o.optInt("n", 0);
                f.tot = o.optInt("tot", f.n);
                f.top1 = o.has("top1") ? o.optDouble("top1", -1) : -1;
                f.mfr = o.has("mfr") ? o.optDouble("mfr", Double.NaN) : Double.NaN;
                BM.put(k, f);
            }
            JSONObject ts = j.optJSONObject("themes");
            Iterator<String> it2 = ts == null ? null : ts.keys();
            while (it2 != null && it2.hasNext()) {
                String k = it2.next();
                JSONObject o = ts.optJSONObject(k);
                if (o == null) continue;
                F f = new F();
                f.mf = o.optDouble("mf", Double.NaN);
                if (Double.isNaN(f.mf)) continue;
                f.in = o.optInt("in", 0);
                f.n = o.optInt("n", 0);
                f.tot = f.n;
                TM.put(k, f);
            }
            // 名次：按净额降序，同额按名字，保证每次打开顺序一致
            ArrayList<String> ks = new ArrayList<String>(BM.keySet());
            Collections.sort(ks, new Comparator<String>() {
                @Override public int compare(String a, String b) {
                    int r = Double.compare(BM.get(b).mf, BM.get(a).mf);
                    return r != 0 ? r : a.compareTo(b);
                }
            });
            RK.clear();
            for (int i = 0; i < ks.size(); i++) RK.put(ks.get(i), Integer.valueOf(i + 1));
            ranked = ks.size();
            loadHist(c);
            ok = !BM.isEmpty();
            return ok;
        } catch (Throwable t) {
            ok = false;
            return false;
        }
    }

    /** 解析 boardflow_hist.json：板块 → 逐日净额序列；缺档位 null，不缺位插值、不补 0。 */
    private static void loadHist(Context c) {
        histDates.clear();
        SER.clear();
        RANK_DAY.clear();
        String hs = null;
        try { hs = WrSync.assetText(c, "boardflow_hist.json"); } catch (Throwable ignore) { }
        if (hs == null || hs.length() < 20) return;
        try {
            JSONObject hj = new JSONObject(hs);
            JSONArray da = hj.optJSONArray("days");
            if (da == null) return;
            for (int k = 0; k < da.length(); k++) {
                JSONObject dj = da.optJSONObject(k);
                if (dj == null) continue;
                histDates.add(dj.optString("date", ""));
                JSONObject bs = dj.optJSONObject("boards");
                Iterator<String> it = bs == null ? null : bs.keys();
                while (it != null && it.hasNext()) {
                    String bk = it.next();
                    double v = bs.optDouble(bk, Double.NaN);
                    ArrayList<Double> seq = SER.get(bk);
                    if (seq == null) {
                        seq = new ArrayList<Double>();
                        for (int q = 0; q < k; q++) seq.add(null);
                        SER.put(bk, seq);
                    }
                    while (seq.size() < k) seq.add(null);
                    seq.add(Double.isNaN(v) ? null : v);
                }
            }
            for (ArrayList<Double> seq : SER.values()) {
                while (seq.size() < histDates.size()) seq.add(null);
            }
            for (int k = 0; k < histDates.size(); k++) RANK_DAY.add(rankOfDay(k));
        } catch (Throwable ignore) { }
    }

    /** 第 k 日净额降序名次（1 起）；当日缺档板块不参与排名，不跨日插值。 */
    private static HashMap<String, Integer> rankOfDay(int k) {
        final int kk = k;
        ArrayList<Map.Entry<String, ArrayList<Double>>> pk =
                new ArrayList<Map.Entry<String, ArrayList<Double>>>();
        for (Map.Entry<String, ArrayList<Double>> e : SER.entrySet()) {
            ArrayList<Double> seq = e.getValue();
            Double v = seq.size() > kk ? seq.get(kk) : null;
            if (v != null) pk.add(e);
        }
        Collections.sort(pk, new Comparator<Map.Entry<String, ArrayList<Double>>>() {
            @Override public int compare(Map.Entry<String, ArrayList<Double>> a, Map.Entry<String, ArrayList<Double>> b) {
                int r = Double.compare(b.getValue().get(kk), a.getValue().get(kk));
                return r != 0 ? r : a.getKey().compareTo(b.getKey());
            }
        });
        HashMap<String, Integer> rk = new HashMap<String, Integer>();
        for (int i = 0; i < pk.size(); i++) rk.put(pk.get(i).getKey(), i + 1);
        return rk;
    }

    /** T8/G12：现算板块资金节奏与名次 Δ。序列缺档返回空 Rhy；dk 仅在今昨两日均在榜时挂。 */
    public static Rhy rhy(String board) {
        Rhy r = new Rhy();
        if (board == null) return r;
        ArrayList<Double> seq = SER.get(board);
        r.sn = histDates.size();
        if (seq == null || seq.isEmpty()) return r;
        int n = seq.size();
        int st = 0, dir = 0;
        for (int k = n - 1; k >= 0; k--) {
            Double v = seq.get(k);
            if (v == null || v == 0) break;          // 缺档 / 平盘：连续性到此为止
            int s1 = v > 0 ? 1 : -1;
            if (dir == 0) { dir = s1; st = 1; }
            else if (s1 == dir) st++;
            else break;
        }
        r.st = st;
        r.sd = dir;
        if (!RANK_DAY.isEmpty()) {
            HashMap<String, Integer> rkCur = RANK_DAY.get(RANK_DAY.size() - 1);
            r.pool = rkCur == null ? 0 : rkCur.size();
            Integer rc = rkCur == null ? null : rkCur.get(board);
            if (RANK_DAY.size() >= 2) {
                HashMap<String, Integer> rkPrev = RANK_DAY.get(RANK_DAY.size() - 2);
                Integer rp = rkPrev == null ? null : rkPrev.get(board);
                if (rc != null && rp != null) r.dk = rp - rc;
            }
        }
        return r;
    }
}
