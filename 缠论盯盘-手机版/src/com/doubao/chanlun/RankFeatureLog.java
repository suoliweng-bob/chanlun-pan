package com.doubao.chanlun;

import android.content.Context;
import android.content.pm.PackageInfo;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;

/**
 * ScanEngine 决策时特征快照：只记录，不参与判定或排序。
 * 每轮最多 40 只风险过滤后的候选，本地滚动保留 20 轮，供后续双端对账和影子样本使用。
 *
 * 2026-12-25：端上特征快照落盘已关闭（ENABLE=false）。snapshot 代码保留以便日后重启；
 * 关闭只影响本地写盘，不改动 ScanEngine 的判定、分层、排序与阈值。
 */
final class RankFeatureLog {
    /** 端上特征快照是否落盘。false=扫描后不再写 files/rank_features/*.json。 */
    private static final boolean ENABLE = false;
    private static final int KEEP = 20;
    private RankFeatureLog() {}

    private static void num(JSONObject o, String k, double v) {
        try {
            String s = RankFeatureJson.num(v);
            o.put(k, "null".equals(s) ? JSONObject.NULL : Double.valueOf(s));
        } catch (Exception ignore) {}
    }
    private static void num(JSONObject o, String k, int v) { try { o.put(k, v); } catch (Exception ignore) {} }
    private static void text(JSONObject o, String k, String v) {
        try { o.put(k, v == null ? JSONObject.NULL : v); } catch (Exception ignore) {}
    }
    private static void bool(JSONObject o, String k, boolean v) { try { o.put(k, v); } catch (Exception ignore) {} }
    private static void dim(JSONObject o, String k, int[] s, int i) {
        try { if (s == null || s.length <= i) o.put(k, JSONObject.NULL); else o.put(k, s[i]); } catch (Exception ignore) {}
    }

