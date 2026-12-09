package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;

/**
 * 11.12.0：席位行为画像（assets/seats.json，产线 tools/gen_seat.py 生成）。
 *
 * 一份表装两件事：这个席位「一般怎么做」（打板/快出/高频）和「它买过的票第二天怎么走」。
 *
 * 口径（与产线必须一致，改一处等于改两处）：
 *   n      买入上榜次数
 *   seg    「连续买入」并段后的操作次数（相邻买入间隔 <=2 个交易日算同一段）
 *   nxt    次日现身率：买入段的下一个交易日，该席位是否出现在同一只票的卖五
 *   two    两日现身率：同上，但同日或次日任一出现即算
 *   board  打板率：买入当日 |涨跌幅| >= 9.8 的比例
 *   amt    买入均额（万元）
 *   op/cl  次日开盘 / 收盘相对 T 日收盘的中位涨跌幅（%）
 *   ex     超额 = cl - base.med，base 是同区间全部样本的收盘中位
 *
 * 三条必须写在页面上的限制：
 *   ① 卖出只有进卖五才看得见，所以 nxt/two 是下限，只能证明「跑得快」，永远不能证明「长期持有」；
 *   ② 通道类席位（机构专用 / 沪股通 / 深股通 / 券商总部）同日买卖来自不同客户或不同产品，
 *      不贴手法标签 —— 贴了就是把一堆人的仓位当成一个人的操作；
 *   ③ 榜与日线都是 T 日盘后，界面必须标日期，不能让人当实时。
 */
public final class Seat {

    public static final class F {
        public int n, seg, nxt = -1, board, amt, two = -1;
        public int io = -1, up = -1;
        public double op, cl, ex, hi, lo;
    }

    static boolean ok = false;
    /** 12-10：这份表是远端拉到的还是包内兜底，页面表头标来源用 */
    public static String src = "";
    static String date = "";
    static int minN = 20;
    static double baseMed = Double.NaN;
    static double baseNxt = Double.NaN;
    static int baseN = 0;
    static final HashMap<String, F> M = new HashMap<String, F>();

    public static boolean ok() { return ok; }
    public static String date() { return date; }
    public static int minN() { return minN; }
    public static double baseMed() { return baseMed; }
    public static double baseNxt() { return baseNxt; }
    public static int baseN() { return baseN; }
    public static int size() { return M.size(); }

    /** 席位名按样本量降序，画像页用 */
    public static ArrayList<String> names() {
        ArrayList<String> a = new ArrayList<String>(M.keySet());
        Collections.sort(a, new java.util.Comparator<String>() {
            @Override public int compare(String x, String y) {
                F p = M.get(x), q = M.get(y);
                int dn = (p == null ? 0 : p.n) - (q == null ? 0 : q.n);
                return dn != 0 ? -dn : x.compareTo(y);
            }
        });
        return a;
    }

