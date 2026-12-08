package com.doubao.chanlun;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * T-107：逐日主力净额归档。
 *
 * 为什么要在本机归档：东财的 fflow/daykline（逐日主力净额）在这台机器上经常连不上
 * （Unexpected end of file from server），同花顺那边也只有日线没有资金流历史。
 * 与其等一个随时会断的外部接口，不如每轮把「当日累计主力净额」按日留一份：
 * 一天一行，天然去重，跑满一周就有真实曲线，而且是本机可复算的口径。
 *
 * 口径：main 单位亿元（与行里的 main 同源，不重算）；mainr 是主力净占比 %；
 * amt 成交额亿元；chgp 当日涨幅 %。取不到的字段写 null，不补 0。
 * 只归档「没出错」的行；err 行跳过，免得把缺数据当成 0 净额。
 */
public class FlowArch {

    static final int KEEP = 90;   // 最多留 90 个交易日，再多也没人看，还会把文件拖大

    static File fileOf(File base, String code) {
        return new File(new File(base, "flow"), code + ".json");
    }

    /** 每轮调用：把 view.rows 里今天的数按日写进 flow/<code>.json（同一天覆盖，不追加） */
    public static synchronized void archive(File base, JSONObject view) {
        JSONArray rows = view == null ? null : view.optJSONArray("rows");
        if (rows == null) return;
        String day = view.optString("date", "").replace("-", "");
        if (day.length() != 8) return;
        File dir = new File(base, "flow");
        if (!dir.isDirectory() && !dir.mkdirs()) return;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject r = rows.optJSONObject(i);
            if (r == null || r.has("err")) continue;
            String code = r.optString("code", "");
            if (code.length() != 6) continue;
            JSONObject day1 = new JSONObject();
            day1.put("d", day);
            putNum(day1, "main", r, "main");
            putNum(day1, "mainr", r, "mainr");
            putNum(day1, "amt", r, "amt");
            putNum(day1, "chgp", r, "chgp");
            try {
                merge(fileOf(base, code), day1);
            } catch (Throwable ignore) { }
        }
    }

    static void putNum(JSONObject o, String k, JSONObject r, String src) {
        if (!r.has(src) || r.isNull(src)) { o.put(k, JSONObject.NULL); return; }
        o.put(k, r.optDouble(src));
    }

    /** 同一天只留最新一份：先按 d 去重再追加，最多 KEEP 条（老的在前面，便于直接取尾部） */
    static void merge(File f, JSONObject day1) throws IOException {
        JSONArray days = new JSONArray();
        if (f.isFile()) {
            try {
                JSONObject old = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
                JSONArray od = old.optJSONArray("days");
                if (od != null) days = od;
            } catch (Throwable ignore) { }
        }
        String d = day1.optString("d");
        JSONArray out = new JSONArray();
        boolean replaced = false;
        for (int i = 0; i < days.length(); i++) {
            JSONObject x = days.optJSONObject(i);
            if (x == null) continue;
            if (d.equals(x.optString("d"))) { out.put(day1); replaced = true; }
            else out.put(x);
        }
        if (!replaced) {
            // 保持按日期升序：新的日期一律追加在最后（跨日才会走到这里）
            out.put(day1);
        }
        while (out.length() > KEEP) out.remove(0);
        JSONObject o = new JSONObject();
        o.put("code", f.getName().replace(".json", ""));
        o.put("days", out);
        Files.write(f.toPath(), o.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** 读最近 n 个交易日（含今天），返回 {code, days:[...], n, from} */
    public static JSONObject read(File base, String code, int n) {
        JSONObject o = new JSONObject();
        o.put("code", code);
        JSONArray all = new JSONArray();
        File f = fileOf(base, code);
        if (f.isFile()) {
            try {
                JSONObject j = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
                JSONArray d = j.optJSONArray("days");
                if (d != null) all = d;
            } catch (Throwable ignore) { }
        }
        JSONArray tail = new JSONArray();
        int from = Math.max(0, all.length() - Math.max(1, n));
        for (int i = from; i < all.length(); i++) tail.put(all.getJSONObject(i));
        o.put("days", tail);
        o.put("n", tail.length());
        o.put("total", all.length());
        o.put("from", tail.length() > 0 ? tail.getJSONObject(0).optString("d") : "");
        return o;
    }
}
