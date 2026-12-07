package com.doubao.chanlun;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 黄金样本比对：判定结果有没有漂移。
 *
 * 用法（在 pc-panel 目录下）：
 *   java -cp "core/out:core/json.jar" com.doubao.chanlun.GoldenTest [样本目录]
 *   默认样本目录 test/golden/20261204
 *
 * 首次运行会写 expect.sha256 + expect.json（建基线），之后每次运行只比对。
 * 退出码：0 = PASS，1 = FAIL（判定已变），2 = 输入缺失。
 *
 * 覆盖范围（第一步，半程样本）：
 *   冻结 Data.refresh 的输出 panel.json，重跑「判定层」——字段抽取、胜率单位换算、
 *   六档、Diagnose 诊断。不含取数与 K 线结构计算（那部分需要离线回放，P0-2 再做）。
 */
public class GoldenTest {

    public static void main(String[] args) throws Exception {
        File dir = new File(args.length > 0 ? args[0] : "test/golden/20261204");
        File assets = new File(args.length > 1 ? args[1] : "assets");
        File in = new File(dir, "input/panel.json");
        if (!in.exists()) {
            System.err.println("缺少输入: " + in.getPath());
            System.exit(2);
        }
        if (!assets.exists()) {
            System.err.println("缺少 assets: " + assets.getAbsolutePath()
                    + "（需在 pc-panel 目录下运行，或传第 2 个参数）");
            System.exit(2);
        }

        // 判定链依赖本机 prefs 里的口径/窗口（BID/WIN）和判定表缓存。
        // 这里给一个干净的运行目录，只把冻结的 prefs 铺进去，保证每次从同一状态起步。
        File run = new File(dir, "run");
        deleteRec(run);
        run.mkdirs();
        File prefs = new File(dir, "input/chanlun.prefs");
        if (prefs.exists()) {
            Files.copy(prefs.toPath(), new File(run, "chanlun.prefs").toPath());
        }
        Context.init(run, assets);
        Context ctx = new Context(run);
        WrSync.applyCache(ctx);
        System.out.println("起点: BID=" + Data.BID + " WIN=" + Data.WIN
                + " 六档=" + (Data.cellWinLabels() == null ? 0 : Data.cellWinLabels().length())
                + " prefs=" + (prefs.exists() ? "已冻结" : "缺失"));

        String js = new String(Files.readAllBytes(in.toPath()), StandardCharsets.UTF_8);
        JSONObject root = new JSONObject(js);
        JSONArray rows = root.optJSONArray("rows");
        if (rows == null) rows = new JSONArray();

        // T-91：哈希拆成两段。
        // 原来一个 hash 罩全量：判定骨架和"样本表给出来的数字"混在一起。
        // 后果是样本表每天多攒一天样本（同类 186149 → 188566 次、净期望动 0.0x），
        // 黄金样本就 FAIL——报的是"判定已漂移"，实际判定一个字没改。
        // 闸门天天误报，人就会开始 SKIP_GOLDEN，等于这轮没有回滚能力。
        // 现在：骨架（tier/score/buy/止损/诊断除【期望】段）严格比；
        //       样本段（six 六档 + 【期望】那句话）单独记一个 hash，变了只提示、不拦。
        StringBuilder canonS = new StringBuilder();
        StringBuilder canonD = new StringBuilder();
        JSONArray out = new JSONArray();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject r = rows.optJSONObject(i);
            if (r == null) continue;
            JSONObject v = Runner.verdictOf(r);
            out.put(v);
            canonS.append(canonSkeleton(v)).append('\n');
            canonD.append(canonData(v)).append('\n');
        }
        String hash = sha256(canonS.toString());
        String hashD = sha256(canonD.toString());

        File actF = new File(dir, "actual.json");
        write(actF, out.toString(2));

        File exp = new File(dir, "expect.sha256");
        System.out.println("rows=" + rows.length() + "  sha256=" + hash);

        // T-48 / FR-123：判定阈值（opt_* 六项）会直接改变 verdictOf 的结果。
        // 以前 hash 一变只能靠人猜"是代码改了还是参数改了"；现在把建基线时的
        // 参数值与当前值一起写进 expect.meta.json，比对失败时先把这层挑明。
        File metaF = new File(dir, "expect.meta.json");
        org.json.JSONObject cur = paramsNow(ctx);

