package poc01;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * POC-01 取数并发压测（不进主干）。
 *
 * 问题：66 只票的日线串行拉要 66 × RTT ≈ 20 秒，这是首屏 16.6s 的大头。
 * 要回答：开几路线程合适，会不会被限流，第 5 轮是否衰减。
 *
 * 用法（在 pc-panel 目录）：
 *   java -cp poc/poc-01/out poc01.Bench [线程数列表] [轮数]
 *   默认线程 1,2,4,8，轮数 5
 *
 * 只发 GET 读，不写任何文件，不改线上数据。
 */
public class Bench {

    static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

    public static void main(String[] args) throws Exception {
        int[] levels = parseLevels(args.length > 0 ? args[0] : "1,2,4,8");
        int rounds = args.length > 1 ? Integer.parseInt(args[1]) : 5;

        List<String> codes = loadCodes(new File("data/cand.json"));
        if (codes.size() < 20) codes = loadCodes(new File("data/view.json"));
        System.out.println("票数=" + codes.size() + " 线程=" + Arrays.toString(levels) + " 轮数=" + rounds);
        System.out.println("任务=每票 1 次日线 GET（d.10jqka.com.cn，与线上 Data.kline 同一 URL）");
        System.out.println();

        System.out.printf("%-6s %-6s %-9s %-8s %-8s %-8s %-6s%n",
                "线程", "轮次", "总耗时ms", "P50ms", "P95ms", "最大ms", "失败");
        System.out.println("---------------------------------------------------------------");

        for (int th : levels) {
            for (int rd = 1; rd <= rounds; rd++) {
                Result r = runOnce(codes, th);
                System.out.printf("%-6d %-6d %-9d %-8d %-8d %-8d %-6d%n",
                        th, rd, r.totalMs, r.p50(), r.p95(), r.max(), r.fail);
                if (r.fail > 0) System.out.println("   失败原因 Top3: " + r.failReasons());
                Thread.sleep(800);   // 轮间留点间隔，别把限流算到下一档头上
            }
            System.out.println();
        }
    }

    static Result runOnce(List<String> codes, int threads) {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Callable<Object[]>> tasks = new ArrayList<Callable<Object[]>>();
        for (final String c : codes) {
            tasks.add(new Callable<Object[]>() {
                public Object[] call() {
                    long t = System.currentTimeMillis();
                    try {
                        get("https://d.10jqka.com.cn/v6/line/hs_" + c + "/01/last.js",
                                "https://stockpage.10jqka.com.cn/");
                        return new Object[]{System.currentTimeMillis() - t, 0};
                    } catch (Throwable e) {
                        return new Object[]{System.currentTimeMillis() - t, 1, tagOf(e)};
                    }
                }
            });
        }
        long t0 = System.currentTimeMillis();
        Result r = new Result();
        try {
            List<Future<Object[]>> fs = pool.invokeAll(tasks);
            for (Future<Object[]> f : fs) {
                Object[] x = f.get();
                r.lat.add(((Number) x[0]).longValue());
                if (((Number) x[1]).intValue() != 0) {
                    r.fail++;
                    String tag = x.length > 2 ? String.valueOf(x[2]) : "?";
                    Integer old = r.reason.get(tag);
                    r.reason.put(tag, old == null ? 1 : old + 1);
                }
            }
        } catch (Throwable e) {
            r.fail++;
        } finally {
            pool.shutdownNow();
        }
        r.totalMs = System.currentTimeMillis() - t0;
        return r;
    }

    static String tagOf(Throwable e) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return m.length() > 26 ? m.substring(0, 26) : m;
    }

    static String get(String url, String referer) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(5000);
        c.setReadTimeout(8000);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Referer", referer);
        c.setRequestProperty("Connection", "close");
        int code = c.getResponseCode();
        InputStream in = code == 200 ? c.getInputStream() : c.getErrorStream();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while (in != null && (n = in.read(b)) > 0) bo.write(b, 0, n);
        if (in != null) in.close();
        c.disconnect();
        if (code != 200) throw new Exception("http " + code);
        String s = new String(bo.toByteArray(), StandardCharsets.UTF_8);
        // 限流常以 200 + 极短正文的形式出现，必须看内容
        if (s.length() < 500) throw new Exception("body " + s.length() + "B");
        return s;
    }

    static List<String> loadCodes(File f) throws Exception {
        String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        List<String> out = new ArrayList<String>();
        // cand.json 的 d 是数组，每项第一元素是代码；view.json 是 {"code":"600519"}
        Matcher m = Pattern.compile("\\[\\s*\"(\\d{6})\"").matcher(s);
        while (m.find()) if (!out.contains(m.group(1))) out.add(m.group(1));
        if (out.isEmpty()) {
            m = Pattern.compile("\"code\"\\s*:\\s*\"(\\d{6})\"").matcher(s);
            while (m.find()) if (!out.contains(m.group(1))) out.add(m.group(1));
        }
        if (out.isEmpty()) throw new IllegalStateException("view.json 里没读到 code");
        return out;
    }

    static int[] parseLevels(String s) {
        String[] p = s.split(",");
        int[] a = new int[p.length];
        for (int i = 0; i < p.length; i++) a[i] = Integer.parseInt(p[i].trim());
        return a;
    }

    static class Result {
        long totalMs;
        int fail;
        final List<Long> lat = new ArrayList<Long>();
        final java.util.Map<String, Integer> reason = new java.util.HashMap<String, Integer>();

        int p50() { return pct(50); }
        int p95() { return pct(95); }
        int max() {
            long m = 0;
            for (long x : lat) m = Math.max(m, x);
            return (int) m;
        }

        int pct(double p) {
            if (lat.isEmpty()) return 0;
            List<Long> s = new ArrayList<Long>(lat);
            Collections.sort(s);
            int i = (int) Math.ceil(p / 100.0 * s.size()) - 1;
            return (int) (long) s.get(Math.max(0, Math.min(s.size() - 1, i)));
        }

        String failReasons() {
            StringBuilder sb = new StringBuilder();
            for (java.util.Map.Entry<String, Integer> e : reason.entrySet()) {
                sb.append(e.getKey()).append("×").append(e.getValue()).append("  ");
            }
            return sb.toString();
        }
    }
}
