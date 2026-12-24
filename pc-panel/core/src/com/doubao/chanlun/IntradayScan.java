package com.doubao.chanlun;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * P2-a 盘中派生：在册票当日轨迹累积 + 异动事件流（只读观察，不进首选、不出买卖点）。
 *
 * 背景：pullback.json / shouyin.json / demon_pool.json 都是收盘落盘台账，盘中打开看到的是上一
 * 交易日的分层与档位。本类在交易时段双节拍运行：在册事件扫描 2 分钟一轮、全市场板块聚合 5 分钟一轮，
 * 对「已在册」的票取一轮快照，累积当日轨迹，并按既有口径生成触板 / 放量 / 破位事件；不回写台账
 * tier/stage、不更新成妖率，分层/成妖仍走离线台账 T+4 事后回溯。
 *
 * 口径与边界（改一处等于改两处，前端按同一口径渲染）：
 *   ① 派生对象仅限离线台账在册票（pullback + shouyin + demon items）；avoid 留档不跑盘中轨迹。
 *   ② 事件阈值沿用既有角标 / StrongOverlay 口径：触板涨幅 ≥9.5%、放量量比 ≥2、破位跌破入榜日
 *      MA5 近似基准；不新增阈值。同票同类型当日只记一次，不每轮重复推。
 *   ③ 破 MA5 基准沿用 StrongOverlay 近似：ma5_0 = price0/(1+ma5d0/100)；demon items 无 ma5d/price
 *      基准，缺基准则跳过破位事件，不造基准。
 *   ④ 缺数留空：取不到行情 / 停牌（现价 ≤0）的票不写进 watch；不补 0、不用旧缓存冒充当日。
 *   ⑤ fresh（盘中新进）第一版仅在册轨迹，不做全市场新入榜扫描；字段保留、统一 false，待后续接全市场
 *      因子扫描再补，不造新进标记。
 *   ⑥ 落盘 data/intraday.json（当日有效，跨自然日重置）；冷启动从盘载恢复，避免空窗。
 */
public final class IntradayScan {

    static volatile Path ASSETS = null, DATA = null;
    static volatile String date = "";
    static final DateTimeFormatter YMD = DateTimeFormatter.ofPattern("yyyyMMdd");
    static final String FILE = "intraday.json";

    /** code -> watch 对象（最新快照 last + 当日轨迹 traj）。 */
    static final Map<String, JSONObject> WATCH = new ConcurrentHashMap<String, JSONObject>();
    /** 当日事件流（按时间序）。 */
    static JSONArray EVENTS = new JSONArray();
    /** 当日已记事件去重：code|type。 */
    static final Set<String> EV_DONE = new HashSet<String>();
    /** 在册元信息：code -> 名称 / 来源池 / 破 MA5 基准（缺基准为 0）。 */
    static final Map<String, WatchMeta> META = new ConcurrentHashMap<String, WatchMeta>();
    /** 全市场板块映射（静态表 code->板块名）；板块实时聚合结果（当日，跨日重置）。 */
    static Map<String, String> CODE_BOARD = null;
    static volatile JSONArray BOARDS = new JSONArray();
    static volatile String BOARDS_QT = "";

    // 事件阈值：沿用前端既有角标 / StrongOverlay 口径，单点维护，不新增阈值。
    static final double LIMIT_CHGP = 9.5;
    static final double VOL_VR = 2.0;
    // C2 冲高回落（A 温和，人工拍板）：当日最高相对昨收涨幅 ≥5%，现价较高点回撤 ≥3%。
    static final double PULLHI_HIGH = 5.0;
    static final double PULLHI_BACK = 3.0;
    // 板块聚合：成员少于该数的板块不进排行，避免单票左右板块均值。
    static final int MIN_MEMBERS = 5;
    // 在册事件扫描节拍：2 分钟一轮（在册仅 1 批行情，算力极轻）。
    static final long WATCH_INTERVAL = 120_000L;
    // 全市场板块聚合节拍：5 分钟一轮（全市场约 87 批，并发拉取）。
    static final long BOARD_INTERVAL = 300_000L;

