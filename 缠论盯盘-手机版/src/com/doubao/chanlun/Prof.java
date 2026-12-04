package com.doubao.chanlun;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 8.34.0：个股画像——描述这只票自己历史上怎么走，不预测、不给买卖结论。
 *
 * 为什么单独一个类：
 *   判「可做/观察」用的是格子表（同格历史），那是「同类股票一起看」；
 *   画像回答的是另一个问题：这只票自己过去 500 多次买点，赚赔分布长什么样。
 *   两件事混在一起写，页面必然又变成「一个数说尽天下」，所以物理解耦：
 *   判定走 Data/winrate2，画像只走这里，互不引用、互不改数。
 *
 * 数据从哪来：tools/gen_profile_app.py 把 stock_profiles*.json 压成
 *   profiles_zigzag.json / profiles_strict.json（每套约 760KB，两套分开）。
 *   来源优先级：本机缓存 > APK 内置；解析只在第一次用到时做，解析结果常驻内存。
 *
 * 单位：全部是整数，别在这里做浮点换算后再比大小。
 *   收益类 0.01%（−3 = −0.03%）；胜率 0.1%（489 = 48.9%）；成本 0.01%（13 = 0.13%）。
 */
public class Prof {

    /** [0]=6% 阈值口径 [1]=严格笔口径；解析失败的那一栏保持 null */
    static final JSONObject[] P = new JSONObject[2];
    static final String[] VER = new String[2];

