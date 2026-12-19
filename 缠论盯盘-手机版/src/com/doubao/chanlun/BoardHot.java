package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 11.9.0：板块热度（assets/boardhot.json，产线 tools/gen_boardhot.py 生成）。
 *
 * 为什么不在手机上算：成分 5218 只、397 个板块，手机端要算中位数与额环比得先把全市场
 * 报价和日线拉一遍，一次点开要几十个请求。改成产线每交易日算一次、随包下发，手机只读文件。
 *
 * 五个榜单（全部可核对，不是黑箱分数）：
 *   最强 = 当日涨幅中位数　额度 = 当日成交额　涨停 = 涨停家数
 *   在榜 = 最近 5 个交易日进入涨幅前 10 的天数　热度 = 四项百分位加权 0-100（明细可展开）
 */
public final class BoardHot {

    /** 11.9.7：五个榜单名是界面词，统一从 Words 取（顺序即 tab 顺序，也决定默认榜） */
    public static final String[] MODES = {Words.MODE_TOP, Words.MODE_AMT, Words.MODE_ZT,
            Words.MODE_ONB, Words.MODE_SCORE};

    public static final class T {
        public String id = "", name = "", comp = "";
        public int n, nb, zt, onb;
        public double m1, m5, up, amt, amtR, score;
        public String shortName() {
            int i = name.indexOf('·');
            return i > 0 ? name.substring(0, i) : name;
        }
    }

    public static final class B {
        public String name = "", theme = "", comp = "";
        public int n, zt, onb;
        public double m1, m5, up, amt, amtR, score;
    }

    /** 11.9.1：一条链上的一个环节——上游/中游/下游各自挂若干主题 */
    public static final class Ring {
        public String chain = "", label = "";
        public List<String> ids = new ArrayList<String>();
    }

    static final List<Ring> RS = new ArrayList<Ring>();
    static String chainVer = "";

    static String date = "";
    static int thr = 8, stocks = 0, nb = 0;
    static boolean ok = false;
    /** 12-10：这份表是远端拉到的还是包内兜底，页面表头标来源用 */
    public static String src = "";
    static final List<T> TS = new ArrayList<T>();
    static final List<B> BS = new ArrayList<B>();