    static final class WatchMeta {
        final String nm;
        final String pool;
        final double ma50;
        WatchMeta(String nm, String pool, double ma50) {
            this.nm = nm == null ? "" : nm;
            this.pool = pool == null ? "" : pool;
            this.ma50 = ma50;
        }
    }

    public static void setDirs(Path assets, Path dataDir) {
        if (assets != null) ASSETS = assets;
        if (dataDir != null) DATA = dataDir;
    }

    public static void start(final Path assets, final Path dataDir) {
        setDirs(assets, dataDir);
        // 双节拍拆分：在册事件扫描与全市场板块聚合各自独立线程，互不拖累。
        // 非交易时段各线程判时段直接返回，不空转取数；聚合失败/慢不阻塞在册事件落盘。
        Thread watch = new Thread(new Runnable() {
            @Override public void run() {
                try { Thread.sleep(8000); } catch (InterruptedException e) { return; }
                while (true) {
                    try { tickWatch(); } catch (Throwable e) {
                        System.err.println("INTRADAY-watch 线程出错: " + e);
                    }
                    try { Thread.sleep(WATCH_INTERVAL); } catch (InterruptedException e) { return; }
                }
            }
        }, "intraday-watch");
        watch.setDaemon(true);
        Thread board = new Thread(new Runnable() {
            @Override public void run() {
                try { Thread.sleep(12000); } catch (InterruptedException e) { return; }
                while (true) {
                    try { tickBoard(); } catch (Throwable e) {
                        System.err.println("INTRADAY-board 线程出错: " + e);
                    }
                    try { Thread.sleep(BOARD_INTERVAL); } catch (InterruptedException e) { return; }
                }
            }
        }, "intraday-board");
        board.setDaemon(true);
        watch.start();
        board.start();
    }

    /** 跨自然日重置（两线程共用，串行化避免同时 reset）。 */
    static synchronized void ensureDate() {
        String today = LocalDate.now().format(YMD);
        if (!today.equals(date)) reset(today);
    }

