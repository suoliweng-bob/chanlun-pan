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

        StringBuilder canon = new StringBuilder();
        JSONArray out = new JSONArray();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject r = rows.optJSONObject(i);
            if (r == null) continue;
            JSONObject v = Runner.verdictOf(r);
            out.put(v);
            canon.append(canonOf(v)).append('\n');
        }
        String hash = sha256(canon.toString());

        File actF = new File(dir, "actual.json");
        write(actF, out.toString(2));

        File exp = new File(dir, "expect.sha256");
        System.out.println("rows=" + rows.length() + "  sha256=" + hash);

        if (!exp.exists()) {
            write(exp, hash + "\n");
            write(new File(dir, "expect.json"), out.toString(2));
            System.out.println("基线已建立：" + exp.getPath());
            return;
        }

        String want = new String(Files.readAllBytes(exp.toPath()), StandardCharsets.UTF_8).trim();
        if (want.equals(hash)) {
            System.out.println("PASS 判定未漂移");
        } else {
            System.out.println("FAIL 判定已漂移");
            System.out.println("  期望 sha256=" + want);
            System.out.println("  实际 sha256=" + hash);
            System.out.println("  逐字段对比：" + actF.getPath() + " vs " + new File(dir, "expect.json").getPath());
            System.exit(1);
        }
    }

    /** 键排序 + 数字定长，保证同一份数据永远同一个哈希 */
    static String canonOf(JSONObject o) {
        TreeMap<String, Object> m = new TreeMap<String, Object>();
        Iterator<String> it = o.keys();
        while (it.hasNext()) {
            String k = it.next();
            m.put(k, o.opt(k));
        }
        StringBuilder sb = new StringBuilder("{");
        for (Map.Entry<String, Object> e : m.entrySet()) {
            sb.append(e.getKey()).append('=').append(fmt(e.getValue())).append(';');
        }
        return sb.append('}').toString();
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