    /** 只读文件，不联网；失败一次就不再重试（asset 缺了重试也没用） */
    public static boolean load(Context c) {
        if (ok) return true;
        String s = null;
        try { s = WrSync.assetText(c, "boardhot.json"); src = WrSync.srcOf(c, "boardhot.json"); } catch (Throwable ignore) { }
        if (s == null || s.length() < 20) return false;
        try {
            JSONObject j = new JSONObject(s);
            date = j.optString("date", "");
            thr = j.optInt("thr", 8);
            stocks = j.optInt("stocks", 0);
            nb = j.optInt("nb", 0);
            TS.clear();
            BS.clear();
            JSONArray ta = j.optJSONArray("themes");
            for (int i = 0; ta != null && i < ta.length(); i++) {
                JSONObject o = ta.getJSONObject(i);
                T t = new T();
                t.id = o.optString("id", "");
                t.name = o.optString("name", "");
                t.n = o.optInt("n");
                t.nb = o.optInt("nb");
                t.zt = o.optInt("zt");
                t.onb = o.optInt("onb");
                t.m1 = o.optDouble("m1");
                t.m5 = o.optDouble("m5");
                t.up = o.optDouble("up");
                t.amt = o.optDouble("amt");
                t.amtR = o.optDouble("amtR", 1);
                t.score = o.optDouble("score");
                t.comp = compOf(o.optJSONArray("comp"));
                TS.add(t);
            }
            JSONArray ba = j.optJSONArray("boards");
            for (int i = 0; ba != null && i < ba.length(); i++) {
                JSONObject o = ba.getJSONObject(i);
                B b = new B();
                b.name = o.optString("name", "");
                b.theme = o.optString("theme", "");
                b.n = o.optInt("n");
                b.zt = o.optInt("zt");
                b.onb = o.optInt("onb");
                b.m1 = o.optDouble("m1");
                b.m5 = o.optDouble("m5");
                b.up = o.optDouble("up");
                b.amt = o.optDouble("amt");
                b.amtR = o.optDouble("amtR", 1);
                b.score = o.optDouble("score");
                b.comp = compOf(o.optJSONArray("comp"));
                BS.add(b);
            }
            loadChain(c);
            ok = !TS.isEmpty();
            return ok;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 11.9.1：产业链表（assets/chain.json）。显式映射，缺表就整块不显示，不猜上下游 */
    static void loadChain(Context c) {
        RS.clear();
        chainVer = "";
        String s = null;
        try { s = WrSync.assetText(c, "chain.json"); } catch (Throwable ignore) { }
        if (s == null || s.length() < 20) return;
        try {
            JSONObject j = new JSONObject(s);
            chainVer = j.optString("ver", "");
            JSONArray ca = j.optJSONArray("chains");
            for (int i = 0; ca != null && i < ca.length(); i++) {
                JSONObject ch = ca.getJSONObject(i);
                String nm = ch.optString("name", "");
                JSONArray ra = ch.optJSONArray("rings");
                for (int k = 0; ra != null && k < ra.length(); k++) {
                    JSONObject r = ra.getJSONObject(k);
                    Ring rg = new Ring();
                    rg.chain = nm;
                    rg.label = r.optString("k", "");
                    JSONArray ta = r.optJSONArray("t");
                    for (int m = 0; ta != null && m < ta.length(); m++) rg.ids.add(ta.optString(m));
                    RS.add(rg);
                }
            }
        } catch (Throwable ignore) { }
    }

    /** 这个主题所在的所有链（一个主题可能同时在两条链的不同环节） */
    public static List<Ring> chainOf(String themeId) {
        List<Ring> l = new ArrayList<Ring>();
        for (Ring r : RS) if (r.ids.contains(themeId)) l.add(r);
        return l;
    }

    /** 同一条链的全部环节（按表里的顺序＝上游→下游） */
    public static List<Ring> ringsOf(String chainName) {
        List<Ring> l = new ArrayList<Ring>();
        for (Ring r : RS) if (r.chain.equals(chainName)) l.add(r);
        return l;
    }

    static String compOf(JSONArray a) {
        if (a == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < a.length(); i++) {
            JSONArray r = a.optJSONArray(i);
            if (r == null || r.length() < 3) continue;
            String k = r.optString(0);
            double raw = r.optDouble(1), p = r.optDouble(2);
            if (b.length() > 0) b.append("｜");
            b.append(k).append(' ').append(rawVal(k, raw)).append("（百分位 ").append((int) Math.round(p)).append('）');
        }
        return b.toString();
    }

    static String rawVal(String k, double v) {
        if ("涨停家数".equals(k)) return String.valueOf((int) v);
        if ("额环比".equals(k)) return Fmt.fmt(v, 2) + "×";
        return Fmt.fmt(v, 1) + "%";
    }

    public static boolean ok() { return ok; }

    public static String date() { return date; }

    /** 一行口径：这份榜单是哪天的、覆盖多少、门槛多少 */
    public static String head() {
        if (!ok) return "板块热表未取到";
        String d = date;
        if (d.length() == 8) d = d.substring(4, 6) + "-" + d.substring(6, 8);
        return "截至 " + d + " ｜ 参评 " + nb + " 板块 / " + stocks + " 只 ｜ 成分≥" + thr + " 只" + (src.isEmpty() ? "" : " · " + src);
    }

    public static String modeTip(String mode) {
        if (Words.MODE_AMT.equals(mode)) return "按当日成交额排（近似＝Σ收盘×成交量）";
        if ("涨停".equals(mode)) return "按涨停家数排（30/68 开头 20%，8/4 开头 30%，其余 10%）";
        if (Words.MODE_ONB.equals(mode)) return "按最近 5 个交易日进前 10 的天数排";
        if (Words.MODE_SCORE.equals(mode)) return "四项百分位加权：涨幅 30 / 额环比 30 / 上涨占比 25 / 涨停 15";
        return "按当日成分涨幅中位数排（不是成交额加权）";
    }

    static Comparator<T> cmpT(final String mode) {
        return new Comparator<T>() {
            @Override public int compare(T a, T b) {
                if (Words.MODE_AMT.equals(mode)) return Double.compare(b.amt, a.amt);
                if ("涨停".equals(mode)) return b.zt != a.zt ? b.zt - a.zt : Double.compare(b.m1, a.m1);
                if (Words.MODE_ONB.equals(mode)) return b.onb != a.onb ? b.onb - a.onb : Double.compare(b.m1, a.m1);
                if (Words.MODE_SCORE.equals(mode)) return Double.compare(b.score, a.score);
                return Double.compare(b.m1, a.m1);
            }
        };
    }

    static Comparator<B> cmpB(final String mode) {
        return new Comparator<B>() {
            @Override public int compare(B a, B b) {
                if (Words.MODE_AMT.equals(mode)) return Double.compare(b.amt, a.amt);
                if ("涨停".equals(mode)) return b.zt != a.zt ? b.zt - a.zt : Double.compare(b.m1, a.m1);
                if (Words.MODE_ONB.equals(mode)) return b.onb != a.onb ? b.onb - a.onb : Double.compare(b.m1, a.m1);
                if (Words.MODE_SCORE.equals(mode)) return Double.compare(b.score, a.score);
                return Double.compare(b.m1, a.m1);
            }
        };
    }

    /** 主题全量（已排序的副本，不动缓存顺序） */
    public static List<T> themes(String mode) {
        List<T> l = new ArrayList<T>(TS);
        Collections.sort(l, cmpT(mode));
        return l;
    }

    /** 某主题下的板块（只有参评板块，<8 只的不在表里） */
    public static List<B> boards(String themeId, String mode) {
        List<B> l = new ArrayList<B>();
        for (B b : BS) if (b.theme.equals(themeId)) l.add(b);
        Collections.sort(l, cmpB(mode));
        return l;
    }

    public static T theme(String id) {
        for (T t : TS) if (t.id.equals(id)) return t;
        return null;
    }

    /** X1 板块维：按个股板块名命中参评板块；先精确，再互为包含；未命中返回 null（不造名）。 */
    public static B byName(String ind) {
        if (ind == null || ind.isEmpty()) return null;
        B best = null;
        for (B b : BS) {
            if (b.name == null) continue;
            if (b.name.equals(ind)) return b;
            if (ind.length() >= 2 && b.name.length() >= 2
                    && (b.name.contains(ind) || ind.contains(b.name))) best = b;
        }
        return best;
    }

    /** 11.9.4：格式收口到 Num（一位口径两处写，迟早会分叉） */
    public static String pct(double v) {
        return Num.pct(v);
    }
}
