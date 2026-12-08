package com.doubao.chanlun;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;

/**
 * 4.5.24：产线表自动追平（P0-B）。
 *
 * 背景：本机能自己扫的（行情/结构/资金/龙虎榜/板块快照）由 Runner 每轮重算，本来就会新；
 * 但热度表 boardhot、5 日榜 lhb5、席位 seats、名单 pick、闸门 regime 这些**只有产线算得出**，
 * 过去唯一进机通道是"重新打包 + 部署"，产线当天出了新表也拿不到。
 *
 * 这里补一条拉取通道：配一个指针地址（一份 latest.json），每轮比对**内容指纹**，
 * 比本地新就下载覆盖 assets/。设计上刻意不做三件事：
 *   ① 不猜地址：没配指针就什么都不做，只在界面上说"未配置"，不假装在追平；
 *   ② 不按文件名/时间判断新旧：assets 的 mtime 会被打包和 robocopy 刷成同一时刻，
 *      唯一可信的是 md5（指针给了 md5 用它，没给就下回来比内容）；
 *   ③ 不写坏可以用的表：先落 .tmp、校验能解析成 JSON、再原子替换，失败保留原文件。
 *
 * 表更新后不需要在本进程里刷缓存：读这些表的都是 Runner 子 JVM（每轮新起进程），
 * 下一轮自然读到新文件；Serve 自己那几处（asof/health）本来就是每轮读文件的。
 */
public class PtrPull {

    /** 一句话回执，给 /api/shell 和设置页 */
    public static volatile String LAST = "";
    /** 上次成功拉到表的日期 yyyyMMdd */
    public static volatile String DAY = "";
    /** 最近一次明细 JSON（给 /api/ptr 展开看） */
    public static volatile String DETAIL = "{}";
    /** 上次尝试的时刻（epoch ms） */
    public static volatile long AT = 0L;
    /** 连续失败次数：≥3 就在顶栏标黄，别让它静默 */
    public static volatile int FAILN = 0;

    static final java.util.concurrent.atomic.AtomicBoolean RUNNING =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /** 元文件不进 assets 覆盖名单：映射表本身、说明文件、以及打包用的清单 */
    static boolean isMeta(String fn) {
        String n = fn == null ? "" : fn.toLowerCase();
        return n.isEmpty() || n.equals("cdn_map.json") || n.equals("ptr.txt")
                || n.startsWith("tbl_digest") || n.endsWith(".md5");
    }