    static JSONObject snapshot(Context c, List<Data.Row> rows, List<Integer> allOrder, List<Integer> listedOrder, String source) {
        JSONObject root = new JSONObject();
        try {
            root.put("schema", RankFeatureJson.SCHEMA);
            root.put("snapshot_ms", System.currentTimeMillis());
            text(root, "created_at", Fmt.now());
            text(root, "source", source == null ? "" : source);
            root.put("contains_future_labels", false);
            text(root, "sample_scope", "risk_passed_final_candidate_pool_max_40");
            try {
                PackageInfo p = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
                num(root, "app_version_code", p.versionCode);
                text(root, "app_version_name", p.versionName);
            } catch (Exception ignore) {}
            JSONObject cfg = new JSONObject();
            num(cfg, "bi_mode", Data.PROV); num(cfg, "alpha_mode", Data.BID); num(cfg, "window", Data.WIN);
            text(cfg, "window_name", Data.winName()); text(cfg, "alpha_horizon", "T+4");
            bool(cfg, "alpha_stale", Data.alphaStale());
            root.put("market_config", cfg);
            root.put("candidate_count", rows == null ? 0 : rows.size());
            root.put("ranked_count", allOrder == null ? 0 : allOrder.size());
            root.put("listed_count", listedOrder == null ? 0 : listedOrder.size());

            HashMap<Integer, Integer> allRank = new HashMap<Integer, Integer>(), listedRank = new HashMap<Integer, Integer>();
            if (allOrder != null) for (int i = 0; i < allOrder.size(); i++) allRank.put(allOrder.get(i), i + 1);
            if (listedOrder != null) for (int i = 0; i < listedOrder.size(); i++) listedRank.put(listedOrder.get(i), i + 1);
            JSONArray ja = new JSONArray();
            if (rows != null) for (int i = 0; i < rows.size(); i++) {
                Data.Row r = rows.get(i); JSONObject x = new JSONObject();
                text(x, "code", r.code); text(x, "name", r.name);
                if (allRank.containsKey(i)) num(x, "rank_all", allRank.get(i)); else x.put("rank_all", JSONObject.NULL);
                if (listedRank.containsKey(i)) num(x, "rank_listed", listedRank.get(i)); else x.put("rank_listed", JSONObject.NULL);

                num(x, "price_yuan", r.price); num(x, "chg_pct", r.chgp); num(x, "turnover_pct", r.turn);
                num(x, "amount_yuan", r.amt); num(x, "volume_ratio", r.vr); num(x, "volume_ratio_bar", r.volr);
                num(x, "ma5_yuan", r.ma5); num(x, "ma20_yuan", r.ma20); num(x, "atr_yuan", r.atr);
                num(x, "zg_yuan", r.zg); num(x, "zd_yuan", r.zd); num(x, "zg_chase_yuan", r.zgC); num(x, "zd_chase_yuan", r.zdC);
                num(x, "zg30_yuan", r.zg30); num(x, "zd30_yuan", r.zd30); num(x, "ma30_yuan", r.ma30);
                num(x, "fail_price_yuan", r.failPx); num(x, "fail_dist_pct", r.faildist);
                num(x, "bonus", r.bonus); num(x, "mcap", r.mcap); num(x, "pos60", r.pos60);
                num(x, "vol20", r.vol20); num(x, "main", r.main); num(x, "f5", r.f5); num(x, "emo", r.emo);
                num(x, "board_chg_pct", r.bchg); num(x, "board_flow", r.bflow);
                text(x, "industry", r.ind); text(x, "structure_t1", r.t1); text(x, "direction", r.dir);
                text(x, "buy", r.buy); text(x, "buy30", r.buy30); text(x, "dir30", r.dir30);
                text(x, "buy60", r.buy60); text(x, "dir60", r.dir60); text(x, "sell", r.sell);
                text(x, "fail_source", r.failSrc);
                bool(x, "has_buy", Grade.hasBuy(r));
                if (r.atr > 0 && r.zd > 0 && r.price > 0) num(x, "position_atr", (r.price - r.zd) / r.atr); else x.put("position_atr", JSONObject.NULL);
                int g = Grade.gi(r.t1), b = Grade.bi(r.bonus);
                if (Data.alphaStale()) x.put("alpha_pct", JSONObject.NULL); else num(x, "alpha_pct", Data.alphaOf(r.t1, b, "T+4") / 100.0);
                num(x, "bucket_alpha_pct", Data.bucketAlpOf(r.vr, r.chgp, Grade.HOLD));
                bool(x, "bucket_sig", Data.bucketBhOf(r.vr, r.chgp, Grade.HOLD) >= 1);
                int[] cellE = Grade.currentExp(g, b);
                if (cellE == null) { x.put("current_exp_pct", JSONObject.NULL); x.put("current_n", JSONObject.NULL); }
                else { num(x, "current_exp_pct", cellE[Grade.HOLD] / 100.0); num(x, "current_n", Grade.currentN(g, b)); }
                Integer prior = Grade.currentPrior(b);
                if (prior == null) x.put("current_prior_pct", JSONObject.NULL); else num(x, "current_prior_pct", prior.intValue() / 100.0);
                num(x, "current_exp_shrink_pct", r.eshrink);
                num(x, "structure_score", r.score);
                dim(x, "score_structure", r.s5, 0); dim(x, "score_volume", r.s5, 1);
                dim(x, "score_strength", r.s5, 2); dim(x, "score_position", r.s5, 3); dim(x, "score_bucket", r.s5, 4);
                num(x, "score_total", r.s5tot);
                num(x, "grade", r.grade); text(x, "grade_why", r.gwhy);
                bool(x, "scan_listed", r.scanListed); num(x, "scan_stage", r.scanStage);
                text(x, "scan_issue", r.scanIssue); text(x, "scan_exclude", r.scanExclude); text(x, "warn", r.warn);
                ja.put(x);
            }
            root.put("rows", ja);
        } catch (Exception ignore) {}
        return root;
    }

    static void write(Context c, List<Data.Row> rows, List<Integer> allOrder, List<Integer> listedOrder, String source) {
        if (!ENABLE) return; // 落盘已关闭：不写本地文件，判定流程不受影响
        try {
            JSONObject snap = snapshot(c, rows, allOrder, listedOrder, source);
            File dir = new File(c.getFilesDir(), "rank_features");
            if (!dir.exists()) dir.mkdirs();
            File out = new File(dir, System.currentTimeMillis() + ".json");
            FileOutputStream f = new FileOutputStream(out);
            f.write(snap.toString().getBytes("UTF-8")); f.flush(); f.getFD().sync(); f.close();
            File[] fs = dir.listFiles();
            if (fs != null && fs.length > KEEP) {
                Arrays.sort(fs, new Comparator<File>() { public int compare(File a, File b) {
                    return a.lastModified() < b.lastModified() ? -1 : (a.lastModified() == b.lastModified() ? 0 : 1);
                }});
                for (int i = 0; i < fs.length - KEEP; i++) fs[i].delete();
            }
        } catch (Exception ignore) { /* 快照失败绝不阻断扫描 */ }
    }
}
