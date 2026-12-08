package com.doubao.chanlun;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 4.5.24：盘后自动编排（P0-B 的另一半）。
 *
 * 和 PtrPull 是两个方向，必须一起才有意义：
 *   - 本机算得出的（行情 / 结构 / 资金 / 龙虎榜 / 板块快照）→ 收盘后自己跑一遍定版；
 *   - 本机算不出的（热度 / 5 日榜 / 席位 / 名单 / 闸门）→ 从产线拉（PtrPull）。
 *
 * 为什么不是"每 30 分钟跑一轮就行了"：worker 盘后是 1800 秒一轮，跑不跑取决于进程恰好
 * 醒着，中途重启/休眠就断；而且失败没有任何记录，第二天看页面只会觉得"数据没变"。
 * 这里把它变成**有日期、有顺序、有结果的一条记录**：跑过就落 data/journal/eod-<日期>.json，
 * 文件在 = 今天跑过了，不会重复跑；失败可查哪一步挂的，也能手动补。
 */
public class Eod {

    /** 盘后定版结束（A 股收盘 15:00，留 5 分钟等上游收盘价与资金定格） */
    static final String AFTER = "1505";
    /** 盘前窗口：把产线昨晚出的表拉进来，开盘前就新 */
    static final String PRE_FROM = "0820", PRE_TO = "0930";

    static volatile String EOD_DAY = "";
    static volatile String PRE_DAY = "";

    static File rec(File journal, String day) {
        return new File(journal, "eod-" + day + ".json");
    }

    public static boolean done(File journal, String day) {
        File f = rec(journal, day);
        if (!f.isFile()) return false;
        try {
            JSONObject o = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            return o.optBoolean("ok", false);
        } catch (Throwable t) { return false; }
    }

    public static String read(File journal, String day) {
        File f = rec(journal, day);
        if (!f.isFile()) return "{}";
        try {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        } catch (Throwable t) { return "{}"; }
    }

    static void save(File journal, String day, JSONObject o) {
        try {
            if (!journal.exists()) journal.mkdirs();
            File tmp = new File(journal, "eod-" + day + ".json.tmp");
            Files.write(tmp.toPath(), o.toString().getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), rec(journal, day).toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Throwable ignore) { }
    }

    /**
     * 每分钟看一次表。命中窗口就整条跑完并记账，返回 true 表示"这一拍已经做过事"，
     * worker 据此跳过本轮的常规扫描（不然同一个窗口会连跑两次全量）。
     */
    public static boolean tick(File data, File assets, File journal, String day, String hm,
                               boolean busDay) {
        if (!busDay) return false;
        // 盘前：只拉产线表，不重算（此时行情还没开，重算没意义）
        if (hm.compareTo(PRE_FROM) >= 0 && hm.compareTo(PRE_TO) < 0) {
            if (day.equals(PRE_DAY)) return false;
            PRE_DAY = day;
            if (!Serve.RUNLOCK.tryAcquire()) return false;
            try {
                String msg = PtrPull.run(data, assets, journal);
                System.out.println("  盘前拉表: " + msg);
            } finally { Serve.RUNLOCK.release(); }
            return true;
        }
        if (hm.compareTo(AFTER) < 0) return false;
        if (day.equals(EOD_DAY)) return false;
        if (done(journal, day)) { EOD_DAY = day; return false; }
        if (!Serve.RUNLOCK.tryAcquire()) return false;   // 有人正在跑，下一拍再来
        try {
            EOD_DAY = day;
            return run(data, assets, journal, day, false);
        } finally { Serve.RUNLOCK.release(); }
    }

    /** 手动补跑（接口 ?run=1 用）：不看时间窗口、不看今天跑没跑过，跑完覆盖当天记录 */
    public static String force(File data, File assets, File journal, String day) {
        if (!Serve.RUNLOCK.tryAcquire()) return "busy";
        try {
            run(data, assets, journal, day, true);
            return read(journal, day);
        } finally { Serve.RUNLOCK.release(); }
    }

    /** 调用方必须已经持有 Serve.RUNLOCK（tick/force 内部都先拿这把锁） */
    static boolean run(File data, File assets, File journal, String day, boolean forced) {
        long t0 = System.currentTimeMillis();
        JSONObject o = new JSONObject();
        JSONArray steps = new JSONArray();
        o.put("date", day);
        o.put("at", System.currentTimeMillis());
        o.put("ver", "eod-1");
        o.put("forced", forced);
        boolean ok = true;

        // T0：先拉产线表。放在扫描之前，是为了让同一轮里"本机算的"和"产线给的"尽量同一天。
        JSONObject s0 = new JSONObject();
        long a0 = System.currentTimeMillis();
        String ptrMsg;
        try { ptrMsg = PtrPull.run(data, assets, journal); }
        catch (Throwable t) { ptrMsg = "异常：" + t.getClass().getSimpleName(); }
        s0.put("k", "ptr").put("st", ptrMsg.startsWith("指针表") ? "ok" : "skip")
                .put("msg", ptrMsg).put("ms", System.currentTimeMillis() - a0);
        steps.put(s0);

        // T1：全量跑一轮（行情/结构/资金/龙虎榜/板块快照都在这一轮里落盘）。失败重试一次。
        JSONObject s1 = new JSONObject();
        long a1 = System.currentTimeMillis();
        boolean scanOk = false;
        String why = "";
        for (int i = 0; i < 2 && !scanOk; i++) {
            try { scanOk = Serve.runOnce(); }
            catch (Throwable t) { why = t.getClass().getSimpleName(); }
            if (!scanOk && i == 0) {
                try { Thread.sleep(20000); } catch (InterruptedException e) { break; }
            }
        }
        s1.put("k", "scan").put("st", scanOk ? "ok" : "fail").put("msg", why)
                .put("ms", System.currentTimeMillis() - a1);
        steps.put(s1);
        if (!scanOk) ok = false;

        // T2：把这一天"最终长什么样"记一笔，第二天才好回答"昨天到底跑成了没有"
        try {
            JSONObject last = new JSONObject();
            String[] keys = new String[]{"flow", "lhb", "boardhist"};
            for (int i = 0; i < keys.length; i++) {
                File dir = new File(data, keys[i]);
                String newest = "";
                File[] fs = dir.listFiles();
                for (int k = 0; fs != null && k < fs.length; k++) {
                    String n = fs[k].getName();
                    if (n.endsWith(".json") && n.length() == 13 && n.compareTo(newest) > 0) newest = n;
                }
                last.put(keys[i], newest.isEmpty() ? "" : newest.substring(0, 8));
            }
            o.put("data", last);
        } catch (Throwable ignore) { }

        o.put("ok", ok);
        o.put("ms", System.currentTimeMillis() - t0);
        o.put("steps", steps);
        save(journal, day, o);
        System.out.println("  盘后编排 " + day + ": ok=" + ok + " ms=" + (System.currentTimeMillis() - t0));
        return true;
    }
}