        File expD = new File(dir, "expect.data.sha256");
        if (!exp.exists()) {
            write(exp, hash + "\n");
            write(expD, hashD + "\n");
            write(new File(dir, "expect.json"), out.toString(2));
            org.json.JSONObject meta = new org.json.JSONObject();
            meta.put("built", Fmt.now());
            meta.put("rows", rows.length());
            meta.put("fp", Journal.fp());
            meta.put("sample_fp", sampleFp(assets));
            meta.put("opt", cur);
            write(metaF, meta.toString(2));
            System.out.println("基线已建立：" + exp.getPath() + " + " + expD.getName());
            System.out.println("参数基线：" + cur.toString());
            System.out.println("样本表指纹：" + sampleFp(assets));
            return;
        }

        String want = new String(Files.readAllBytes(exp.toPath()), StandardCharsets.UTF_8).trim();
        if (want.equals(hash)) {
            String wantD = expD.exists()
                    ? new String(Files.readAllBytes(expD.toPath()), StandardCharsets.UTF_8).trim() : "";
            if (!wantD.isEmpty() && !wantD.equals(hashD)) {
                System.out.println("PASS 判定骨架未漂移（只有样本段的数字变了）");
                System.out.println("  骨架 sha256=" + hash + "（与基线一致）");
                System.out.println("  样本段 sha256=" + hashD + "（基线 " + wantD + "）");
                System.out.println("  样本段只影响六档样本数与【期望】那句话，不动 tier/score/buy/止损/诊断其余段。");
                System.out.println("  样本表指纹=" + sampleFp(assets) + "（基线 " + metaSampleFp(metaF) + "）");
                System.out.println("  这是新数据（样本表比基线多攒了交易日），不是代码改坏了。");
                System.out.println("  认了这次数据变化，跑：tools/golden.sh --rebuild（会把两份基线一起刷新）");
                return;
            }
            System.out.println("PASS 判定未漂移");
            // 老基线（meta 出现之前建的）第一次 PASS 时补一份参数快照：
            // 之后谁改了阈值，FAIL 才能说清是"参数改的"而不是"代码改坏的"
            if (!metaF.exists()){
                org.json.JSONObject meta = new org.json.JSONObject();
                meta.put("built", Fmt.now());
                meta.put("note", "由 PASS 时补写；建基线时间未知");
                meta.put("rows", rows.length());
                meta.put("fp", Journal.fp());
                meta.put("opt", cur);
                write(metaF, meta.toString(2));
                System.out.println("已补写参数快照：" + metaF.getName());
            }
            return;
        }

        System.out.println("FAIL 判定已漂移");
        System.out.println("  期望 sha256=" + want);
        System.out.println("  实际 sha256=" + hash);
        System.out.println("  逐字段对比：" + actF.getPath() + " vs " + new File(dir, "expect.json").getPath());

        System.out.println("  样本段 sha256=" + hashD + "（基线 " + (expD.exists() ? "见 expect.data.sha256" : "无") + "）");

