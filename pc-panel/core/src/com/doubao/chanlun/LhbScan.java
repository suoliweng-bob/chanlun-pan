package com.doubao.chanlun;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * T-77：龙虎榜当日扫描——让「席位」这一层也有今天的钱。
 *
 * 到 T-76 为止，资金链条走到了「板块 → 票」，三段里最后一段（席位）还停在产线发版那一天。
 * 于是点开一只今天上榜的票，看到的买卖五档是几天前的——这一层比前两层更危险，
 * 因为席位是"谁在买"的判断依据，混了日期就会把上周的机构买入当成今天的。
 *
 * 数据源：东财 datacenter-web 三张表（与产线 gen_lhb.py 完全同源、同字段、同口径）：
 *   RPT_DAILYBILLBOARD_DETAILSNEW      当日上榜清单（净额/成交额/上榜原因）
 *   RPT_BILLBOARD_DAILYDETAILSBUY      买方五档明细
 *   RPT_BILLBOARD_DAILYDETAILSSELL     卖方五档明细
 *
 * 口径（与产线一致，改一处等于改两处）：
 *   ① 席位性质只认交易所给的名字：机构专用 / 沪股通专用 / 深股通专用 是事实，其余归「游」
 *      （游资/大户的合并口径）——单看营业部名分不出是谁，不硬猜；
 *   ② 金额单位万元；净额 = BUY - SELL；
 *   ③ 同一席位既进买五又进卖五时，东财两边各列一条，按「名+席位码+买额+卖额」去重，
 *      否则一笔钱算两次；
 *   ④ prob 是**席位历史**买后 3 日上涨概率（按净买额加权），不是这只票的胜率；
 *   ⑤ 一只票可能同时挂「当日榜」和「连续三日榜」，席位是当日口径，所以挑与
 *      「买侧合计 + 卖侧合计」最接近的那条做展示字段；
 *   ⑥ lb（连板数）/ m20（距 20 线）用腾讯日线现算，阈值与产线相同；取不到就是 -1 / 缺失，
 *      不补 0 —— 补 0 会被读成"没有连板"。
 *
 * 时间：龙虎榜盘后逐步披露，18:40 之后扫一次；20:30 之后如果当日表仍不足 20 只，
 * 视为披露不全，再补扫一次（覆盖）。周末不扫：没有交易日历，宁可缺一天，不造一天。
 */
public final class LhbScan {

    static final String BASE = "https://datacenter-web.eastmoney.com/api/data/v1/get";
    static final String RN_TOP = "RPT_DAILYBILLBOARD_DETAILSNEW";
    static final String RN_BUY = "RPT_BILLBOARD_DAILYDETAILSBUY";
    static final String RN_SELL = "RPT_BILLBOARD_DAILYDETAILSSELL";
    static final String KLINE = "https://web.ifzq.gtimg.cn/appstock/app/kline/kline?param=";
    static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/120.0 Safari/537.36";
    static final String REF = "https://data.eastmoney.com/stock/lhb.html";
    static final int WORKERS = 8;
    static final int MIN_N = 20;         // 上榜不足 20 只 → 披露不全，不落盘

    /** 席位名短化：去掉这些通用词，只留「券商 + 地名」，一行才放得下 */
    static final String[] DROP = {"证券股份有限公司", "股份有限公司", "有限责任公司", "有限公司",
            "证券营业部", "营业部", "证券", "分公司"};

    static volatile Path ASSETS = null, DATA = null;
    static volatile boolean ok = false;
    static volatile String d = "";       // yyyy-MM-dd
    static volatile int n = 0;
    static volatile long at = 0;
    static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    static final DateTimeFormatter YMD = DateTimeFormatter.ofPattern("yyyyMMdd");

    public static boolean ok() { return ok; }
    public static String day() { return d; }
    public static int n() { return n; }
    public static long at() { return at; }

    public static void setDirs(Path assets, Path dataDir) {
        if (assets != null) ASSETS = assets;
        if (dataDir != null) DATA = dataDir;
    }

    static Path lhbDir() { return DATA == null ? null : DATA.resolve("lhb"); }