    static String md5Of(File f) {
        if (f == null || !f.isFile()) return "";
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] b = Files.readAllBytes(f.toPath());
            byte[] d = md.digest(b);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < d.length; i++) sb.append(String.format("%02x", d[i]));
            return sb.toString();
        } catch (Throwable t) { return ""; }
    }

    /** 指针地址：data/ptr_url.txt 第一行优先，其次 assets/ptr.txt（都能改，不必重打包） */
    public static String urlOf(File data, File assets) {
        String[] cand = new String[]{
                new File(data, "ptr_url.txt").getAbsolutePath(),
                new File(assets, "ptr.txt").getAbsolutePath()};
        for (int i = 0; i < cand.length; i++) {
            try {
                File f = new File(cand[i]);
                if (!f.isFile()) continue;
                String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
                for (String ln : s.split("\n")) {
                    String t = ln.trim();
                    if (t.startsWith("http")) return t;
                }
            } catch (Throwable ignore) { }
        }
        return "";
    }

    /**
     * 跑一轮。成功/失败都写回执，但**失败不抛**——盘后编排还要继续跑下一环。
     * 返回一句话给日志/界面。
     */
    public static synchronized String run(File data, File assets, File journal) {
        if (!RUNNING.compareAndSet(false, true)) return "already-running";
        String url = urlOf(data, assets);
        AT = System.currentTimeMillis();
        try {
            if (url.isEmpty()) {
                LAST = "未配置指针（产线表只能随包更新）";
                return LAST;
            }
            String txt;
            try {
                txt = Data.http(url, null, "UTF-8", 6000, 9000);
            } catch (Throwable t) {
                FAILN++;
                LAST = "指针拉取失败（第 " + FAILN + " 次）";
                writeDetail(data, url, null, LAST, 0, 0, 0);
                return LAST;
            }
            if (txt == null || txt.trim().length() < 10) {
                FAILN++;
                LAST = "指针内容为空";
                return LAST;
            }
            JSONObject j = new JSONObject(txt.trim());
            JSONObject tb = j.optJSONObject("tables");
            if (tb == null) tb = j;
            int upd = 0, skip = 0, fail = 0, miss = 0;
            JSONArray det = new JSONArray();
            java.util.Iterator<String> it = tb.keys();
            while (it.hasNext()) {
                String fn = it.next();
                if (isMeta(fn)) continue;
                JSONObject v = tb.optJSONObject(fn);
                String u = (v == null) ? tb.optString(fn, "") : v.optString("url", "");
                if (u == null || !u.trim().startsWith("http")) { miss++; continue; }
                String want = (v == null) ? "" : v.optString("md5", "").trim();
                File dst = new File(assets, new File(fn).getName());
                String have = md5Of(dst);
                JSONObject one = new JSONObject();
                one.put("n", fn);
                if (!want.isEmpty() && want.equalsIgnoreCase(have)) {
                    skip++;
                    one.put("st", "same");
                    det.put(one);
                    continue;
                }
                String body;
                try {
                    body = Data.http(u.trim(), null, "UTF-8", 6000, 9000);
                } catch (Throwable t) {
                    fail++;
                    one.put("st", "fail").put("why", "http");
                    det.put(one);
                    continue;
                }
                if (body == null || body.trim().length() < 10) {
                    fail++;
                    one.put("st", "fail").put("why", "empty");
                    det.put(one);
                    continue;
                }
                String bd = body.trim();
                if (fn.toLowerCase().endsWith(".json")) {
                    // 解析不了就别写：宁可用旧表，也别让页面读到半份 JSON
                    try { new JSONObject(bd); } catch (Throwable t) {
                        fail++;
                        one.put("st", "fail").put("why", "badjson");
                        det.put(one);
                        continue;
                    }
                }
                File tmp = new File(dst.getAbsolutePath() + ".tmp");
                try {
                    FileOutputStream fo = new FileOutputStream(tmp);
                    try {
                        fo.write(bd.getBytes(StandardCharsets.UTF_8));
                        fo.flush();
                        fo.getFD().sync();
                    } finally { fo.close(); }
                    Files.move(tmp.toPath(), dst.toPath(),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    upd++;
                    one.put("st", "upd").put("bytes", bd.length());
                    det.put(one);
                } catch (Throwable t) {
                    fail++;
                    try { tmp.delete(); } catch (Throwable ignore) { }
                    one.put("st", "fail").put("why", "write");
                    det.put(one);
                }
            }
            if (fail == 0) FAILN = 0;
            else FAILN++;
            DAY = new java.text.SimpleDateFormat("yyyyMMdd").format(new java.util.Date());
            LAST = "指针表：更新 " + upd + " 张、同版 " + skip + " 张"
                    + (fail > 0 ? "、失败 " + fail + " 张" : "")
                    + (miss > 0 ? "、无地址 " + miss + " 张" : "");
            DETAIL = new JSONObject().put("at", AT).put("url", url)
                    .put("upd", upd).put("same", skip).put("fail", fail)
                    .put("items", det).toString();
            writeDetail(data, url, det, LAST, upd, skip, fail);
            return LAST;
        } catch (Throwable t) {
            FAILN++;
            LAST = "指针处理异常：" + t.getClass().getSimpleName();
            return LAST;
        } finally {
            RUNNING.set(false);
        }
    }

    /** 落一份明细：data/ptr/last.json（覆盖）+ data/journal/ptr-<日期>.json（按天追加） */
    static void writeDetail(File data, String url, JSONArray items, String msg,
                            int upd, int skip, int fail) {
        try {
            JSONObject o = new JSONObject();
            o.put("at", AT);
            o.put("url", url == null ? "" : url);
            o.put("msg", msg == null ? "" : msg);
            o.put("upd", upd);
            o.put("same", skip);
            o.put("fail", fail);
            if (items != null) o.put("items", items);
            File dir = new File(data, "ptr");
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, "last.json");
            Files.write(f.toPath(), o.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignore) { }
    }
}
