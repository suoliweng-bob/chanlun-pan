package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;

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
    static String date = "";
    static int minN = 5, stocks = 0, got = 0;
    static final HashMap<String, F> BM = new HashMap<String, F>();   // 板块名 → F
    static final HashMap<String, F> TM = new HashMap<String, F>();   // 主题 id → F
    static final HashMap<String, Integer> RK = new HashMap<String, Integer>();  // 板块名 → 净额名次
    static int ranked = 0;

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
        // T-76：先看当天扫描落盘（data/flow/YYYYMMDD.json）。有就用它，没有才用产线包内那份。
        // 为什么必须同源：板块净额与个股净额（StockFlow）要满足「Σ成分 == 板块 mf」这条恒等式，
        // 一边读 12-04、另一边读今天，页面上两个数就对不上——那不是数据错，是取数口径分家。
        Path f = FlowScan.latest();
        if (f != null) {
            try {
                JSONObject j = new JSONObject(new String(
                        Files.readAllBytes(f), StandardCharsets.UTF_8));
                if (apply(j, true)) {
                    ok = !BM.isEmpty();
                    return ok;
                }
            } catch (Throwable e) {
                System.err.println("BOARDFLOW 读当日扫描失败: " + e);
            }
        }
        String s = null;
        try { s = WrSync.assetTxt(c, "boardflow.json"); } catch (Throwable ignore) { }
        if (s == null || s.length() < 20) return false;
        try {
            return apply(new JSONObject(s), false);
        } catch (Throwable t) {
            ok = false;
            return false;
        }
    }

    /** fromScan=true 时键名是扫描落盘那套（boards/themes + d），包内那份是（boards/themes + date）。 */
    static boolean apply(JSONObject j, boolean fromScan) {
        try {
            date = fromScan ? j.optString("d", "") : j.optString("date", "");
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
            ok = !BM.isEmpty();
            return ok;
        } catch (Throwable t) {
            ok = false;
            return false;
        }
    }
}
