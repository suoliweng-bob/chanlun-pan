package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Locale;

/**
 * 8.19.0 模型线（模型 J：五日反转 + 低波动）。
 *
 * 定位：**第二意见**，不是第三套产线。
 *  · 只做展示：不改可做线、不加权、不改排序、不进台账、不进判定表；
 *  · 命中与否只在名单行画一个 ◎，详情页给一块「模型怎么说」；
 *  · 数据来自面板 /model.json（服务端 tools/pick_model.py 每天产出）。
 *
 * 拉不到、字段缺、想关掉，都只是「不显示」，不报错、不影响任何既有逻辑。
 * 服务器只在沪深300 20 日 >+2% 时出票，平市/跌市 gate=false 并带一句原因。
 */
class ModelPick {

    static final String K_LIVE = "model_live";
    static final String K_ON = "model_show";

    /** 次级灰：和「可做」的青/橙区分开，不用红绿（避免被读成涨跌） */
    static final int COL = Palette.TXT5;

    static class Row {
        double price, ret5, atrp, stop;
        String hit = "";
    }

    static final HashMap<String, Row> HIT = new HashMap<>();
    static String MKT = "", NOTE = "", VER = "", MODEL = "";
    /** 本次计算时间（表里的 runat，产线写成 yyyyMMdd-HHmm）；空 = 旧表没这个字段 */
    static String RUNAT = "";
    static double MKT20 = 0;
    static boolean GATE = false;
    static JSONObject STATS = null;

    // ---------------- 开关 ----------------

    static boolean on(Context c) {
        try {
            return Store.prefs(c).getBoolean(K_ON, true);
        } catch (Throwable t) {
            return true;
        }
    }

    static void setOn(Context c, boolean v) {
        Store.prefs(c).edit().putBoolean(K_ON, v).apply();
    }

    static String toggleText(Context c) {
        return on(c) ? "模型线证据：开（详情页显示模型 J 的第二意见）  \u25b8 点此关闭"
                : "模型线证据：关（不显示；判定与名单不受影响）  \u25b8 点此打开";
    }

    // ---------------- 解析 ----------------

    /** 成功返回 true；任何异常都返回 false，调用方保留旧数据 */
    static boolean apply(String json) {
        if (json == null || json.trim().isEmpty()) return false;
        try {
            JSONObject j = new JSONObject(json);
            String mk = j.optString("mkt", "");
            if (mk.isEmpty()) return false;
            HashMap<String, Row> m = new HashMap<>();
            JSONArray rs = j.optJSONArray("rows");
            for (int i = 0; rs != null && i < rs.length(); i++) {
                JSONObject o = rs.optJSONObject(i);
                if (o == null) continue;
                Row r = new Row();
                r.price = o.optDouble("price", 0);
                r.ret5 = o.optDouble("ret5", 0);
                r.atrp = o.optDouble("atrp", 0);
                r.stop = o.optDouble("stop", 0);
                JSONArray h = o.optJSONArray("hit");
                StringBuilder sb = new StringBuilder();
                for (int k = 0; h != null && k < h.length(); k++) sb.append(h.optString(k, ""));
                r.hit = sb.toString();
                String code = o.optString("code", "");
                if (!code.isEmpty()) m.put(code, r);
            }
            HIT.clear();
            HIT.putAll(m);
            MKT = mk;
            MKT20 = j.optDouble("mkt20", 0);
            GATE = j.optBoolean("gate", false);
            NOTE = j.optString("note", "");
            RUNAT = j.optString("runat", "");
            VER = j.optString("ver", "");
            MODEL = j.optString("model", "J");
            STATS = j.optJSONObject("stats");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean loaded() {
        return !MKT.isEmpty();
    }

    static boolean hit(String code) {
        return code != null && HIT.containsKey(code);
    }

    static Row row(String code) {
        return code == null ? null : HIT.get(code);
    }

    // ---------------- 文案 ----------------

    /** 追踪页顶部后缀：没数据、或用户关掉，就一个字都不加 */
    static String topNote(Context c) {
        if (!loaded() || !on(c)) return "";
        if (!GATE) return " · 模型线关";
        return " · 模型线开 " + HIT.size() + " 只";
    }

    /** 名单行标记的可见性（开关关掉就不画） */
    static boolean markable(Context c, String code) {
        return on(c) && GATE && hit(code);
    }

    static String title(String code) {
        if (!loaded()) return "模型线：还没拉过（面板 /model.json）";
        if (!GATE) return "模型线 · 今日无票（" + MKT + "）";
        Row r = row(code);
        if (r == null) return "模型 J · 未命中";
        return "模型 J · 命中　五日 " + f1(r.ret5) + "%　ATR " + f1(r.atrp) + "%";
    }

    static String detail(String code) {
        if (!loaded()) return "拉到之后这里会写「这个模型对这只票怎么看」，与可做判定无关。";
        String st = statLine();
        if (!GATE) {
            String s = NOTE.isEmpty() ? ("当前市场档 " + MKT + "，本线只在涨市出票。") : NOTE;
            String ra = runAt();
            if (!ra.isEmpty()) s = s + "｜最近计算 " + ra;
            return s + (st.isEmpty() ? "" : "\n" + st);
        }
        Row r = row(code);
        if (r == null) {
            return "差在哪：五日跌幅未到 -3%，或价格不在 MA60 上方。\n"
                    + (st.isEmpty() ? "" : st) + "\n只作第二意见，不改可做判定。";
        }
        return "止损 " + f2(r.stop) + "（收盘 - 1.0×ATR）\n"
                + (st.isEmpty() ? "" : st + "\n") + "只作第二意见，不改可做判定。";
    }

    /** 把产线的 20261201-2009 折成 12-01 20:09；格式不认识就原样返回，不抛 */
    static String runAt() {
        String s = RUNAT;
        if (s != null && s.length() >= 13 && s.charAt(8) == '-') {
            return s.substring(4, 6) + "-" + s.substring(6, 8) + " " + s.substring(9, 11) + ":" + s.substring(11, 13);
        }
        return s == null ? "" : s;
    }

    /** 统计卡：近一年 + 分年，让「这条线现在可不可信」一眼看见 */
    static String statLine() {
        JSONObject j = STATS == null ? null : STATS.optJSONObject("J_反转+低波动");
        if (j == null) return "";
        StringBuilder b = new StringBuilder();
        b.append("近一年 ").append(j.optInt("n")).append(" 笔 · 胜率 ")
                .append(f1(j.optDouble("wr2"))).append("% · 同日超额 ")
                .append(pct(j.optDouble("ex"))).append(" · t=").append(f1(j.optDouble("t")));
        JSONObject y = j.optJSONObject("y");
        if (y != null) {
            b.append(" ｜ 涨市 ");
            String[] ks = new String[]{"2024", "2025", "2026"};
            boolean first = true;
            for (String k : ks) {
                JSONObject o = y.optJSONObject(k);
                if (o == null) continue;
                if (!first) b.append(" / ");
                b.append(k).append(" ").append(pct2(o.optDouble("net")));
                first = false;
            }
        }
        String tr = j.optString("trust", "");
        if (!tr.isEmpty()) b.append(" · ").append(tr);
        return b.toString();
    }

    static String pct(double v) {
        return (v >= 0 ? "+" : "") + f2(v) + "%";
    }

    static String pct2(double v) {
        return (v >= 0 ? "+" : "") + f2(v) + "%";
    }

    static String f1(double v) {
        return String.format(Locale.CHINA, "%.1f", v);
    }

    static String f2(double v) {
        return String.format(Locale.CHINA, "%.2f", v);
    }
}
