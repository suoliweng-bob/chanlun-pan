package com.doubao.chanlun;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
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
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * T-76：收盘资金扫描——让「今天的钱在哪些票里」有今天的数据。
 *
 * 在这之前，个股/板块净额只有产线发版那一刻的那一天（assets/stockflow.json = 12-04）。
 * 于是每天打开页面都是「资金口径 12-04」，而「今日中位」是 16:15 的现价——
 * 同屏两个时点，用户问的第一句就是"今天的钱呢"。答案是：没有，因为没人去取。
 *
 * 做法与 Live（现价扫描）同一套：守护线程、交易时段窗口、落盘、冷启动读回。
 * 差别只有数据源与频率：
 *   Live     腾讯 qt.gtimg.cn，60 只/请求，盘中每 3 分钟
 *   FlowScan 新浪 MoneyFlow.ssi_ssfx_flzjtj，1 只/请求，收盘后每交易日一次
 * 新浪这个接口一次只能问一只票，5194 只 × 10 线程 ≈ 40~70 秒，收盘后跑一次可以接受；
 * 盘中不跑——半日累计的净额被当成"全日资金"是最容易误导人的一种错。
 *
 * 落盘 data/flow/YYYYMMDD.json，schema 与 assets/stockflow.json 同构（多一个主题段）：
 *   s{code:亿}                 个股净额（新浪 netamount 元 → 亿）
 *   b{板块:{top[[c,亿]×3],in,n,tot,mf}}
 *   t{主题:{mf,in,n}}
 * 三处聚合（主题 = Σ板块、板块 = Σ成分、个股）来自**同一次取数**，所以
 * Σ成分 == 板块 mf == 界面上的净额 是恒等式，不是巧合——两边读数不一致就是 bug。
 *
 * 边界（与产线 gen_flow.py 一致，改一处等于改两处）：
 *   ① netamount 是**主力大单口径**的当日净额，不是全市场资金净流入，不能除以成交额当比率；
 *   ② 取不到的票不计入、不补 0（补 0 等于说"这只票今天资金持平"）；
 *   ③ 板块有数据成分 < 5 只不参评（一个数就能定全局，没有意义）。
 * 周末/节假日不扫：没有交易日历，用"周一~周五 + 15:05 之后"近似，宁可缺一天，不造一天。
 */
public final class FlowScan {

    static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/120.0 Safari/537.36";
    static final String REF = "https://vip.stock.finance.sina.com.cn/moneyflow/";
    static final String URL0 = "https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php"
            + "/MoneyFlow.ssi_ssfx_flzjtj?daima=";
    static final int WORKERS = 10;
    static final int MIN_N = 5;

    static volatile Path ASSETS = null, DATA = null;
    static volatile boolean ok = false;
    static volatile String d = "";          // 本次扫描的日期 yyyyMMdd
    static volatile int got = 0, nAll = 0, nFail = 0;
    static volatile long at = 0;
    static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    static final DateTimeFormatter YMD = DateTimeFormatter.ofPattern("yyyyMMdd");

    public static boolean ok() { return ok; }
    public static String day() { return d; }
    public static int got() { return got; }
    public static int n() { return nAll; }
    public static long at() { return at; }
    public static Path dataDir() { return DATA; }
    public static Path assetsDir() { return ASSETS; }

    public static void putMeta(JSONObject o) {
        o.put("fsok", ok);
        if (!d.isEmpty()) o.put("fsd", d);
        o.put("fsn", got);
        if (nFail > 0) o.put("fsfail", nFail);
    }

    /** Serve / Runner 都要知道这两个目录：一个读，一个落盘。重复设置无副作用。 */
    public static void setDirs(Path assets, Path dataDir) {
        if (assets != null) ASSETS = assets;
        if (dataDir != null) DATA = dataDir;
    }

    static Path flowDir() {
        return DATA == null ? null : DATA.resolve("flow");
    }

