package com.doubao.chanlun;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * T-73：全市场现价扫描——让板块表自己回答"今天"。
 *
 * 为什么要有这个类。
 *
 * 板块表的 13 列全部来自产线快照（assets/boardhot.json，每交易日收盘后由
 * tools/gen_boardhot.py 生成），所以盘中打开页面，看到的 189 个板块全是**上一个交易日**的
 * 格局，只有点开某个板块才会现取成分行情。T-72 已经把"今日 vs 表内"放进了展开页，
 * 但那要一个个点开——用户真正要的是"扫一遍就知道今天谁在涨、谁在退"，这必须有一列
 * 属于今天的数，而且要能排序。
 *
 * 取数：腾讯批量行情，60 只一批，5194 个代码 = 87 个请求，10 线程并发实测 2~8.5 秒。
 * 走的是和 /api/bcomps 同一个源、同一套字段位置，所以两处的价必然是同一口径，
 * 不会出现"表格和展开页各说一套"。
 *
 * 三条边界：
 *   ① 成分有价数不足（缺批、大面积停牌）就**不出这个板块的今日值**，而不是用残缺样本算中位。
 *      仿佛缺数据时给个空比给个错数好——中位数对样本敏感，缺 30% 就能把名次翻转。
 *   ② 行情时点没变（夜里、周末、收盘后）就退到 10 分钟一轮，不空转 87 个请求。
 *   ③ 上涨占比的分母用**成分总数**（含停牌），和产线 gen_boardhot 的 up 同一口径；
 *      用"有价只数"当分母会让停牌多的板块虚高。
 */
public final class Live {

    /** 一个板块的当日汇总。m1/up 的单位和 boardhot 一致：百分数。 */
    public static final class Agg {
        public final double m1, up, amt;
        public final int comp, priced;
        Agg(double m1, double up, double amt, int comp, int priced) {
            this.m1 = m1; this.up = up; this.amt = amt; this.comp = comp; this.priced = priced;
        }
    }

    private static volatile boolean ok = false;
    private static volatile String qt = "";       // 行情时点 yyyyMMddHHmmss（交易所给的，不是本地时钟）
    private static volatile long at = 0;          // 本地扫完的时刻
    private static volatile int nPx = 0, nReq = 0, nFail = 0;
    private static volatile Map<String, Agg> agg = Collections.emptyMap();

    public static boolean ok() { return ok; }
    public static String qt() { return qt; }
    public static long at() { return at; }
    public static int nPx() { return nPx; }
    public static int nFail() { return nFail; }
    public static int nReq() { return nReq; }

    /** 板块当日汇总；没跑到或样本不足返回 null（调用方必须处理，不许当 0）。 */
    public static Agg get(String board) {
        if (board == null) return null;
        return agg.get(board);
    }

    public static String day() {
        return qt.length() >= 8 ? qt.substring(0, 8) : "";
    }

    /** 给 /api/board 用的元信息：前端据此判断这一列是不是可信、是不是收盘价。 */
    public static void putMeta(JSONObject o) {
        o.put("lok", ok);
        if (!qt.isEmpty()) o.put("lqt", qt);
        o.put("ln", nPx);
        if (nFail > 0) o.put("lfail", nFail);
    }

