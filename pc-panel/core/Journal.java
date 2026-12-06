package com.doubao.chanlun;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * journal.jsonl —— 唯一事实来源（规范见 docs/开发/开发实现规范.md 第一部分）。
 *
 * 一行 = 一轮计算的完整结果，写完不可变。view.json 是它的物化视图，可删可重建。
 *
 * 四条硬约束，缺一条这个文件就不配叫「事实来源」：
 *   1. 失败不写    —— 调用方只在整轮成功后调 append，半成品绝不落盘
 *   2. 同 cycle 幂等 —— 重启后读末行拿 cycle，不会出现两行同号
 *   3. fsync       —— 断电不丢，宁可慢 1ms
 *   4. 5MB 滚动    —— 单文件超限按小时切，永不删
 */
public class Journal {

    static final long MAX_BYTES = 5L * 1024 * 1024;

    /** 参数版本：参数表还没收口，先用日期标记；接上正式参数表后由参数表提供 */
    public static final String PARAM_VER = "PV-20261206";

    /** journal 里每票只留判定相关字段，其余交给 view（见规范「为什么不存全量」） */
    static final String[] ROW_KEYS = {
            "code", "name", "price", "chgp", "tier", "score", "buy", "bonus",
            "zg", "zd", "stop", "target", "t1w", "dpos"
    };

    // ================= 文件组织 =================

