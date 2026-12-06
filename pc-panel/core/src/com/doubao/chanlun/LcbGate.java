package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONObject;

/**
 * 因子格 LCB 参考字段（8.36.2 起，方案③）：读 assets/lcb.json，给每只票算出所在因子格的
 * LCB 数值，仅作「统计可靠度」参考字段随票展示——不做硬闸、不参与 ok 判定，不会因 LCB
 * 不达标把票剔掉。
 *
 * 口径与 tools/build_lcb.py 完全一致：
 *   因子格 = 板块(2) × 涨幅档(6) × ATR档(2) × 60日位置档(3) = 72 格，
 *   每格用过去 250 日「每日该格平均净期望」算均值 m、按日聚类标准误 SE，LCB = m − SE。
 *
 * 分档直接复用 Data.piBoard/piCh/piAtr/piPos，保证 Java 与产线定位到同一格。
 * 表缺失/异常/该格不可判时 lcb 返回 NaN（调用方据此不展示该字段），手机端逻辑不随表改动。
 */
public class LcbGate {

    private static JSONObject CACHE;

    private static JSONObject tbl(Context ctx) {
        if (CACHE != null) return CACHE;
        try {
            String t = WrSync.assetTxt(ctx, "lcb.json");
            if (t != null) CACHE = new JSONObject(t);
        } catch (Exception ignore) { }
        return CACHE;
    }

    /** 因子格 id 0..71，与 recalc_gate.cid 同构：((board*6+ch)*2+atr)*3+pos。 */
    public static int cellId(Data.Row r) {
        int board = Data.piBoard(r.code);
        int ch = Data.piCh(r.chgp);
        int atr = Data.piAtr(r);
        int pos = Data.piPos(r.pos60);
        return ((board * 6 + ch) * 2 + atr) * 3 + pos;
    }

    private static JSONObject cell(Context ctx, Data.Row r) {
        JSONObject j = tbl(ctx);
        if (j == null) return null;
        try {
            int id = cellId(r);
            org.json.JSONArray cells = j.optJSONArray("cells");
            if (cells == null || id < 0 || id >= cells.length()) return null;
            return cells.optJSONObject(id);
        } catch (Exception e) {
            return null;
        }
    }

    /** LCB 数值（%），用于参考字段展示；不可判返回 NaN。 */
    public static double lcb(Context ctx, Data.Row r) {
        JSONObject c = cell(ctx, r);
        if (c == null || !c.has("lcb")) return Double.NaN;
        return c.optDouble("lcb", Double.NaN);
    }

    /** 判定阈值（%），表缺失回退 0.30；与 lcb 并列作参考，不参与任何判定。 */
    public static double threshold(Context ctx) {
        JSONObject j = tbl(ctx);
        return j == null ? 0.30 : j.optDouble("threshold", 0.30);
    }
}
