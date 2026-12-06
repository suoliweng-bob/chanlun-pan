package com.doubao.chanlun;

import android.content.Context;

import org.json.JSONObject;

/**
 * 波动联动查表（8.35.3）：读 assets/volscore.json，给多因子打分提供波动分。
 *
 * 口径与 tools/build_volscore.py 完全一致：
 *   主表 = 市场热度(上涨占比 冰点/中性/过热) × 当日振幅(5 档)，
 *   修正 = CLV 收低/收高、ATR% 死水；板块红修正因 bchg 晚到，由 boardAdj 单独加。
 * 表缺失/数据不足一律回退中性（数据缺失默认放行），手机端逻辑不随分值调整而改动。
 */
public class VolPick {

    private static final String HOLD_K = "1";   // 扫描打分默认用 T+1 主表
    private static JSONObject CACHE;

    private static JSONObject tbl(Context ctx) {
        if (CACHE != null) return CACHE;
        try {
            String t = WrSync.assetTxt(ctx, "volscore.json");
            if (t != null) CACHE = new JSONObject(t);
        } catch (Exception ignore) { }
        return CACHE;
    }

    /** np.digitize：升序 edges，返回 0..edges.length。 */
    private static int band(double x, double[] edges) {
        for (int i = 0; i < edges.length; i++) {
            if (x < edges[i]) return i;
        }
        return edges.length;
    }

    private static double[] edges(JSONObject j, String key) {
        org.json.JSONArray a = j.optJSONArray(key);
        double[] e = new double[a.length()];
        for (int i = 0; i < a.length(); i++) e[i] = a.optDouble(i);
        return e;
    }

    /** 第二步可用：主表 + CLV + ATR 死水。 */
    public static int base(Context ctx, Data.Row r) {
        JSONObject j = tbl(ctx);
        if (j == null) return 0;
        try {
            // 市场热度：用 Data.mk 上涨家数占比，与回测同口径；取不到默认中性(1)
            int heat = 1;
            int ud = Data.mk.up + Data.mk.down;
            if (ud > 100) {
                double br = Data.mk.up / (double) ud;
                double[] ue = edges(j, "up_edges");
                heat = band(br, ue);
            }
            // 当日振幅档
            double rng = (r.prev > 0) ? (r.high - r.low) / r.prev * 100.0 : 0;
            int ri = band(rng, edges(j, "rng_edges"));

            int s = 0;
            org.json.JSONArray grid = j.getJSONObject("main").getJSONArray(HOLD_K)
                    .getJSONArray(heat);
            if (ri < grid.length()) s += grid.optInt(ri);

            JSONObject adj = j.optJSONObject("adj");
            // CLV 收盘位置
            double span = r.high - r.low;
            if (span > 0) {
                double clv = (r.price - r.low) / span;
                if (clv < 0.25) s += adj.optInt("clv_low");
                else if (clv > 0.75) s += adj.optInt("clv_high");
            }
            // ATR 死水
            if (r.price > 0 && r.atr > 0
                    && (r.atr / r.price * 100.0) < adj.optDouble("atr_dead_edge", 2.0)) {
                s += adj.optInt("atr_dead");
            }
            return s;
        } catch (Exception e) {
            return 0;
        }
    }

    /** 第四步取到板块涨幅后：板块红修正。 */
    public static int boardAdj(Context ctx, Data.Row r) {
        JSONObject j = tbl(ctx);
        if (j == null) return 0;
        JSONObject adj = j.optJSONObject("adj");
        if (adj != null && r.bchg > 1.0) return adj.optInt("board_red", 0);
        return 0;
    }
}