    public static File dirOf(File base) {
        File d = new File(base, "journal");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** 当天的写入目标：主文件没超 5MB 就写主文件，超了按小时滚动 */
    static File target(File base, String ymd) {
        File d = dirOf(base);
        File main = new File(d, ymd + ".jsonl");
        if (!main.exists() || main.length() < MAX_BYTES) return main;
        String hh = new java.text.SimpleDateFormat("HH").format(new java.util.Date());
        return new File(d, ymd + "-" + hh + ".jsonl");
    }

    /** 当天最后一行（用于取 cycle）；没有返回 null */
    public static String lastLine(File base, String ymd) {
        File f = target(base, ymd);
        if (!f.exists() || f.length() == 0) return null;
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            long pos = r.length() - 1;
            // 跳过末尾换行
            while (pos >= 0) {
                r.seek(pos);
                if (r.readByte() != '\n') break;
                pos--;
            }
            long end = pos;
            while (pos >= 0) {
                r.seek(pos);
                if (r.readByte() == '\n') break;
                pos--;
            }
            long start = pos + 1;
            int n = (int) (end - start + 1);
            if (n <= 0) return null;
            byte[] b = new byte[n];
            r.seek(start);
            r.readFully(b);
            return new String(b, StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 最新的一个交易日分区（YYYYMMDD），没有返回 null。
     *
     * 为什么要扫而不是取"今天"：文件按**交易日**命名，周六开机时最新的是周五那个文件。
     * 按今天找会找不到——而"找不到"在这里等于"没有事实源"，页面直接空白。
     */
    public static String latestYmd(File base) {
        File d = dirOf(base);
        File[] fs = d.listFiles();
        String best = null;
        if (fs != null) {
            for (File f : fs) {
                String n = f.getName();
                if (n.length() < 12 || !n.endsWith(".jsonl")) continue;
                String y = n.substring(0, 8);
                if (!y.matches("\\d{8}")) continue;   // 跳过 .lock 之类
                if (best == null || y.compareTo(best) > 0) best = y;
            }
        }
        return best;
    }

    /** 当天最后一条的 cycle；没有文件或解析失败返回 0 */
    public static int lastCycle(File base, String ymd) {
        String s = lastLine(base, ymd);
        if (s == null) return 0;
        try {
            return new JSONObject(s).optInt("cycle", 0);
        } catch (Throwable t) {
            return 0;
        }
    }

    // ================= 写入 =================

    /**
     * 追加一条记录。
     *
     * 跨进程安全：Serve 的定时轮和页面上手动刷新可能同时调 Runner，
     * 「读末行拿 cycle」和「写入」必须是原子的，否则两个进程都会算出 N+1，写两行同号。
     * 这里用文件锁把整段包起来，锁内重新分配 cycle——后来的那个拿到 N+2，不丢轮也不重号。
     *
     * @return true = 已写入；false = 幂等跳过
     */
    public static synchronized boolean append(File base, JSONObject rec) throws Exception {
        String ymd = rec.optString("date", "");
        if (ymd.isEmpty()) throw new IllegalArgumentException("journal 记录缺 date");
        if (rec.optInt("cycle", 0) <= 0) throw new IllegalArgumentException("journal 记录缺 cycle");

        File d = dirOf(base);
        File lockF = new File(d, ".lock");
        try (RandomAccessFile raf = new RandomAccessFile(lockF, "rw");
             java.nio.channels.FileChannel ch = raf.getChannel();
             java.nio.channels.FileLock lk = ch.lock()) {

            int cyc = Math.max(lastCycle(base, ymd) + 1, rec.optInt("cycle", 1));
            rec.put("cycle", cyc);

            File f = target(base, ymd);
            byte[] line = (rec.toString() + "\n").getBytes(StandardCharsets.UTF_8);
            try (FileOutputStream o = new FileOutputStream(f, true)) {
                o.write(line);
                o.flush();
                o.getFD().sync();      // 断电不丢
            }
            return true;
        }
    }

    // ================= 记录构造 =================

    /**
     * 从一轮的 panel.json + pick 构造 journal 记录。
     *
     * 注意：这里调 Runner.verdictOf 取判定字段，与界面用的是同一份实现——
     * journal 和页面永远说同一句话，不会出现「日志说 A、页面说 B」。
     */
    public static JSONObject record(String panelJson, long ms, int cycle, String ymd,
                                    JSONObject pick, JSONObject cp) throws Exception {
        JSONObject panel = new JSONObject(panelJson == null ? "{}" : panelJson);
        JSONObject rec = new JSONObject();

        long ts = System.currentTimeMillis() / 1000L;
        rec.put("ts", ts);
        // date 是**交易日**，不是写入日。
        // 周末/收盘后跑，行情还是上个交易日的；按写入日记的话，周六这一轮会被写进
        // 20261206.jsonl，下周一的记录又进 20261207，同一天的行情碎在两个文件里，
        // 事后按日复盘等于按"哪天开的机"复盘。ts 里已经有真实写入时刻，不冲突。
        String qtm = panel.optString("quote_time", "");
        if (qtm.length() >= 8) ymd = qtm.substring(0, 8);
        rec.put("date", ymd);
        rec.put("cycle", cycle);
        rec.put("fp", fp());
        rec.put("param_ver", PARAM_VER);

        // 环境：温度 + 环境分 + 仓位上限 + 状态
        // 环境分只认 PickLocal 算过的那一份（pick.env_sc）。本进程重算会因全局状态不同差几分，
        // 那就成了「日志说 -4、页面说 -3」，比不记还糟。拿不到才兜底自算，并在 source 里标明。
        JSONObject env = new JSONObject();
        env.put("temp", panel.optString("temp", ""));
        JSONObject pk = pick == null ? new JSONObject() : pick;
        if (pk.has("env_sc")) {
            env.put("score", pk.optInt("env_sc"));
            env.put("score_src", "pick");
        } else {
            int s;
            try {
                s = EnvScore.total();
            } catch (Throwable t) {
                s = 0;
            }
            env.put("score", s);
            env.put("score_src", "recalc");
        }
        env.put("pos_cap", pk.optInt("pos_cap", 0));
        env.put("state", pk.optString("state", ""));
        rec.put("env", env);

        // 市场宽度
        JSONObject mk = panel.optJSONObject("market");
        JSONObject market = new JSONObject();
        if (mk != null) {
            market.put("up", mk.optInt("up", 0));
            market.put("down", mk.optInt("down", 0));
            market.put("flat", mk.optInt("flat", 0));
            market.put("dt", mk.optInt("dt", 0));
            market.put("up_limit", mk.optInt("zt", 0));
        }
        rec.put("market", market);

        // 耗时：total 是取数+结构，board/money 是出图阶段，write 是落盘。
        // fetch 由 Data.T_NET 累计（唯一网络出口），struct = total - fetch - rows 阶段的取数空转。
        JSONObject cost = new JSONObject();
        cost.put("total", cp == null ? ms : cp.optLong("total", ms));
        // 并行取数后 fetch（跨线程累加）会大于 total，struct=ms-fetch 会变负数，
        // 旧的 fetch/struct 分解自相矛盾，改为「取数段墙钟 + 并行度」。
        cost.put("refresh", cp == null ? 0 : cp.optLong("refresh", 0));
        cost.put("par", cp == null ? 0 : cp.optLong("par", 0));
        cost.put("board", cp == null ? 0 : cp.optLong("board", 0));
        cost.put("money", cp == null ? 0 : cp.optLong("money", 0));
        cost.put("write", cp == null ? 0 : cp.optLong("write", 0));
        // 归不完的时间单列，别摊进任何一项——摊进去就再也看不出还漏了什么
        long tt = cost.optLong("total", 0);
        long sum = cost.optLong("refresh") + cost.optLong("board")
                 + cost.optLong("money") + cost.optLong("write");
        cost.put("other", Math.max(0, tt - sum));
        rec.put("cost", cost);

        // 每票只留判定字段
        JSONArray rows = new JSONArray();
        JSONArray src = panel.optJSONArray("rows");
        if (src != null) {
            for (int i = 0; i < src.length(); i++) {
                JSONObject r = src.optJSONObject(i);
                if (r == null || r.has("err")) continue;
                JSONObject v = Runner.verdictOf(r);
                JSONObject o = new JSONObject();
                for (String k : ROW_KEYS) {
                    if (v.has(k) && !v.isNull(k)) o.put(k, v.get(k));
                }
                // 数据来源：行情走腾讯批量，日线走同花顺
                JSONObject s = new JSONObject();
                s.put("k", "10jqka");
                s.put("q", "tencent");
                o.put("src", s);
                rows.put(o);
            }
        }
        rec.put("rows", rows);
        return rec;
    }

    /**
     * 参数指纹：判定相关常量变了，fp 就变。
     *
     * 目前覆盖 8 项（ATR 止损倍数、双边成本、扫描六阈值、加分门槛）。
     * **未收口**：背驰阈值、中枢延伸阈值等散在 Data 里的常量还没纳进来，
     * 接上正式参数表后要一起扩。所以 fp 现在能回答"这 8 项变了没"，不能回答"所有参数变了没"。
     */
    public static String fp() {
        StringBuilder sb = new StringBuilder();
        sb.append("atrStop=").append(Data.ATR_STOP_MUL);
        sb.append(";cost=").append(Data.COST_PCT);
        sb.append(";chgMin=").append(Opt.D_CHG_MIN);
        sb.append(";chgMax=").append(Opt.D_CHG_MAX);
        sb.append(";turnMin=").append(Opt.D_TURN_MIN);
        sb.append(";turnMax=").append(Opt.D_TURN_MAX);
        sb.append(";amt=").append(Opt.D_AMT);
        sb.append(";bonusMin=").append(Opt.D_BONUS);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 4; i++) hex.append(String.format("%02x", d[i]));
            return hex.toString();
        } catch (Throwable t) {
            return "00000000";
        }
    }
}