    /** 在册事件扫描：collect 在册清单 → 拉行情 → 追加轨迹 / 记事件；不跑全市场聚合。 */
    static void tickWatch() {
        if (!Data.isTradingSession()) return;
        ensureDate();
        List<String> codes = collect();
        if (codes.isEmpty()) return;
        Map<String, String[]> q = Serve.qtRaw(codes);
        Map<String, double[]> em = fetchEmNet(codes);
        long now = System.currentTimeMillis();
        String qt = null;
        int got = 0;

        for (String c : codes) {
            String[] f = q.get(Data.mkt(c) + c);
            if (f == null || f.length <= 49) continue;
            double p = num(f[3]);
            if (p <= 0) continue;                       // 停牌不给价
            double pc = num(f[4]);
            double hi = num(f[33]);
            double chgp = num(f[32]);
            double vr = num(f[49]);
            double turn = num(f[38]);
            double amt = num(f[37]) / 1e4;              // 成交额万元 → 亿
            if (qt == null && f[30] != null && f[30].trim().length() >= 14) qt = f[30].trim();

            WatchMeta m = META.get(c);
            JSONObject w = WATCH.get(c);
            if (w == null) { w = new JSONObject(); WATCH.put(c, w); }

            // 轨迹追加：同一行情时点（qt）不重复记点。
            JSONArray traj = w.optJSONArray("traj");
            if (traj == null) { traj = new JSONArray(); w.put("traj", traj); }
            String lastQt = traj.length() == 0 ? ""
                    : traj.optJSONObject(traj.length() - 1).optString("qt", "");
            if (qt == null || !qt.equals(lastQt)) {
                JSONObject pt = new JSONObject();
                pt.put("ts", now);
                if (qt != null) pt.put("qt", qt);
                pt.put("p", round2(p));
                pt.put("chgp", round2(chgp));
                pt.put("vr", round2(vr));
                traj.put(pt);
            }

            // 当日轨迹最高（含本轮点）：放量突破按"创当日新高"判定。
            double trajMaxP = 0;
            for (int ti = 0; ti < traj.length(); ti++) {
                JSONObject tp = traj.optJSONObject(ti);
                if (tp != null) trajMaxP = Math.max(trajMaxP, tp.optDouble("p", 0));
            }

            JSONObject last = new JSONObject();
            last.put("p", round2(p));
            last.put("chgp", round2(chgp));
            last.put("vr", round2(vr));
            last.put("turn", round2(turn));
            last.put("amt", round2(amt));
            double[] emv = em.get(c);
            if (emv != null) {
                last.put("emNet", round2(emv[0]));
                last.put("emPct", round2(emv[1]));
            }
            w.put("last", last);
            w.put("nm", m != null ? m.nm : "");
            w.put("pool", m != null ? m.pool : "");
            // 第一版在册内无全市场新进扫描，fresh 固定 false，不造新进标记。
            w.put("fresh", false);

            String nm = m != null ? m.nm : "";
            String pool = m != null ? m.pool : "";
            emit(c, nm, pool, "limit", chgp, p, vr, now, qt);
            emit(c, nm, pool, "volume", chgp, p, vr, now, qt);
            if (m != null && m.ma50 > 0 && p < m.ma50) {
                emit(c, nm, pool, "break", chgp, p, vr, now, qt);
            }
            // C1 封板打开（炸板）：摸过涨停价但现价未封住；口径复用情绪段 blown 判定。
            if (pc > 0) {
                double lim = nm.contains("ST") ? 5.0 : Serve.limitOf(c);
                double ztp = round2(pc * (1 + lim / 100.0));
                if (hi >= ztp - 0.011 && p < ztp - 0.011) {
                    emit(c, nm, pool, "blown", chgp, p, vr, now, qt);
                }
            }
            // C2 冲高回落（A 温和）：最高涨幅 ≥5%，现价较高点回撤 ≥3%。
            if (pc > 0 && hi > 0) {
                double highChg = (hi / pc - 1) * 100;
                double back = (hi - p) / hi * 100;
                if (highChg >= PULLHI_HIGH && back >= PULLHI_BACK) {
                    emit(c, nm, pool, "pullhigh", chgp, p, vr, now, qt);
                }
            }
            // C3 放量突破（a 创当日新高）：量比 ≥2.0 且现价 ≥ 当日轨迹最高。
            if (vr >= VOL_VR && trajMaxP > 0 && p >= trajMaxP - 0.001) {
                emit(c, nm, pool, "volbreak", chgp, p, vr, now, qt);
            }
            got++;
        }
        write();
    }

    /** 全市场板块聚合：独立节拍；聚合失败降级空榜，不影响在册轨迹与事件落盘。 */
    static void tickBoard() {
        if (!Data.isTradingSession()) return;
        ensureDate();
        aggregateBoards();
        write();
    }

    /** 收集在册清单：pullback + shouyin + demon items + cyb/low 观察段；avoid 留档不纳入。 */
    static List<String> collect() {
        META.clear();
        Map<String, WatchMeta> meta = new LinkedHashMap<String, WatchMeta>();
        if (ASSETS != null) {
            // rows 结构同构（code/name/price/ma5d）：强榜两池 + 创业板次日观察 + 低价专项观察。
            // cyb/low 的公告风险区（risk）段不入轨迹；low 池已在产线剔除硬事件，无风险段。
            for (String f : new String[]{"pullback.json", "shouyin.json", "cyb_next.json", "low_next.json"}) {
                String poolTag = f.replace(".json", "").replace("_next", "");
                try {
                    Path p = ASSETS.resolve(f);
                    if (!Files.isRegularFile(p)) continue;
                    JSONObject d = new JSONObject(new String(
                            Files.readAllBytes(p), StandardCharsets.UTF_8));
                    JSONArray rows = d.optJSONArray("rows");
                    for (int i = 0; rows != null && i < rows.length(); i++) {
                        JSONObject r = rows.optJSONObject(i);
                        if (r == null) continue;
                        String c = r.optString("code", "");
                        if (!c.matches("\\d{6}")) continue;
                        double price0 = r.optDouble("price", 0);
                        double ma5d0 = r.optDouble("ma5d", 0);
                        double ma50 = price0 > 0 ? price0 / (1 + ma5d0 / 100.0) : 0;
                        meta.put(c, new WatchMeta(r.optString("name", ""), poolTag, ma50));
                    }
                } catch (Throwable ignore) {
                }
            }
            try {
                Path p = ASSETS.resolve("demon_pool.json");
                if (Files.isRegularFile(p)) {
                    JSONObject d = new JSONObject(new String(
                            Files.readAllBytes(p), StandardCharsets.UTF_8));
                    JSONArray items = d.optJSONArray("items");
                    for (int i = 0; items != null && i < items.length(); i++) {
                        JSONObject it = items.optJSONObject(i);
                        if (it == null) continue;
                        String c = it.optString("c", "");
                        if (!c.matches("\\d{6}")) continue;
                        // demon items 无 ma5d/price 基准，破位事件跳过（ma50=0）。
                        meta.put(c, new WatchMeta(it.optString("nm", ""), "demon", 0));
                    }
                }
            } catch (Throwable ignore) {
            }
        }
        META.putAll(meta);
        return new ArrayList<String>(meta.keySet());
    }

