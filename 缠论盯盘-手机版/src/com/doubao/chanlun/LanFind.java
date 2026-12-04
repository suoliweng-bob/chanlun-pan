package com.doubao.chanlun;

import android.content.Context;
import android.net.DhcpInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 自动找电脑面板：不用手抄 IP。
 *
 * 做法：拿到手机在 WiFi 里的地址与网关，推出所在 /24 网段，
 * 对 1~254 并发探 8899 端口的 /ver（不是我们的服务会立刻被拒，很快），
 * 命中后再用 /wr.json 里是否含 "ver" 复核一次，避免同端口别的程序误判。
 *
 * 全流程 2~5 秒，只在用户点「自动找」或点「战法表更新」且地址为空时触发，
 * 不会在后台静默扫网段。
 */
public class LanFind {

    public static final int PORT = 8899;
    private static final int THREADS = 48;
    private static final int CONNECT_MS = 260;
    private static final int READ_MS = 500;

    /** 上次扫描的一句话说明，给人看 */
    public static volatile String lastDbg = "";
    private static volatile boolean busy = false;

    public interface Cb {
        /** base 形如「http://<电脑局域网IP>:8899」（端口固定 8899，IP 现场扫出来）；没找到为 null */
        void on(String base, String dbg);
    }

    /** 异步找人，回调在主线程 */
    public static void find(final Context c, final Cb cb) {
        final Context app = c.getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                final String base = findSync(app, 9000);
                final String dbg = lastDbg;
                if (cb == null) return;
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override public void run() { cb.on(base, dbg); }
                });
            }
        }, "lan-find").start();
    }

    /** 同步找人；base 为 null 表示没找到。会阻塞，别在主线程调 */
    public static String findSync(Context c, long budgetMs) {
        if (busy) {
            lastDbg = "上一次还在找，等一下";
            return null;
        }
        busy = true;
        long t0 = System.currentTimeMillis();
        String hit;
        List<String> pfx;
        int total = 0;
        try {
            pfx = prefixes(c);
            List<String> hosts = new ArrayList<String>();
            for (String p : pfx) {
                for (int i = 1; i <= 254; i++) hosts.add(p + i);
            }
            total = hosts.size();
            hit = scan(hosts, budgetMs);
        } catch (Throwable t) {
            pfx = new ArrayList<String>();
            hit = null;
        } finally {
            busy = false;
        }
        long ms = System.currentTimeMillis() - t0;
        lastDbg = (pfx.isEmpty() ? "没拿到手机在 WiFi 里的网段（是否连的是移动数据？）"
                : "扫了 " + pfx.size() + " 个网段 / " + total + " 个地址，" + (ms / 1000.0) + " 秒")
                + (hit == null ? "，没找到 8899 服务" : "，找到 " + hit);
        return hit == null ? null : ("http://" + hit + ":" + PORT);
    }

    private static String scan(List<String> hosts, long budgetMs) {
        final AtomicReference<String> found = new AtomicReference<String>(null);
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        for (final String h : hosts) {
            pool.submit(new Runnable() {
                @Override public void run() {
                    if (found.get() != null) return;
                    if (probe(h)) found.compareAndSet(null, h);
                }
            });
        }
        pool.shutdown();
        try {
            pool.awaitTermination(budgetMs, TimeUnit.MILLISECONDS);
        } catch (Throwable ignore) { }
        try { pool.shutdownNow(); } catch (Throwable ignore) { }
        return found.get();
    }

    /** 一个地址是不是我们的服务 */
    private static boolean probe(String host) {
        String base = "http://" + host + ":" + PORT;
        String v = get(base + "/ver", CONNECT_MS, READ_MS, 256);
        if (v != null) {
            // 别的程序也可能占 8899，用 wr.json 的结构复核
            String w = get(base + "/wr.json", CONNECT_MS + 200, READ_MS + 300, 4096);
            if (w != null && w.contains("\"ver\"")) return true;
        }
        String t = get(base + "/tactics.json", CONNECT_MS, READ_MS, 400);
        return t != null && t.contains("\"passed\"");
    }

    private static String get(String u, int ct, int rt, int max) {
        HttpURLConnection cn = null;
        try {
            cn = (HttpURLConnection) new URL(u).openConnection();
            cn.setConnectTimeout(ct);
            cn.setReadTimeout(rt);
            cn.setRequestProperty("User-Agent", "chanlun-lanfind");
            cn.setRequestProperty("Connection", "close");
            if (cn.getResponseCode() != 200) return null;
            InputStream in = cn.getInputStream();
            byte[] buf = new byte[max];
            int n = 0, k;
            while (n < max && (k = in.read(buf, n, max - n)) > 0) n += k;
            try { in.close(); } catch (Throwable ignore) { }
            return new String(buf, 0, n, "UTF-8");
        } catch (Throwable t) {
            return null;
        } finally {
            if (cn != null) { try { cn.disconnect(); } catch (Throwable ignore) { } }
        }
    }

    /** 手机可能所在的 /24 网段前缀，如 192.168.2.  取本机地址 + 网关 + 各网卡 */
    static List<String> prefixes(Context c) {
        Set<String> set = new LinkedHashSet<String>();
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                DhcpInfo d = wm.getDhcpInfo();
                if (d != null) {
                    add(set, d.ipAddress);
                    add(set, d.gateway);
                }
            }
        } catch (Throwable ignore) { }
        try {
            Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
            while (en != null && en.hasMoreElements()) {
                NetworkInterface ni = en.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                Enumeration<InetAddress> as = ni.getInetAddresses();
                while (as.hasMoreElements()) {
                    InetAddress a = as.nextElement();
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) {
                        byte[] b = a.getAddress();
                        if (b != null && b.length == 4) {
                            set.add(((b[0] & 0xff)) + "." + (b[1] & 0xff) + "." + (b[2] & 0xff) + ".");
                        }
                    }
                }
            }
        } catch (Throwable ignore) { }
        return new ArrayList<String>(set);
    }

    /** Android 的 DhcpInfo 是小端 int，低位是第 1 段 */
    private static void add(Set<String> set, int ip) {
        if (ip == 0) return;
        String s = (ip & 0xff) + "." + ((ip >> 8) & 0xff) + "." + ((ip >> 16) & 0xff) + ".";
        set.add(s);
    }

    /** 当前地址算出来的 base（没填地址返回空串） */
    public static String baseOf(String wrUrl) {
        if (wrUrl == null) return "";
        String u = wrUrl.trim();
        int i = u.lastIndexOf('/');
        return i <= 8 ? u : u.substring(0, i);
    }
}
