package com.doubao.chanlun;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 强榜 T+1 三档对照快照——让「入榜日那张快照」能回答「第二天走没走坏」。
 *
 * 背景：pullback.json / shouyin.json 是入榜日（d0）收盘快照，强榜页打开看到的全是 d0 的价。
 * 用户真正要看的是对照日（T+1）这一天三个时点：早盘 10:00、午盘 11:35、收盘 15:05，
 * 每档涨跌/量比/换手，并标记「收最低」「破 MA5」。只读观察陈列，不进首选、不出买卖点。
 *
 * 取数：腾讯批量行情（与 /api/quote、Live 同源同字段位置），qtRaw 复用 Serve。
 * 入榜清单读 assets/pullback.json + shouyin.json；落盘 data/strong_overlay.json（单文件覆盖三档）。
 *
 * 口径与边界（改一处等于改两处，前端按同一口径渲染）：
 *   ① 破 MA5 第一版为「相对入榜日 MA5」近似：MA5_0 = price0/(1+ma5d0/100)，快照价 < MA5_0 即标。
 *      未接当日日线精算（T+1 当日 MA5 需近 5 根已收盘日线），后续接日线缓存再升级。
 *   ② 收最低仅收盘档判：收盘价 ≈ 当日最低（误差 0.5% 内）；早盘/午盘是盘中时点，不判收最低。
 *   ③ 缺数留 —— 不补 0、不用旧缓存冒充当日；取不到行情的票不写进行。
 *   ④ 盘中档依赖 PC 服务开着；服务没开的时点该档保持 pending，可用手动补抓接口兜底。
 *   ⑤ 周末/节假日不抓（无交易日历，用周一~周五 + 窗口近似，宁可缺一档不造一档）。
 */
public final class StrongOverlay {

    static volatile Path ASSETS = null, DATA = null;
    static volatile String date = "";
    static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    static final DateTimeFormatter YMD = DateTimeFormatter.ofPattern("yyyyMMdd");

    static final String[] SLOTS = {"morning", "noon", "close"};
    static final String FILE = "strong_overlay.json";

    static final double LOW_CLOSE_TOL = 0.005;   // 收盘价贴近当日最低 0.5% 内

    // 次日承接分层阈值（仅收盘档定性；早盘/午盘为盘中暂态，不贴结论）。
    // 口径单点维护，前端/手机端只渲染；回测 edge 未通过前只做观察，不进首选、不出买卖点。
    static final double T_STRONG = 3.0;    // 未破MA5 且 ≥+3% → 走强
    static final double T_FLAT = -3.0;     // 未破MA5 且 (-3%, 0) → 小阴；≤-3% → 偏弱
    static final double T_BROKEN = -7.0;   // 破MA5 且（收最低 或 ≤-7%）→ 走坏，否则破位

    /**
     * 次日承接分层（收盘档）。返回档位码：
     * strong 走强 / hold 稳住 / flat 小阴 / down 偏弱 / weak 破位 / broken 走坏。
     * 缺数（未收盘档）调用方应置 NULL，不要拿盘中价套这套规则。
     */
    static String classify(double chgp, boolean brkMa5, boolean lowClose) {
        if (brkMa5) {
            return (lowClose || chgp <= T_BROKEN) ? "broken" : "weak";
        }
        if (chgp >= T_STRONG) return "strong";
        if (chgp >= 0) return "hold";
        if (chgp > T_FLAT) return "flat";
        return "down";
    }

    public static void setDirs(Path assets, Path dataDir) {
        if (assets != null) ASSETS = assets;
        if (dataDir != null) DATA = dataDir;
    }

    public static String date() { return date; }