    /** 懒加载静态板块映射（assets/board.json：code -> 板块名）；读不到留空表，不抛错。 */
    static void loadBoardMap() {
        CODE_BOARD = new ConcurrentHashMap<String, String>();
        if (ASSETS == null) return;
        try {
            Path p = ASSETS.resolve("board.json");
            if (!Files.isRegularFile(p)) return;
            JSONObject o = new JSONObject(new String(
                    Files.readAllBytes(p), StandardCharsets.UTF_8));
            Iterator<?> it = o.keys();
            while (it.hasNext()) {
                String c = String.valueOf(it.next()).trim();
                String ind = o.optString(c, "").trim();
                if (c.length() == 6 && !ind.isEmpty()) CODE_BOARD.put(c, ind);
            }
        } catch (Throwable ignore) {
        }
    }

    /**
     * 东财 push2 个股盘中主力净流入：f62 主力净流入（元）、f184 主力净占比（%）。
     * 口径：东财"主力=超大单+大单"，是大单分类口径，非席位净额、非北向；与盘后产线表当日净额分栏陈列，
     * 不混算。取不到 / 字段为 "-" 留空（不写该票），不补 0、不用旧缓存冒充当日；接口失败降级空 map，
     * 不阻塞在册轨迹与事件落盘。返回 code -> [主力净流入(亿), 净占比%]。
     */
    static Map<String, double[]> fetchEmNet(List<String> codes) {
        Map<String, double[]> out = new LinkedHashMap<String, double[]>();
        if (codes == null || codes.isEmpty()) return out;
        try {
            for (int s0 = 0; s0 < codes.size(); s0 += 50) {
                StringBuilder sec = new StringBuilder();
                int e = Math.min(s0 + 50, codes.size());
                for (int i = s0; i < e; i++) {
                    String c = codes.get(i);
                    String secid = (c.startsWith("6") || c.startsWith("9")) ? "1." : "0.";
                    if (i > s0) sec.append(",");
                    sec.append(secid).append(c);
                }
                String u = "https://push2.eastmoney.com/api/qt/ulist.np/get?fltt=2&invt=2"
                        + "&fields=f12,f62,f184&secids=" + sec;
                String t = Data.http(u, "https://quote.eastmoney.com/", "UTF-8", 3000, 5000);
                JSONObject o = new JSONObject(t);
                JSONObject d = o.optJSONObject("data");
                JSONArray diff = d == null ? null : d.optJSONArray("diff");
                for (int j = 0; diff != null && j < diff.length(); j++) {
                    JSONObject x = diff.optJSONObject(j);
                    if (x == null) continue;
                    String c = x.optString("f12", "");
                    if (!c.matches("\\d{6}")) continue;
                    Object f62 = x.opt("f62");
                    if (f62 == null || "-".equals(String.valueOf(f62))) continue;
                    double net = num(String.valueOf(f62)) / 1e8;   // 元 -> 亿
                    double pct = num(String.valueOf(x.opt("f184")));
                    out.put(c, new double[]{round2(net), round2(pct)});
                }
            }
        } catch (Throwable ignore) {
        }
        return out;
    }

