package com.doubao.chanlun;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * 本地盯盘服务（P21）——零依赖版。
 *
 * 干两件事：每 N 秒跑一轮 Runner（同源算法），再把这轮的 view.json 挂到
 * http://127.0.0.1:8898 上。页面用 http 打开，浏览器才给通知权限。
 *
 * 只用 java.base 的 ServerSocket 手写极简 HTTP，不碰 com.sun.net.httpserver，
 * 这样 Temurin 的 jre（裁过的运行时）也一定能跑，Windows 侧连 Python 都不需要。
 *
 *   java -cp "core\out;core\json.jar" com.doubao.chanlun.Serve <root> [间隔秒] [端口] [norun]
 */
public class Serve {

    static final Object LK = new Object();
    static volatile int V = 0;          // 数据版本号，前端靠它判断要不要重拉
    static volatile int CYCLE = 0;      // 已成功跑过几轮
    static volatile int NEXT = 0;       // 距下一轮还有几秒（-1 = 不自动跑）
    static volatile byte[] DATA = null; // 精简后的视图
    static volatile String ERR = "";
    static volatile long LAST_MS = 0;
    static volatile boolean STOP = false;
    static volatile Process CUR;

    static Path root, dataDir, webDir, assets;
    static String pool;
    static int interval = 30;
    static String javaBin, classpath;