    /** 最新一份扫描结果（按文件名日期取最大，不按 mtime：拷贝/覆盖会改 mtime）。 */
    public static Path latest() {
        Path dir = flowDir();
        if (dir == null || !Files.isDirectory(dir)) return null;
        String best = "";
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.json")) {
            for (Path p : ds) {
                String nm = p.getFileName().toString();
                if (nm.length() != 13) continue;            // 20261207.json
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
                try { Thread.sleep(6000); } catch (InterruptedException e) { return; }
                while (true) {
                    try {
                        if (shouldScanToday()) {
                            Path p = flowDir().resolve(LocalDate.now().format(YMD) + ".json");
                            if (!Files.isRegularFile(p)) scan();
                        }
                    } catch (Throwable e) {
                        System.err.println("FLOW 扫描线程出错: " + e);
                    }
                    try { Thread.sleep(600000L); } catch (InterruptedException e) { return; }
                }
            }
        }, "flow-scan");
        t.setDaemon(true);
        t.start();
    }

    /** 收盘后（15:05 起）到当天结束；周一~周五。宁可缺一天，不拿半日数据造一天。 */
    static boolean shouldScanToday() {
        LocalDate now = LocalDate.now();
        DayOfWeek w = now.getDayOfWeek();
        if (w == DayOfWeek.SATURDAY || w == DayOfWeek.SUNDAY) return false;
        return !LocalTime.now().isBefore(LocalTime.of(15, 5));
    }

    /** 手动触发（/api/flowscan）：扫描几十秒，接口立刻返回，结果看 fsd/fsn。 */
    public static boolean requestScan() {
        if (!RUNNING.compareAndSet(false, true)) return false;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try { scanBody(); } catch (Throwable e) {
                    System.err.println("FLOW 手动扫描失败: " + e);
                } finally { RUNNING.set(false); }
            }
        }, "flow-scan-manual");
        t.setDaemon(true);
        t.start();
        return true;
    }

    static void scan() { scanBody(); }

    static void scanBody() {
        if (ASSETS == null || DATA == null) return;
        String day = LocalDate.now().format(YMD);
        long t0 = System.currentTimeMillis();
        // 个股 → 板块（board.json，5194 只 / 189 板块，与板块页同源）
        JSONObject code2board;
        try {
            code2board = new JSONObject(new String(
                    Files.readAllBytes(ASSETS.resolve("board.json")), StandardCharsets.UTF_8));
        } catch (Throwable e) {
            System.err.println("FLOW 缺 board.json，扫不了（板块归属是聚合的前提）");
            return;
        }
        // 板块 → 主题（boardhot.json，和 /api/board 左侧主题卡同源）
        Map<String, String> board2theme = new HashMap<String, String>();
        try {
            JSONObject bh = new JSONObject(new String(
                    Files.readAllBytes(ASSETS.resolve("boardhot.json")), StandardCharsets.UTF_8));
            JSONArray bs = bh.optJSONArray("boards");
            for (int i = 0; bs != null && i < bs.length(); i++) {
                JSONObject o = bs.optJSONObject(i);
                if (o == null) continue;
                String nm = o.optString("name", "");
                if (!nm.isEmpty()) board2theme.put(nm, o.optString("theme", ""));
            }
        } catch (Throwable ignore) {
        }

        List<String> codes = new ArrayList<String>();
        java.util.Iterator<String> it = code2board.keys();
        while (it.hasNext()) {
            String c = String.valueOf(it.next()).trim();
            if (c.length() == 6 && c.matches("[0-9]{6}")) codes.add(c);
        }
        Collections.sort(codes);
        nAll = codes.size();
        System.out.println("FLOW 开始扫 " + nAll + " 只（" + WORKERS + " 线程，新浪 flzjtj）");

        final Map<String, Double> got1 = Collections.synchronizedMap(new HashMap<String, Double>());
        final int[] done = new int[]{0};
        final int[] fail = new int[]{0};
        final java.util.concurrent.atomic.AtomicInteger idx =
                new java.util.concurrent.atomic.AtomicInteger(0);
        Thread[] th = new Thread[WORKERS];
        for (int i = 0; i < WORKERS; i++) {
            th[i] = new Thread(new Runnable() {
                @Override public void run() {
                    while (true) {
                        int k = idx.getAndIncrement();
                        if (k >= codes.size()) return;
                        String c = codes.get(k);
                        Double v = one(c);
                        if (v == null) { synchronized (fail) { fail[0]++; } }
                        else got1.put(c, v);
                        int n;
                        synchronized (done) { n = ++done[0]; }
                        if (n % 800 == 0)
                            System.out.println("  FLOW " + n + "/" + codes.size()
                                    + " 命中 " + got1.size());
                    }
                }
            }, "flow-w" + i);
            th[i].start();
        }
        for (int i = 0; i < WORKERS; i++) {
            try { th[i].join(); } catch (InterruptedException ignore) { }
        }

        got = got1.size();
        nFail = fail[0];
        // 命中率太低就不写盘：一份只有一半数据的表，页面会拿它当"今天全区净流入"用
        if (got < Math.max(200, nAll / 3)) {
            System.err.println("FLOW 命中太少（" + got + "/" + nAll + "），这次不落盘");
            return;
        }

        Map<String, List<String>> byBoard = new HashMap<String, List<String>>();
        java.util.Iterator<String> it2 = code2board.keys();
        while (it2.hasNext()) {
            String c = String.valueOf(it2.next()).trim();
            if (c.length() != 6) continue;
            String b = code2board.optString(c, "").trim();
            if (b.isEmpty()) continue;
            List<String> a = byBoard.get(b);
            if (a == null) { a = new ArrayList<String>(); byBoard.put(b, a); }
            a.add(c);
        }

        JSONObject sOut = new JSONObject();
        for (Map.Entry<String, Double> e : got1.entrySet())
            sOut.put(e.getKey(), round4(e.getValue().doubleValue() / 1e8));

        JSONObject bOut = new JSONObject();
        JSONObject bfBoards = new JSONObject(), bfThemes = new JSONObject();
        Map<String, Double> tsum = new HashMap<String, Double>();
        Map<String, Integer> tin = new HashMap<String, Integer>();
        Map<String, Integer> tn = new HashMap<String, Integer>();
        for (Map.Entry<String, List<String>> e : byBoard.entrySet()) {
            String bname = e.getKey();
            List<String> cs = e.getValue();
            double sum = 0;
            int n = 0, pos = 0;
            List<String[]> rankv = new ArrayList<String[]>();   // code, 亿(字符串)
            for (String c : cs) {
                Double v = got1.get(c);
                if (v == null) continue;
                n++;
                sum += v.doubleValue();
                if (v.doubleValue() > 0) pos++;
                rankv.add(new String[]{c, String.valueOf(round4(v.doubleValue() / 1e8))});
            }
            if (n < MIN_N) continue;                            // 参评门槛，与产线一致
            Collections.sort(rankv, new java.util.Comparator<String[]>() {
                @Override public int compare(String[] a, String[] b) {
                    return Double.compare(Double.parseDouble(b[1]), Double.parseDouble(a[1]));
                }
            });
            double mf = round4(sum / 1e8);
            JSONArray top = new JSONArray();
            for (int i = 0; i < rankv.size() && i < 3; i++) {
                JSONArray a = new JSONArray();
                a.put(rankv.get(i)[0]);
                a.put(Double.parseDouble(rankv.get(i)[1]));
                top.put(a);
            }
            JSONObject bo = new JSONObject();
            bo.put("top", top);
            bo.put("in", pos);
            bo.put("n", n);
            bo.put("tot", cs.size());
            bo.put("mf", mf);
            bOut.put(bname, bo);

            JSONObject f = new JSONObject();
            f.put("mf", mf);
            f.put("in", pos);
            f.put("n", n);
            f.put("tot", cs.size());
            if (Math.abs(sum) > 1e-6 && rankv.size() > 0) {
                double mx = Math.abs(Double.parseDouble(rankv.get(0)[1]));
                f.put("top1", Math.round(Math.min(1.0, mx / Math.abs(mf)) * 1000) / 1000.0);
            }
            bfBoards.put(bname, f);

            String tkey = board2theme.get(bname);
            if (tkey != null && !tkey.isEmpty()) {
                Double v0 = tsum.get(tkey);
                tsum.put(tkey, Double.valueOf(v0 == null ? mf : v0.doubleValue() + mf));
                Integer i0 = tin.get(tkey);
                tin.put(tkey, Integer.valueOf((i0 == null ? 0 : i0.intValue()) + pos));
                Integer i1 = tn.get(tkey);
                tn.put(tkey, Integer.valueOf((i1 == null ? 0 : i1.intValue()) + n));
            }
        }
        for (Map.Entry<String, Double> e : tsum.entrySet()) {
            JSONObject o = new JSONObject();
            o.put("mf", round4(e.getValue().doubleValue()));
            o.put("in", tin.containsKey(e.getKey()) ? tin.get(e.getKey()).intValue() : 0);
            o.put("n", tn.containsKey(e.getKey()) ? tn.get(e.getKey()).intValue() : 0);
            bfThemes.put(e.getKey(), o);
        }

        JSONObject out = new JSONObject();
        out.put("ver", "FLOWSCAN-1");
        out.put("d", day);
        out.put("n", got);
        out.put("got", got);
        out.put("fail", nFail);
        out.put("min_n", MIN_N);
        out.put("src", "sina-flzjtj");
        out.put("ts", System.currentTimeMillis());
        out.put("s", sOut);
        out.put("b", bOut);
        out.put("boards", bfBoards);        // BoardFlow 兼容段（含 top1）
        out.put("themes", bfThemes);

        try {
            Path dir = flowDir();
            Files.createDirectories(dir);
            Path p = dir.resolve(day + ".json");
            Path tmp = dir.resolve(day + ".json.tmp");
            Files.write(tmp, out.toString().getBytes(StandardCharsets.UTF_8));
            Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING);
            pruneDailyDir(dir, FLOW_HIST_KEEP);
            d = day;
            ok = got > 0;
            at = System.currentTimeMillis();
            System.out.println("FLOW 扫完 " + got + "/" + nAll + " 板块 " + bOut.length()
                    + " 主题 " + bfThemes.length() + " 失败 " + nFail
                    + " 用时 " + ((at - t0) / 1000) + "s -> " + p);
        } catch (Throwable e) {
            System.err.println("FLOW 落盘失败: " + e);
        }
    }

    /** 板块扫描快照保留最近 20 个交易日（拍板3）；只认 YYYYMMDD.json 日期文件，个股 code.json 不动。 */
    private static final int FLOW_HIST_KEEP = 20;

    private static void pruneDailyDir(Path dir, int keep) {
        try {
            if (dir == null || !Files.isDirectory(dir)) return;
            java.util.TreeMap<String, Path> fm = new java.util.TreeMap<String, Path>();
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.json")) {
                for (Path p : ds) {
                    String n = p.getFileName().toString();
                    if (n.length() != 13) continue;
                    String dd = n.substring(0, 8);
                    if (!dd.matches("[0-9]{8}")) continue;
                    fm.put(dd, p);
                }
            }
            while (fm.size() > keep) {
                Path oldest = fm.remove(fm.firstKey());
                if (oldest != null) Files.deleteIfExists(oldest);
            }
        } catch (Throwable e) {
            System.err.println("flow 历史档剔除失败: " + e);
        }
    }

    static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }

    static String sym(String code) {
        char c = code.charAt(0);
        if (c == '6' || c == '9' || c == '5') return "sh" + code;
        if (c == '4' || c == '8') return "bj" + code;
        return "sz" + code;
    }

    /** 一只票的当日净额（元）。取不到就是 null —— 调用方不许当 0。 */
    static Double one(String code) {
        for (int k = 0; k < 2; k++) {
            HttpURLConnection c = null;
            try {
                URL u = new URL(URL0 + sym(code));
                c = (HttpURLConnection) u.openConnection();
                c.setConnectTimeout(6000);
                c.setReadTimeout(9000);
                c.setRequestProperty("User-Agent", UA);
                c.setRequestProperty("Referer", REF);
                int code200 = c.getResponseCode();
                if (code200 != 200) { c.disconnect(); continue; }
                String s = readAll(c.getInputStream());
                if (s == null || s.length() < 20) { c.disconnect(); continue; }
                JSONObject j = new JSONObject(s);
                if (!j.has("netamount") || j.isNull("netamount")) return null;
                return Double.valueOf(j.optDouble("netamount", 0));
            } catch (Throwable e) {
                try { Thread.sleep(60); } catch (InterruptedException ignore) { }
            } finally {
                if (c != null) c.disconnect();
            }
        }
        return null;
    }

    static String readAll(InputStream is) throws Exception {
        BufferedReader r = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(512);
        String ln;
        while ((ln = r.readLine()) != null) sb.append(ln);
        r.close();
        return sb.toString();
    }
}
