package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;

/**
 * 9.1.0：按票的六档净期望（单位 0.001%，即 0.001 个百分点，已扣 0.15% 双边成本）。
 * 9.1.2：精度从 0.01% 提到 0.001%——同一格里的票在 0.01% 下会全部塌成 0.00%，看不出差异；
 *        同时记 asof（这张表算到哪个交易日），样本每天收盘后每票多一笔，界面按它显示「表至」。
 *
 * 为什么要有它：详情页「净期望 · 样本窗口」和首页列表原来显示的是**同格**的期望
 * （结构档 × 加分档 的平均），同一格里的票只能拿到同一个数，看着像"没刷新"。
 * 这张表按票算：这只票在该窗口内每一笔的真实净收益均值 + 笔数 + 胜率，是实测值，不是估算。
 *
 * 口径与判定表完全同源（tools/gen_stock_net.py）：0 点 = 入选当日收盘，T+k 收盘比，
 * 有效样本 = T+4 有价，窗口 = 最近 k 个交易日 / 全样本。
 *
 * 9.1.4：不再按样本量设门槛——六档一律给本股实测均值（用户要求「不要用笔来算，就用均值」）；
 *        界面也不再用「N 笔」当量纲，样本少靠提示（窗口越短波动越大）提醒，不靠藏数。
 */
class StockNet {

    static final String K_Z = "stocknet_live";          // 6% 阈值（zigzag）
    static final String K_S = "stocknet_strict_live";   // 严格笔
    static final String F_Z = "stock_net_zigzag.json";
    static final String F_S = "stock_net_strict.json";

    /** 已装载的口径（-1 = 没有） */
    static int LD = -1;
    static String VER = "";
    /** 表算到哪个交易日（yyyyMMdd；0 = 不知道）——样本每天收盘后每票多一笔，界面靠它标「表至」 */
    static int ASOF = 0;
    /** 表内精度标记：3 = 0.001%（缺字段的老表一律当 1 = 0.01%，拒绝装载，免得数值被放大 10 倍） */
    static final int U = 3;
    /** code → [6][14]，每窗：mean1..4(0..3) median1..4(4..7) p90_1..4(8..11) n(12) wr(13) */
    static final HashMap<String, int[][]> M = new HashMap<String, int[][]>();

    static String keyOf(int d) { return d == 1 ? K_S : K_Z; }

    static String fileOf(int d) { return d == 1 ? F_S : F_Z; }

    static boolean ok(int d) { return LD == d && !M.isEmpty(); }

    /** 进页面前灌一次；同一口径只解析一次，重复调用直接返回。 */
    static synchronized void ensure(Context c) {
        // 9.1.6：两套口径各有一份按票表，页面在哪套就用哪套（6% 阈值 / 严格笔）
        int d = Data.BID;
        if (ok(d)) return;
        String s = null;
        try { s = Store.prefs(c).getString(keyOf(d), null); } catch (Throwable ignore) { }
        if (s == null || s.trim().isEmpty()) s = WrSync.assetTxt(c, fileOf(d));
        if (s != null && !s.trim().isEmpty()) apply(s.trim(), d);
    }

    /** 换口径后重新装载（内存里只留当前口径那一份） */
    static synchronized void reload(Context c) {
        LD = -1;
        M.clear();
        VER = "";
        ASOF = 0;
        ensure(c);
    }