    /** 灌一份画像表。格式不对返回 false，且不动已有数据（沿用 8.32.1 的兜底规则）。 */
    static boolean apply(int d, String txt) {
        if (txt == null || txt.trim().isEmpty()) return false;
        int i = d == 1 ? 1 : 0;
        try {
            JSONObject j = new JSONObject(txt);
            JSONObject p = j.optJSONObject("p");
            if (p == null || p.length() < 100) return false;
            // 抽查一只必须能读出 t 数组，否则宁可不用这份
            java.util.Iterator<String> it = p.keys();
            if (!it.hasNext()) return false;
            JSONObject one = p.optJSONObject(it.next());
            JSONArray t = one == null ? null : one.optJSONArray("t");
            if (t == null || t.length() < 12) return false;
            JSONArray ws0 = t.optJSONArray(8);
            if (ws0 == null || ws0.length() != 12) return false;
            P[i] = j;
            VER[i] = j.optString("ver", "");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean ok(int d) { return P[d == 1 ? 1 : 0] != null; }

    static String ver(int d) { return VER[d == 1 ? 1 : 0]; }

    /**
     * 8.34.2：当前口径画像池里有几只票。给「该股不在池」的提示用——
     * 数目必须从表里读，不能写死 1396，否则下次扩池文案就骗人。
     */
    static int poolSize(int d) {
        JSONObject j = P[d == 1 ? 1 : 0];
        if (j == null) return 0;
        int n = j.optInt("n", 0);
        if (n > 0) return n;
        JSONObject p = j.optJSONObject("p");
        return p == null ? 0 : p.length();
    }

    /** 这只票的画像节点（含 f/l 起止与 t 数组），没有就 null——不是所有票都有 500 个买点 */
    static JSONObject node(String code, int d) {
        JSONObject j = P[d == 1 ? 1 : 0];
        if (j == null || code == null || code.isEmpty()) return null;
        JSONObject p = j.optJSONObject("p");
        return p == null ? null : p.optJSONObject(code);
    }

    static JSONArray of(String code, int d) {
        JSONObject n = node(code, d);
        return n == null ? null : n.optJSONArray("t");
    }

    static String sgn(int c) { return (c >= 0 ? "+" : "") + Fmt.fmt(c / 100.0, 2); }

    /** 一句话说清「今天这个净期望，在它自己历史上算高还是低」。只描述，不评价。 */
    static String posText(int netC, JSONArray w) {
        if (w == null) return "";
        int q25 = w.optInt(4), q75 = w.optInt(5), t10 = w.optInt(6), b10 = w.optInt(7);
        String seg;
        if (netC >= b10) seg = "最好 10%（后 10% 的日子比它更好）";
        else if (netC >= q75) seg = "前 25%";
        else if (netC >= q25) seg = "中间 50%";
        else if (netC >= t10) seg = "后 25%";
        else seg = "最差 10%";
        return "｜今日 " + sgn(netC) + "% 落在该股历史的 " + seg;
    }

    /**
     * 详情页那张卡的全部文案。返回 null = 这份表还没载入，页面就不画这张卡（不占位、不报错）。
     * bi = 当前主窗口（1..4），与判定卡同一个窗口，避免两处窗口说法不一致。
     */
    static String card(String code, int bi, int netC) {
        return card(code, bi, netC, 0);
    }

    /** 8.46.19：按样本窗口出卡片。win 0=全样本 1=近250日 2=近60日，由详情页的窗口切换器决定。 */
    static String card(String code, int bi, int netC, int win) {
        try {
            return card0(code, bi, netC, win);
        } catch (Throwable t) {
            return null;   // 任何一格数据形状不对，宁可这张卡不画，也不能把详情页拖崩
        }
    }

    static String card0(String code, int bi, int netC, int win) throws Exception {
        int w = Math.max(0, Math.min(2, win));
        String[] WN = {"全样本", "近250日", "近60日"};
        int d = Data.BID;
        JSONObject node = node(code, d);
        if (node == null) return null;
        JSONArray t = node.getJSONArray("t");
        int k = Math.max(0, Math.min(3, bi - 1));
        JSONArray ws = t.optJSONArray(8);
        if (ws == null || ws.length() < 12) return null;
        int cost = t.optInt(0);
        String hold = "T+" + (k + 1);

        StringBuilder b = new StringBuilder();
        // ① 个股自身（主）：跟随页面选的样本窗口（8.46.19）
        JSONArray a = ws.getJSONArray(w * 4 + k);
        int n = a.optInt(0), med = a.optInt(1), mean = a.optInt(2), wr = a.optInt(3);
        int q25 = a.optInt(4), q75 = a.optInt(5), t10 = a.optInt(6), b10 = a.optInt(7);
        b.append("自身 · ").append(WN[w]).append(" ").append(hold)
                .append("　中位 ").append(sgn(med)).append("%")
                .append("　均值 ").append(sgn(mean)).append("%")
                .append("　胜率 ").append(Fmt.fmt(wr / 10.0, 1)).append("%")
                .append("　净中位 ").append(sgn(med - cost)).append("%");
        b.append("\n　　　四分位 ").append(sgn(q25)).append("~").append(sgn(q75))
                .append("%　最差/最好 10% ").append(sgn(t10)).append("/").append(sgn(b10))
                .append("%　n=").append(n)
                .append("　成本 ").append(Fmt.fmt(cost / 100.0, 2)).append("%（双边，按该股成交额估）");
        // ② 窗口对照：另外两档（当前档已在上面主行，不重复列）
        int[] _ow = new int[]{0, 1, 2};
        StringBuilder _cmp = new StringBuilder();
        for (int _i = 0; _i < 3; _i++) {
            if (_ow[_i] == w) continue;
            JSONArray _r = ws.getJSONArray(_ow[_i] * 4 + k);
            if (_cmp.length() > 0) _cmp.append("　");
            _cmp.append(_i == 1 ? "近250 " : (_i == 2 ? "近60 " : "全样本 "))
                    .append(sgn(_r.optInt(1))).append("%（n=").append(_r.optInt(0)).append("）");
        }
        b.append("\n　　　窗口对照　").append(_cmp);
        // ③ 同格 peer：同类格子里的样子，用来判断「是这只票的问题，还是这一类都这样」
        String cell = t.optString(1, "");
        int pn = t.optInt(4);
        JSONArray pe = t.optJSONArray(5), pw = t.optJSONArray(6), pm = t.optJSONArray(7);
        if (cell != null && !cell.isEmpty() && pe != null && pw != null && pm != null
                && pe.length() > k && pw.length() > k && pm.length() > k) {
            b.append("\n　　　同格 ").append(cell).append("　中位 ").append(sgn(pm.optInt(k)))
                    .append("%　净 ").append(sgn(pe.optInt(k))).append("%　胜率 ")
                    .append(Fmt.fmt(pw.optInt(k) / 10.0, 1)).append("%　n=").append(pn);
        }
        // 该格自有多少样本——少到没法下结论时直接说明，别让用户以为是结论
        int cn = t.optInt(2), cf = t.optInt(3);
        if (cn > 0) {
            b.append("\n　　　本格自有 ").append(cn).append(" 例（")
                    .append(cf >= 2 ? "样本够" : (cf == 1 ? "样本偏薄" : "样本太少，只作参考"))
                    .append("）");
            JSONObject root = P[d == 1 ? 1 : 0];
            JSONObject p = root == null ? null : root.optJSONObject("p");
            JSONObject one = p == null ? null : p.optJSONObject(code);
            int f = one == null ? 0 : one.optInt("f");
            int l = one == null ? 0 : one.optInt("l");
            if (f > 0) b.append("　区间 ").append(f).append("~").append(l);
        }
        // 数据层标志：缺口/截断过的票，画像要打折扣看
        int gap = t.optInt(10), trunc = t.optInt(11);
        if (gap > 30 || trunc == 1) {
            b.append("\n　　　数据提示：")
                    .append(trunc == 1 ? "该股日线提前截断，最近的数据缺失；" : "")
                    .append(gap > 30 ? "存在 " + gap + " 天以上长期停牌缺口；" : "")
                    .append("这段画像的可比性下降");
        }
        return b.toString();
    }
}
