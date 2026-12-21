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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * P2-a 盘中派生：在册票当日轨迹累积 + 异动事件流（只读观察，不进首选、不出买卖点）。
 *
 * 背景：pullback.json / shouyin.json / demon_pool.json 都是收盘落盘台账，盘中打开看到的是上一
 * 交易日的分层与档位。本类在交易时段每 10 分钟一轮，对「已在册」的票取一轮快照，累积当日轨迹，
 * 并按既有口径生成触板 / 放量 / 破位事件；不回写台账 tier/stage、不更新成妖率，分层/成妖仍走离线
 * 台账 T+4 事后回溯。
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

    // 事件阈值：沿用前端既有角标 / StrongOverlay 口径，单点维护，不新增阈值。
    static final double LIMIT_CHGP = 9.5;
    static final double VOL_VR = 2.0;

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
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try { Thread.sleep(8000); } catch (InterruptedException e) { return; }
                while (true) {
                    try { tick(); } catch (Throwable e) {
                        System.err.println("INTRADAY 线程出错: " + e);
                    }
                    // 10 分钟一轮；非交易时段 tick 内直接返回，不空转取数。
                    try { Thread.sleep(600_000L); } catch (InterruptedException e) { return; }
                }
            }
        }, "intraday-scan");
        t.setDaemon(true);
        t.start();
    }

    static void tick() {
        if (!Data.isTradingSession()) return;
        String today = LocalDate.now().format(YMD);
        if (!today.equals(date)) reset(today);

        List<String> codes = collect();
        if (codes.isEmpty()) return;
        Map<String, String[]> q = Serve.qtRaw(codes);
        long now = System.currentTimeMillis();
        String qt = null;
        int got = 0;

        for (String c : codes) {
            String[] f = q.get(Data.mkt(c) + c);
            if (f == null || f.length <= 49) continue;
            double p = num(f[3]);
            if (p <= 0) continue;                       // 停牌不给价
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

            JSONObject last = new JSONObject();
            last.put("p", round2(p));
            last.put("chgp", round2(chgp));
            last.put("vr", round2(vr));
            last.put("turn", round2(turn));
            last.put("amt", round2(amt));
            w.put("last", last);
            w.put("nm", m != null ? m.nm : "");
            w.put("pool", m != null ? m.pool : "");
            // 第一版在册内无全市场新进扫描，fresh 固定 false，不造新进标记。
            w.put("fresh", false);

            String pool = m != null ? m.pool : "";
            emit(c, m != null ? m.nm : "", pool, "limit", chgp, p, vr, now, qt);
            emit(c, m != null ? m.nm : "", pool, "volume", chgp, p, vr, now, qt);
            if (m != null && m.ma50 > 0 && p < m.ma50) {
                emit(c, m.nm, m.pool, "break", chgp, p, vr, now, qt);
            }
            got++;
        }
        if (got == 0) return;
        write();
    }

    /** 收集在册清单：pullback + shouyin + demon items；avoid 留档不纳入。 */
    static List<String> collect() {
        META.clear();
        Map<String, WatchMeta> meta = new LinkedHashMap<String, WatchMeta>();
        if (ASSETS != null) {
            for (String f : new String[]{"pullback.json", "shouyin.json"}) {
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
                        meta.put(c, new WatchMeta(r.optString("name", ""), f.replace(".json", ""), ma50));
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

    /** 记一条事件；同票同类型当日去重。type: limit / volume / break。 */
    static void emit(String c, String nm, String pool, String type, double chgp, double p,
                     double vr, long now, String qt) {
        String key = c + "|" + type;
        synchronized (EVENTS) {
            if (EV_DONE.contains(key)) return;
            if ("limit".equals(type) && chgp < LIMIT_CHGP) return;
            if ("volume".equals(type) && vr < VOL_VR) return;
            EV_DONE.add(key);
            JSONObject e = new JSONObject();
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
    }

    /** 跨自然日清空当日状态。 */
    static void reset(String today) {
        WATCH.clear();
        synchronized (EVENTS) {
            while (EVENTS.length() > 0) EVENTS.remove(0);
            EV_DONE.clear();
        }
        date = today;
    }

    /** 落盘（tmp + move 原子替换）。 */
    static void write() {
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
            Path p = DATA.resolve(FILE);
            Path tmp = DATA.resolve(FILE + ".tmp");
            Files.write(tmp, o.toString().getBytes(StandardCharsets.UTF_8));
            Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING);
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
                date = today;
            }
            shell.put("n", WATCH.size());
            JSONObject memWatch = new JSONObject();
            for (Map.Entry<String, JSONObject> en : WATCH.entrySet()) memWatch.put(en.getKey(), en.getValue());
            shell.put("watch", memWatch);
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