    /** 起一个守护线程自己转。不挂在 Serve 的轮次里：一轮结构重算十几秒，
     *  行情扫描是另一件事，绑在一起会互相拖。
     *  先把上次落盘的快照读回来：服务刚起时主轮次可能已经跑完一轮，那一轮里这一列会是空的，
     *  而"刚重启"是最容易看到空表的时候。 */
    public static void start(final Path assets, final Path dataDir) {
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                loadFromDisk(dataDir);
                try { Thread.sleep(2500); } catch (InterruptedException e) { return; }
                while (true) {
                    long sleep = 180000L;
                    try {
                        String before = qt;
                        boolean trading = inSession();
                        // 非交易时段且已经有过一次成功扫描：不重复取数，睡长一点。
                        // 首次启动（qt 为空）无论如何先扫一次，否则夜里打开页面这一列全空。
                        if (!trading && !before.isEmpty()) {
                            sleep = 600000L;
                        } else {
                            refresh(assets);
                            save(dataDir);
                            // 时点没变 = 收盘后/休市，再快也是同一份数据
                            if (qt.equals(before)) sleep = 600000L;
                        }
                    } catch (Throwable e) {
                        System.err.println("LIVE 失败: " + e);
                        sleep = 60000L;      // 出错别闷头猛拉，退一分钟
                    }
                    try { Thread.sleep(sleep); } catch (InterruptedException e) { return; }
                }
            }
        }, "live-scan");
        t.setDaemon(true);
        t.start();
    }

    /** 集合竞价前 5 分钟到收盘后 20 分钟。只用于决定"要不要按交易时段勤扫"，
     *  不参与任何数值判断——交易日历这套东西在 PC 端没有，用时间窗近似就够。 */
    private static boolean inSession() {
        LocalTime n = LocalTime.now();
        return !n.isBefore(LocalTime.of(9, 5)) && !n.isAfter(LocalTime.of(15, 20));
    }

    /** 落盘。重启后能立刻有数，也方便事后核对"那一刻页面上的数是什么"。 */
    private static void save(Path dataDir) {
        if (dataDir == null || agg.isEmpty()) return;
        try {
            JSONObject o = new JSONObject();
            o.put("qt", qt);
            o.put("n", nPx);
            JSONObject b = new JSONObject();
            for (Map.Entry<String, Agg> e : agg.entrySet()) {
                Agg a = e.getValue();
                org.json.JSONArray r = new org.json.JSONArray();
                r.put(round2(a.m1)); r.put(round1(a.up)); r.put(round2(a.amt));
                r.put(a.comp); r.put(a.priced);
                b.put(e.getKey(), r);
            }
            o.put("b", b);
            Path dst = dataDir.resolve("live.json");
            Path tmp = dataDir.resolve("live.json.tmp");
            Files.write(tmp, o.toString().getBytes(StandardCharsets.UTF_8));
            Files.move(tmp, dst, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Throwable e) {
            System.err.println("LIVE 落盘失败: " + e);
        }
    }

    private static double round2(double v) { return Math.round(v * 100) / 100.0; }
    private static double round1(double v) { return Math.round(v * 10) / 10.0; }

    /** 只认当天的快照。Serve 起扫描线程时会读一次；Runner 在**子进程**里跑，
     *  内存里的 agg 与 Serve 那份毫无关系，所以每一轮 buildBoards 之前必须自己再读一次——
     *  否则板块段永远拿到空的 Live（T-73 第一版的坑：父进程扫完写盘了，子进程照样输出 lok=false）。隔了一天再读回来，等于把昨天的收盘价挂在"今日"这一列上——
     *  那一列存在的全部意义就是"今天的价"，宁可空着。 */
    public static void loadFromDisk(Path dataDir) {
        if (dataDir == null) return;
        try {
            Path p = dataDir.resolve("live.json");
            if (!Files.isRegularFile(p)) return;
            JSONObject o = new JSONObject(new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
            String q = o.optString("qt", "");
            String today = java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE);
            if (q.length() < 8 || !q.substring(0, 8).equals(today)) return;
            JSONObject b = o.optJSONObject("b");
            if (b == null) return;
            Map<String, Agg> m = new HashMap<String, Agg>();
            Iterator<?> it = b.keys();
            while (it.hasNext()) {
                String k = String.valueOf(it.next());
                org.json.JSONArray r = b.optJSONArray(k);
                if (r == null || r.length() < 5) continue;
                m.put(k, new Agg(r.optDouble(0), r.optDouble(1), r.optDouble(2), r.optInt(3), r.optInt(4)));
            }
            if (m.isEmpty()) return;
            agg = m;
            qt = q;
            nPx = o.optInt("n", 0);
            ok = true;
        } catch (Throwable e) {
            System.err.println("LIVE 读快照失败: " + e);
        }
    }

    private static void refresh(Path assets) {
        Map<String, List<String>> byBoard = new HashMap<String, List<String>>();
        List<String> all = new ArrayList<String>();
        try {
            Path p = assets.resolve("board.json");
            if (!Files.isRegularFile(p)) return;
            JSONObject o = new JSONObject(new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
            Iterator<?> it = o.keys();
            while (it.hasNext()) {
                String code = String.valueOf(it.next()).trim();
                String ind = o.optString(code, "").trim();
                if (code.length() != 6 || ind.isEmpty()) continue;
                List<String> a = byBoard.get(ind);
                if (a == null) { a = new ArrayList<String>(); byBoard.put(ind, a); }
                a.add(code);
                all.add(code);
            }
        } catch (Throwable e) {
            System.err.println("LIVE 读 board.json 失败: " + e);
            return;
        }
        if (all.isEmpty()) return;

        // 60 只一批：腾讯单请求的上限附近，再大容易被截断
        List<List<String>> parts = new ArrayList<List<String>>();
        for (int i = 0; i < all.size(); i += 60) {
            parts.add(all.subList(i, Math.min(i + 60, all.size())));
        }
        ExecutorService ex = Executors.newFixedThreadPool(10);
        Map<String, double[]> px = new HashMap<String, double[]>();   // code -> {涨幅, 成交额(亿)}
        String qtv = null;
        int fail = 0;
        List<Future<String>> fs = new ArrayList<Future<String>>();
        try {
            for (final List<String> part : parts) {
                fs.add(ex.submit(new java.util.concurrent.Callable<String>() {
                    @Override public String call() {
                        StringBuilder u = new StringBuilder("https://qt.gtimg.cn/q=");
                        for (int i = 0; i < part.size(); i++) {
                            if (i > 0) u.append(',');
                            u.append(Data.mkt(part.get(i))).append(part.get(i));
                        }
                        try {
                            return Data.http(u.toString(), null, "GBK", 3000, 6000);
                        } catch (Throwable e) {
                            return "";
                        }
                    }
                }));
            }
            for (int k = 0; k < fs.size(); k++) {
                String t;
                try { t = fs.get(k).get(); } catch (Throwable e) { t = ""; }
                if (t == null || t.trim().isEmpty()) { fail++; continue; }
                for (String line : t.split(";")) {
                    line = line.trim();
                    if (!line.startsWith("v_")) continue;
                    int eq = line.indexOf('=');
                    if (eq < 0) continue;
                    String[] f = line.substring(eq + 1).replace("\"", "").split("~");
                    if (f.length <= 49) continue;
                    if (qtv == null && f[30] != null && f[30].trim().length() >= 14) qtv = f[30].trim();
                    double p = Fmt.num(f[3]);
                    if (p <= 0) continue;                    // 停牌给 0：不是"跌到 0"，直接不给价
                    double ch = Fmt.num(f[32]);
                    double amt = Fmt.num(f[37]) / 1e4;        // 万元 → 亿
                    // 键必须是裸 6 位代码：腾讯那行是 v_sz000001，组里的成分是 000001，
                    // 直接拿 "sz000001" 去查会一条都命不中——聚合结果全空，但没有任何报错。
                    String cd = line.substring(2, eq);
                    if (cd.length() > 6) cd = cd.substring(cd.length() - 6);
                    px.put(cd, new double[]{ch, amt});
                }
            }
        } finally {
            ex.shutdown();
        }

        Map<String, Agg> m = new HashMap<String, Agg>();
        for (Map.Entry<String, List<String>> e : byBoard.entrySet()) {
            List<String> cs = e.getValue();
            List<Double> ch = new ArrayList<Double>();
            double amt = 0;
            int up = 0;
            for (int i = 0; i < cs.size(); i++) {
                double[] v = px.get(cs.get(i));
                if (v == null) continue;
                ch.add(v[0]);
                amt += v[1];
                if (v[0] > 0) up++;
            }
            // 样本不足就不出数：中位数对样本敏感，缺三成能把名次整个翻转
            if (ch.size() < 5 || ch.size() < cs.size() * 0.6) continue;
            Collections.sort(ch);
            int n = ch.size();
            double med = (n % 2 == 1) ? ch.get(n / 2)
                    : (ch.get(n / 2 - 1) + ch.get(n / 2)) / 2.0;
            m.put(e.getKey(), new Agg(med, up * 100.0 / cs.size(), amt, cs.size(), n));
        }

        nReq = parts.size();
        nFail = fail;
        nPx = px.size();
        System.err.println("LIVE 扫完 req=" + nReq + " fail=" + fail + " px=" + nPx
                + " 板块=" + m.size() + " qt=" + qtv);
        if (!m.isEmpty()) {
            agg = m;
            ok = true;
            at = System.currentTimeMillis();
            if (qtv != null) qt = qtv;
        }
    }
}