    /**
     * 板块实时聚合榜：全市场行情按板块等权聚合（涨幅均值 / 上涨家数占比 / 成交合计 / 内外盘差）。
     * 只用可实时拿到的价/量/家数；板块主力净额无源，留空交前端标注盘后快照，不补 0、不用收盘净额冒充盘中。
     * 成员少于 MIN_MEMBERS 的板块不进排行；聚合失败/超时降级为空榜，不造数。
     */
    static void aggregateBoards() {
        BOARDS = new JSONArray();
        BOARDS_QT = "";
        try {
            if (CODE_BOARD == null) loadBoardMap();
            if (CODE_BOARD == null || CODE_BOARD.isEmpty()) return;
            List<String> codes = new ArrayList<String>(CODE_BOARD.keySet());
            Map<String, String[]> q = Serve.qtRawParallel(codes);
            // [chgSum, up, total, amtSum(亿), inOutSum(外盘-内盘)]
            Map<String, double[]> agg = new LinkedHashMap<String, double[]>();
            String qt = null;
            for (Map.Entry<String, String[]> en : q.entrySet()) {
                String key = en.getKey();
                String[] f = en.getValue();
                if (f == null || f.length <= 49) continue;
                double p = num(f[3]);
                if (p <= 0) continue;                       // 停牌不计入
                String c = key.length() > 6 ? key.substring(key.length() - 6) : key;
                String ind = CODE_BOARD.get(c);
                if (ind == null || ind.isEmpty()) continue;
                double chgp = num(f[32]);
                double amt = num(f[37]) / 1e4;              // 成交额万 -> 亿
                double out = num(f[7]);
                double in = num(f[8]);
                double[] a = agg.get(ind);
                if (a == null) { a = new double[5]; agg.put(ind, a); }
                a[0] += chgp; a[2] += 1;
                if (chgp > 0) a[1] += 1;
                a[3] += amt; a[4] += (out - in);
                if (qt == null && f[30] != null && f[30].trim().length() >= 14) qt = f[30].trim();
            }
            if (qt != null) BOARDS_QT = qt;
            List<JSONObject> list = new ArrayList<JSONObject>();
            for (Map.Entry<String, double[]> e : agg.entrySet()) {
                double[] a = e.getValue();
                if (a[2] < MIN_MEMBERS) continue;
                JSONObject b = new JSONObject();
                b.put("name", e.getKey());
                b.put("chg", round2(a[0] / a[2]));
                b.put("up", (int) a[1]);
                b.put("total", (int) a[2]);
                b.put("upR", round2(a[1] / a[2] * 100));
                b.put("amt", round2(a[3]));
                b.put("inOut", round2(a[4]));
                list.add(b);
            }
            Collections.sort(list, new Comparator<JSONObject>() {
                @Override public int compare(JSONObject x, JSONObject y) {
                    return Double.compare(y.optDouble("chg"), x.optDouble("chg"));
                }
            });
            for (JSONObject b : list) BOARDS.put(b);
        } catch (Throwable ignore) {
        }
    }

    /** 记一条事件；同票同类型当日去重。type: limit / volume / break / blown / pullhigh / volbreak。 */
    static void emit(String c, String nm, String pool, String type, double chgp, double p,
                     double vr, long now, String qt) {
        String key = c + "|" + type;
        JSONObject e;
        synchronized (EVENTS) {
            if (EV_DONE.contains(key)) return;
            if ("limit".equals(type) && chgp < LIMIT_CHGP) return;
            if ("volume".equals(type) && vr < VOL_VR) return;
            EV_DONE.add(key);
            e = new JSONObject();
            e.put("ts", now);
            if (qt != null) e.put("qt", qt);
            e.put("c", c);
            e.put("nm", nm);
            e.put("pool", pool == null ? "" : pool);
            e.put("type", type);
            e.put("p", round2(p));
            e.put("chgp", round2(chgp));
            e.put("vr", round2(vr));
            EVENTS.put(e);
        }
        // B2：去重落事件后广播增量帧；不持锁调网络，单连接失败不影响其他。
        Serve.pushEvent(e);
    }

    /** 跨自然日清空当日状态。 */
    static void reset(String today) {
        WATCH.clear();
        synchronized (EVENTS) {
            while (EVENTS.length() > 0) EVENTS.remove(0);
            EV_DONE.clear();
        }
        BOARDS = new JSONArray();
        BOARDS_QT = "";
        date = today;
    }

