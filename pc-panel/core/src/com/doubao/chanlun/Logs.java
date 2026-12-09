package com.doubao.chanlun;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 4.12.2 运行日志中心。
 *
 * 以前 runner 每一行都 `System.out.println("  | " + ln)` 直接甩到 Windows 控制台：
 * 中文全是乱码、一轮二十多行刷屏、关掉窗口什么都不剩，出问题回头查不到证据。
 *
 * 现在两个去处：
 *   1) 内存环形缓冲（固定 CAP 行）——给界面读，0 延迟，刷新页面不丢；
 *   2) data/logs/serve-YYYYMMDD.log（UTF-8，按天分文件）——给事后查，比如
 *      "那天 16:30 那班到底发生了什么"。
 *
 * 控制台只留每轮一行汇总和 WARN/ERR —— 黑框还在，但不再当唯一的出口。
 *
 * 日志只描述"取数这一轮干了什么、花多久、哪条失败"，不含任何账号凭证；
 * 也只在 127.0.0.1（或开了内网后的内网地址）可读，与既有的只本机口径一致。
 */
public final class Logs {

    /** 环形缓冲容量：一轮约 10~14 行，够回看四十多轮。 */
    private static final int CAP = 600;
    private static final long MAX_FILE = 5L * 1024 * 1024;   // 单个日志文件 5MB 截断
    private static final int KEEP_DAYS = 7;
    private static final int RCAP = 20;                       // 最近 20 轮耗时留档（界面显示 12 条）

    private static final ArrayDeque<JSONObject> RING = new ArrayDeque<>(CAP);
    private static final Object LK = new Object();
    private static final ArrayDeque<JSONObject> ROUNDS = new ArrayDeque<>(RCAP);
    private static int SEQ = 0;
    private static File LOGDIR = null;
    private static String FILE_DAY = "";
    private static final SimpleDateFormat T = new SimpleDateFormat("HH:mm:ss");
    private static final SimpleDateFormat D = new SimpleDateFormat("yyyyMMdd");

    private Logs() {}

    public static void setDir(File dataDir) {
        if (dataDir == null) return;
        LOGDIR = new File(dataDir, "logs");
        try { Files.createDirectories(LOGDIR.toPath()); } catch (Throwable ignore) { }
        sweep();
    }