    public static boolean load(Context c) {
        if (ok) return true;
        String s = null;
        try { s = WrSync.assetText(c, "seats.json"); src = WrSync.srcOf(c, "seats.json"); } catch (Throwable ignore) { }
        if (s == null || s.length() < 20) { ok = false; return false; }
        try {
            JSONObject o = new JSONObject(s);
            date = o.optString("date", "");
            minN = o.optInt("min_n", 20);
            JSONObject b = o.optJSONObject("base");
            if (b != null) {
                baseN = b.optInt("n", 0);
                baseMed = b.has("med") ? b.optDouble("med", Double.NaN) : Double.NaN;
                baseNxt = b.has("nxt") ? b.optDouble("nxt", Double.NaN) : Double.NaN;
            }
            JSONObject t = o.optJSONObject("s");
            if (t != null) {
                Iterator<String> it = t.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    JSONObject v = t.optJSONObject(k);
                    if (v == null) continue;
                    F f = new F();
                    f.n = v.optInt("n", 0);
                    f.seg = v.optInt("seg", 0);
                    f.nxt = v.optInt("nxt", -1);
                    f.board = v.optInt("board", 0);
                    f.amt = v.optInt("amt", 0);
                    f.two = v.optInt("two", -1);
                    f.op = v.optDouble("op", 0);
                    f.cl = v.optDouble("cl", 0);
                    f.ex = v.optDouble("ex", 0);
                    f.hi = v.optDouble("hi", 0);
                    f.lo = v.optDouble("lo", 0);
                    f.io = v.optInt("io", -1);
                    f.up = v.optInt("up", -1);
                    M.put(k, f);
                }
            }
            ok = !M.isEmpty();
            return ok;
        } catch (Throwable e) {
            ok = false;
            return false;
        }
    }

    /**
     * 通道判定：这些名字不是一个交易者，是一堆人共用的出入口。
     * 总部也算：券商总部席位服务多个客户，与营业部同质。
     */
    public static boolean channel(String seat) {
        if (seat == null) return true;
        if (seat.contains("机构专用")) return true;
        if (seat.contains("沪股通") || seat.contains("深股通")) return true;
        if (seat.contains("总部")) return true;
        return false;
    }

    public static F get(String seat) {
        if (seat == null) return null;
        F f = M.get(seat);
        if (f != null) return f;
        // 席位名可能带括号分店（「国泰海通上海江苏路(1)」），去掉括号再试一次
        int i = seat.indexOf('(');
        if (i > 0) return M.get(seat.substring(0, i).trim());
        return null;
    }

    /**
     * 手法标签。五档，只有「快出」是有证据的，其余都不下断言：
     *   打板·快出  board>=70 且 two>=55（当日或次日就现身卖五）
     *   打板       只说明以打板为主，速度不判
     *   高频·小额  上榜多、单笔小、打板少（互联网开户集中地的典型形态）
     *   短线·快出  two>=55
     *   混合       其余
     * 通道返回「--」，不是「混合」——没判据不等于判成混合。
     */
    public static String label(String seat) {
        F f = get(seat);
        if (f == null) return "--";
        if (channel(seat)) return "--";
        if (f.board >= 70) {
            if (f.two >= 55) return "打板·快出";
            return "打板";
        }
        if (f.board < 55 && f.amt < 2000 && f.n >= 200) return "高频·小额";
        if (f.two >= 55) return "短线·快出";
        return "混合";
    }

    /** 次日短标：「次日-1.2%」或「--」 */
    public static String next(String seat) {
        F f = get(seat);
        if (f == null || f.n < minN) return "--";
        if (channel(seat)) return "--";
        return "次日" + Num.pct(f.cl);
    }

    /** 超额短标：「−0.8pp」，页面上给不上符号的场合用 */
    public static String excess(String seat) {
        F f = get(seat);
        if (f == null || channel(seat)) return "--";
        return Num.sig(f.ex, 1) + "pp";
    }

    /** 画像卡一行：手法证据 */
    public static String line1(String seat) {
        F f = get(seat);
        if (f == null) return "本席位样本不足 " + minN + " 次，不给画像";
        return "上榜 " + f.n + " 次 · 操作 " + f.seg + " 段 · 次日现身 " + pctOr(f.nxt)
                + " · 两日现身 " + pctOr(f.two) + " · 打板 " + f.board + "% · 均额 " + f.amt + " 万";
    }

    /** 画像卡一行：次日表现 */
    public static String line2(String seat) {
        F f = get(seat);
        if (f == null) return "";
        return "次日 开 " + Num.pct(f.op) + " · 收 " + Num.pct(f.cl)
                + " · 超额 " + Num.sig(f.ex, 2) + "pp · 最高 " + Num.pct(f.hi)
                + " · 最低 " + Num.pct(f.lo);
    }

    /** 画像卡一行：形状 */
    public static String line3(String seat) {
        F f = get(seat);
        if (f == null) return "";
        return "收盘高于开盘 " + pctOr(f.io) + " · 次日收涨 " + pctOr(f.up)
                + " · 样本基准 " + Num.pct(baseMed);
    }

    static String pctOr(int v) {
        return v < 0 ? "--" : v + "%";
    }
}