    public static void main(String[] args) throws Exception {
        root = Paths.get(args.length > 0 ? args[0] : ".").toAbsolutePath().normalize();
        interval = args.length > 1 ? Integer.parseInt(args[1]) : 30;
        int port = args.length > 2 ? Integer.parseInt(args[2]) : 8898;
        boolean autoRun = !(args.length > 3 && "norun".equalsIgnoreCase(args[3]));

        dataDir = root.resolve("data");
        webDir = root.resolve("web");
        assets = root.resolve("assets");
        if (!Files.isDirectory(assets)) {
            System.out.println("缺 assets 目录：" + assets);
            System.out.println("把手机端 assets 整个拷到 pc-panel\\assets\\");
            System.exit(2);
        }
        Files.createDirectories(dataDir);
        setupLog(dataDir);

        String jh = System.getProperty("java.home");
        boolean win = System.getProperty("os.name", "").toLowerCase().contains("win");
        javaBin = Paths.get(jh, "bin", win ? "java.exe" : "java").toString();
        classpath = root.resolve("core/out") + File.pathSeparator + root.resolve("core/json.jar");
        pool = readPool();

        System.out.println("缠论盯盘 · 本地服务");
        System.out.println("  根目录 " + root);
        System.out.println("  java   " + javaBin);
        System.out.println("  池子   " + pool.replace("\n", " "));
        System.out.println("  间隔   " + (autoRun ? interval + " 秒" : "不自动跑（只看快照）"));

        // 先塞一份盘上已有的视图，页面不用等第一轮
        loadView(false);

        if (autoRun) {
            Thread w = new Thread(Serve::worker, "runner");
            w.setDaemon(true);
            w.start();
            Thread c = new Thread(Serve::clock, "clock");
            c.setDaemon(true);
            c.start();
        } else {
            NEXT = -1;
            if (DATA != null) V = 1;
        }

        ServerSocket ss = new ServerSocket();
        ss.setReuseAddress(true);
        ss.bind(new InetSocketAddress("127.0.0.1", port));   // 只绑本机，不对外
        System.out.println("服务已起：http://127.0.0.1:" + port + "/");
        System.out.flush();

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            STOP = true;
            Process p = CUR;
            if (p != null) p.destroy();
        }));

        while (!STOP) {
            try {
                final Socket s = ss.accept();
                Thread t = new Thread(() -> handle(s), "http");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (!STOP) System.out.println("accept: " + e.getMessage());
            }
        }
        ss.close();
    }

    /** 服务是隐藏窗口跑的，看不见输出。把 stdout/stderr 同写到 data/serve.log，出问题能翻。 */
    static void setupLog(Path dataDir) {
        try {
            Path f = dataDir.resolve("serve.log");
            if (Files.exists(f) && Files.size(f) > 2L * 1024 * 1024) Files.delete(f);
            final OutputStream fo = Files.newOutputStream(f,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.WRITE);
            PrintStream orig = System.out;
            PrintStream ps = new PrintStream(new TeeStream(orig, fo), true, "UTF-8");
            System.setOut(ps);
            System.setErr(ps);
        } catch (Exception e) {
            System.out.println("日志文件写不了（不影响跑）：" + e.getMessage());
        }
    }

    static class TeeStream extends OutputStream {
        final OutputStream a, b;

        TeeStream(OutputStream a, OutputStream b) {
            this.a = a;
            this.b = b;
        }

        public void write(int c) throws IOException {
            try {
                a.write(c);
            } catch (Exception ignored) {
            }
            b.write(c);
        }

        public void write(byte[] buf, int off, int len) throws IOException {
            try {
                a.write(buf, off, len);
            } catch (Exception ignored) {
            }
            b.write(buf, off, len);
        }

        public void flush() throws IOException {
            try {
                a.flush();
            } catch (Exception ignored) {
            }
            b.flush();
        }
    }

    static String readPool() {
        try {
            Path p = root.resolve("pool.txt");
            if (Files.isRegularFile(p)) {
                String s = new String(Files.readAllBytes(p), StandardCharsets.UTF_8).trim();
                if (!s.isEmpty()) return s;
            }
        } catch (IOException ignored) {
        }
        return "300118:observe:0\n002129:observe:0\n600519:observe:0";
    }

    static void clock() {
        while (!STOP) {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                return;
            }
            if (NEXT > 0) NEXT--;
        }
    }

    static void worker() {
        while (!STOP) {
            long t0 = System.currentTimeMillis();
            boolean ok = runOnce();
            LAST_MS = System.currentTimeMillis() - t0;
            int wait = ok ? interval : Math.min(10, interval);
            NEXT = wait;
            for (int i = 0; i < wait && !STOP; i++) {
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
    }

    static boolean runOnce() {
        List<String> cmd = new ArrayList<>(Arrays.asList(
                javaBin, "-Dfile.encoding=UTF-8", "-cp", classpath,
                "com.doubao.chanlun.Runner",
                dataDir.toString(), assets.toString(), pool, "auto"));
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.directory(root.toFile());
            pb.redirectErrorStream(true);
            Process p = pb.start();
            CUR = p;
            String okLine = null;
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
            String ln;
            while ((ln = r.readLine()) != null) {
                System.out.println("  | " + ln);
                if (ln.startsWith("OK ")) okLine = ln;
            }
            r.close();
            boolean done = p.waitFor(900, TimeUnit.SECONDS);
            CUR = null;
            if (!done) {
                p.destroy();
                ERR = "Runner 超时（900 秒）";
                return false;
            }
            if (p.exitValue() != 0 || okLine == null) {
                ERR = "Runner 退出码 " + p.exitValue();
                System.out.println("[runner] 失败 " + ERR);
                return false;
            }
            if (!loadView(true)) {
                ERR = "读不到 data/view.json";
                return false;
            }
            synchronized (LK) {
                V++;
                CYCLE++;
                ERR = "";
            }
            System.out.println("[runner] OK " + okLine.substring(3));
            return true;
        } catch (Exception e) {
            CUR = null;
            ERR = "启动失败：" + e.getMessage();
            System.out.println("[runner] " + ERR);
            return false;
        }
    }

    static boolean loadView(boolean required) {
        Path v = dataDir.resolve("view.json");
        if (!Files.isRegularFile(v)) {
            if (required) System.out.println("没有 " + v);
            return false;
        }
        try {
            DATA = Files.readAllBytes(v);
            return DATA.length > 100;
        } catch (IOException e) {
            return false;
        }
    }

    /* ---------------- 极简 HTTP ---------------- */

    static void handle(Socket s) {
        try {
            s.setSoTimeout(10000);
            InputStream in = new BufferedInputStream(s.getInputStream());
            String line = readLine(in);
            if (line == null) return;
            String[] parts = line.split(" ");
            if (parts.length < 2) return;
            String method = parts[0];
            String path = parts[1];
            String h;
            while ((h = readLine(in)) != null && !h.isEmpty()) {
                // 吃掉请求头
            }
            if (!"GET".equals(method) && !"HEAD".equals(method)) {
                send(s, "405 Method Not Allowed", "text/plain; charset=utf-8",
                        "只支持 GET".getBytes(StandardCharsets.UTF_8));
                return;
            }
            int q = path.indexOf('?');
            if (q >= 0) path = path.substring(0, q);
            path = URLDecoder.decode(path, "UTF-8");

            if ("/favicon.ico".equals(path)) {
                send(s, "204 No Content", null, new byte[0]);
                return;
            }
            if ("/api/version".equals(path)) {
                String js = "{\"v\":" + V + ",\"cycle\":" + CYCLE + ",\"next\":" + NEXT
                        + ",\"err\":" + J(ERR) + ",\"ms\":" + LAST_MS + "}";
                send(s, "200 OK", "application/json; charset=utf-8", js.getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/panel".equals(path)) {
                byte[] d = DATA;
                if (d == null) {
                    send(s, "503 Service Unavailable", "application/json; charset=utf-8",
                            "{\"rows\":[],\"idx\":[],\"market\":{},\"err\":\"还没跑完第一轮\"}"
                                    .getBytes(StandardCharsets.UTF_8));
                    return;
                }
                send(s, "200 OK", "application/json; charset=utf-8", d);
                return;
            }

            Path fp;
            if ("/".equals(path) || "/app.html".equals(path)) {
                fp = webDir.resolve("index.html");
            } else {
                fp = webDir.resolve(path.substring(1)).normalize();
            }
            if (!fp.startsWith(webDir) || !Files.isRegularFile(fp)) {
                send(s, "404 Not Found", "text/plain; charset=utf-8", "not found".getBytes(StandardCharsets.UTF_8));
                return;
            }
            send(s, "200 OK", ctype(fp.getFileName().toString()), Files.readAllBytes(fp));
        } catch (Exception e) {
            // 单次请求出错不影响服务
        } finally {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }

    static String ctype(String name) {
        String n = name.toLowerCase();
        if (n.endsWith(".html")) return "text/html; charset=utf-8";
        if (n.endsWith(".css")) return "text/css; charset=utf-8";
        if (n.endsWith(".js")) return "application/javascript; charset=utf-8";
        if (n.endsWith(".json")) return "application/json; charset=utf-8";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".svg")) return "image/svg+xml";
        if (n.endsWith(".ico")) return "image/x-icon";
        return "application/octet-stream";
    }

    static void send(Socket s, String status, String ctype, byte[] body) throws IOException {
        OutputStream o = s.getOutputStream();
        StringBuilder h = new StringBuilder();
        h.append("HTTP/1.1 ").append(status).append("\r\n");
        if (ctype != null) h.append("Content-Type: ").append(ctype).append("\r\n");
        h.append("Content-Length: ").append(body.length).append("\r\n");
        h.append("Cache-Control: no-store\r\n");
        h.append("Connection: close\r\n\r\n");
        o.write(h.toString().getBytes(StandardCharsets.UTF_8));
        o.write(body);
        o.flush();
    }

    static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') b.write(c);
        }
        if (c == -1 && b.size() == 0) return null;
        return new String(b.toByteArray(), StandardCharsets.UTF_8);
    }

    static String J(String s) {
        if (s == null) return "null";
        StringBuilder b = new StringBuilder("\"");
        for (char ch : s.toCharArray()) {
            switch (ch) {
                case '"':
                    b.append("\\\"");
                    break;
                case '\\':
                    b.append("\\\\");
                    break;
                case '\n':
                    b.append("\\n");
                    break;
                case '\r':
                    b.append("\\r");
                    break;
                case '\t':
                    b.append("\\t");
                    break;
                default:
                    if (ch < 0x20) b.append(String.format("\\u%04x", (int) ch));
                    else b.append(ch);
            }
        }
        return b.append('"').toString();
    }
}