    /** 落盘（tmp + move 原子替换）；双节拍线程共用，串行化避免同名 tmp 交错与对象读到半截。 */
    static synchronized void write() {
        if (DATA == null) return;
        try {
            Files.createDirectories(DATA);
            JSONObject o = new JSONObject();
            o.put("schema", 1);
            o.put("date", date);
            o.put("ts", System.currentTimeMillis());
            o.put("live", Data.isTradingSession());
            o.put("note", "盘中观察快照；分层/成妖仍离线台账 T+4 回溯；缺数留空不补 0、不造行情");
            JSONObject watch = new JSONObject();
            for (Map.Entry<String, JSONObject> en : WATCH.entrySet()) watch.put(en.getKey(), en.getValue());
            o.put("watch", watch);
            o.put("events", EVENTS);
            o.put("boards", BOARDS);
            o.put("boardsQt", BOARDS_QT);
            Path p = DATA.resolve(FILE);
            Path tmp = DATA.resolve(FILE + ".tmp");
            Files.write(tmp, o.toString().getBytes(StandardCharsets.UTF_8));
            Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING);
            // 落盘成功即叫醒 SSE：版本号 +1，前端收到后重拉 /api/strong，新事件不等轮询节拍。
            Serve.bumpVersion();
        } catch (Throwable e) {
            System.err.println("INTRADAY 落盘失败: " + e);
        }
    }

    /**
     * 读回盘中派生段（冷启动恢复）。日期不匹配则返回空壳，不把昨日轨迹当今日。
     * 供 /api/strong 的 intraday 段挂载。
     */
    public static JSONObject read() {
        String today = LocalDate.now().format(YMD);
        JSONObject shell = new JSONObject();
        shell.put("schema", 1);
        shell.put("date", today);
        shell.put("live", Data.isTradingSession());
        shell.put("n", WATCH.size());
        shell.put("watch", new JSONObject());
        shell.put("boards", new JSONArray());
        if (DATA == null) return shell;
        try {
            Path p = DATA.resolve(FILE);
            if (!Files.isRegularFile(p)) return shell;
            JSONObject d = new JSONObject(new String(
                    Files.readAllBytes(p), StandardCharsets.UTF_8));
            if (!today.equals(d.optString("date", ""))) return shell;
            // 冷启动回填内存态（仅当日文件）。
            if (WATCH.isEmpty()) {
                JSONObject w = d.optJSONObject("watch");
                if (w != null) {
                    for (String k : w.keySet()) WATCH.put(k, w.optJSONObject(k));
                }
                JSONArray ev = d.optJSONArray("events");
                if (ev != null) {
                    synchronized (EVENTS) {
                        for (int i = 0; i < ev.length(); i++) {
                            JSONObject e = ev.optJSONObject(i);
                            if (e == null) continue;
                            EVENTS.put(e);
                            EV_DONE.add(e.optString("c", "") + "|" + e.optString("type", ""));
                        }
                    }
                }
                JSONArray bd = d.optJSONArray("boards");
                if (bd != null) BOARDS = bd;
                BOARDS_QT = d.optString("boardsQt", "");
                date = today;
            }
            shell.put("n", WATCH.size());
            JSONObject memWatch = new JSONObject();
            for (Map.Entry<String, JSONObject> en : WATCH.entrySet()) memWatch.put(en.getKey(), en.getValue());
            shell.put("watch", memWatch);
            shell.put("boards", BOARDS);
            shell.put("boardsQt", BOARDS_QT);
        } catch (Throwable ignore) {
        }
        return shell;
    }

    /** 事件流快照（供 /api/strong 的 events 段挂载）。返回拷贝，不暴露内部可变数组。 */
    public static JSONArray eventsJson() {
        JSONArray out = new JSONArray();
        synchronized (EVENTS) {
            for (int i = 0; i < EVENTS.length(); i++) out.put(EVENTS.optJSONObject(i));
        }
        return out;
    }

    static double num(String s) {
        if (s == null) return 0;
        try { return Double.parseDouble(s.trim()); } catch (Throwable e) { return 0; }
    }

    static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