    public static void start(final Path assets, final Path dataDir) {
        setDirs(assets, dataDir);
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try { Thread.sleep(8000); } catch (InterruptedException e) { return; }
                while (true) {
                    try { tick(); } catch (Throwable e) {
                        System.err.println("OVERLAY 线程出错: " + e);
                    }
                    try { Thread.sleep(60000L); } catch (InterruptedException e) { return; }
                }
            }
        }, "strong-overlay");
        t.setDaemon(true);
        t.start();
    }

    /** 当前应抓的档（工作日窗口内）；窗口外返回 null。 */
    static String dueSlot() {
        LocalDate now = LocalDate.now();
        DayOfWeek w = now.getDayOfWeek();
        if (w == DayOfWeek.SATURDAY || w == DayOfWeek.SUNDAY) return null;
        LocalTime t = LocalTime.now();
        if (!t.isBefore(LocalTime.of(10, 0)) && t.isBefore(LocalTime.of(11, 20))) return "morning";
        if (!t.isBefore(LocalTime.of(11, 35)) && t.isBefore(LocalTime.of(12, 50))) return "noon";
        if (!t.isBefore(LocalTime.of(15, 5))) return "close";
        return null;
    }

    static void tick() {
        String slot = dueSlot();
        if (slot == null) return;
        JSONObject ov = read();
        JSONObject st = ov.optJSONObject("status");
        if (st != null && "ready".equals(st.optString(slot, ""))) return;  // 本档已落盘，不重复抓
        capture(slot, ov);
    }

    /** 手动补抓（/api/strong/overlay?slot=close）：接口立刻返回，结果看 status。 */
    public static boolean requestCapture(String slot) {
        if (slot == null || slot.isEmpty()) slot = dueSlot();
        if (slot == null) slot = "close";
        if (!validSlot(slot)) return false;
        if (!RUNNING.compareAndSet(false, true)) return false;
        final String s = slot;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try { capture(s, read()); } catch (Throwable e) {
                    System.err.println("OVERLAY 手动补抓失败: " + e);
                } finally { RUNNING.set(false); }
            }
        }, "strong-overlay-manual");
        t.setDaemon(true);
        t.start();
        return true;
    }

    static boolean validSlot(String s) {
        for (String x : SLOTS) if (x.equals(s)) return true;
        return false;
    }

    /** 读回已落盘的 overlay（冷启动恢复三档）；缺文件返回空壳。 */
    public static JSONObject read() {
        JSONObject ov = new JSONObject();
        if (DATA == null) return ov;
        try {
            Path p = DATA.resolve(FILE);
            if (Files.isRegularFile(p)) {
                JSONObject d = new JSONObject(new String(
                        Files.readAllBytes(p), StandardCharsets.UTF_8));
                ov = d;
            }
        } catch (Throwable ignore) {
        }
        if (!ov.has("status")) ov.put("status", new JSONObject());
        if (!ov.has("slots")) ov.put("slots", new JSONObject());
        return ov;
    }

    /** 收集入榜清单：code -> {price0, ma5d0}，并返回入榜日 d0。 */
    static Map<String, double[]> watchList(String[] d0) {
        Map<String, double[]> m = new HashMap<String, double[]>();
        if (ASSETS == null) return m;
        String[] files = {"pullback.json", "shouyin.json"};
        for (String f : files) {
            try {
                Path p = ASSETS.resolve(f);
                if (!Files.isRegularFile(p)) continue;
                JSONObject d = new JSONObject(new String(
                        Files.readAllBytes(p), StandardCharsets.UTF_8));
                if (d0[0].isEmpty()) d0[0] = d.optString("day", "");
                JSONArray rows = d.optJSONArray("rows");
                for (int i = 0; rows != null && i < rows.length(); i++) {
                    JSONObject r = rows.optJSONObject(i);
                    if (r == null) continue;
                    String c = r.optString("code", "");
                    if (!c.matches("\\d{6}")) continue;
                    double price0 = r.optDouble("price", 0);
                    double ma5d0 = r.optDouble("ma5d", 0);
                    m.put(c, new double[]{price0, ma5d0});
                }
            } catch (Throwable ignore) {
            }
        }
        return m;
    }

    static void capture(String slot, JSONObject ov) {
        String[] d0 = {ov.optString("d0", "")};
        Map<String, double[]> watch = watchList(d0);
        if (watch.isEmpty()) {
            System.err.println("OVERLAY 入榜清单为空，本次不抓");
            return;
        }
        List<String> codes = new ArrayList<String>(watch.keySet());
        Map<String, String[]> q = Serve.qtRaw(codes);

        JSONObject rows = new JSONObject();
        int got = 0;
        for (Map.Entry<String, double[]> e : watch.entrySet()) {
            String c = e.getKey();
            String[] f = q.get(Data.mkt(c) + c);
            if (f == null || f.length <= 49) continue;
            String ps = f[3];
            if (ps == null || ps.isEmpty() || "0.00".equals(ps)) continue;
            double p = num(ps);
            if (p <= 0) continue;
            double chgp = num(f[32]);
            double vr = num(f[49]);
            double turn = num(f[38]);
            double o = num(f[5]);
            double h = num(f[33]);
            double lo = num(f[34]);
            double price0 = e.getValue()[0];
            double ma5d0 = e.getValue()[1];
            double ma5_0 = price0 > 0 ? price0 / (1 + ma5d0 / 100.0) : 0;
            boolean brkMa5 = ma5_0 > 0 && p < ma5_0;
            JSONObject r = new JSONObject();
            r.put("p", round2(p));
            r.put("chgp", round2(chgp));
            r.put("vr", round2(vr));
            r.put("turn", round2(turn));
            if (o > 0) r.put("o", round2(o));
            if (h > 0) r.put("h", round2(h));
            if (lo > 0) r.put("lo", round2(lo));
            r.put("brkMa5", brkMa5);
            if ("close".equals(slot) && lo > 0) {
                boolean lowClose = Math.abs(p - lo) / lo <= LOW_CLOSE_TOL;
                r.put("lowClose", lowClose);
                // 仅收盘定稿后给承接分层；盘中档不贴定性结论
                r.put("ovTier", classify(chgp, brkMa5, lowClose));
            } else {
                r.put("lowClose", JSONObject.NULL);
                r.put("ovTier", JSONObject.NULL);
            }
            rows.put(c, r);
            got++;
        }
        if (got == 0) {
            System.err.println("OVERLAY 本档命中 0 只，不落盘");
            return;
        }

        String today = LocalDate.now().format(YMD);
        JSONObject slotObj = new JSONObject();
        slotObj.put("ts", System.currentTimeMillis());
        slotObj.put("n", got);
        slotObj.put("rows", rows);

        JSONObject slots = ov.optJSONObject("slots");
        if (slots == null) slots = new JSONObject();
        slots.put(slot, slotObj);
        ov.put("slots", slots);

        JSONObject st = ov.optJSONObject("status");
        if (st == null) st = new JSONObject();
        st.put(slot, "ready");
        ov.put("status", st);

        if (!d0[0].isEmpty()) ov.put("d0", d0[0]);
        ov.put("date", today);
        ov.put("ver", 1);
        ov.put("note", "破MA5=相对入榜日MA5近似；收最低=收盘价≈当日最低(0.5%内)；ovTier=收盘档承接分层；缺数留空不补0");

        write(ov);
        date = today;
        System.out.println("OVERLAY [" + slot + "] " + got + "/" + watch.size()
                + " -> " + FILE);
    }

    static void write(JSONObject ov) {
        if (DATA == null) return;
        try {
            Files.createDirectories(DATA);
            Path p = DATA.resolve(FILE);
            Path tmp = DATA.resolve(FILE + ".tmp");
            Files.write(tmp, ov.toString().getBytes(StandardCharsets.UTF_8));
            Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING);
        } catch (Throwable e) {
            System.err.println("OVERLAY 落盘失败: " + e);
        }
    }

    static double num(String s) {
        if (s == null) return 0;
        try { return Double.parseDouble(s.trim()); } catch (Throwable e) { return 0; }
    }

    static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