    /** 只保留最近 KEEP_DAYS 天的 serve-*.log。 */
    private static void sweep() {
        if (LOGDIR == null) return;
        try {
            long keep = System.currentTimeMillis() - KEEP_DAYS * 86400000L;
            File[] fs = LOGDIR.listFiles();
            if (fs == null) return;
            for (File f : fs) {
                String n = f.getName();
                if (!n.startsWith("serve-") || !n.endsWith(".log")) continue;
                if (f.lastModified() < keep) { //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        } catch (Throwable ignore) { }
    }

    public static void info(String msg) { add("INFO", msg); }
    public static void warn(String msg) { add("WARN", msg); }
    public static void err(String msg) { add("ERR", msg); }

    public static void add(String lvl, String msg) {
        if (msg == null) return;
        long now = System.currentTimeMillis();
        JSONObject o = new JSONObject();
        synchronized (LK) {
            o.put("i", ++SEQ);
            o.put("t", T.format(new Date(now)));
            o.put("ts", now);
            o.put("lvl", lvl == null ? "INFO" : lvl);
            o.put("msg", msg.length() > 900 ? msg.substring(0, 900) + "…" : msg);
            RING.addLast(o);
            while (RING.size() > CAP) RING.removeFirst();
        }
        write(o);
    }

    private static void write(JSONObject o) {
        if (LOGDIR == null) return;
        try {
            String day = D.format(new Date());
            Path p = new File(LOGDIR, "serve-" + day + ".log").toPath();
            if (!day.equals(FILE_DAY)) { FILE_DAY = day; sweep(); }
            File f = p.toFile();
            if (f.exists() && f.length() > MAX_FILE) return;   // 当天写爆就停在这，别把盘写满
            String line = o.getString("t") + " " + o.getString("lvl") + " " + o.getString("msg") + "\n";
            Files.write(p, line.getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Throwable ignore) { }
    }

    /**
     * runner 的一行 stdout 归类入日志。
     * 分级只影响"控制台要不要上屏"和界面过滤，不改任何判定。
     */
    public static void feed(String ln) {
        if (ln == null || ln.isEmpty()) return;
        String lvl = "INFO";
        String msg = ln;
        if (ln.startsWith("STAGE ")) {
            String[] seg = ln.split(" ", 4);
            if (seg.length >= 4) msg = "阶段 " + seg[1] + "/" + seg[2] + " " + seg[3];
        } else if (ln.startsWith("ANNPREWARM")) {
            int ng = 0;
            String[] seg = ln.split(" ");
            for (String s : seg) if (s.startsWith("fail=")) {
                try { ng = Integer.parseInt(s.substring(5)); } catch (NumberFormatException ignore) { }
            }
            if (ng > 0) { lvl = "WARN"; msg = "公告预热：16 条里 " + ng + " 条没取到正文（" + ln + "）"; }
        } else if (ln.startsWith("PICK 失败") || ln.startsWith("PICK 解析失败") || ln.startsWith("PICK 无结果")) {
            lvl = "ERR";
        } else if (ln.startsWith("HOST ") && ln.contains("timeout")) {
            lvl = "WARN";
        }
        add(lvl, msg);
        // 控制台：默认只留汇总与异常，逐行细节都在界面里看
        if ("WARN".equals(lvl) || "ERR".equals(lvl)) System.out.println("  ! " + msg);
    }

    /** 一轮结束的汇总行：一行说清这一轮多大、多慢、有没有失败。 */
    public static void round(long ms, String okLine, String timing, int warnN) {
        StringBuilder sb = new StringBuilder();
        sb.append("第 ").append(roundNo()).append(" 轮 ").append(ms / 1000.0).append("s");
        if (okLine != null) {
            int i = okLine.indexOf("bytes=");
            if (i >= 0) sb.append(" · ").append(okLine.substring(i).replace("->", "→"));
        }
        if (timing != null) sb.append(" · ").append(timing.replace("TIMING ", "").trim());
        if (warnN > 0) sb.append(" · 告警 ").append(warnN).append(" 条");
        String s = sb.toString();
        JSONObject rec = new JSONObject();
        rec.put("n", roundNo());
        rec.put("t", T.format(new Date()));
        rec.put("ts", System.currentTimeMillis());
        rec.put("ms", ms);
        rec.put("warn", warnN);
        rec.put("i0", ROUND_START);              // 本轮第一行的序号，界面点柱子就跳这里
        rec.put("rows", kv(timing, "rows="));
        rec.put("refresh", kv(timing, "refresh="));
        rec.put("bytes", kv(okLine, "bytes="));
        rec.put("cand", kv(timing, "cand="));
        synchronized (LK) {
            ROUNDS.addLast(rec);
            while (ROUNDS.size() > RCAP) ROUNDS.removeFirst();
        }
        add("INFO", s);
        System.out.println("[轮次] " + s);
    }

    /** 从 "a=1 b=2" 里取整数，取不到给 -1。 */
    private static int kv(String line, String key) {
        if (line == null) return -1;
        int i = line.indexOf(key);
        if (i < 0) return -1;
        int j = i + key.length();
        StringBuilder sb = new StringBuilder();
        while (j < line.length() && Character.isDigit(line.charAt(j))) { sb.append(line.charAt(j)); j++; }
        if (sb.length() == 0) return -1;
        try { return Integer.parseInt(sb.toString()); } catch (NumberFormatException e) { return -1; }
    }

    private static int roundNo() {
        synchronized (LK) { return ROUND_SEQ; }
    }

    private static int ROUND_SEQ = 0;

    /** /api/log 的输出：{ok, cap, seq, warn, err, rows:[...]} */
    public static String json(int tail, String lvl) {
        JSONObject out = new JSONObject();
        List<JSONObject> snap = new ArrayList<>();
        synchronized (LK) {
            java.util.Iterator<JSONObject> it = RING.iterator();
            while (it.hasNext()) snap.add(it.next());
        }
        int warn = 0, err = 0;
        for (JSONObject o : snap) {
            String l = o.optString("lvl", "");
            if ("WARN".equals(l)) warn++;
            else if ("ERR".equals(l)) err++;
        }
        int from = 0;
        if (lvl != null && !lvl.isEmpty() && !"all".equalsIgnoreCase(lvl)) {
            // 过滤后再截尾，保证"只看告警"也能拿到最近 tail 条
            List<JSONObject> keep = new ArrayList<>();
            for (JSONObject o : snap) {
                String l = o.optString("lvl", "");
                if ("warn".equalsIgnoreCase(lvl)) { if ("WARN".equals(l) || "ERR".equals(l)) keep.add(o); }
                else if ("err".equalsIgnoreCase(lvl)) { if ("ERR".equals(l)) keep.add(o); }
                else if ("info".equalsIgnoreCase(lvl)) { if ("INFO".equals(l)) keep.add(o); }
            }
            snap = keep;
        }
        if (tail <= 0) tail = 200;
        from = Math.max(0, snap.size() - tail);
        JSONArray arr = new JSONArray();
        for (int i = from; i < snap.size(); i++) arr.put(snap.get(i));
        out.put("ok", true);
        out.put("cap", CAP);
        out.put("seq", SEQ);
        out.put("warn", warn);
        out.put("err", err);
        out.put("total", snap.size());
        out.put("rows", arr);
        File dir = LOGDIR;
        out.put("dir", dir == null ? "" : dir.getAbsolutePath());
        JSONArray rr = new JSONArray();
        List<JSONObject> rsnap = new ArrayList<>();
        synchronized (LK) { java.util.Iterator<JSONObject> it = ROUNDS.iterator(); while (it.hasNext()) rsnap.add(it.next()); }
        for (JSONObject o : rsnap) rr.put(o);
        out.put("rounds", rr);
        return out.toString();
    }

    /**
     * 最近 days 天的日志文本（按天分节）。界面点"导出"就下这个，不用去翻文件夹。
     */
    public static String export(int days) {
        if (LOGDIR == null) return "";
        if (days < 1) days = 1;
        if (days > KEEP_DAYS) days = KEEP_DAYS;
        StringBuilder sb = new StringBuilder();
        sb.append("# 缠论盯盘 运行日志 · 最近 ").append(days).append(" 天\n");
        sb.append("# 导出时间 ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date())).append("\n");
        sb.append("# 每天一个文件，data/logs/serve-YYYYMMDD.log，UTF-8\n\n");
        java.util.Calendar c = java.util.Calendar.getInstance();
        List<String> days2 = new ArrayList<>();
        for (int i = 0; i < days; i++) {
            days2.add(new SimpleDateFormat("yyyyMMdd").format(c.getTime()));
            c.add(java.util.Calendar.DAY_OF_MONTH, -1);
        }
        int got = 0;
        for (String d : days2) {
            File f = new File(LOGDIR, "serve-" + d + ".log");
            if (!f.isFile()) continue;
            got++;
            sb.append("== ").append(d).append(" ==\n");
            try {
                sb.append(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            } catch (Throwable ignore) { sb.append("(读取失败)\n"); }
            sb.append("\n");
        }
        if (got == 0) sb.append("(最近 ").append(days).append(" 天没有落盘文件)\n");
        return sb.toString();
    }

    /** 一轮开始时调用：轮次号推进一格，并记下本轮首行序号（点柱子跳转要用）。 */
    public static void nextRound() {
        synchronized (LK) {
            ROUND_SEQ++;
            ROUND_START = SEQ + 1;
        }
    }

    private static int ROUND_START = 0;
}