    /** 解析一份表；格式不对不动现有数据 */
    static synchronized boolean apply(String json, int d) {
        if (json == null || json.trim().isEmpty()) return false;
        try {
            JSONObject j = new JSONObject(json.trim());
            // 9.1.2：单位不对就当没拿到——0.01% 的老表按 0.001% 读会把每个数放大 10 倍
            if (j.optInt("u", 1) != U) return false;
            JSONObject c = j.optJSONObject("c");
            if (c == null || c.length() == 0) return false;
            HashMap<String, int[][]> tmp = new HashMap<String, int[][]>();
            java.util.Iterator<String> it = c.keys();
            while (it.hasNext()) {
                String code = it.next();
                JSONArray a = c.optJSONArray(code);
                if (a == null || a.length() < 6) continue;
                int[][] rows = new int[6][14];
                for (int w = 0; w < 6 && w < a.length(); w++) {
                    JSONArray r = a.optJSONArray(w);
                    // 9.2.1：新表 14 元素（含 n 在 12）；旧的 6 元素错单位表直接拒装
                    if (r == null || r.length() < 13) continue;
                    for (int i = 0; i < r.length() && i < 14; i++)
                        rows[w][i] = (int) Math.round(r.optDouble(i, 0));
                }
                tmp.put(code, rows);
            }
            if (tmp.isEmpty()) return false;
            M.clear();
            M.putAll(tmp);
            LD = d;
            VER = j.optString("ver", "");
            ASOF = j.optInt("asof", 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 某票某窗的原始行 {e1..e4, n, wr}；没有这只票返回 null */
    static int[] win(String code, int w) {
        if (code == null || code.isEmpty() || w < 0 || w > 5) return null;
        int[][] rows = M.get(code);
        if (rows == null) return null;
        return rows[w];
    }

    /** 9.1.4：本股该窗净期望均值四档（0.001%，已扣成本）；该窗一笔样本都没有才返回 null，不设样本量门槛 */
    static int[] holds(String code, int w) {
        int[] r = win(code, w);
        if (r == null || r[12] <= 0) return null;
        return new int[]{r[0], r[1], r[2], r[3]};
    }

    /** 9.2.1：本股该窗中位数四档；无样本返回 null */
    static int[] med(String code, int w) {
        int[] r = win(code, w);
        if (r == null || r[12] <= 0) return null;
        return new int[]{r[4], r[5], r[6], r[7]};
    }

    /** 9.2.1：本股该窗 p90（最好 10% 分位）四档；无样本返回 null */
    static int[] p90(String code, int w) {
        int[] r = win(code, w);
        if (r == null || r[12] <= 0) return null;
        return new int[]{r[8], r[9], r[10], r[11]};
    }

    /**
     * 9.1.7：某一档样本窗口**按该档自己的四档均值**挑持有期——与判定卡同一套对称边际规则
     * （T+1 比 T+2 高 ≥0.05pp 才回退 T+1，否则从 T+2 起，之后每延一档要求再高 0.05pp）。
     * 单位 0.001pp，所以 0.05pp = 50。
     */
    static int holdOf(int[] e) { return holdOf(4, e); }

    /**
     * 9.1.8：窗口不同、挑法不同（用户：10 / 22 / 66 这些短窗不要挑，直接 T+1）。
     * 短窗（r10/r22/r66，下标 0..2）样本只有几天到几十天，四档均值差本身在噪声里，
     * 再挑持有期等于把噪声当信号——所以固定 T+1；长窗（130/250/全样本）才按对称边际规则挑。
     */
    static int holdOf(int w, int[] e) {
        if (e == null || e.length < 4) return 4;
        if (w >= 0 && w <= 2) return 1;
        // 9.1.9：全样本退回 8.x（8.46.9）老逻辑——固定 T+4，不挑。
        // 依据：520 万条全样本 T+1 -0.009% / T+2 +0.085% / T+3 +0.137% / T+4 +0.259%，
        // T+4 四档最高；逐格 argmax 只多 0.173%，单格噪声大、挑了等于在噪声里挑，所以固定。
        if (w == 5) return 4;
        int bi = e[0] >= e[1] + 50 ? 1 : 2;
        for (int k = bi + 1; k <= 4; k++) if (e[k - 1] >= e[bi - 1] + 50) bi = k;
        return bi;
    }

    /**
     * 9.1.8：按窗口取持有期——近10/22/66 三档样本太少，挑窗等于在噪声上挑，
     * 一律固定 T+1；130/250/全样本才按对称边际规则挑。
     */
    static int holdFor(int w, int[] e) {
        return holdOf(w, e);
    }

    /** 某档挑中的净期望（0.001pp） */
    static int netOf(int[] e) {
        if (e == null || e.length < 4) return 0;
        return e[holdOf(e) - 1];
    }

    /** 本股该窗笔数（0 = 表里没有这只票） */
    static int n(String code, int w) {
        int[] r = win(code, w);
        return r == null ? 0 : r[12];
    }

    /**
     * P1-7：该窗样本 <5 笔。数值照样给（用户要求不设样本量门槛），
     * 只在界面加「≈」提示波动大——不显示具体条数（用户明确不要「N 笔」当量纲）。
     */
    static boolean thin(String code, int w) {
        int nn = n(code, w);
        return nn > 0 && nn < 5;
    }

    /** 本股该窗胜率（%，T+4 净>0 的占比）；没数据返回 -1 */
    static int wr(String code, int w) {
        int[] r = win(code, w);
        return r == null || r[12] <= 0 ? -1 : r[13];
    }

    static String ver() { return VER; }

    /** 表算到哪个交易日，给界面标「样本至 12-01」用；不知道返回空串 */
    static String asofTxt() {
        if (ASOF <= 0) return "";
        String t = String.valueOf(ASOF);
        return t.length() == 8 ? t.substring(4, 6) + "-" + t.substring(6, 8) : t;
    }
}
