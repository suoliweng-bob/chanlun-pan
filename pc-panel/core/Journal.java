package com.doubao.chanlun;

import android.content.Context;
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
    /** 参数表版本。改的是"哪些阈值算可调参数"（口径本身），不是数值——数值变由 fp 反映。
     *  20261206b：fp 从 8 项扩到 18 项（补背驰/中枢/活跃档），指纹算法换代，故升版；
     *  这之前的 journal 记录 fp 是旧算法，不能与新记录直接比字符串。 */
    public static final String PARAM_VER = "PV-20261206b";
    /** 指纹算法版本（进 fp 明文首项，也落进 journal）：它变了 = 比的不是同一套指纹，别拿旧 fp 当基线。
     *  落盘是为了让复盘页能分别对待：fpv 缺省/小于当前值的记录，是换代前的旧码，不能与现在的码直接比。 */
    public static final int FP_V = 2;

    /** journal 里每票只留判定相关字段，其余交给 view（见规范「为什么不存全量」） */
    static final String[] ROW_KEYS = {
            "code", "name", "price", "chgp", "tier", "score", "buy", "bonus",
            "zg", "zd", "stop", "target", "t1w", "dpos", "prev_lu", "height"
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
        return tailLine(target(base, ymd));
    }

    /** 读某个文件的最后一行；文件不存在、空、或读失败都返回 null */
    static String tailLine(File f) {
        if (f == null || !f.exists() || f.length() == 0) return null;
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
     * 最近一份 journal 的最后一条；没有返回 null。
     *
     * 要跨文件找，因为两件事同时成立：文件按交易日分区（周六开机时最新的是周五那个），
     * 单日超 5MB 还会按小时滚动（`20261204-14.jsonl`）。所以「今天」和「最新」不是一回事。
     */
    public static JSONObject lastRec(File base) {
        String ymd = latestYmd(base);
        if (ymd == null) return null;
        File d = dirOf(base);
        File[] fs = d.listFiles();
        File best = null;
        if (fs != null) {
            for (File f : fs) {
                String n = f.getName();
                if (!n.endsWith(".jsonl")) continue;
                if (!n.equals(ymd + ".jsonl") && !n.startsWith(ymd + "-")) continue;
                if (best == null || n.compareTo(best.getName()) > 0) best = f;
            }
        }
        String s = tailLine(best);
        if (s == null) return null;
        try {
            return new JSONObject(s);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 两条记录是不是「同一份数据」：指纹一样、大盘计数一样、池子里每票的价格一样。
     *
     * 只有一个用途：收盘后（以及凌晨、周末）反复跑轮时，别把同一份收盘数据一行行灌进事实源。
     * 只比这几项是有意的——它们动了就说明盘面真变了，该写；没动就说明这一轮什么都没发生。
     * 盘中的连轮即使数值相同也照写（调用方加了时段条件），保证「一分钟一轮」的语义不破。
     */
    public static boolean sameData(JSONObject prev, JSONObject cur) {
        if (prev == null || cur == null) return false;
        if (!prev.optString("fp").equals(cur.optString("fp"))) return false;
        JSONObject m0 = prev.optJSONObject("market"), m1 = cur.optJSONObject("market");
        if (m0 == null || m1 == null) return false;
        if (!m0.toString().equals(m1.toString())) return false;
        JSONArray a = prev.optJSONArray("rows"), b = cur.optJSONArray("rows");
        if (a == null || b == null || a.length() != b.length()) return false;
        for (int i = 0; i < b.length(); i++) {
            JSONObject x = a.optJSONObject(i), y = b.optJSONObject(i);
            if (x == null || y == null) return false;
            if (!x.optString("code").equals(y.optString("code"))) return false;
            double p0 = x.optDouble("price", Double.NaN), p1 = y.optDouble("price", Double.NaN);
            if (Double.isNaN(p0) != Double.isNaN(p1)) return false;
            if (!Double.isNaN(p0) && Math.abs(p0 - p1) > 1e-9) return false;
        }
        return true;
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
                                    JSONObject pick, JSONObject cp, Context ctx) throws Exception {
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
        rec.put("fpv", FP_V);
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
        // 板高映射：候选台账（pullback/shouyin/demon_pool）按 code 对齐，把昨连板高度 prev_lu、
        // 妖股池 height 兜底并入行；上游盯盘行本身不带这两个键。缺表/缺值留空，不补 0、不造行情。
        java.util.Map<String, JSONObject> lhMap = boardHighMap(ctx);
        JSONArray rows = new JSONArray();
        JSONArray src = panel.optJSONArray("rows");
        if (src != null) {
            for (int i = 0; i < src.length(); i++) {
                JSONObject r = src.optJSONObject(i);
                if (r == null || r.has("err")) continue;
                JSONObject v = Runner.verdictOf(r);
                JSONObject lm = lhMap.get(r.optString("code", ""));
                if (lm != null) {
                    if (lm.has("prev_lu") && !v.has("prev_lu")) v.put("prev_lu", lm.get("prev_lu"));
                    if (lm.has("height") && !v.has("height")) v.put("height", lm.get("height"));
                }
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
     * 候选台账 → code 板高映射。
     * 口径对齐妖股池/强榜：pullback/shouyin 取昨连板高度 prev_lu（1/2/3/≥4）；妖股池取 height 兜底。
     * 仅作客观位置事实陈列，不等于成妖、不是买点；取不到就返回空表，不落 0。
     */
    private static java.util.Map<String, JSONObject> boardHighMap(Context ctx) {
        java.util.Map<String, JSONObject> m = new java.util.HashMap<String, JSONObject>();
        if (ctx == null) return m;
        String[] files = {"pullback.json", "shouyin.json", "demon_pool.json"};
        for (String f : files) {
            boolean demon = f.startsWith("demon");
            try (java.io.InputStream is = ctx.getAssets().open(f)) {
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int k;
                while ((k = is.read(buf)) > 0) bo.write(buf, 0, k);
                JSONObject d = new JSONObject(new String(bo.toByteArray(), StandardCharsets.UTF_8));
                JSONArray rows = d.optJSONArray("rows") != null ? d.optJSONArray("rows") : d.optJSONArray("items");
                if (rows == null) continue;
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject x = rows.optJSONObject(i);
                    if (x == null) continue;
                    String code = x.optString("code", x.optString("c", ""));
                    if (code.isEmpty()) continue;
                    JSONObject ex = m.get(code);
                    if (ex == null) { ex = new JSONObject(); m.put(code, ex); }
                    if (demon) {
                        if (x.has("height") && !x.isNull("height")) ex.put("height", x.get("height"));
                    } else {
                        if (x.has("prev_lu") && !x.isNull("prev_lu")) ex.put("prev_lu", x.get("prev_lu"));
                    }
                }
            } catch (Throwable ignore) { }
        }
        return m;
    }

    /**
     * 参数指纹：判定相关常量变了，fp 就变。
     *
     * 覆盖 43 项，分七组：
     *   仓位与成本 —— ATR 止损倍数、双边成本
     *   扫描门槛   —— 涨跌幅上下限、换手上下限、成交额、加分门槛
     *   判定阈值   —— 背驰强/弱线、比面积的跨度下限、中枢基准段数、中枢最小宽度
     *   活跃与修正 —— 达线门槛（正常档/复牌档）、振幅修正上下限、修正封顶
     *   股性与量能 —— 股性收缩/封顶、量能倍数上下限与收缩、漂移归零系数
     *   结构与池子 —— 笔的幅度阈值与最少根数、候选六门槛与池子容量、五日位置最少根数
     *   名单配额   —— 扣分权重、每战法/总数配额、同行业上限、战法达线
     *
     * 为什么把后一组补进来：这两类阈值原来散在 Data 的判定函数里写死，
     * golden 只锁 3 只票的输出，改一个阈值如果恰好没让这 3 只翻档，就一点痕迹都不留。
     * 补进 fp 后，任何一次调阈值都会在 journal 的 fp 上留印——查"这轮判定为什么和上周不一样"时，
     * 先看 fp 有没有变，能一步排掉"口径被改了但没人说"。
     *
     * 仍然不收口的部分：各类历史统计表（HI_NET、MF、MKT18 等）是回测结论快照，
     * 不是可调阈值；它们变了属于"重跑过研究"，不在 fp 的职责里。
     */
    public static java.util.LinkedHashMap<String, String> fpParts() {
        java.util.LinkedHashMap<String, String> m = new java.util.LinkedHashMap<>();
        m.put("fpv", String.valueOf(FP_V));
        m.put("atrStop", String.valueOf(Data.ATR_STOP_MUL));
        m.put("costPct", String.valueOf(Data.COST_PCT));
        m.put("chgMin", String.valueOf(Opt.D_CHG_MIN));
        m.put("chgMax", String.valueOf(Opt.D_CHG_MAX));
        m.put("turnMin", String.valueOf(Opt.D_TURN_MIN));
        m.put("turnMax", String.valueOf(Opt.D_TURN_MAX));
        m.put("amt", String.valueOf(Opt.D_AMT));
        m.put("bonusMin", String.valueOf(Opt.D_BONUS));
        m.put("divStrong", String.valueOf(Data.DIV_STRONG));
        m.put("divWeak", String.valueOf(Data.DIV_WEAK));
        m.put("divSpan", String.valueOf(Data.DIV_MIN_SPAN));
        m.put("zsSeg", String.valueOf(Data.ZS_SEG));
        m.put("zsWidth", String.valueOf(Data.ZS_WIDTH_MIN));
        m.put("costBp", String.valueOf(Data.COST));
        m.put("charShrink", String.valueOf(Data.CHAR_SHRINK));
        m.put("charCap", String.valueOf(Data.CHAR_CAP));
        m.put("volCapLo", String.valueOf(Data.VOL_CAP_LO));
        m.put("volCapHi", String.valueOf(Data.VOL_CAP_HI));
        m.put("volShrink", String.valueOf(Data.VOL_SHRINK));
        m.put("driftLam", String.valueOf(Data.DRIFT_LAM));
        m.put("actOn", String.valueOf(Data.ACT_ON));
        m.put("actOnBid1", String.valueOf(Data.ACT_ON_BID1));
        m.put("ampUp", String.valueOf(Data.AMP_UP));
        m.put("ampDn", String.valueOf(Data.AMP_DN));
        m.put("adjCap", String.valueOf(Data.ADJ_CAP));
        // 笔划分：6% 的幅度阈值决定"什么算一笔"，改它整张结构图都换，是最该锁的一项
        m.put("biPct", String.valueOf(BiEngine.ZzBiEngine.PCT));
        m.put("biNeed", String.valueOf(BiEngine.StBiEngine.NEED));
        // 候选池门槛：不达标连池子都进不来，自然进不了判定
        m.put("acChgLo", String.valueOf(AutoCand.CHG_LO));
        m.put("acChgHi", String.valueOf(AutoCand.CHG_HI));
        m.put("acTurnLo", String.valueOf(AutoCand.TURN_LO));
        m.put("acTurnHi", String.valueOf(AutoCand.TURN_HI));
        m.put("acAmtMin", String.format(java.util.Locale.ROOT, "%.0f", AutoCand.AMT_MIN));
        m.put("acVrMin", String.valueOf(AutoCand.VR_MIN));
        m.put("acPages", String.valueOf(AutoCand.SNAP_PAGES));
        m.put("acPoolMax", String.valueOf(AutoCand.POOL_MAX));
        m.put("acKeepMax", String.valueOf(AutoCand.KEEP_MAX));
        // 五日位置统计的最少根数：不足就退回缺值，等于判定降级
        m.put("p5MinRows", String.valueOf(DataPrev.P5_MIN_ROWS));
        // 名单配额与扣分权重：决定"留谁、排第几"，改了一样换名单
        m.put("wGb", String.valueOf(PickLocal.W_GB));
        m.put("wHb", String.valueOf(PickLocal.W_HB));
        m.put("perTac", String.valueOf(PickLocal.PER_TAC));
        m.put("quota", String.valueOf(PickLocal.TOTAL));
        m.put("indCap", String.valueOf(PickLocal.IND_CAP));
        m.put("tacLine", String.valueOf(PickLocal.TAC_LINE));
        return m;
    }

    /** fpParts 的明文串（排查用，不写进 journal） */
    public static String fpRaw() {
        StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<String, String> e : fpParts().entrySet()) {
            if (sb.length() > 0) sb.append(';');
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    /** 写进 journal 的 8 位指纹 */
    public static String fp() {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(fpRaw().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 4; i++) hex.append(String.format("%02x", d[i]));
            return hex.toString();
        } catch (Throwable t) {
            return "00000000";
        }
    }
}