    /** 最新一份（按文件名日期取最大，不按 mtime：覆盖/拷贝会改 mtime） */
    public static Path latest() {
        Path dir = lhbDir();
        if (dir == null || !Files.isDirectory(dir)) return null;
        String best = "";
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.json")) {
            for (Path p : ds) {
                String nm = p.getFileName().toString();
                if (nm.length() != 13) continue;
                String dd = nm.substring(0, 8);
                if (!dd.matches("[0-9]{8}")) continue;
                if (dd.compareTo(best) > 0) best = dd;
            }
        } catch (Throwable ignore) {
        }
        return best.isEmpty() ? null : dir.resolve(best + ".json");
    }

    public static void start(final Path assets, final Path dataDir) {
        setDirs(assets, dataDir);
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try { Thread.sleep(9000); } catch (InterruptedException e) { return; }
                while (true) {
                    try {
                        if (shouldScanToday()) {
                            String day = LocalDate.now().format(YMD);
                            Path p = lhbDir().resolve(day + ".json");
                            boolean need = !Files.isRegularFile(p);
                            // 20:30 之后仍是"薄表"，当作披露不全，再扫一次
                            if (!need && LocalTime.now().isAfter(LocalTime.of(20, 30)) && small(p))
                                need = true;
                            if (need) scanBody(y10(LocalDate.now()));
                        }
                    } catch (Throwable e) {
                        System.err.println("LHB 扫描线程出错: " + e);
                    }
                    try { Thread.sleep(600000L); } catch (InterruptedException e) { return; }
                }
            }
        }, "lhb-scan");
        t.setDaemon(true);
        t.start();
    }

    static boolean small(Path p) {
        try {
            JSONObject j = new JSONObject(new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
            return j.optInt("n", 0) < MIN_N;
        } catch (Throwable e) {
            return true;
        }
    }

    static boolean shouldScanToday() {
        LocalDate now = LocalDate.now();
        DayOfWeek w = now.getDayOfWeek();
        if (w == DayOfWeek.SATURDAY || w == DayOfWeek.SUNDAY) return false;
        return !LocalTime.now().isBefore(LocalTime.of(18, 40));
    }

    public static boolean requestScan(String d10) {
        final String day = (d10 == null || d10.isEmpty()) ? y10(LocalDate.now()) : d10;
        return requestScan0(day);
    }

    /** 指定日期补扫（?d=2026-12-04）：回溯核对口径用，正常流程只扫今天。 */
    static boolean requestScan0(final String d10) {
        if (!RUNNING.compareAndSet(false, true)) return false;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try { scanBody(d10); } catch (Throwable e) {
                    System.err.println("LHB 手动扫描失败: " + e);
                } finally { RUNNING.set(false); }
            }
        }, "lhb-scan-manual");
        t.setDaemon(true);
        t.start();
        return true;
    }

    // ================= 取数 =================

    static JSONArray getAll(String rn, String date) throws Exception {
        JSONArray out = new JSONArray();
        int page = 1, total = -1;
        while (page <= 40) {
            JSONObject res = getPage(rn, date, page, 500);
            JSONArray da = res.optJSONArray("data");
            int cnt = res.optInt("count", -1);
            if (total < 0) total = cnt;
            if (da == null || da.length() == 0) break;
            for (int i = 0; i < da.length(); i++) out.put(da.get(i));
            if (total > 0 && out.length() >= total) break;
            page++;
        }
        return out;
    }

    static JSONObject getPage(String rn, String date, int page, int size) throws Exception {
        String filter = "(TRADE_DATE%3D%27" + date + "%27)";
        String u = BASE + "?reportName=" + rn + "&columns=ALL&pageNumber=" + page
                + "&pageSize=" + size + "&source=WEB&client=WEB&filter=" + filter;
        Throwable last = null;
        for (int k = 0; k < 3; k++) {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(u).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(20000);
                c.setRequestProperty("User-Agent", UA);
                c.setRequestProperty("Referer", REF);
                if (c.getResponseCode() != 200) { c.disconnect(); continue; }
                String s = readAll(c.getInputStream());
                JSONObject j = new JSONObject(s);
                JSONObject res = j.optJSONObject("result");
                return res == null ? new JSONObject() : res;
            } catch (Throwable e) {
                last = e;
                try { Thread.sleep(1200); } catch (InterruptedException ignore) { }
            } finally {
                if (c != null) c.disconnect();
            }
        }
        if (last != null) System.err.println("LHB 取 " + rn + " 第 " + page + " 页失败: " + last);
        return new JSONObject();
    }

    // ================= 主流程 =================

    static String y10(LocalDate d) {
        return d.toString();
    }

    static void scanBody(String d10) {
        if (ASSETS == null || DATA == null) return;
        String day8 = d10.replace("-", "");
        long t0 = System.currentTimeMillis();
        System.out.println("LHB 开始扫 " + d10 + "（东财龙虎榜三张表）");
        try {
            JSONArray top = getAll(RN_TOP, d10);
            JSONArray buy = getAll(RN_BUY, d10);
            JSONArray sell = getAll(RN_SELL, d10);
            System.out.println("LHB 榜单 " + top.length() + " / 买方 " + buy.length()
                    + " / 卖方 " + sell.length());

            // 上榜清单：一只票可能多条（当日榜 + 连续三日榜），全留，最后挑最贴席位合计的一条
            Map<String, List<JSONObject>> meta = new HashMap<String, List<JSONObject>>();
            for (int i = 0; i < top.length(); i++) {
                JSONObject x = top.optJSONObject(i);
                if (x == null) continue;
                String c = x.optString("SECURITY_CODE", "");
                if (c.isEmpty()) continue;
                JSONObject m = new JSONObject();
                m.put("nm", x.optString("SECURITY_NAME_ABBR", ""));
                m.put("chg", round2(x.optDouble("CHANGE_RATE", 0)));
                m.put("net", w(x.optDouble("BILLBOARD_NET_AMT", 0)));
                m.put("amt", w(x.optDouble("BILLBOARD_DEAL_AMT", 0)));
                String why = x.optString("EXPLANATION", x.optString("EXPLAIN", ""));
                m.put("why", why.length() > 40 ? why.substring(0, 40) : why);
                List<JSONObject> a = meta.get(c);
                if (a == null) { a = new ArrayList<JSONObject>(); meta.put(c, a); }
                a.add(m);
            }

            Map<String, List<JSONObject>> bs = group(buy), ss = group(sell);

            JSONObject stocks = new JSONObject();
            int bad = 0;
            for (Map.Entry<String, List<JSONObject>> e : meta.entrySet()) {
                String code = e.getKey();
                List<JSONObject> bl = new ArrayList<JSONObject>(bs.containsKey(code) ? bs.get(code) : new ArrayList<JSONObject>());
                List<JSONObject> sl = new ArrayList<JSONObject>(ss.containsKey(code) ? ss.get(code) : new ArrayList<JSONObject>());
                if (bl.isEmpty() && sl.isEmpty()) continue;
                dedup(bl, sl);
                double[] ba = new double[3], sa = new double[3];
                JSONArray bseats = side(bl, ba, true), sseats = side(sl, sa, false);

                // 买侧加权胜率：只算净买为正的席位
                double probs = 0, pos = 0;
                for (int i = 0; i < bl.size(); i++) {
                    JSONObject x = bl.get(i);
                    double net = x.optDouble("BUY", 0) - x.optDouble("SELL", 0);
                    if (x.has("RISE_PROBABILITY_3DAY") && !x.isNull("RISE_PROBABILITY_3DAY") && net > 0) {
                        probs += x.optDouble("RISE_PROBABILITY_3DAY", 0) * net;
                        pos += net;
                    }
                }
                double bnet = ba[0] + ba[1] + ba[2];
                double top1 = -1.0;
                if (bnet > 0 && bseats.length() > 0) {
                    JSONArray r0 = bseats.optJSONArray(0);
                    double mx = r0 == null ? 0 : Math.max(0, r0.optDouble(2, 0));
                    top1 = round2(mx * 1e4 / bnet);
                }
                double chk = w(bnet + sa[0] + sa[1] + sa[2]);
                List<JSONObject> ms = e.getValue();
                JSONObject m = ms.get(0);
                double best = Double.MAX_VALUE;
                for (int i = 0; i < ms.size(); i++) {
                    double df = Math.abs(ms.get(i).optDouble("net", 0) - chk);
                    if (df < best) { best = df; m = ms.get(i); }
                }
                if (Math.abs(chk - m.optDouble("net", 0)) > Math.max(2.0, Math.abs(m.optDouble("net", 0)) * 0.02))
                    bad++;

                JSONObject o = new JSONObject();
                o.put("nm", m.optString("nm", ""));
                o.put("chg", m.optDouble("chg", 0));
                o.put("net", m.optDouble("net", 0));
                o.put("amt", m.optDouble("amt", 0));
                o.put("why", m.optString("why", ""));
                o.put("org", w(ba[0])); o.put("north", w(ba[1])); o.put("brk", w(ba[2]));
                o.put("orgs", w(sa[0])); o.put("norths", w(sa[1])); o.put("brks", w(sa[2]));
                o.put("orgn", cnt(bl, "机")); o.put("northn", cnt(bl, "北")); o.put("brkn", cnt(bl, "游"));
                o.put("top1", top1);
                if (pos > 0) o.put("prob", round1(probs / pos)); else o.put("prob", JSONObject.NULL);
                o.put("b", bseats);
                o.put("s", sseats);
                stocks.put(code, o);
            }

            if (stocks.length() < MIN_N) {
                System.err.println("LHB 上榜太少（" + stocks.length() + " 只），披露可能不全，这次不落盘");
                return;
            }

            // 连板 / 距 20 线：腾讯日线现算（与产线同阈值、同容差）
            Map<String, String> names = new HashMap<String, String>();
            Iterator<String> it = stocks.keys();
            List<String> codes = new ArrayList<String>();
            while (it.hasNext()) {
                String c = it.next();
                codes.add(c);
                names.put(c, stocks.optJSONObject(c).optString("nm", ""));
            }
            Collections.sort(codes);
            final Map<String, Map<String, double[]>> KL =
                    Collections.synchronizedMap(new HashMap<String, Map<String, double[]>>());
            final Map<String, String> NM = names;
            final java.util.concurrent.atomic.AtomicInteger idx = new java.util.concurrent.atomic.AtomicInteger(0);
            Thread[] th = new Thread[WORKERS];
            for (int i = 0; i < WORKERS; i++) {
                th[i] = new Thread(new Runnable() {
                    @Override public void run() {
                        while (true) {
                            int k = idx.getAndIncrement();
                            if (k >= codes.size()) return;
                            String c = codes.get(k);
                            Map<String, double[]> m = kline(c, day8);
                            if (m != null) KL.put(c, m);
                        }
                    }
                }, "lhb-k" + i);
                th[i].start();
            }
            for (int i = 0; i < WORKERS; i++) {
                try { th[i].join(); } catch (InterruptedException ignore) { }
            }
            for (int i = 0; i < codes.size(); i++) {
                String c = codes.get(i);
                JSONObject o = stocks.optJSONObject(c);
                if (o == null) continue;
                Map<String, double[]> k = KL.get(c);
                o.put("lb", lianban(k, c, names.get(c), d10));
                double m20 = ma20(k, d10);
                if (Double.isNaN(m20)) o.put("m20", JSONObject.NULL); else o.put("m20", round2(m20));
            }

            JSONObject out = new JSONObject();
            out.put("ver", "11.11.0");
            out.put("date", d10);
            out.put("src", "eastmoney-lhb");
            out.put("n", stocks.length());
            out.put("stocks", stocks);

            Path dir = lhbDir();
            Files.createDirectories(dir);
            Path p = dir.resolve(day8 + ".json");
            Path tmp = dir.resolve(day8 + ".json.tmp");
            Files.write(tmp, out.toString().getBytes(StandardCharsets.UTF_8));
            Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING);
            d = d10; n = stocks.length(); ok = true; at = System.currentTimeMillis();
            if (bad > 0) System.out.println("LHB 净额自检偏差 " + bad + " 只（买五+卖五 ≠ 榜单净额，超 2%）");
            System.out.println("LHB 扫完 " + n + " 只 用时 " + ((at - t0) / 1000) + "s -> " + p);
        } catch (Throwable e) {
            System.err.println("LHB 扫描失败: " + e);
        }
    }

    // ================= 席位 =================

    static Map<String, List<JSONObject>> group(JSONArray a) {
        Map<String, List<JSONObject>> m = new HashMap<String, List<JSONObject>>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x == null) continue;
            String c = x.optString("SECURITY_CODE", "");
            if (c.isEmpty()) continue;
            List<JSONObject> l = m.get(c);
            if (l == null) { l = new ArrayList<JSONObject>(); m.put(c, l); }
            l.add(x);
        }
        return m;
    }

    /** 同一席位两表各列一条时只算一次（键：名+席位码+买额+卖额） */
    static void dedup(List<JSONObject> bl, List<JSONObject> sl) {
        java.util.HashSet<String> seen = new java.util.HashSet<String>();
        ArrayList<JSONObject> nb = new ArrayList<JSONObject>(), ns = new ArrayList<JSONObject>();
        for (int i = 0; i < bl.size(); i++) {
            JSONObject x = bl.get(i);
            if (seen.add(key(x))) nb.add(x);
        }
        for (int i = 0; i < sl.size(); i++) {
            JSONObject x = sl.get(i);
            if (seen.add(key(x))) ns.add(x);
        }
        bl.clear(); bl.addAll(nb);
        sl.clear(); sl.addAll(ns);
    }

    static String key(JSONObject x) {
        return x.optString("OPERATEDEPT_NAME", "") + "|" + x.optString("OPERATEDEPT_CODE", "")
                + "|" + x.optDouble("BUY", 0) + "|" + x.optDouble("SELL", 0);
    }

    static String kind(String nm) {
        if (nm == null) return "游";
        if (nm.contains("机构专用")) return "机";
        if (nm.contains("股通专用")) return "北";
        return "游";
    }

    static String shortName(String n) {
        String s = n == null ? "" : n;
        for (int i = 0; i < DROP.length; i++) s = s.replace(DROP[i], "");
        return s;
    }

    static int cnt(List<JSONObject> rows, String k) {
        int c = 0;
        for (int i = 0; i < rows.size(); i++)
            if (k.equals(kind(rows.get(i).optString("OPERATEDEPT_NAME", "")))) c++;
        return c;
    }

    /** 一侧席位按性质聚合（机/北/游 净额，万元）+ 明细（按净额排序，买侧降序、卖侧升序） */
    static JSONArray side(List<JSONObject> rows, double[] aggOut, boolean desc) {
        for (int i = 0; i < 3; i++) aggOut[i] = 0;
        JSONArray seats = new JSONArray();
        List<Object[]> tmp = new ArrayList<Object[]>();
        for (int i = 0; i < rows.size(); i++) {
            JSONObject x = rows.get(i);
            String k = kind(x.optString("OPERATEDEPT_NAME", ""));
            double net = x.optDouble("BUY", 0) - x.optDouble("SELL", 0);
            if ("机".equals(k)) aggOut[0] += net;
            else if ("北".equals(k)) aggOut[1] += net;
            else aggOut[2] += net;
            tmp.add(new Object[]{shortName(x.optString("OPERATEDEPT_NAME", "")), k, Double.valueOf(w(net))});
        }
        Collections.sort(tmp, new java.util.Comparator<Object[]>() {
            @Override public int compare(Object[] a, Object[] b) {
                double x = ((Double) a[2]).doubleValue(), y = ((Double) b[2]).doubleValue();
                return desc ? Double.compare(y, x) : Double.compare(x, y);
            }
        });
        for (int i = 0; i < tmp.size() && i < 5; i++) {
            JSONArray r = new JSONArray();
            r.put(tmp.get(i)[0]); r.put(tmp.get(i)[1]); r.put(tmp.get(i)[2]);
            seats.put(r);
        }
        return seats;
    }

    // ================= 日线（连板 / 距 20 线） =================

    static String sym(String code) {
        char c = code.charAt(0);
        if (c == '6' || c == '9' || c == '5') return "sh" + code;
        if (c == '4' || c == '8') return "bj" + code;
        return "sz" + code;
    }

    /** 当日扫的日线缓存（按日期分文件，跨日自然失效，不需要清理） */
    static Map<String, double[]> kline(String code, String day8) {
        Path f = DATA.resolve("kline_lhb").resolve(day8).resolve(code + ".json");
        try {
            if (Files.isRegularFile(f)) {
                JSONObject j = new JSONObject(new String(Files.readAllBytes(f), StandardCharsets.UTF_8));
                return toMap(j);
            }
        } catch (Throwable ignore) {
        }
        HttpURLConnection c = null;
        try {
            URL u = new URL(KLINE + sym(code) + ",day,,,340");
            c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(6000);
            c.setReadTimeout(12000);
            c.setRequestProperty("User-Agent", UA);
            if (c.getResponseCode() != 200) return null;
            JSONObject j = new JSONObject(readAll(c.getInputStream()));
            JSONObject da = j.optJSONObject("data");
            JSONObject one = da == null ? null : da.optJSONObject(sym(code));
            JSONArray day = one == null ? null : one.optJSONArray("day");
            if (day == null || day.length() == 0) return null;
            JSONObject out = new JSONObject();
            for (int i = 0; i < day.length(); i++) {
                JSONArray r = day.optJSONArray(i);
                if (r == null || r.length() < 5) continue;
                JSONArray v = new JSONArray();
                v.put(r.optDouble(1, 0));   // open
                v.put(r.optDouble(2, 0));   // close
                v.put(r.optDouble(3, 0));   // high
                v.put(r.optDouble(4, 0));   // low
                out.put(r.optString(0, ""), v);
            }
            Files.createDirectories(f.getParent());
            Files.write(f, out.toString().getBytes(StandardCharsets.UTF_8));
            return toMap(out);
        } catch (Throwable e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    static Map<String, double[]> toMap(JSONObject j) {
        Map<String, double[]> m = new HashMap<String, double[]>();
        Iterator<String> it = j.keys();
        while (it.hasNext()) {
            String k = it.next();
            JSONArray r = j.optJSONArray(k);
            if (r == null || r.length() < 4) continue;   // 缓存只存 4 列：开/收/高/低
            m.put(k, new double[]{r.optDouble(0, 0), r.optDouble(1, 0), r.optDouble(2, 0), r.optDouble(3, 0)});
        }
        return m;
    }

    static double limitPct(String code, String name) {
        if (name != null && name.contains("ST")) return 4.8;
        if (code.startsWith("30") || code.startsWith("688")) return 19.5;
        char c = code.charAt(0);
        if (c == '4' || c == '8' || code.startsWith("92")) return 29.5;
        return 9.8;
    }

    /** 连板数（含当日）；无日线或当日不在序列 → -1（页面显示 --，不写 0） */
    static int lianban(Map<String, double[]> k, String code, String name, String d10) {
        if (k == null || !k.containsKey(d10)) return -1;
        List<String> ds = new ArrayList<String>(k.keySet());
        Collections.sort(ds);
        if (ds.size() < 2) return -1;
        int i = ds.indexOf(d10);
        double L = limitPct(code, name);
        int n = 0, j = i;
        while (j > 0) {
            double pc = k.get(ds.get(j - 1))[1], cc = k.get(ds.get(j))[1];
            if (pc > 0 && (cc / pc - 1) * 100 >= L - 0.3) { n++; j--; } else break;
        }
        return n;
    }

    /** 收盘相对 MA20 的偏离（%）；不足 20 根 → NaN（不当 0） */
    static double ma20(Map<String, double[]> k, String d10) {
        if (k == null || !k.containsKey(d10)) return Double.NaN;
        List<String> ds = new ArrayList<String>(k.keySet());
        Collections.sort(ds);
        int i = ds.indexOf(d10);
        if (i < 19) return Double.NaN;
        double s = 0;
        for (int j = i - 19; j <= i; j++) s += k.get(ds.get(j))[1];
        if (s <= 0) return Double.NaN;
        return (k.get(ds.get(i))[1] / (s / 20.0) - 1) * 100;
    }

    // ================= 小工具 =================

    static double w(double x) { return Math.round(x / 1e4 * 100.0) / 100.0; }
    static double round1(double x) { return Math.round(x * 10.0) / 10.0; }
    static double round2(double x) { return Math.round(x * 100.0) / 100.0; }

    static String readAll(InputStream is) throws Exception {
        BufferedReader r = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(4096);
        String ln;
        while ((ln = r.readLine()) != null) sb.append(ln);
        r.close();
        return sb.toString();
    }
}