        // 先分清是哪一类原因：参数变了就不是"代码把判定改坏了"
        String why = "代码/判定逻辑变了";
        try {
            if (metaF.exists()){
                org.json.JSONObject meta = new org.json.JSONObject(
                        new String(Files.readAllBytes(metaF.toPath()), StandardCharsets.UTF_8));
                org.json.JSONObject old = meta.optJSONObject("opt");
                if (old != null){
                    java.util.List<String> dif = new java.util.ArrayList<>();
                    Iterator<String> ks = old.keys();
                    while (ks.hasNext()){
                        String k = ks.next();
                        double a = old.optDouble(k, 0), b = cur.optDouble(k, 0);
                        if (Math.abs(a - b) > 1e-9)
                            dif.add(k + " " + a + " → " + b);
                    }
                    if (!dif.isEmpty()){
                        why = "参数变了（" + String.join("，", dif) + "）";
                        System.out.println("  基线参数：" + old.toString());
                        System.out.println("  当前参数：" + cur.toString());
                    } else {
                        System.out.println("  参数与基线一致：" + cur.toString());
                    }
                }
            } else {
                System.out.println("  没有 expect.meta.json（老基线），无法区分参数变化与代码变化");
            }
        } catch (Throwable t){
            System.out.println("  读 meta 失败：" + t);
        }
        System.out.println("  最可能的原因：" + why);
        System.out.println("  确认是本次改动应有的结果时：tools/golden.sh --rebuild");
        System.exit(1);
    }

    /** 当前生效的六项判定阈值（缺省即用 Opt.D_*），用来跟基线对照 */
    static org.json.JSONObject paramsNow(Context c) {
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("opt_chg_min",   Store.dbl(c, Opt.K_CHG_MIN,  Opt.D_CHG_MIN));
        o.put("opt_chg_max",   Store.dbl(c, Opt.K_CHG_MAX,  Opt.D_CHG_MAX));
        o.put("opt_turn_min",  Store.dbl(c, Opt.K_TURN_MIN, Opt.D_TURN_MIN));
        o.put("opt_turn_max",  Store.dbl(c, Opt.K_TURN_MAX, Opt.D_TURN_MAX));
        o.put("opt_amt",       Store.dbl(c, Opt.K_AMT,      Opt.D_AMT));
        o.put("opt_bonus_min", Store.dbl(c, Opt.K_BONUS, Opt.D_BONUS));
        return o;
    }

    /** 骨架：除 six 与【期望】那一句以外的全部字段。这些是"判定结论"，变了就是真漂移。 */
    static String canonSkeleton(JSONObject v) {
        TreeMap<String, Object> m = new TreeMap<String, Object>();
        Iterator<String> it = v.keys();
        while (it.hasNext()) {
            String k = it.next();
            if ("six".equals(k)) continue;
            Object o = v.opt(k);
            if ("dtx".equals(k) && o instanceof String)
                o = ((String) o).replaceAll("【期望】[^\\n]*", "【期望】<样本段>");
            m.put(k, o);
        }
        return join(m);
    }

    /** 样本段：six 六档的样本数与净期望，加诊断正文里的【期望】那一句。 */
    static String canonData(JSONObject v) {
        TreeMap<String, Object> m = new TreeMap<String, Object>();
        Object six = v.opt("six");
        if (six != null) m.put("six", six);
        Object d = v.opt("dtx");
        if (d instanceof String) {
            java.util.regex.Matcher mt =
                    java.util.regex.Pattern.compile("【期望】([^\\n]*)").matcher((String) d);
            if (mt.find()) m.put("期望段", mt.group(1));
        }
        return join(m);
    }

    static String join(TreeMap<String, Object> m) {
        StringBuilder sb = new StringBuilder("{");
        for (Map.Entry<String, Object> e : m.entrySet())
            sb.append(e.getKey()).append('=').append(fmt(e.getValue())).append(';');
        return sb.append('}').toString();
    }

    /** 样本表指纹：bucket_alpha 两份的 md5 前 8 位（六档样本数就是从这两份来的）。 */
    static String sampleFp(File assets) {
        StringBuilder acc = new StringBuilder();
        for (String n : new String[]{"bucket_alpha.json", "bucket_alpha_strict.json"}) {
            File f = new File(assets, n);
            acc.append(n).append('=');
            if (!f.exists()) { acc.append("missing;"); continue; }
            try {
                MessageDigest md = MessageDigest.getInstance("MD5");
                byte[] d = md.digest(Files.readAllBytes(f.toPath()));
                for (int i = 0; i < 4; i++) acc.append(String.format("%02x", d[i]));
            } catch (Throwable t) { acc.append("err"); }
            acc.append(';');
        }
        return acc.toString();
    }

    static String metaSampleFp(File metaF) {
        try {
            if (!metaF.exists()) return "无 meta";
            org.json.JSONObject meta = new org.json.JSONObject(
                    new String(Files.readAllBytes(metaF.toPath()), StandardCharsets.UTF_8));
            return meta.optString("sample_fp", "旧基线未记录");
        } catch (Throwable t) { return "读不到"; }
    }

    /** 键排序 + 数字定长，保证同一份数据永远同一个哈希 */
    static String canonOf(JSONObject o) {
        TreeMap<String, Object> m = new TreeMap<String, Object>();
        Iterator<String> it = o.keys();
        while (it.hasNext()) {
            String k = it.next();
            m.put(k, o.opt(k));
        }
        return join(m);
    }

    static String fmt(Object v) {
        if (v == null) return "null";
        if (v instanceof Number) return String.format(Locale.ROOT, "%.4f", ((Number) v).doubleValue());
        if (v instanceof JSONObject) return canonOf((JSONObject) v);
        if (v instanceof JSONArray) {
            JSONArray a = (JSONArray) v;
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < a.length(); i++) sb.append(fmt(a.opt(i))).append(',');
            return sb.append(']').toString();
        }
        return String.valueOf(v);
    }

    static String sha256(String s) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    static void write(File f, String s) throws Exception {
        Writer w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8);
        try { w.write(s); } finally { w.close(); }
    }

    static void deleteRec(File f) {
        if (f == null || !f.exists()) return;
        File[] cs = f.listFiles();
        if (cs != null) for (File c : cs) deleteRec(c);
        f.delete();
    }
}
