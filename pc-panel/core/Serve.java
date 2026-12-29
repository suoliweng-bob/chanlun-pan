package com.doubao.chanlun;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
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
    // 版本变了就叫醒 SSE 线程，别让它等下一次 sleep 到点
    static final Object VCHG = new Object();
    /* 产品版本号（E11）。PC 端是一条独立版本线 v4.x，跟手机 App 的 11.x 不共用编号，
       两边的功能集合、发布节奏都不一样，硬合并只会让"这是哪个端的问题"更难问清。
       前端顶栏那个 "ver v12" 是**数据版本号**（每跑一轮 +1），跟这个不是一回事，
       容易看错，所以顶栏改叫"参数"，产品版本挪到设置页「关于」。 */
    static final String APP = "4.20.27";
    static final String BUILD = "20261229";
    static volatile int V = 0;          // 数据版本号，前端靠它判断要不要重拉
    static volatile int CYCLE = 0;      // 已成功跑过几轮
    static volatile int NEXT = 0;       // 距下一轮还有几秒（-1 = 不自动跑）
    static volatile byte[] DATA = null; // 精简后的视图
    static volatile String ERR = "";
    static volatile long LAST_MS = 0;
    static volatile boolean STOP = false;
    static volatile Process CUR;

    /* 更新检测短缓存（60s）：version.json 不常变，重复检查不重复联网；失败不写缓存 */
    static volatile org.json.JSONObject UPD_CACHE = null;
    static volatile long UPD_CACHE_AT = 0;
    static final long UPD_CACHE_TTL = 60_000L;

    /* B2 增量事件帧：当前在连的 SSE 连接。emit 新事件时遍历广播一条 ev 帧，
       前端并入本地事件流；版本号全量重拉仍是断线/漏帧兜底。单连接写失败不影响其他。 */
    static final List<Socket> SSE_CLIENTS = new CopyOnWriteArrayList<Socket>();

    /* ---- 扫描进度（T-45 / FR-124）----
       Runner 起的是独立进程，能看见的只有它往 stdout 打的 `STAGE i n 名称`。
       这里把最近一条记下来，配 t0/ms 算"跑到哪了、还剩多久"，前端据此画细进度条。 */
    static volatile boolean SCAN_RUN = false;
    static volatile long SCAN_T0 = 0;
    static volatile int SCAN_I = 0, SCAN_N = 0;
    static volatile String SCAN_NAME = "";
    static volatile boolean SCAN_CANCEL = false;

    static Path root, dataDir, webDir, assets;
    static volatile String pool;                 // 可被"加股票/移出"改，跑轮时在另一个线程读
    static volatile org.json.JSONObject NAMES;
    /** code -> 大写拼音首字母（离线由 tools/gen_pinyin.py 生成）；缺失时首字母搜索自动关闭 */
    static volatile org.json.JSONObject PY;    // 全市场 code->名称，启动载一次（5194 条 / 130KB）
    /** #742 名号对照：本机私有备注（data/seat_alias.json，不随包、不进库）；读不到为空表。只作名称陈列，不进选股/排序/打分 */
    static volatile org.json.JSONObject ALIAS;
    static final int POOL_MAX = 30;               // 每只票每轮要拉一遍 K 线；上限由 20 放宽到 30，若一轮跑到下一轮再压回（只调池上限，不改选股口径）
    // 手动"立刻跑一轮"要跨线程交接：主线程抢到、跑轮的线程释放。
    // ReentrantLock 只许持有者自己释放（第一版用它，结果每次都抛
    // IllegalMonitorStateException 把锁永久占死），Semaphore 才允许跨线程 release
    static final java.util.concurrent.Semaphore RUNLOCK = new java.util.concurrent.Semaphore(1);
    /** 池子读改写一把锁：add/remove 撞一起时，后写的会把先写的那只覆盖掉 */
    static final Object POOL_LOCK = new Object();
    /** pool.txt 的 mtime，用于发现"有人手改了文件" */
    static volatile long POOL_MT;
    /** 最近一轮实际用的池指纹（不是"现在的池"），前端靠它判断追平没有 */
    static volatile String USED_REV = "";
    static int interval = 30;
    static String javaBin, classpath;

    public static void main(String[] args) throws Exception {
        root = Paths.get(args.length > 0 ? args[0] : ".").toAbsolutePath().normalize();
        interval = args.length > 1 ? Integer.parseInt(args[1]) : 30;
        int port = args.length > 2 ? Integer.parseInt(args[2]) : 8898;
        boolean autoRun = !(args.length > 3 && "norun".equalsIgnoreCase(args[3]));

        dataDir = root.resolve("data");
        Logs.setDir(dataDir.toFile());
        webDir = root.resolve("web");
        assets = root.resolve("assets");
        if (!Files.isDirectory(assets)) {
            System.out.println("缺 assets 目录：" + assets);
            System.out.println("把手机端 assets 整个拷到 pc-panel\\assets\\");
            System.exit(2);
        }
        Files.createDirectories(dataDir);
        setupLog(dataDir);
        // T-73：全市场现价扫描自己转（守护线程，180 秒一轮，休市退到 10 分钟）。
        // 不放进主轮次：一轮结构重算十几秒，行情扫描 2~8 秒，绑在一起会互相拖。
        Live.start(assets, dataDir);
        // T-76：收盘资金扫描（新浪逐股，一日一次）。和 Live 一样自己转，不占主轮次。
        FlowScan.start(assets, dataDir);
        // T-77：龙虎榜当日扫描（东财三张表，18:40 后一次）。同 Live/FlowScan，自己转。
        LhbScan.start(assets, dataDir);
        // 强榜 T+1 三档对照（早盘 10:00 / 午盘 11:35 / 收盘 15:05），只读观察，自己转。
        StrongOverlay.start(assets, dataDir);
        // P2-a：在册票盘中轨迹累积 + 异动事件流（10 分钟一轮，交易时段采集；只读观察，不回写台账分层）。
        IntradayScan.start(assets, dataDir);

        String jh = System.getProperty("java.home");
        boolean win = System.getProperty("os.name", "").toLowerCase().contains("win");
        javaBin = Paths.get(jh, "bin", win ? "java.exe" : "java").toString();
        classpath = root.resolve("core/out") + File.pathSeparator + root.resolve("core/json.jar");
        pool = readPool();
        loadNames();
        loadPinyin();
        loadAlias();
        try {
            POOL_MT = Files.getLastModifiedTime(root.resolve("pool.txt")).toMillis();
        } catch (Throwable ignore) { }
        try {
            Path uf = root.resolve("data/pool_used.txt");
            if (Files.isRegularFile(uf)) {
                USED_REV = new String(Files.readAllBytes(uf), StandardCharsets.UTF_8).trim();
            }
        } catch (Throwable ignore) { }

        System.out.println("缠论盯盘 · 本地服务");
        System.out.println("  根目录 " + root);
        System.out.println("  java   " + javaBin);
        System.out.println("  池子   " + pool.replace("\n", " "));
        System.out.println("  间隔   " + (autoRun ? interval + " 秒" : "不自动跑（只看快照）"));

        // 先塞一份盘上已有的视图，页面不用等第一轮
        loadView(false);
        // T-97：重启后顶栏的「结构 hh:mm」不能空着。盘上那份 view.json 是什么时候写的，
        // 就是上一轮结构算完的时刻——用它起底，比显示"结构 —"诚实。
        try {
            Path vp = dataDir.resolve("view.json");
            if (Files.isRegularFile(vp)) STRUCT_AT = Files.getLastModifiedTime(vp).toMillis();
        } catch (Throwable ignore) { }
        // cycle 要接着 journal 的数往下走：内存计数重启归零的话，
        // 页面显示「第 0 轮」而事实源里已经到第 11 轮，排查时会以为丢了一整天
        CYCLE = lastJournalCycle();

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

        // 4.5.26：手机要从这台电脑取表，就得让服务对内网开口。默认仍然只绑本机，
        // 只有 data/lan.txt 明确写了开，才绑 0.0.0.0。写接口的来路校验照旧只认 127.0.0.1。
        boolean lan = false;
        try {
            Path lf = dataDir.resolve("lan.txt");
            if (Files.isRegularFile(lf)) {
                String t = new String(Files.readAllBytes(lf), StandardCharsets.UTF_8).trim().toLowerCase();
                lan = t.startsWith("1") || t.startsWith("on") || t.startsWith("true");
            }
        } catch (Throwable ignore) { }
        LAN_ON = lan;
        ServerSocket ss = new ServerSocket();
        ss.setReuseAddress(true);
        ss.bind(lan ? new InetSocketAddress("0.0.0.0", port) : new InetSocketAddress("127.0.0.1", port));
        System.out.println("服务已起：http://127.0.0.1:" + port + "/");
        System.out.println("  监听  " + (lan ? "0.0.0.0（已开局域网，手机可取表）" : "仅本机（手机取表要先打开局域网开关）"));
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

    /** 全市场代码→名称。读不到就当空表：搜索退化为只认 6 位代码，加票照样能用 */
    static void loadNames() {
        try {
            Path p = assets.resolve("names.json");
            if (!Files.isRegularFile(p)) return;
            org.json.JSONObject o = new org.json.JSONObject(
                    new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
            org.json.JSONObject n = o.optJSONObject("n");
            if (n != null && n.length() > 0) NAMES = n;
        } catch (Throwable t) {
            System.out.println("names.json 读不了（搜索将只认代码）：" + t.getMessage());
        }
    }

    static void loadPinyin() {
        try {
            Path p = assets.resolve("pinyin.json");
            if (!Files.isRegularFile(p)) return;
            org.json.JSONObject o = new org.json.JSONObject(
                    new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
            org.json.JSONObject m = o.optJSONObject("p");
            if (m != null && m.length() > 0) PY = m;
        } catch (Throwable t) {
            System.out.println("pinyin.json 读不了（首字母搜索关闭）：" + t.getMessage());
        }
    }

    /** #742：读本机私有名号表 data/seat_alias.json；任何异常降级空表，不影响席位主流程 */
    static void loadAlias() {
        try {
            Path p = dataDir.resolve("seat_alias.json");
            if (!Files.isRegularFile(p)) return;
            org.json.JSONObject o = new org.json.JSONObject(
                    new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
            org.json.JSONObject m = o.optJSONObject("map");
            if (m != null && m.length() > 0) ALIAS = m;
        } catch (Throwable t) {
            System.out.println("seat_alias.json 读不了（名号旁注关闭）：" + t.getMessage());
        }
    }

    static String pyOf(String code) {
        return PY == null ? "" : PY.optString(code, "");
    }

    /**
     * 写接口的来路校验。挡的是"浏览器里另一个网页顺手打 127.0.0.1"，不是本机程序——
     * 本机程序本来就有文件权限，拦不住也不必拦。
     *  · Origin 有值就必须是本机：跨源页面一定带 Origin，同源 POST 浏览器通常不带
     *  · Host 必须是 127.0.0.1 / localhost：防 DNS rebinding 把恶意域名解析到本机
     *  · Content-Type 必须是 application/json：不允许 text/plain，
     *    否则跨源页面能用"简单请求"绕开预检直接 POST 进来
     */
    static String writeGuard(String origin, String host, String ctype) {
        if (origin != null && !origin.isEmpty()
                && !(origin.startsWith("http://127.0.0.1") || origin.startsWith("http://localhost")
                     || origin.startsWith("http://[::1]"))) {
            return "跨站请求被拒（Origin " + origin + "）";
        }
        if (host != null && !host.isEmpty()) {
            String hp = host.startsWith("[") ? host.substring(0, Math.max(0, host.indexOf(']')) + 1)
                                            : host.split(":")[0];
            if (!(hp.equals("127.0.0.1") || hp.equals("localhost") || hp.equals("[::1]"))) {
                return "Host 不对（" + host + "）";
            }
        }
        if (ctype == null || ctype.toLowerCase().indexOf("application/json") < 0) {
            return "写接口要 Content-Type: application/json";
        }
        return null;
    }

    /** 池子内容指纹：前端靠它判断"这一轮用的池"是不是"我现在看到的池" */
    static String poolRev() {
        try {
            byte[] d = java.security.MessageDigest.getInstance("SHA-1")
                    .digest(pool.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 4; i++) b.append(String.format("%02x", d[i] & 0xff));
            return b.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    // ================= 池子增删 =================

    static String qp(String qs, String key) {
        for (String kv : (qs == null ? "" : qs).split("&")) {
            int e = kv.indexOf('=');
            if (e < 0) continue;
            if (!kv.substring(0, e).equals(key)) continue;
            try { return URLDecoder.decode(kv.substring(e + 1), "UTF-8"); }
            catch (Throwable t) { return kv.substring(e + 1); }
        }
        return "";
    }

    /** 手改 pool.txt 之后不用重启：每次取池子前比一下 mtime，变了就重读 */
    static void reloadPoolIfChanged() {
        try {
            Path f = root.resolve("pool.txt");
            if (!Files.isRegularFile(f)) return;
            long mt = Files.getLastModifiedTime(f).toMillis();
            if (mt == POOL_MT) return;
            POOL_MT = mt;
            String now = new String(Files.readAllBytes(f), StandardCharsets.UTF_8).trim();
            if (!now.equals(pool)) {
                pool = now;
                System.out.println("POOL 从文件重读（" + pool.split("\\n").length + " 行）");
            }
        } catch (Throwable ignore) { }
    }

    static List<String> poolLines() {
        reloadPoolIfChanged();
        List<String> out = new ArrayList<>();
        for (String ln : pool.split("\n")) {
            ln = ln.trim();
            if (!ln.isEmpty()) out.add(ln);
        }
        return out;
    }

    static boolean inPool(String code) {
        for (String ln : poolLines()) {
            if (ln.split(":")[0].equals(code)) return true;
        }
        return false;
    }

    static String poolErr(String msg) {
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("ok", false);
        o.put("err", msg);
        return o.toString();
    }

    /** 当前池子（带名字与分组），加/删成功也用它回包，前端一次拿到新状态 */
    /* T-81：入池理由。pool.txt 每行是 code:status:qty:group 四段，改分组那边是按
       p[0]+p[1]+p[2]+grp 重建整行的，塞第五段会被静默抹掉，所以理由单独落一个文件。
       只做加法：读不到就是没有理由，不影响任何既有逻辑。 */
    static java.nio.file.Path poolWhyPath() {
        return root.resolve("data/poolwhy.json");
    }

    static org.json.JSONObject poolWhyLoad() {
        try {
            java.nio.file.Path p = poolWhyPath();
            if (!java.nio.file.Files.isRegularFile(p)) return new org.json.JSONObject();
            String s2 = new String(java.nio.file.Files.readAllBytes(p), StandardCharsets.UTF_8);
            return s2.trim().isEmpty() ? new org.json.JSONObject() : new org.json.JSONObject(s2);
        } catch (Throwable t) { return new org.json.JSONObject(); }
    }

    static void poolWhySave(String code, String why) {
        if (why == null || why.trim().isEmpty()) return;
        try {
            org.json.JSONObject o = poolWhyLoad();
            org.json.JSONObject rec = new org.json.JSONObject();
            rec.put("d", today8());
            rec.put("why", why.length() > 200 ? why.substring(0, 200) : why);
            o.put(code, rec);
            java.nio.file.Path f = poolWhyPath();
            java.nio.file.Files.createDirectories(f.getParent());
            java.nio.file.Path tmp = f.resolveSibling("poolwhy.json.tmp");
            java.nio.file.Files.write(tmp, o.toString().getBytes(StandardCharsets.UTF_8));
            try {
                java.nio.file.Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (Exception e) {
                java.nio.file.Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Throwable t) { System.out.println("POOLWHY 写失败 " + t); }
    }

    static String poolOk() {
        org.json.JSONArray arr = new org.json.JSONArray();
        org.json.JSONObject whyMap = poolWhyLoad();
        for (String ln : poolLines()) {
            String[] p = ln.split(":");
            org.json.JSONObject x = new org.json.JSONObject();
            x.put("code", p[0]);
            x.put("name", NAMES == null ? "" : NAMES.optString(p[0], ""));
            x.put("status", p.length > 1 ? p[1] : "observe");
            x.put("group", p.length > 3 ? p[3] : "");
            org.json.JSONObject wr = whyMap.optJSONObject(p[0]);
            if (wr != null) x.put("why", wr.optString("why", ""));
            arr.put(x);
        }
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("ok", true);
        o.put("n", arr.length());
        o.put("max", POOL_MAX);
        o.put("rev", poolRev());
        o.put("pool", arr);
        return o.toString();
    }

    /** 落盘：先写临时文件再 rename，避免"写到一半断电"留下半只票 */
    static void poolWrite(List<String> lines) throws Exception {
        Path f = root.resolve("pool.txt");
        Path tmp = root.resolve("pool.txt.tmp");
        Files.write(tmp, (String.join("\n", lines) + "\n").getBytes(StandardCharsets.UTF_8));
        try {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
        }
        pool = String.join("\n", lines);
        try { POOL_MT = Files.getLastModifiedTime(f).toMillis(); } catch (Throwable ignore) { }
    }

    /**
     * 搜索：代码 > 名称 > 首字母，六层桶，出结果时跨桶去重。
     * 桶序即优先级：代码精确 / 代码前缀 / 名称精确 / 首字母前缀 / 名称包含 / 首字母包含。
     * 最后一层让"mt"也能命中贵州茅台（GZMT），不只认从第一个字开始打。
     */
    static String namesJson(String qs) {
        String q = qp(qs, "q").trim();
        int max = 8;
        try { max = Math.min(20, Math.max(1, Integer.parseInt(qp(qs, "n")))); } catch (Throwable ignore) { }

        org.json.JSONArray hits = new org.json.JSONArray();
        int total = 0;
        if (!q.isEmpty() && NAMES != null) {
            final String QU = q.toUpperCase();
            List<String> b0 = new ArrayList<>();   // 代码精确
            List<String> b1 = new ArrayList<>();   // 代码前缀
            List<String> b2 = new ArrayList<>();   // 名称精确
            List<String> b3 = new ArrayList<>();   // 首字母前缀
            List<String> b4 = new ArrayList<>();   // 名称包含
            List<String> b5 = new ArrayList<>();   // 首字母包含

            for (String code : NAMES.keySet()) {
                String nm = NAMES.optString(code, "");
                if (code.equals(q)) b0.add(code);
                else if (code.startsWith(q)) b1.add(code);
                if (!nm.isEmpty()) {
                    if (nm.equals(q)) b2.add(code);
                    else if (nm.contains(q)) b4.add(code);
                }
                String py = pyOf(code);
                if (!py.isEmpty()) {
                    if (py.startsWith(QU)) b3.add(code);
                    else if (py.contains(QU)) b5.add(code);
                }
            }

            Collections.sort(b0);
            Collections.sort(b1);
            // 名字命中的按名字长度排：搜"银行"时"XX银行"要排在"XX银行股份有限公司"前面
            b2.sort((a, b) -> a.compareTo(b));
            b4.sort((a, b) -> {
                int c = Integer.compare(NAMES.optString(a, "").length(), NAMES.optString(b, "").length());
                return c != 0 ? c : a.compareTo(b);
            });
            // 首字母短的在前面：打 gz 时 GZMT 要压在 GZMTJY 上面
            b3.sort((a, b) -> {
                int c = Integer.compare(pyOf(a).length(), pyOf(b).length());
                return c != 0 ? c : a.compareTo(b);
            });
            b5.sort((a, b) -> {
                int c = Integer.compare(pyOf(a).length(), pyOf(b).length());
                return c != 0 ? c : a.compareTo(b);
            });

            java.util.Set<String> seen = new java.util.HashSet<>();
            java.util.List<java.util.List<String>> buckets = Arrays.asList(b0, b1, b2, b3, b4, b5);
            for (java.util.List<String> bk : buckets) {
                for (String code : bk) {
                    if (!seen.add(code)) continue;   // 同一只票可能同时落进代码桶和名称桶
                    total++;
                    if (hits.length() < max) hits.put(named(code));
                }
            }
        }
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("q", q);
        o.put("total", total);
        o.put("hits", hits);
        return o.toString();
    }

    static org.json.JSONObject named(String code) {
        org.json.JSONObject h = new org.json.JSONObject();
        h.put("code", code);
        h.put("name", NAMES == null ? "" : NAMES.optString(code, ""));
        h.put("in", inPool(code));
        String py = pyOf(code);
        if (!py.isEmpty()) h.put("py", py);   // 前端在命中的行尾显示，让人知道"原来可以这么打"
        return h;
    }

    static String poolAddJson(String qs) {
        // T-83：批量加（资金榜勾选后一次加几只）。一次进锁、一次落盘，
        // 不会出现"加到第 5 只池子满了，前 4 只进了后 4 只没进"的半截状态。
        String many = qp(qs, "codes").trim();
        if (!many.isEmpty()) return poolAddMany(many, qp(qs, "group").trim());
        String code = qp(qs, "code").trim();
        String grp = qp(qs, "group").trim();
        if (!code.matches("\\d{6}")) return poolErr("代码要 6 位数字");
        if (NAMES != null && !NAMES.has(code)) return poolErr("没有这个代码：" + code);
        // 读、判重、写必须在同一把锁里：两次 add 撞一起时，
        // 各自读到同一份旧池子再各自写回，后写的会把先加的那只覆盖掉（静默丢票）
        synchronized (POOL_LOCK) {
            if (inPool(code)) return poolErr((NAMES == null ? code : NAMES.optString(code, code)) + " 已经在池子里了");
            List<String> lines = poolLines();
            if (lines.size() >= POOL_MAX) return poolErr("池子最多 " + POOL_MAX + " 只，先移出一只");
            if (!"watch".equals(grp)) grp = "main";
            lines.add(code + ":observe:0:" + grp);
            try {
                poolWrite(lines);
            } catch (Exception e) {
                return poolErr("写 pool.txt 失败：" + e.getMessage());
            }
            poolWhySave(code, qp(qs, "why"));
            String nm = NAMES == null ? "" : NAMES.optString(code, "");
            System.out.println("POOL + " + code + " " + nm + " (" + grp + ")，现 " + lines.size() + " 只");
            return poolOk();
        }
    }

    /** T-83：批量加。已在池里的不报错，计入 skip；池子满了就停在满的那一只，剩下的报 skip。 */
    static String poolAddMany(String codes, String grp) {
        if (!"watch".equals(grp)) grp = "main";
        String[] arr = codes.split(",");
        org.json.JSONArray added = new org.json.JSONArray();
        org.json.JSONArray skip = new org.json.JSONArray();
        synchronized (POOL_LOCK) {
            List<String> lines = poolLines();
            boolean dirty = false, full = false;
            for (String raw : arr) {
                String code = raw.trim();
                if (code.isEmpty()) continue;
                if (!code.matches("\\d{6}")) { skip.put(code + " 不是 6 位代码"); continue; }
                if (NAMES != null && !NAMES.has(code)) { skip.put(code + " 没有这个代码"); continue; }
                boolean has = false;
                for (String ln : lines) if (ln.split(":")[0].equals(code)) { has = true; break; }
                if (has) { skip.put(code + " 已在池子里"); continue; }
                if (lines.size() >= POOL_MAX) { full = true; skip.put(code + " 池子已满"); continue; }
                lines.add(code + ":observe:0:" + grp);
                added.put(code);
                dirty = true;
            }
            if (dirty) {
                try {
                    poolWrite(lines);
                } catch (Exception e) {
                    return poolErr("写 pool.txt 失败：" + e.getMessage());
                }
            }
            System.out.println("POOL + " + added.length() + " 只 → " + grp + "，现 " + lines.size() + " 只"
                    + (full ? "（已满）" : ""));
        }
        org.json.JSONObject o = new org.json.JSONObject(poolOk());
        o.put("added", added);
        o.put("skip", skip);
        return o.toString();
    }

    /**
     * T-40：改分组（watch / main）。
     * pool.txt 每行是 code:status:qty:group，这里只换第 4 段，其余原样保留——
     * 用「删掉再按默认值加回来」会把 status/qty 一起抹平。
     */
    static String poolGroupJson(String qs) {
        String code = qp(qs, "code").trim();
        String grp = qp(qs, "group").trim();
        if (!code.matches("\\d{6}")) return poolErr("代码要 6 位数字");
        if (!"watch".equals(grp) && !"main".equals(grp)) return poolErr("group 只能是 watch 或 main");
        synchronized (POOL_LOCK) {
            List<String> lines = poolLines();
            int hit = -1;
            for (int i = 0; i < lines.size(); i++) {
                String[] p = lines.get(i).split(":");
                if (p[0].equals(code)) { hit = i; break; }
            }
            if (hit < 0) return poolErr("不在池子里");
            String[] p = lines.get(hit).split(":");
            lines.set(hit, p[0] + ":" + (p.length > 1 && !p[1].isEmpty() ? p[1] : "observe")
                    + ":" + (p.length > 2 && !p[2].isEmpty() ? p[2] : "0") + ":" + grp);
            try {
                poolWrite(lines);
            } catch (Exception e) {
                return poolErr("写 pool.txt 失败：" + e.getMessage());
            }
            System.out.println("POOL ~ " + code + " → " + grp);
            return poolOk();
        }
    }

    /* ---------------- /api/params（T-44：参数面板 + 版本存档） ----------------
       五个硬条件 + 加分门槛本来就在 Store（PC 端落 .prefs）里，Opt.cur 每轮读一次。
       之前只能改代码重编译，现在给它一个读写口。
       改完必须重跑一轮才生效——所以回包里明说 need，不做"改完自动跑"（盘中重跑会打断定时轮）。 */
    static final String[] P_KEYS = {"opt_chg_min", "opt_chg_max", "opt_turn_min", "opt_turn_max", "opt_amt", "opt_bonus_min"};
    static final String[] P_NAMES = {"涨幅下限%", "涨幅上限%", "换手下限%", "换手上限%", "成交额下限(亿)", "加分门槛"};
    static final double[] P_DEF = {2.0, 7.5, 2.0, 18.0, 0.8, 2.0};
    /* 4.7.1：给界面用的范围与解释（只影响显示和保存校验，判定仍读 Store 里的值） */
    static final double[] P_LO   = {0.0, 3.0, 0.5, 5.0, 0.1, 0.0};
    static final double[] P_HI   = {10.0, 20.0, 10.0, 50.0, 5.0, 6.0};
    static final String[] P_UNIT = {"%", "%", "%", "%", "亿", ""};
    static final String[] P_DESC = {
        "候选入池的第一道，低于它直接不进",
        "高于它按「已透支」剔除",
        "过滤没人接盘的票",
        "过滤换手过热",
        "流动性门槛（成交额，单位亿）",
        "加分门槛，达到才在候选表标「加分」"
    };

    static android.content.Context octx() {
        return new android.content.Context(root.toFile());
    }

    /** float 存进 xml 再读出来是 0.800000011920929 这种，界面上会显示成 0.8000000，先收敛到 6 位 */
    static double pRound(double v) {
        return Math.round(v * 1000000.0) / 1000000.0;
    }

    static String paramsJson() {
        android.content.Context c = octx();
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        org.json.JSONArray a = new org.json.JSONArray();
        for (int i = 0; i < P_KEYS.length; i++) {
            org.json.JSONObject x = new org.json.JSONObject();
            x.put("k", P_KEYS[i]);
            x.put("name", P_NAMES[i]);
            x.put("v", pRound(Store.dbl(c, P_KEYS[i], P_DEF[i])));
            x.put("def", P_DEF[i]);
            x.put("set", Store.prefs(c).contains(P_KEYS[i]));
            x.put("lo", P_LO[i]);
            x.put("hi", P_HI[i]);
            x.put("unit", P_UNIT[i]);
            x.put("desc", P_DESC[i]);
            a.put(x);
        }
        o.put("params", a);
        o.put("fp", Journal.fp());
        o.put("n_ver", paramsVers().size());
        return o.toString();
    }

    /** 存档：一行一版，只追加；回滚读最后一行 */
    static java.util.List<org.json.JSONObject> paramsVers() {
        java.util.List<org.json.JSONObject> out = new java.util.ArrayList<org.json.JSONObject>();
        Path f = dataDir.resolve("params/versions.jsonl");
        if (!Files.isRegularFile(f)) return out;
        try {
            for (String ln : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                if (ln.trim().isEmpty()) continue;
                try { out.add(new org.json.JSONObject(ln)); } catch (Throwable ignore) { }
            }
        } catch (Throwable ignore) { }
        return out;
    }

    static void paramsPush(android.content.Context c, String why) {
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("t", Fmt.now());          // yyyy-MM-dd HH:mm:ss
            o.put("why", why);
            o.put("fp", Journal.fp());
            org.json.JSONObject p = new org.json.JSONObject();
            for (int i = 0; i < P_KEYS.length; i++) p.put(P_KEYS[i], pRound(Store.dbl(c, P_KEYS[i], P_DEF[i])));
            o.put("p", p);
            Path f = dataDir.resolve("params/versions.jsonl");
            Files.createDirectories(f.getParent());
            Files.write(f, (o.toString() + "\n").getBytes(StandardCharsets.UTF_8),
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (Throwable ignore) { }
    }

    static String paramsSetJson(String qs) {
        android.content.Context c = octx();
        // 先验一遍再落盘：六个参数里只要有一个非法，整批不改（免得改一半）
        double[] nv = new double[P_KEYS.length];
        int n = 0;
        for (int i = 0; i < P_KEYS.length; i++) {
            nv[i] = Store.dbl(c, P_KEYS[i], P_DEF[i]);
            String v = qp(qs, P_KEYS[i]);
            if (v == null || v.trim().isEmpty()) continue;
            double d;
            try {
                d = Double.parseDouble(v.trim());
            } catch (Throwable t) {
                return poolErr(P_NAMES[i] + " 不是数字：" + v);
            }
            if (d < P_LO[i] || d > P_HI[i])
                return poolErr(P_NAMES[i] + " 要在 " + n1(P_LO[i]) + "~" + n1(P_HI[i]) + " 之间");
            nv[i] = d;
            n++;
        }
        if (n == 0) return poolErr("没有要改的参数");
        if (nv[0] >= nv[1]) return poolErr("涨幅下限要小于上限");
        if (nv[2] >= nv[3]) return poolErr("换手下限要小于上限");
        paramsPush(c, "before-set");
        for (int i = 0; i < P_KEYS.length; i++) Store.setDbl(c, P_KEYS[i], nv[i]);
        System.out.println("PARAMS 改 " + n + " 项 → " + paramsJson());
        return "{\"schema\":1,\"ok\":true,\"n\":" + n + ",\"fp\":\"" + Journal.fp() + "\","
                + "\"need\":\"改完要重跑一轮才生效\"}";
    }

    static String paramsRollbackJson() {
        android.content.Context c = octx();
        java.util.List<org.json.JSONObject> all = paramsVers();
        if (all.isEmpty()) return poolErr("还没有历史版本可回滚");
        org.json.JSONObject last = all.get(all.size() - 1);
        org.json.JSONObject p = last.optJSONObject("p");
        if (p == null) return poolErr("最后一版存档没有参数");
        paramsPush(c, "before-rollback");
        for (int i = 0; i < P_KEYS.length; i++)
            Store.setDbl(c, P_KEYS[i], p.optDouble(P_KEYS[i], P_DEF[i]));
        return "{\"schema\":1,\"ok\":true,\"from\":\"" + last.optString("t", "") + "\","
                + "\"need\":\"回滚后要重跑一轮才生效\"}";
    }

    static String n1(double v) {
        return (Math.abs(v - Math.rint(v)) < 1e-9) ? String.valueOf((long) Math.rint(v))
                : String.valueOf(Math.round(v * 100.0) / 100.0);
    }

    /** 与 ScanEngine.pass1 同一套硬条件（不含加分与结构判定），只给"改参数前先看一眼"用。
        返回 null 表示这套口径下这张票进得来；否则是挡它的那句话。 */
    static String dryWhy(double[] op, String code, String name, double price, double chg, double turn, double amt) {
        if (code == null || code.length() != 6) return "代码不合法";
        if (code.startsWith("688") || code.startsWith("8") || code.startsWith("4")) return "科创/北交/退市板不在池内";
        if (name == null || name.isEmpty()) return "没有名称";
        if (name.contains("ST") || name.contains("退")) return "ST/退市";
        if (name.startsWith("N") || name.startsWith("C")) return "新股次新";
        if (price < 3 || price > 150) return "现价 " + Fmt.fmt(price, 2) + " 超出 3~150";
        if (chg < op[0]) return "涨幅 " + Fmt.fmt(chg, 2) + "% 低于下限 " + n1(op[0]) + "%";
        if (chg > op[1]) return "涨幅 " + Fmt.fmt(chg, 2) + "% 高于上限 " + n1(op[1]) + "%";
        if (turn < op[2]) return "换手 " + Fmt.fmt(turn, 1) + "% 低于下限 " + n1(op[2]) + "%";
        if (turn > op[3]) return "换手 " + Fmt.fmt(turn, 1) + "% 高于上限 " + n1(op[3]) + "%";
        if (amt < op[4]) return "成交额 " + Fmt.fmt(amt, 2) + "亿 低于门槛 " + n1(op[4]) + "亿";
        return null;
    }

    /** 影响预估（4.7.1）：拿这一轮已落地的名单行重算，不拉行情、不写 journal、不加数据版本。
        不做全市场重扫是刻意的——那要重新取 5000 多行行情，既慢又会留下临时数据，
        与"改之前先看一眼"不匹配。所以回包里明写覆盖范围，别让人误以为是全市场计数。 */
    static String paramsDryJson(String qs) {
        org.json.JSONObject view = viewOrJournal();
        if (view == null) return poolErr("还没有跑过一轮，没有可重算的名单");
        double[] cur = new double[P_KEYS.length];
        System.arraycopy(Opt.cur(octx()), 0, cur, 0, P_KEYS.length);
        double[] op = new double[P_KEYS.length];
        System.arraycopy(cur, 0, op, 0, P_KEYS.length);
        for (int i = 0; i < P_KEYS.length; i++) {
            String v = qp(qs, P_KEYS[i]);
            if (v == null || v.trim().isEmpty()) continue;
            double d;
            try { d = Double.parseDouble(v.trim()); } catch (Throwable t) {
                return poolErr(P_NAMES[i] + " 不是数字：" + v);
            }
            if (d < P_LO[i] || d > P_HI[i])
                return poolErr(P_NAMES[i] + " 要在 " + n1(P_LO[i]) + "~" + n1(P_HI[i]) + " 之间");
            op[i] = d;
        }
        if (op[0] >= op[1]) return poolErr("涨幅下限要小于上限");
        if (op[2] >= op[3]) return poolErr("换手下限要小于上限");

        org.json.JSONArray rows = view.optJSONArray("rows");
        int n = rows == null ? 0 : rows.length();
        int curPass = 0, neuPass = 0, curBonus = 0, neuBonus = 0;
        org.json.JSONArray drop = new org.json.JSONArray();
        org.json.JSONArray add = new org.json.JSONArray();
        for (int i = 0; i < n; i++) {
            org.json.JSONObject r = rows.optJSONObject(i);
            if (r == null) continue;
            String code = r.optString("code");
            String name = r.optString("name");
            double price = r.optDouble("price", 0);
            double chg = r.optDouble("chgp", 0);
            double turn = r.optDouble("turn", 0);
            double amt = r.optDouble("amt", 0);
            String w0 = dryWhy(cur, code, name, price, chg, turn, amt);
            String w1 = dryWhy(op, code, name, price, chg, turn, amt);
            if (w0 == null) curPass++;
            if (w1 == null) neuPass++;
            int bn = r.optInt("bonus", 0);
            if (bn >= Math.round(cur[5])) curBonus++;
            if (bn >= Math.round(op[5])) neuBonus++;
            if (w0 == null && w1 != null) {
                org.json.JSONObject x = new org.json.JSONObject();
                x.put("code", code); x.put("name", name); x.put("why", w1);
                drop.put(x);
            }
            if (w0 != null && w1 == null) {
                org.json.JSONObject x = new org.json.JSONObject();
                x.put("code", code); x.put("name", name);
                add.put(x);
            }
        }
        String date = view.optString("date", "");
        String qt = view.optString("quote_time", "");
        if (qt.length() >= 12)   // 20261208161427 → 2026-12-08 16:14
            qt = qt.substring(0, 4) + "-" + qt.substring(4, 6) + "-" + qt.substring(6, 8)
                    + " " + qt.substring(8, 10) + ":" + qt.substring(10, 12);
        org.json.JSONObject o = new org.json.JSONObject();
        try {
            o.put("schema", 1);
            o.put("ok", true);
            o.put("src", (qt.isEmpty() ? (date.isEmpty() ? "这一轮" : date) : qt) + " 这一轮 " + n + " 只");
            org.json.JSONObject a = new org.json.JSONObject();
            a.put("n", n); a.put("pass", curPass); a.put("bonus", curBonus);
            o.put("cur", a);
            org.json.JSONObject b = new org.json.JSONObject();
            b.put("n", n); b.put("pass", neuPass); b.put("bonus", neuBonus);
            o.put("neu", b);
            o.put("drop", drop);
            o.put("add", add);
            o.put("note", "只覆盖这一轮名单里的票，不是全市场重扫；也不写盘、不加版本");
        } catch (Throwable t) {
            return poolErr("拼预览失败：" + t.getMessage());
        }
        return o.toString();
    }

    /** 版本时间线（4.8.0）：最近 8 版，带每版参数与指纹。
        差异比较放在前端做——那边已经有参数名称，后端只负责把原始值按时间顺序吐出来。 */
    static String paramsVersionsJson() {
        java.util.List<org.json.JSONObject> all = paramsVers();
        int from = Math.max(0, all.size() - 8);
        org.json.JSONArray a = new org.json.JSONArray();
        for (int i = from; i < all.size(); i++) {
            org.json.JSONObject o = all.get(i);
            org.json.JSONObject x = new org.json.JSONObject();
            try {
                x.put("i", i);
                x.put("t", o.optString("t", ""));
                x.put("why", o.optString("why", ""));
                x.put("fp", o.optString("fp", ""));
                x.put("p", o.optJSONObject("p") == null ? new org.json.JSONObject() : o.optJSONObject("p"));
            } catch (Throwable ignore) { }
            a.put(x);
        }
        org.json.JSONObject r = new org.json.JSONObject();
        try {
            r.put("schema", 1);
            r.put("ok", true);
            r.put("n", all.size());
            r.put("versions", a);
        } catch (Throwable ignore) { }
        return r.toString();
    }

    /** 回到某一版：按存档里的 t（yyyy-MM-dd HH:mm:ss）定位；同一秒多次保存时取最后一条。
        与 rollback 的区别：rollback 只认最后一版，这里能挑中间任意一版。 */
    static String paramsRestoreJson(String qs) {
        String ver = qp(qs, "ver").trim();
        if (ver.isEmpty()) return poolErr("缺少 ver（版本时间）");
        java.util.List<org.json.JSONObject> all = paramsVers();
        org.json.JSONObject hit = null;
        for (org.json.JSONObject o : all) if (ver.equals(o.optString("t", ""))) hit = o;
        if (hit == null) return poolErr("没有这一版：" + ver);
        org.json.JSONObject p = hit.optJSONObject("p");
        if (p == null) return poolErr("这一版没有参数");
        android.content.Context c = octx();
        paramsPush(c, "before-restore");
        for (int i = 0; i < P_KEYS.length; i++)
            Store.setDbl(c, P_KEYS[i], p.optDouble(P_KEYS[i], P_DEF[i]));
        System.out.println("PARAMS 回到 " + ver);
        return "{\"schema\":1,\"ok\":true,\"from\":\"" + ver + "\","
                + "\"need\":\"回到这一版后要重跑一轮才生效\"}";
    }

    /* ---------------- /api/ui/state（T-110：跨浏览器/跨机器记上次操作） ----------------
     * 整块 JSON 存在 .prefs 的 ui_state 键里：前端启动读一次，改动 debounce 后写回。
     * 为什么不只放前端 localStorage：换浏览器、换机器、清缓存都会丢；
     * 这份跟着 data 目录走，重装包、换浏览器都还在。
     * 结构不校验（字段归前端管），只卡"必须是 JSON 对象 + 不超过 4KB"，
     * 免得被塞成一个巨型串把 prefs 撑坏。
     */
    static final String K_UISTATE = "ui_state";
    static final int UI_STATE_MAX = 4096;

    static String uiStateGet() {
        android.content.Context c = octx();
        String v = "";
        try { v = Store.prefs(c).getString(K_UISTATE, ""); } catch (Throwable ignore) { }
        if (v == null || v.trim().isEmpty()) return "{\"schema\":1,\"ts\":0}";
        return v;
    }

    static String uiStateSet(String d) {
        if (d == null || d.trim().isEmpty()) return poolErr("缺少 d");
        String v;
        try {
            v = java.net.URLDecoder.decode(d, "UTF-8");
        } catch (Throwable t) { return poolErr("d 解码失败"); }
        if (v.length() > UI_STATE_MAX) return poolErr("过大 " + v.length() + " > " + UI_STATE_MAX);
        long ts = System.currentTimeMillis();
        try {
            org.json.JSONObject o = new org.json.JSONObject(v);
            o.put("ts", ts);
            v = o.toString();
        } catch (Throwable t) { return poolErr("不是 JSON 对象"); }
        android.content.Context c = octx();
        Store.prefs(c).edit().putString(K_UISTATE, v).apply();
        return "{\"schema\":1,\"ok\":true,\"ts\":" + ts + "}";
    }

    /* ---------------- /api/keys（4.10.0：快捷键可改） ----------------
     * 只开放"动作型"五个：帮助 / 命令面板 / 截图 / 切主题 / 切网格。
     * 切工作区 Ctrl+1~6、周期 1~5、↑↓ Enter Esc、Ctrl+A/Ctrl+C 这些是位置语义或系统习惯，
     * 改了反而错位，所以不进表；F5 刷新与返回上一层标固定（F5 是所有人都长的肌肉记忆）。
     * 存 prefs 的 hotkeys 键，结构 {act: combo}，与 ui_state 同一套；非法组合一律拒。
     */
    static final String K_KEYS = "hotkeys";
    static final String[] KEY_EDIT = {"help", "pal", "shot", "theme", "grid"};
    static final String[] KEY_FIX = {"refresh", "back"};
    static final java.util.regex.Pattern KEY_COMBO =
            java.util.regex.Pattern.compile("^(?:(?:ctrl|alt|shift)\\+)*(?:[a-z0-9]|f1|f2|backspace|enter|escape|space|arrowup|arrowdown|delete|tab)$");

    static String keyDef(String act) {
        switch (act) {
            case "help":    return "?";
            case "pal":     return "ctrl+k";
            case "shot":    return "ctrl+shift+s";
            case "theme":   return "ctrl+shift+l";
            case "grid":    return "ctrl+g";
            case "refresh": return "f5";
            case "back":    return "backspace";
        }
        return "";
    }

    static String keysGet() {
        org.json.JSONObject saved = null;
        try {
            String raw = Store.prefs(octx()).getString(K_KEYS, "");
            if (raw != null && !raw.trim().isEmpty()) saved = new org.json.JSONObject(raw);
        } catch (Throwable ignore) { }
        org.json.JSONObject keys = new org.json.JSONObject();
        org.json.JSONObject def = new org.json.JSONObject();
        for (String a : KEY_EDIT) {
            String d = keyDef(a);
            def.put(a, d);
            String v = saved == null ? "" : saved.optString(a, "");
            keys.put(a, v.isEmpty() ? d : v);
        }
        for (String a : KEY_FIX) {
            String d = keyDef(a);
            def.put(a, d);
            keys.put(a, d);      // 固定的即使被手改文件也按默认走，界面才说得准
        }
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("ok", true);
        o.put("keys", keys);
        o.put("def", def);
        org.json.JSONArray fx = new org.json.JSONArray();
        for (String a : KEY_FIX) fx.put(a);
        o.put("fix", fx);
        return o.toString();
    }

    static String keysSet(String qs) {
        org.json.JSONObject cur = new org.json.JSONObject();
        try {
            String raw = Store.prefs(octx()).getString(K_KEYS, "");
            if (raw != null && !raw.trim().isEmpty()) cur = new org.json.JSONObject(raw);
        } catch (Throwable ignore) { }
        int n = 0;
        for (String a : KEY_EDIT) {
            String v = qp(qs, a).trim().toLowerCase();
            if (v.isEmpty()) continue;
            if (v.length() > 24 || !KEY_COMBO.matcher(v).matches())
                return poolErr("组合不认识：" + a + "=" + v + "（要像 ctrl+k 或 f1 这种）");
            cur.put(a, v);
            n++;
        }
        if (n == 0) return poolErr("没有要改的项");
        try {
            Store.prefs(octx()).edit().putString(K_KEYS, cur.toString()).apply();
        } catch (Throwable t) {
            return poolErr("写 prefs 失败：" + t.getClass().getSimpleName());
        }
        String js = keysGet();
        return js.replace("\"ok\":true", "\"ok\":true,\"n\":" + n);
    }

    /* ---------------- /api/journal（T-51 / E8：journal 体积可见 + 归档，只搬不删） ----------------
     * 台账、复盘、重建都读 data/journal/*.jsonl，所以这里绝不做删除：
     * 过期文件整体 move 到 data/journal_archive/，读不到就当没有，但人工还能翻。
     */
    static final int J_KEEP_DEF = 180;

    static java.util.List<Path> journalList() {
        java.util.List<Path> out = new ArrayList<>();
        Path d = dataDir.resolve("journal");
        if (!Files.isDirectory(d)) return out;
        try (java.util.stream.Stream<Path> st = Files.list(d)) {
            st.filter(p -> p.getFileName().toString().endsWith(".jsonl"))
              .sorted().forEach(out::add);   // 文件名 yyyyMMdd.jsonl，字典序＝日期序
        } catch (Throwable ignore) { }
        return out;
    }

    static int archiveCount() {
        Path d = dataDir.resolve("journal_archive");
        if (!Files.isDirectory(d)) return 0;
        try (java.util.stream.Stream<Path> st = Files.list(d)) {
            return (int) st.filter(p -> p.getFileName().toString().endsWith(".jsonl")).count();
        } catch (Throwable ignore) { return 0; }
    }

    static String journalStatJson() {
        java.util.List<Path> fs = journalList();
        long bytes = 0;
        for (Path p : fs) { try { bytes += Files.size(p); } catch (Throwable ignore) { } }
        String old = "", nw = "";
        if (!fs.isEmpty()) {
            old = fs.get(0).getFileName().toString().replace(".jsonl", "");
            nw = fs.get(fs.size() - 1).getFileName().toString().replace(".jsonl", "");
        }
        return "{\"schema\":1,\"n\":" + fs.size() + ",\"bytes\":" + bytes
                + ",\"oldest\":\"" + old + "\",\"newest\":\"" + nw + "\""
                + ",\"keep\":" + J_KEEP_DEF + ",\"archive_n\":" + archiveCount() + "}";
    }

    static String journalPruneJson(String qs) {
        int keep = J_KEEP_DEF;
        String kv = qp(qs, "keep");
        if (kv != null && !kv.trim().isEmpty()) {
            try { keep = Integer.parseInt(kv.trim()); }
            catch (Throwable t) { return poolErr("keep 要是整数天数"); }
        }
        if (keep < 30 || keep > 3650) return poolErr("keep 只收 30~3650 天");
        java.time.LocalDate cut = java.time.LocalDate.now().minusDays(keep);
        Path arch = dataDir.resolve("journal_archive");
        int moved = 0;
        long movedBytes = 0;
        java.util.List<Path> fs = journalList();
        for (Path p : fs) {
            String fn = p.getFileName().toString();
            java.time.LocalDate d;
            try {
                d = java.time.LocalDate.parse(fn.replace(".jsonl", ""),
                        java.time.format.DateTimeFormatter.BASIC_ISO_DATE);
            } catch (Throwable t) { continue; }   // 名字不是日期的（历史杂物）一律不碰
            if (!d.isBefore(cut)) continue;
            try {
                Files.createDirectories(arch);
                long sz = Files.size(p);
                Files.move(p, arch.resolve(fn), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                moved++; movedBytes += sz;
            } catch (Throwable ignore) { }
        }
        System.out.println("JOURNAL 归档 " + moved + " 天（早于 " + cut + "）");
        return "{\"schema\":1,\"ok\":true,\"keep\":" + keep + ",\"moved\":" + moved
                + ",\"moved_bytes\":" + movedBytes + ",\"cut\":\"" + cut + "\"}";
    }

    /**
     * 名单（T-53 / E9）：能搜到几只、名单是哪天的、有没有过期。
     * 以前这套东西只有"生成脚本 + 重启服务"两条路，页面上完全看不出来——
     * 新股上市搜不到时，用户只会以为"这只票系统不认识"。
     */
    static String namesStatJson() {
        int n = (NAMES == null) ? 0 : NAMES.length();
        int pn = (PY == null) ? 0 : PY.length();
        String gen = "", snap = "";
        long age = -1;
        try {
            Path p = assets.resolve("names.json");
            if (Files.isRegularFile(p)) {
                gen = java.time.LocalDateTime.ofInstant(Files.getLastModifiedTime(p).toInstant(),
                        java.time.ZoneId.of("Asia/Shanghai"))
                        .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
            }
        } catch (Throwable ignore) { }
        try {
            Path p = assets.resolve("snapshot_date.txt");
            if (Files.isRegularFile(p)) snap = new String(Files.readAllBytes(p), StandardCharsets.UTF_8).trim();
        } catch (Throwable ignore) { }
        // 快照日期两种写法都见过：20261204 与 2026-12-04
        try {
            String t = snap.replace("-", "");
            if (t.length() >= 8) {
                java.time.LocalDate d = java.time.LocalDate.parse(t.substring(0, 8),
                        java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd"));
                age = java.time.temporal.ChronoUnit.DAYS.between(d,
                        java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")));
            }
        } catch (Throwable ignore) { age = -1; }
        return "{\"schema\":1,\"n\":" + n + ",\"py_n\":" + pn
                + ",\"py_cov\":" + pRound(n == 0 ? 0 : (pn * 100.0 / n))
                + ",\"snap\":\"" + snap + "\",\"gen\":\"" + gen + "\""
                + ",\"age_days\":" + age + ",\"stale\":" + (age >= 0 && age > 7) + "}";
    }

    /** 重读 names.json / pinyin.json：手工换完名单不用重启服务 */
    static String namesReloadJson() {
        NAMES = null;
        PY = null;
        loadNames();
        loadPinyin();
        int n = (NAMES == null) ? 0 : NAMES.length();
        int pn = (PY == null) ? 0 : PY.length();
        System.out.println("NAMES 重读 " + n + " 只 / 首字母 " + pn + " 条");
        if (n == 0) return poolErr("names.json 读不出来，搜索会退化成只认 6 位代码");
        return "{\"schema\":1,\"ok\":true,\"n\":" + n + ",\"py_n\":" + pn + "}";
    }

    static String poolRemoveJson(String qs) {
        String code = qp(qs, "code").trim();
        if (!code.matches("\\d{6}")) return poolErr("代码要 6 位数字");
        synchronized (POOL_LOCK) {
            if (!inPool(code)) return poolErr("不在池子里");
            List<String> lines = poolLines();
            if (lines.size() <= 1) return poolErr("最后一只不能移出——池子空了每一轮都跑不起来");
            List<String> keep = new ArrayList<>();
            for (String ln : lines) {
                if (!ln.split(":")[0].equals(code)) keep.add(ln);
            }
            try {
                poolWrite(keep);
            } catch (Exception e) {
                return poolErr("写 pool.txt 失败：" + e.getMessage());
            }
            String nm = NAMES == null ? "" : NAMES.optString(code, "");
            System.out.println("POOL - " + code + " " + nm + "，现 " + keep.size() + " 只");
            return poolOk();
        }
    }

    /**
     * 手动立刻跑一轮（加完股票就不用等 30 分钟）。
     * 用 RUNLOCK 跟定时轮互斥：拿不到锁说明正在跑，直接告诉调用方等一会儿——
     * 两个 Runner 并行不会写坏账本（有文件锁），但会把上游翻倍、也会白烧一轮。
     */
    static String refreshJson() {
        if (!RUNLOCK.tryAcquire()) return poolErr("正在跑一轮，跑完再来");
        // 先把扫描状态点亮再起线程：线程跑到 runOnce 里那句还要几十毫秒，
        // 这中间 /api/scan 会答"没在跑"，前端刚起的进度条一闪就消失（要等 3 秒心跳才回来）
        SCAN_RUN = true; SCAN_T0 = System.currentTimeMillis();
        SCAN_I = 0; SCAN_N = 0; SCAN_NAME = "排队"; SCAN_CANCEL = false;
        try {
            Thread t = new Thread(() -> {
                long t0 = System.currentTimeMillis();
                try {
                    boolean ok = runOnce();
                    LAST_MS = System.currentTimeMillis() - t0;
                    NEXT = ok ? interval : 10;
                    System.out.println("REFRESH " + (ok ? "OK" : "FAIL") + " ms=" + LAST_MS);
                } catch (Throwable e) {
                    System.out.println("REFRESH 抛了：" + e);
                } finally {
                    RUNLOCK.release();
                }
            }, "manual");
            t.setDaemon(true);
            t.start();
        } catch (Throwable e) {
            RUNLOCK.release();
            SCAN_RUN = false;              // 线程都没起来，别让进度条一直挂着
            return poolErr("起不来：" + e.getMessage());
        }
        return "{\"schema\":1,\"ok\":true,\"started\":true}";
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

    /**
     * 非交易时段的轮次间隔（秒）。
     *
     * 收盘后价格不动，60 秒一轮等于一分钟白打一次全市场：一天多出上千轮请求，
     * 还会把上千条一模一样的记录写进 journal（T-30 之前就是这个状态）。
     * 半小时一轮够保持 view.json 新鲜，白天收盘后点开页面也不会看到隔夜数据。
     */
    static int idleInterval = 1800;

    /**
     * 结构这轮的"分钟闸"（T-97）。
     *
     * 真机上一轮结构重算 27 秒（cost: total 27427 / refresh 5439 / other 21728），
     * 而 interval 只有 30 秒——等于 CPU 一直满载，页面越刷越慢，SSE 还一轮一轮地推。
     * 但一根 1 分钟 bar 要整分钟才收出来，一分钟里算两遍结构，第二遍算的是同一批未完成 bar。
     *
     * 所以：交易时段内，同一个自然分钟只跑一轮结构；价格由 /api/quote 那条 5 秒通道负责，
     * 不跟着结构走。盘后（barKey < 0）行为不变，仍按 idleInterval。
     */
    static long barKey() {
        try {
            if (!Data.isTradingSession()) return -1L;
        } catch (Throwable t) {
            return -1L;
        }
        return System.currentTimeMillis() / 60000L;
    }

    /** 距离下一个整分钟还剩几秒（再留 3 秒余量，等上游把这根 bar 定稿）。 */
    static int toNextBar() {
        long now = System.currentTimeMillis();
        int left = 60 - (int) ((now / 1000L) % 60L);
        return Math.min(70, left + 3);
    }

    /** 上一轮结构重算完成的时刻（epoch ms）。0 = 还没跑过。顶栏拿它显示"结构 11:23"。 */
    static volatile long STRUCT_AT = 0;
    static long LAST_BAR = -1;

    /** T-108 公告预跑：收盘后跑一次 slow 组，把次日第一轮的 8 秒冷取挪到夜里。 */
    static volatile String PREWARM_DAY = "";

    static void maybePrewarm() {
        try {
            String hm = new java.text.SimpleDateFormat("HHmm").format(new java.util.Date());
            String day = new java.text.SimpleDateFormat("yyyyMMdd").format(new java.util.Date());
            if (hm.compareTo("1505") < 0) return;          // 收盘定版之后才跑
            if (day.equals(PREWARM_DAY)) return;           // 一天一次
            if (!RUNLOCK.tryAcquire()) return;
            try {
                PREWARM_DAY = day;
                List<String> cmd = new ArrayList<>(Arrays.asList(
                        javaBin, "-Dfile.encoding=UTF-8", "-cp", classpath,
                        "com.doubao.chanlun.Runner", dataDir.toString(), assets.toString(), pool, "auto"));
                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.environment().put("CHANLUN_ANN_ONLY", "1");
                pb.directory(root.toFile());
                pb.redirectErrorStream(true);
                Process p = pb.start();
                BufferedReader r = new BufferedReader(
                        new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
                String ln;
                while ((ln = r.readLine()) != null) {
                    if (ln.startsWith("ANNPREWARM")) Logs.feed(ln);
                }
                r.close();
                p.waitFor(180, TimeUnit.SECONDS);
            } finally { RUNLOCK.release(); }
        } catch (Throwable t) { System.out.println("  预跑公告失败: " + t); }
    }

    static volatile long PTR_AT_LAST = 0L;
    static volatile boolean LAN_ON = false;   // 是否已对内网开口（data/lan.txt）
    /** 5.0：最近一次循环心跳（epoch ms）。页面拿它判断"更新线程还在不在跳" */
    static volatile long HB_AT = 0L;

    /**
     * 5.0：循环本身必须活着。
     * 12-10 19:34 那轮抛了个未捕获异常，整个更新循环就这么死了：HTTP 还活着、页面还能打开，
     * 但 panel.json 冻在那一刻、15 分钟一拍的拉表也一起停——表现就是"数据不会自动更新"。
     * 所以这里兜住任何 Throwable，落一份 data/worker.err，30 秒后重进，并把每一拍写成心跳 hb.json。
     */
    static void worker() {
        while (!STOP) {
            try {
                workerLoop();
            } catch (Throwable t) {
                System.out.println("  更新循环异常，30 秒后重进: " + t);
                try {
                    Files.write(root.resolve("data/worker.err"),
                            (new java.util.Date() + " " + t + "\n").getBytes(StandardCharsets.UTF_8),
                            java.nio.file.StandardOpenOption.CREATE,
                            java.nio.file.StandardOpenOption.APPEND);
                } catch (Throwable ignore) { }
                for (int i = 0; i < 30 && !STOP; i++) {
                    try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
                }
            }
        }
    }

    /** 心跳：前端/排查都看这一行，超过 3 拍没跳就是"更新线程已停" */
    static void beat() {
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("at", System.currentTimeMillis());
            o.put("cycle", CYCLE);
            o.put("lastscan", STRUCT_AT);
            HB_AT = System.currentTimeMillis();
            o.put("hb", HB_AT);
            Files.write(root.resolve("data/hb.json"),
                    o.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignore) { }
    }

    /**
     * 5.0：拉表节拍不再固定 15 分钟。
     *  - 翻牌窗口（20:30 到次日 08:30）压到 5 分钟：产线 20:30 出表，15 分钟一拍太稀，
     *    一次网络抖动就错过整晚，第二天看到的就是"展示表停在昨天"；
     *  - 上次是失败的话同样 5 分钟退避重试，别让一次超时拖到下一拍。
     */
    static long pullGapMs(String hm) {
        boolean flip = hm.compareTo("2030") >= 0 || hm.compareTo("0830") < 0;
        return (flip || PtrPull.FAILN > 0) ? 300000L : 900000L;
    }

    static void workerLoop() {
        while (!STOP) {
            beat();
            long t0 = System.currentTimeMillis();
            long bar = barKey();
            boolean newBar = (bar < 0 || bar != LAST_BAR);
            boolean ok;
            boolean eodHit = false;
            // 4.5.24：盘前拉表 / 盘后定版编排。只在非交易时段看，命中窗口就由它跑并记账，
            // 这一拍不再重复跑一轮常规扫描（否则同一个窗口会连跑两次全量）。
            boolean live0 = Data.isTradingSession();
            if (!live0) {
                try {
                    java.util.Date now = new java.util.Date();
                    String day8 = new java.text.SimpleDateFormat("yyyyMMdd").format(now);
                    String hm5 = new java.text.SimpleDateFormat("HHmm").format(now);
                    eodHit = com.doubao.chanlun.Eod.tick(dataDir.toFile(),
                            assets.toFile(), dataDir.resolve("journal").toFile(),
                            day8, hm5, busDay(day8));
                } catch (Throwable t) { System.out.println("  编排跳过: " + t); }
            }
            // 4.5.26：非交易时段每 15 分钟看一眼投递目录。晚上/周末开机也能拿到新表；
            // md5 同版时这里只是读一个索引文件，几乎零成本。盘后编排那一步已经拉过，不重复。
            if (!live0 && !eodHit
                    && System.currentTimeMillis() - PTR_AT_LAST >= pullGapMs(
                            new java.text.SimpleDateFormat("HHmm").format(new java.util.Date()))) {
                PTR_AT_LAST = System.currentTimeMillis();
                if (RUNLOCK.tryAcquire()) {
                    try {
                        PtrPull.run(dataDir.toFile(), assets.toFile(), dataDir.resolve("journal").toFile());
                    } catch (Throwable ignore) {
                    } finally { RUNLOCK.release(); }
                }
            }
            if (eodHit) {
                ok = true;
            } else if (!newBar) {
                // 这一分钟的结构已经算过，下游那根 bar 还没收出来：不重算，等下一个整分钟
                ok = false;
            } else if (RUNLOCK.tryAcquire()) {
                try {
                    ok = runOnce();
                } finally {
                    RUNLOCK.release();
                }
            } else {
                // 页面刚点了"立刻刷新"在跑：这一拍让给人工，别两边同时打上游
                ok = false;
            }
            LAST_MS = System.currentTimeMillis() - t0;
            if (ok && bar >= 0) { LAST_BAR = bar; STRUCT_AT = System.currentTimeMillis(); }
            int wait;
            if (!newBar) wait = toNextBar();          // 等下一个整分钟，别空转
            else if (ok && bar >= 0) wait = toNextBar();   // 盘中：等下一根 bar 收出来再算，一分钟一轮
            else wait = ok ? interval : Math.min(10, interval);
            // 交易时段内按 interval 跑；收市后（含凌晨、周末）降到 idleInterval
            boolean live = Data.isTradingSession();
            if (!live) maybePrewarm();
            if (!live) wait = Math.max(wait, idleInterval);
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

    static boolean runOnce() { return runOnce(null); }

    /**
     * T-106：only != null 时只重算这一只（Data.refresh 的 only 分支，其余票沿用上次结果）。
     * 用途：点了某只票立刻要判定，不能等下一个整分钟。
     */
    static boolean runOnce(String only) {
        // 先记"这一轮用的是哪个池子"，再起 Runner：中途失败也算数，
        // 前端要的是"这版池子已经被跑过"，不是"这版池子跑成功了"（成功与否看 v 和 err）
        String rev = poolRev();
        USED_REV = rev;
        try {
            Files.write(root.resolve("data/pool_used.txt"), rev.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignore) { }
        List<String> cmd = new ArrayList<>(Arrays.asList(
                javaBin, "-Dfile.encoding=UTF-8", "-cp", classpath,
                "com.doubao.chanlun.Runner",
                dataDir.toString(), assets.toString(), pool, "auto"));
        SCAN_RUN = true; SCAN_T0 = System.currentTimeMillis();
        SCAN_I = 0; SCAN_N = 0; SCAN_NAME = "启动"; SCAN_CANCEL = false;
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            // 让 Runner 打两行 [phase]（报价/市场/票/指数 各多少毫秒）。只多两行日志，
            // 但"取数 5.6 秒到底花在报价还是花在票"这种问题不用再猜（T-99）。
            pb.environment().put("CHANLUN_TICK", "1");
            if (only != null && only.length() == 6) pb.environment().put("CHANLUN_ONLY", only);
            pb.directory(root.toFile());
            pb.redirectErrorStream(true);
            Process p = pb.start();
            CUR = p;
            String okLine = null;
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
            String ln;
            String timing = null;
            int warnN = 0;
            long rt0 = System.currentTimeMillis();
            Logs.nextRound();
            while ((ln = r.readLine()) != null) {
                // 4.12.2：不再逐行甩控制台（乱码 + 刷屏 + 关窗即失）。
                // 全文进环形缓冲与 data/logs/serve-YYYYMMDD.log，控制台只留异常。
                Logs.feed(ln);
                if (ln.startsWith("TIMING")) timing = ln;
                else if (ln.startsWith("ANNPREWARM") && ln.contains("fail=")
                        && !ln.contains("fail=0")) warnN++;
                if (ln.startsWith("OK ")) okLine = ln;
                else if (ln.startsWith("STAGE ")) {
                    // STAGE i n 名称
                    String[] seg = ln.split(" ", 4);
                    if (seg.length >= 4) {
                        try {
                            SCAN_I = Integer.parseInt(seg[1]);
                            SCAN_N = Integer.parseInt(seg[2]);
                        } catch (NumberFormatException ignore) { }
                        SCAN_NAME = seg[3];
                    }
                }
            }
            r.close();
            boolean done = p.waitFor(900, TimeUnit.SECONDS);
            CUR = null;
            Logs.round(System.currentTimeMillis() - rt0, okLine, timing, warnN);
            if (SCAN_CANCEL) {
                if (!done) p.destroy();
                ERR = "已取消（本轮没落账，下一轮照常）";
                System.out.println("[runner] " + ERR);
                return false;
            }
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
                synchronized (VCHG) { VCHG.notifyAll(); }
                // 以事实源为准，不用计数器自增：Runner 那边可能被别处并发调过，
                // 内存里 +1 会与 journal 的实际末号对不上。
                // T-30 之后还有第三种情况：收盘后数据没变，Runner 压根不落账（日志打 skip），
                // 这时轮次不许涨——否则页面显示 33 轮、账本只有 32 条，复盘按 cycle 查会查空。
                // 轮次 = 账本最新交易日跑到第几轮，直接赋值，既不取 max 也不自增：
                //  · 不能取 max——服务常驻跨交易日不重启，周五收在 32 的话，周一开盘第一条落账
                //    进新分区（cycle=1），取 max 会卡在 32，一整天涨不上去。
                //  · 不能兜底自增——收盘 skip 那轮账本一行没加，自增就成"显示多一轮、账本没这行"。
                // 读失败（锁竞争）会是 0，下一轮自己修正；宁可短暂显示少，不要虚增。
                CYCLE = lastJournalCycle();
                ERR = "";
            }
            System.out.println("[runner] OK " + okLine.substring(3));
            return true;
        } catch (Exception e) {
            CUR = null;
            ERR = "启动失败：" + e.getMessage();
            System.out.println("[runner] " + ERR);
            return false;
        } finally {
            SCAN_RUN = false;
        }
    }

    /** 扫描进度（FR-124）。elapsed/last 都是毫秒；pct 只是粗估，别当承诺。 */
    static String scanJson() {
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("running", SCAN_RUN);
        o.put("i", SCAN_I);
        o.put("n", SCAN_N);
        o.put("name", SCAN_NAME);
        o.put("canceled", SCAN_CANCEL);
        long el = SCAN_RUN && SCAN_T0 > 0 ? System.currentTimeMillis() - SCAN_T0 : 0;
        o.put("elapsed", el);
        o.put("last_ms", LAST_MS);
        int pct = 0;
        if (SCAN_N > 0 && SCAN_I > 0) pct = Math.min(99, SCAN_I * 100 / SCAN_N);
        if (SCAN_RUN && pct == 0 && LAST_MS > 0) pct = (int) Math.min(60, el * 60 / LAST_MS);
        o.put("pct", pct);
        o.put("err", ERR);
        return o.toString();
    }

    /** 取消在跑的那一轮：只 kill 子进程，账本/视图一律不动——半轮数据不该进事实源。 */
    static String scanCancelJson() {
        if (!SCAN_RUN) { SCAN_CANCEL = false; return poolErr("现在没有在跑的扫描"); }
        SCAN_CANCEL = true;
        Process p = CUR;
        System.out.println("SCAN 取消请求（pid=" + (p == null ? "-" : "有") + "）");
        if (p != null) {
            try { p.destroy(); } catch (Throwable ignore) { }
        }
        return "{\"schema\":1,\"ok\":true,\"canceled\":true}";
    }

    /** 今天 journal 末行；没有就是 null。缓存丢了的时候，页面靠它还能出表。 */
    static org.json.JSONObject lastJournal() {
        try {
            // 按最新交易日分区找，不按"今天"——周末开机时今天根本没有文件
            String ymd = Journal.latestYmd(dataDir.toFile());
            if (ymd == null) return null;
            String ln = Journal.lastLine(dataDir.toFile(), ymd);
            return ln == null ? null : new org.json.JSONObject(ln);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 今天 journal 末行的 cycle；没有就是 0。服务重启后接着往下数，不归零。 */
    static int lastJournalCycle() {
        try {
            // 注意分区键是**数据所属交易日**，不是自然日：周末开机时数据还是上周五的，
            // Runner 会继续往周五那个文件追加（date=20261204、cycle 33、34…）。
            // 所以这里必须跟 Runner 用同一个口径：取最新分区的末条。
            String ymd = Journal.latestYmd(dataDir.toFile());
            if (ymd == null) return 0;
            return Journal.lastCycle(dataDir.toFile(), ymd);
        } catch (Throwable t) {
            return 0;
        }
    }

    static boolean loadView(boolean required) {        Path v = dataDir.resolve("view.json");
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
            String inm = null, origin = null, host = null, ctype = null;
            // If-None-Match 管 304；另外三个管写接口的来路校验，见 writeGuard
            while ((h = readLine(in)) != null && !h.isEmpty()) {
                int c = h.indexOf(':');
                if (c <= 0) continue;
                String k = h.substring(0, c).trim().toLowerCase();
                String v = h.substring(c + 1).trim();
                if (k.equals("if-none-match")) inm = v;
                else if (k.equals("origin")) origin = v;
                else if (k.equals("host")) host = v;
                else if (k.equals("content-type")) ctype = v;
            }
            // POST 只给写接口（加票/移出/立刻跑一轮）。其它一律 405：
            // 读接口被 POST 打进来本身无害，但让"哪些能动状态"一目了然
            if (!"GET".equals(method) && !"HEAD".equals(method) && !"POST".equals(method)) {
                send(s, "405 Method Not Allowed", "text/plain; charset=utf-8",
                        "只支持 GET".getBytes(StandardCharsets.UTF_8));
                return;
            }
            int q = path.indexOf('?');
            String qs = q >= 0 ? path.substring(q + 1) : "";
            if (q >= 0) path = path.substring(0, q);
            path = URLDecoder.decode(path, "UTF-8");

            if ("/favicon.ico".equals(path)) {
                send(s, "204 No Content", null, new byte[0]);
                return;
            }
            if ("POST".equals(method) && !path.startsWith("/api/pool/")
                    && !"/api/refresh".equals(path) && !"/api/params".equals(path)
                    && !"/api/scan".equals(path) && !"/api/journal/prune".equals(path)
                    && !"/api/names/reload".equals(path)
                    && !"/api/ui/state".equals(path)
                    && !"/api/keys".equals(path)
                    && !"/api/flowscan".equals(path)
                    && !"/api/lhbscan".equals(path)
                    && !"/api/lan".equals(path)
                    && !"/api/upgrade".equals(path)) {
                send(s, "405 Method Not Allowed", "text/plain; charset=utf-8",
                        "这个地址只收 GET".getBytes(StandardCharsets.UTF_8));
                return;
            }
            // 注意别跟下面的 /api/journal（台账查询，带 from/to/code）撞车：统计另起一段
            if ("/api/names/stat".equals(path)) {
                send(s, "200 OK", "application/json; charset=utf-8",
                        namesStatJson().getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/names/reload".equals(path)) {
                if (!"POST".equals(method)) {
                    send(s, "405 Method Not Allowed", "application/json; charset=utf-8",
                            "{\"schema\":1,\"ok\":false,\"err\":\"重读名单请用 POST\"}".getBytes(StandardCharsets.UTF_8));
                    return;
                }
                String g = writeGuard(origin, host, ctype);
                if (g != null) {
                    send(s, "403 Forbidden", "application/json; charset=utf-8",
                            poolErr(g).getBytes(StandardCharsets.UTF_8));
                    return;
                }
                String body = namesReloadJson();
                send(s, body.contains("\"ok\":true") ? "200 OK" : "400 Bad Request",
                        "application/json; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/journal/stat".equals(path)) {
                send(s, "200 OK", "application/json; charset=utf-8",
                        journalStatJson().getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/journal/prune".equals(path)) {
                if (!"POST".equals(method)) {
                    send(s, "405 Method Not Allowed", "application/json; charset=utf-8",
                            "{\"schema\":1,\"ok\":false,\"err\":\"归档请用 POST\"}".getBytes(StandardCharsets.UTF_8));
                    return;
                }
                String g = writeGuard(origin, host, ctype);
                if (g != null) {
                    send(s, "403 Forbidden", "application/json; charset=utf-8",
                            poolErr(g).getBytes(StandardCharsets.UTF_8));
                    return;
                }
                String body = journalPruneJson(qs);
                send(s, body.contains("\"ok\":true") ? "200 OK" : "400 Bad Request",
                        "application/json; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/params/versions".equals(path)) {
                send(s, "200 OK", "application/json; charset=utf-8",
                        paramsVersionsJson().getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/params/dry".equals(path)) {
                String body = paramsDryJson(qs);
                send(s, "200 OK", "application/json; charset=utf-8",
                        body.getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/keys".equals(path)) {
                if ("POST".equals(method)) {
                    String g = writeGuard(origin, host, ctype);
                    if (g != null) {
                        send(s, "403 Forbidden", "application/json; charset=utf-8",
                                poolErr(g).getBytes(StandardCharsets.UTF_8));
                        return;
                    }
                    String body = keysSet(qs);
                    send(s, body.contains("\"ok\":true") ? "200 OK" : "400 Bad Request",
                            "application/json; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
                    return;
                }
                send(s, "200 OK", "application/json; charset=utf-8",
                        keysGet().getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/params".equals(path)) {
                if ("POST".equals(method)) {
                    String g = writeGuard(origin, host, ctype);
                    if (g != null) {
                        send(s, "403 Forbidden", "application/json; charset=utf-8",
                                poolErr(g).getBytes(StandardCharsets.UTF_8));
                        return;
                    }
                    String body = qp(qs, "rollback").equals("1") ? paramsRollbackJson()
                            : (!qp(qs, "ver").trim().isEmpty() ? paramsRestoreJson(qs) : paramsSetJson(qs));
                    send(s, body.contains("\"ok\":true") ? "200 OK" : "400 Bad Request",
                            "application/json; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
                    return;
                }
                send(s, "200 OK", "application/json; charset=utf-8",
                        paramsJson().getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/names".equals(path)) {
                send(s, "200 OK", "application/json; charset=utf-8",
                        namesJson(qs).getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/pool".equals(path)) {
                send(s, "200 OK", "application/json; charset=utf-8",
                        poolOk().getBytes(StandardCharsets.UTF_8));
                return;
            }
            // 只校验写请求的来路；GET 打写接口仍然走下面的 405，不在这里报 403
            if ("POST".equals(method)
                    && ("/api/pool/add".equals(path) || "/api/pool/remove".equals(path)
                        || "/api/pool/group".equals(path) || "/api/refresh".equals(path)
                        || "/api/scan".equals(path))) {
                String g = writeGuard(origin, host, ctype);
                if (g != null) {
                    send(s, "403 Forbidden", "application/json; charset=utf-8",
                            poolErr(g).getBytes(StandardCharsets.UTF_8));
                    return;
                }
            }
            if ("/api/pool/add".equals(path) || "/api/pool/remove".equals(path)
                    || "/api/pool/group".equals(path)) {
                if (!"POST".equals(method)) {
                    send(s, "405 Method Not Allowed", "application/json; charset=utf-8",
                            "{\"schema\":1,\"ok\":false,\"err\":\"加票/移出/改分组请用 POST\"}".getBytes(StandardCharsets.UTF_8));
                    return;
                }
                String body = "/api/pool/add".equals(path) ? poolAddJson(qs)
                        : ("/api/pool/remove".equals(path) ? poolRemoveJson(qs) : poolGroupJson(qs));
                // 回包里的 ok 决定状态码：400 时前端直接把 err 弹出来
                send(s, body.contains("\"ok\":true") ? "200 OK" : "400 Bad Request",
                        "application/json; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/scan".equals(path)) {
                if ("POST".equals(method)) {
                    String body = scanCancelJson();
                    send(s, body.contains("\"ok\":true") ? "200 OK" : "400 Bad Request",
                            "application/json; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
                    return;
                }
                send(s, "200 OK", "application/json; charset=utf-8",
                        scanJson().getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/refresh".equals(path)) {
                if (!"POST".equals(method)) {
                    send(s, "405 Method Not Allowed", "application/json; charset=utf-8",
                            "{\"schema\":1,\"ok\":false,\"err\":\"立刻刷新请用 POST\"}".getBytes(StandardCharsets.UTF_8));
                    return;
                }
                String body = refreshJson();
                send(s, body.contains("\"ok\":true") ? "200 OK" : "400 Bad Request",
                        "application/json; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/quit".equals(path)) {
                // 自动化部署用：换包之后要停旧进程，Windows 上 taskkill 需要管理员授权，
                // 每次改动都卡在弹窗上。给一个自退出口子，先回包再退（否则 curl 只看到断连）。
                // 只绑 127.0.0.1，带 yes=1 才算数——免得手滑点到 /api/quit 就把盯盘台关了。
                if (!"yes=1".equals(qs)) {
                    send(s, "400 Bad Request", "application/json; charset=utf-8",
                            "{\"schema\":1,\"err\":\"要 /api/quit?yes=1\"}".getBytes(StandardCharsets.UTF_8));
                    return;
                }
                System.out.println("QUIT 收到 /api/quit?yes=1，服务退出");
                send(s, "200 OK", "application/json; charset=utf-8",
                        ("{\"ok\":true,\"pid\":" + ProcessHandle.current().pid() + "}").getBytes(StandardCharsets.UTF_8));
                new Thread(() -> {
                    try { Thread.sleep(300); } catch (InterruptedException ignore) { }
                    System.out.flush();
                    System.exit(0);
                }, "quit").start();
                return;
            }
            if ("/api/upgrade".equals(path)) {
                // #669 本地一键换装：仅本机(writeGuard) + yes=1；预检/备份/派独立部署进程后自退。
                // 不接公网，包只来自 assets/pkg；换装流程在独立 deploy.ps1 进程里完成，本 JVM 退出后由其接管。
                if (!"POST".equals(method)) {
                    send(s, "405 Method Not Allowed", "application/json; charset=utf-8",
                            "{\"schema\":1,\"ok\":false,\"err\":\"换装请用 POST\"}".getBytes(StandardCharsets.UTF_8));
                    return;
                }
                String g = writeGuard(origin, host, ctype);
                if (g != null) {
                    send(s, "403 Forbidden", "application/json; charset=utf-8",
                            poolErr(g).getBytes(StandardCharsets.UTF_8));
                    return;
                }
                if (!"yes=1".equals(qs)) {
                    send(s, "400 Bad Request", "application/json; charset=utf-8",
                            "{\"schema\":1,\"ok\":false,\"err\":\"要 /api/upgrade?yes=1\"}".getBytes(StandardCharsets.UTF_8));
                    return;
                }
                String body = upgradeDispatchJson();
                send(s, body.contains("\"ok\":true") ? "200 OK" : "400 Bad Request",
                        "application/json; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/upgrade/status".equals(path)) {
                send(s, "200 OK", "application/json; charset=utf-8",
                        upgradeStatusJson().getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/update".equals(path)) {
                // 4.5.29（FR-178）：检查更新。只做"告诉你有没有新版"，不自动下载、
                // 不自动替换——包换不换由人决定。
                // #660：短缓存 60s + 本地快照兜底 + 失败原因细分；不改判定口径。
                // #667：不走公网分发，默认只读包内本地快照；仅 data/update_url.txt 显式
                // 写了 http 地址时才去该自定义源取指针，不再内置公网镜像。
                if (UPD_CACHE != null && System.currentTimeMillis() - UPD_CACHE_AT < UPD_CACHE_TTL) {
                    send(s, "200 OK", "application/json; charset=utf-8",
                            UPD_CACHE.toString().getBytes(StandardCharsets.UTF_8));
                    return;
                }
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("cur", APP);
                o.put("ok", false);
                try {
                    // #667：默认不联网，直接走下面的本地快照兜底；只有本机在
                    // data/update_url.txt 显式写了 http 地址，才把它当作自定义版本源。
                    String[] cand = new String[0];
                    java.nio.file.Path du = assets.getParent().resolve("data").resolve("update_url.txt");
                    if (Files.isRegularFile(du)) {
                        for (String ln : new String(Files.readAllBytes(du), StandardCharsets.UTF_8).split("\n")) {
                            String t = ln.trim();
                            if (t.startsWith("http")) { cand = new String[]{t}; break; }
                        }
                    }
                    org.json.JSONObject j = null;
                    Throwable last = null;
                    String used = "";
                    for (String u : cand) {
                        try {
                            j = new org.json.JSONObject(PtrPull.readLoc(u));
                            used = u;
                            break;
                        } catch (Throwable t) {
                            last = t;
                        }
                    }
                    // 联网全失败：读包内本地快照兜底，至少把随包那份版本记录展示出来，不留白
                    boolean localFallback = false;
                    if (j == null) {
                        java.nio.file.Path snap = root.resolve("pc").resolve("version.json");
                        if (Files.isRegularFile(snap)) {
                            try {
                                j = new org.json.JSONObject(new String(Files.readAllBytes(snap), StandardCharsets.UTF_8));
                                localFallback = true;
                            } catch (Throwable ignore) { j = null; }
                        }
                    }
                    if (j == null) throw last;
                    if (localFallback) o.put("via", "local");
                    else o.put("via", "custom");
                    String latest = j.optString("ver", "");
                    o.put("latest", latest);
                    o.put("notes", j.optString("notes", ""));
                    String url = j.optString("url", "");
                    // 线上/快照未挂公网包时，兜底指向本机 assets/pkg/ 最新归档包（同网升级用）
                    if (url.isEmpty()) {
                        String localPkg = latestPkgName();
                        if (localPkg != null) {
                            String base = "http://" + ((host == null || host.isEmpty()) ? "127.0.0.1:8898" : host);
                            url = base + "/api/pkg?f=" + java.net.URLEncoder.encode(localPkg, "UTF-8").replace("+", "%20");
                        }
                    }
                    o.put("url", url);
                    o.put("at", j.optString("at", ""));
                    o.put("hasNew", cmpVer(APP, latest) < 0);
                    // 4.9.0：线上版本文件若带 hist（最近几版），一并吐给界面，省得再抓一次
                    org.json.JSONArray hh = j.optJSONArray("hist");
                    o.put("hist", hh == null ? new org.json.JSONArray() : hh);
                    o.put("ok", true);
                    UPD_CACHE = o;
                    UPD_CACHE_AT = System.currentTimeMillis();
                } catch (Throwable t) {
                    o.put("err", updErrKind(t) + ": " + t.getMessage());
                }
                send(s, "200 OK", "application/json; charset=utf-8", o.toString().getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/version".equals(path)) {
                // fp 一起带上：前端状态栏直接显示，不必为一行摘要再打一次 /api/fp
                String js = "{\"v\":" + V + ",\"cycle\":" + CYCLE + ",\"next\":" + NEXT
                        + ",\"sat\":" + STRUCT_AT
                        + ",\"err\":" + J(ERR) + ",\"ms\":" + LAST_MS
                        // 上一轮每一跳打到的站点、各自的峰值并发与请求数（T-28）。
                        // 想确认"是不是被上游限速了"不用翻 serve.log，一条 curl 就能看。
                        + ",\"host\":" + J(Data.hostStat())
                        + ",\"fp\":\"" + Journal.fp() + "\""
                        // poolRev 是"现在的池子"，usedRev 是"上一轮实际用的池子"。
                        // 两者一致才算加票那一轮跑完了——比拿行数猜可靠：
                        // 池子里有一只取数失败，行数永远追不上，会白踢好几轮。
                        + ",\"poolRev\":\"" + poolRev() + "\",\"usedRev\":\"" + USED_REV + "\"}";
                send(s, "200 OK", "application/json; charset=utf-8", js.getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/fp".equals(path)) {
                // 调试用：把指纹拆开给前端/脚本看，出问题能定位到哪一项变了。
                // journal 里只存 8 位 hash（省体积），明文不外泄也不落盘。
                java.util.LinkedHashMap<String, String> pm = Journal.fpParts();
                StringBuilder pb = new StringBuilder("{");
                for (java.util.Map.Entry<String, String> e : pm.entrySet()) {
                    if (pb.length() > 1) pb.append(',');
                    pb.append(J(e.getKey())).append(':').append(J(e.getValue()));
                }
                pb.append('}');
                String js = "{\"schema\":\"fp/1\",\"fp\":\"" + Journal.fp() + "\",\"n\":" + pm.size()
                        + ",\"raw\":" + J(Journal.fpRaw()) + ",\"parts\":" + pb + "}";
                send(s, "200 OK", "application/json; charset=utf-8", js.getBytes(StandardCharsets.UTF_8));
                return;
            }
            // T-110：上次操作记忆（页签/选中票/排序/可做度过滤）。GET 读、POST?d= 写
            if ("/api/ui/state".equals(path)) {
                if ("POST".equals(method)) {
                    String g0 = writeGuard(origin, host, ctype);
                    if (g0 != null) {
                        send(s, "403 Forbidden", "application/json; charset=utf-8",
                                poolErr(g0).getBytes(StandardCharsets.UTF_8));
                        return;
                    }
                    String rb = uiStateSet(qp(qs, "d"));
                    send(s, rb.contains("\"ok\":true") ? "200 OK" : "400 Bad Request",
                            "application/json; charset=utf-8", rb.getBytes(StandardCharsets.UTF_8));
                    return;
                }
                send(s, "200 OK", "application/json; charset=utf-8",
                        uiStateGet().getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/health".equals(path)) {
                // 12.75：全项目数据时效的唯一出口。每项都答"哪天、哪来、差几个交易日"。
                send(s, "200 OK", "application/json; charset=utf-8",
                        healthJson().getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/shell".equals(path)) {
                send(s, "200 OK", "application/json; charset=utf-8",
                        shellJson().getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/lan".equals(path)) {
                // 4.5.26：手机取表开关。只改一个标记文件，绑哪个地址由下次启动的 main 决定，
                // 重启这件事不在这里做——自己把自己掐了，页面会以为服务挂了。
                // 开了局域网以后这个口就从"只有本机能打"变成"全内网能打"，
                // 所以必须过 writeGuard：别的机器想顺手把它关上，不该得逞。
                String g = writeGuard(origin, host, ctype);
                if (g != null) {
                    send(s, "403 Forbidden", "application/json; charset=utf-8",
                            poolErr(g).getBytes(StandardCharsets.UTF_8));
                    return;
                }
                String want = (qs.contains("on=1") || qs.contains("on=true")) ? "1" : "0";
                try {
                    Files.createDirectories(dataDir);
                    Files.write(dataDir.resolve("lan.txt"), want.getBytes(StandardCharsets.UTF_8));
                } catch (Throwable t) {
                    send(s, "500 Internal Server Error", "application/json; charset=utf-8",
                            ("{\"ok\":false,\"why\":\"" + t.getClass().getSimpleName() + "\"}").getBytes(StandardCharsets.UTF_8));
                    return;
                }
                boolean on = "1".equals(want);
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("ok", true);
                o.put("on", on);
                o.put("active", LAN_ON);
                o.put("restart", on != LAN_ON);   // 写进去的和正在跑的不一致，就得重启一次才生效
                send(s, "200 OK", "application/json; charset=utf-8", o.toString().getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.equals("/api/ptr/latest")) {
                // 4.5.26：把本机 assets 里的表养成一份标准 latest.json，给手机端（或别的机器）当指针用。
                // 手机在同一局域网时填 http://<PC>:8898/api/ptr/latest 就能换表，不必等出包重装。
                // 这份指针的 url 指向本机 /api/tab/<文件>，所以手机取到的就是 PC 上这份数据。
                org.json.JSONObject tb = new org.json.JSONObject();
                String base = "http://" + ((host == null || host.isEmpty()) ? "127.0.0.1:8898" : host);
                java.io.File[] fs = assets.toFile().listFiles();
                int n2 = 0;
                if (fs != null) for (java.io.File f : fs) {
                    String nm = f.getName();
                    if (!f.isFile()) continue;
                    if (!(nm.endsWith(".json") || nm.endsWith(".txt"))) continue;
                    String low = nm.toLowerCase();
                    if (low.equals("cdn_map.json") || low.equals("ptr.txt") || low.startsWith("tbl_digest") || low.endsWith(".md5")) continue;
                    org.json.JSONObject one = new org.json.JSONObject();
                    one.put("url", base + "/api/tab/" + nm);
                    one.put("md5", PtrPull.md5Of(f));
                    one.put("bytes", f.length());
                    tb.put(nm, one);
                    n2++;
                }
                org.json.JSONObject po = new org.json.JSONObject();
                po.put("gen", new java.text.SimpleDateFormat("yyyyMMddHHmm").format(new java.util.Date()));
                po.put("src", "pc-panel");
                po.put("n", n2);
                po.put("tables", tb);
                send(s, "200 OK", "application/json; charset=utf-8",
                        po.toString().getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.startsWith("/api/tab/")) {
                // 只认 assets 里真实存在的 .json/.txt，且文件名受白名单字符集约束：
                // 否则这里等于开了一个任意文件读取口。
                String nm = path.substring("/api/tab/".length());
                if (!nm.matches("[A-Za-z0-9_.-]{1,64}") || !(nm.endsWith(".json") || nm.endsWith(".txt"))
                        || nm.contains("..")) {
                    send(s, "404 Not Found", "text/plain; charset=utf-8",
                            "no such table".getBytes(StandardCharsets.UTF_8));
                    return;
                }
                java.io.File f = new java.io.File(assets.toFile(), nm);
                if (!f.isFile()) {
                    send(s, "404 Not Found", "text/plain; charset=utf-8",
                            "no such table".getBytes(StandardCharsets.UTF_8));
                    return;
                }
                byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
                send(s, "200 OK", "application/json; charset=utf-8", b);
                return;
            }
            if (path.equals("/api/pkg")) {
                // #665 渠道A：局域网自托管分发包下载口。只读 assets/pkg/ 下归档包，
                // 文件名白名单字符集 + 后缀(.zip/.apk) + 不含 ..；不列举目录、不执行。
                String nm = qp(qs, "f");
                if (!nm.matches("[A-Za-z0-9_.-]{1,64}") || !(nm.endsWith(".zip") || nm.endsWith(".apk"))
                        || nm.contains("..")) {
                    send(s, "404 Not Found", "text/plain; charset=utf-8",
                            "no such package".getBytes(StandardCharsets.UTF_8));
                    return;
                }
                java.io.File f = new java.io.File(assets.resolve("pkg").toFile(), nm);
                if (!f.isFile()) {
                    send(s, "404 Not Found", "text/plain; charset=utf-8",
                            "no such package".getBytes(StandardCharsets.UTF_8));
                    return;
                }
                byte[] pb = java.nio.file.Files.readAllBytes(f.toPath());
                String fn = java.net.URLEncoder.encode(nm, "UTF-8").replace("+", "%20");
                String dl = "Content-Disposition: attachment; filename=\"" + nm
                        + "\"; filename*=UTF-8''" + fn + "\r\n";
                send(s, "200 OK", "application/octet-stream", dl, pb);
                return;
            }
            if (path.startsWith("/api/ptr")) {
                // 4.5.24：产线表拉取通道。?run=1 手动跑一次，不带参数只读回执。
                // 没配指针时也返回 ok=true、configured=false，界面据此说"未配置"而不是"失败"。
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("last", PtrPull.LAST == null ? "" : PtrPull.LAST);
                o.put("day", PtrPull.DAY == null ? "" : PtrPull.DAY);
                o.put("asof", PtrPull.ASOF == null ? "" : PtrPull.ASOF);
                o.put("failn", PtrPull.FAILN);
                o.put("at", PtrPull.AT);
                o.put("hb", HB_AT);
                o.put("src", PtrPull.SRC == null ? "" : PtrPull.SRC);
                String u = PtrPull.urlOf(dataDir.toFile(), assets.toFile());
                o.put("configured", !u.isEmpty());
                o.put("mode", u.isEmpty() ? "" : (PtrPull.isHttp(u) ? "http" : "local"));
                o.put("url", u);
                o.put("detail", PtrPull.DETAIL == null ? "{}" : PtrPull.DETAIL);
                if (qs != null && qs.contains("run=1")) {
                    if (RUNLOCK.tryAcquire()) {
                        try {
                            o.put("run", PtrPull.run(dataDir.toFile(), assets.toFile(),
                                    dataDir.resolve("journal").toFile()));
                        } finally { RUNLOCK.release(); }
                    } else {
                        o.put("run", "busy");
                    }
                    // 跑完再读一次明细，否则返回的永远是上一轮那份
                    o.put("last", PtrPull.LAST == null ? "" : PtrPull.LAST);
                    o.put("day", PtrPull.DAY == null ? "" : PtrPull.DAY);
                    o.put("asof", PtrPull.ASOF == null ? "" : PtrPull.ASOF);
                    o.put("failn", PtrPull.FAILN);
                    o.put("at", PtrPull.AT);
                    o.put("detail", PtrPull.DETAIL == null ? "{}" : PtrPull.DETAIL);
                }
                send(s, "200 OK", "application/json; charset=utf-8",
                        o.toString().getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.startsWith("/api/eod")) {
                // 4.5.24：盘后编排的账本。不带参数看今天跑没跑成；?run=1 强制补跑一次。
                org.json.JSONObject o = new org.json.JSONObject();
                java.util.Date now = new java.util.Date();
                String day8 = new java.text.SimpleDateFormat("yyyyMMdd").format(now);
                String hm5 = new java.text.SimpleDateFormat("HHmm").format(now);
                File jd = dataDir.resolve("journal").toFile();
                o.put("day", day8);
                o.put("hm", hm5);
                o.put("bus", busDay(day8));
                o.put("done", Eod.done(jd, day8));
                o.put("rec", new org.json.JSONObject(Eod.read(jd, day8)));
                if (qs != null && qs.contains("run=1")) {
                    String r = Eod.force(dataDir.toFile(), assets.toFile(), jd, day8);
                    if ("busy".equals(r)) o.put("run", "busy");
                    else {
                        o.put("run", "ok");
                        o.put("done", Eod.done(jd, day8));
                        o.put("rec", new org.json.JSONObject(Eod.read(jd, day8)));
                    }
                }
                send(s, "200 OK", "application/json; charset=utf-8",
                        o.toString().getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/rows".equals(path)) {
                String[] r = rowsJson(qs);
                send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.startsWith("/api/quote")) {
                String[] r = quoteJson(qs);
                send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.startsWith("/api/flowrank")) {
                String[] r = flowRankJson(qs);
                send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.startsWith("/api/board/hist")) {
                String[] r = boardHistJson(qs);
                send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.startsWith("/api/analog")) {
                String[] r = analogJson(qp(qs, "c").trim(), qs);
                send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.startsWith("/api/cost")) {
                String[] r = costJson(qp(qs, "c").trim());
                send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.startsWith("/api/emotion")) {
                String[] r = emotionJson(qs);
                send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.startsWith("/api/board")) {
                String[] r = boardJson(qs);
                send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                return;
            }
            // T-77：手动触发一次龙虎榜扫描（几秒~十几秒，立即返回）。日常由 LhbScan 线程在 18:40 后自己跑。
            if (path.startsWith("/api/lhbscan")) {
                // ?d=2026-12-04 补扫某天（口径回溯核对用）；不给就扫今天
                String dv = qp(qs, "d").trim();
                boolean back = dv.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}");
                boolean started = LhbScan.requestScan(back ? dv : null);
                String body = "{\"schema\":1,\"started\":" + started
                        + ",\"d\":\"" + (back ? dv : LhbScan.day()) + "\",\"n\":" + LhbScan.n() + "}";
                send(s, "200 OK", "application/json; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
                return;
            }
            // T-76：手动触发一次收盘资金扫描（几十秒，立即返回）。日常由 FlowScan 线程在 15:05 后自己跑。
            if (path.startsWith("/api/flowscan")) {
                boolean started = FlowScan.requestScan();
                String body = "{\"schema\":1,\"started\":" + started
                        + ",\"d\":\"" + FlowScan.day() + "\",\"n\":" + FlowScan.got() + "}";
                send(s, "200 OK", "application/json; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
                return;
            }
            // T-107：逐日主力净额（本机归档口径，不是外部接口）
            if (path.startsWith("/api/flow")) {
                String c0 = qp(qs, "c").trim();
                int n0 = 20;
                try { n0 = Integer.parseInt(qp(qs, "n")); } catch (Throwable ignore) { }
                if (n0 < 1 || n0 > 90) n0 = 20;
                org.json.JSONObject o1;
                if (c0.length() == 6) o1 = com.doubao.chanlun.FlowArch.read(dataDir.toFile(), c0, n0);
                else { o1 = new org.json.JSONObject(); o1.put("code", c0); o1.put("n", 0); o1.put("days", new org.json.JSONArray()); }
                o1.put("schema", 1);
                o1.put("src", "local");   // 本机归档：口径写死，别跟东财的逐日资金混着说
                send(s, "200 OK", "application/json; charset=utf-8", o1.toString().getBytes(StandardCharsets.UTF_8));
                return;
            }
            // T-106：选中即算——前端点了票就把这只报上来，服务端立刻单票重算一轮
            if (path.startsWith("/api/focus")) {
                String c0 = qp(qs, "c").trim();
                org.json.JSONObject o0 = new org.json.JSONObject();
                o0.put("schema", 1);
                o0.put("c", c0);
                boolean ok0 = false;
                // 只在盘中、且当前没有一轮在跑时才抢跑：跟定时轮 killer 是同一个 RUNLOCK，
                // 抢不到就等下一分钟——宁可慢一拍，也不许两轮同时写 view.json
                if (c0.length() == 6 && com.doubao.chanlun.Data.isTradingSession() && RUNLOCK.tryAcquire()) {
                    try { ok0 = runOnce(c0); } finally { RUNLOCK.release(); }
                }
                o0.put("ran", ok0);
                o0.put("v", V);
                send(s, "200 OK", "application/json; charset=utf-8", o0.toString().getBytes(StandardCharsets.UTF_8));
                return;
            }
            // T-85：席位反查——?name=席位全名，返回该席位在 data/lhb/ 那段区间里的逐笔上榜明细
            if (path.startsWith("/api/seat")) {
                String[] r = seatJson(qs);
                send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.startsWith("/api/money")) {
                String[] r = moneyJson(qs);
                send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                return;
            }
            // 强势观察榜：断板承接/高标回踩（pullback）+ 首阴回调（shouyin），只读形态观察，不进首选
            if ("/api/strong".equals(path)) {
                String[] r = strongJson(qp(qs, "seg"));
                send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                return;
            }
            // 强榜 T+1 三档手动补抓：?slot=morning|noon|close，不给则补当前档/收盘。
            if (path.startsWith("/api/strong/overlay")) {
                String slot = qp(qs, "slot").trim();
                boolean started = StrongOverlay.requestCapture(slot);
                org.json.JSONObject ov = StrongOverlay.read();
                String body = "{\"schema\":1,\"started\":" + started
                        + ",\"overlay\":" + ov.toString() + "}";
                send(s, "200 OK", "application/json; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.startsWith("/api/export")) {
                String[] r = exportCsv(qs);
                if ("200 OK".equals(r[0])) {
                    // 中文文件名要用 filename*=UTF-8''…：直接塞中文进 filename= 老浏览器会乱码
                    String fn = java.net.URLEncoder.encode(r[2], "UTF-8").replace("+", "%20");
                    send(s, r[0], "text/csv; charset=utf-8",
                            "Content-Disposition: attachment; filename=\"" + r[2] + "\"; filename*=UTF-8''" + fn + "\r\n",
                            r[1].getBytes(StandardCharsets.UTF_8));
                } else {
                    send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                }
                return;
            }
            if (path.startsWith("/api/log/export")) {
                // 4.13.0：把最近 days 天的落盘日志拼成一份文本让界面下载。
                int days = 7;
                for (String kv : qs.split("&")) {
                    if (kv.startsWith("days=")) {
                        try { days = Integer.parseInt(kv.substring(5)); } catch (NumberFormatException ignore) { }
                    }
                }
                send(s, "200 OK", "text/plain; charset=utf-8",
                        Logs.export(days).getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.startsWith("/api/log")) {
                // 4.12.2：界面读运行日志。tail=行数，lvl=all|warn|err，只读不写。
                int tail = 200;
                String lvl = "all";
                for (String kv : qs.split("&")) {
                    if (kv.startsWith("tail=")) {
                        try { tail = Integer.parseInt(kv.substring(5)); } catch (NumberFormatException ignore) { }
                    } else if (kv.startsWith("lvl=")) lvl = kv.substring(4);
                }
                send(s, "200 OK", "application/json; charset=utf-8",
                        Logs.json(Math.max(1, Math.min(tail, 600)), lvl).getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.startsWith("/api/journal")) {
                String[] r = journalJson(qs);
                send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.startsWith("/api/bt")) {
                String[] r = btJson(qs);
                send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/sflow".equals(path)) {
                String[] r = sflowJson(qs);
                send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.startsWith("/api/bcomps")) {
                String[] r = bcompsJson(qs);
                send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                return;
            }
            // #675 M1 研究样本对照台：只读样本清单 / 特征分布（旁路归档口径，不回写主表）
            if (path.startsWith("/api/research/samples")) {
                String[] r = researchSamplesJson(qs);
                send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.startsWith("/api/research/dist")) {
                String[] r = researchDistJson(qs);
                send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                return;
            }
            // M4 在榜对照：当前在册票客观档位 ↔ 历史样本各档样本量（只读，不给相似度分/潜力分/排名）
            if (path.startsWith("/api/research/now")) {
                String[] r = researchNowJson(qs);
                send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.startsWith("/api/ledger")) {
                String[] r = ledgerJson(qs);
                send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.startsWith("/api/brief/")) {
                String[] r = briefJson(path.substring("/api/brief/".length()));
                send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.startsWith("/api/detail/")) {
                String[] r = detailJson(path.substring("/api/detail/".length()));
                send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/cand".equals(path)) {
                String[] r = candJson();
                send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                return;
            }
            /* 4.11.1 悬停兜底刷新：单只现价。只在鼠标停住 800ms 才被调，
             * 服务端再兜 3 秒——防的是"同一行反复进出"和"多窗口一起刷"这两种打法。 */
            if ("/api/q1".equals(path)) {
                send(s, "200 OK", "application/json; charset=utf-8",
                        q1Json(qp(qs, "code")).getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.startsWith("/api/kline/")) {
                String[] r = klineJson(path.substring("/api/kline/".length()), qs, inm);
                send(s, r[0], "application/json; charset=utf-8", r[1].getBytes(StandardCharsets.UTF_8));
                return;
            }
            if ("/api/stream".equals(path)) {
                stream(s);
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

    /**
     * view.json 里资金口径的两个字段名会误导下游，这里改成不会看错的：
     *   原 in → flow_in（净流入家数）
     *   原 dn → flow_n （有资金数据的家数）—— 名字叫 dn，存的却是 BoardFlow.F.n，
     *             谁按"下跌家数"用谁错。手机上这个坑一直留着，PC 端不再继承。
     * 其余字段原样复制，不改口径。
     */
    static org.json.JSONArray flowName(org.json.JSONArray src) {
        org.json.JSONArray out = new org.json.JSONArray();
        if (src == null) return out;
        for (int i = 0; i < src.length(); i++) {
            org.json.JSONObject x = src.optJSONObject(i);
            if (x == null) continue;
            org.json.JSONObject y = new org.json.JSONObject();
            java.util.Iterator<String> it = x.keys();
            while (it.hasNext()) {
                String k = it.next();
                if ("in".equals(k)) y.put("flow_in", x.optInt(k, 0));
                else if ("dn".equals(k)) y.put("flow_n", x.optInt(k, 0));
                else y.put(k, x.opt(k));
            }
            out.put(y);
        }
        return out;
    }

    /** 12.71：从板块/主题数组里摘掉前端不用的重字段（seq、comp），原地改 */
    static void slim(org.json.JSONArray a) {
        for (int i = 0; a != null && i < a.length(); i++) {
            org.json.JSONObject y = a.optJSONObject(i);
            if (y == null) continue;
            y.remove("seq");
            y.remove("comp");
        }
    }

    /* ---------------- /api/board（板块工作区，契约 4d） ---------------- */

    /**
     * 主题 + 细分板块的热度与当日资金。一次给全：189 个板块约 25KB，
     * 按主题切分请求反而让"切主题就断一下"的观感回来。
     *
     * 两套口径必须分开摆：
     *   score/m1/u/amtR/zt/onb 来自 boardhot，是「热度」口径（百分位，跨天可比）；
     *   mf/in/n/top1 来自 boardflow，是「当日资金」收盘快照，与页面实时净额不是同一时点。
     * 混在一起看会得出"热度高=资金进"的错误结论，所以字段名不合并，页面也分两栏。
     */
    /* ---------------- /api/board/hist（12.7：轮动的时间轴） ----------------
     * 只读 data/boardhist/*.json（Runner 每轮按产线日期落一份收盘快照）。
     * 参数 n = 取最近几份，缺省 10，上限 20。
     * 缺哪天就如实留空：不按前后日插值，也不拿今天的数冒充昨天——
     * "这个板块昨天在不在榜" 这种判断，错一天比没有更糟。 */
    static String[] boardHistJson(String qs) {
        int want = 10;
        try {
            for (String kv : (qs == null ? "" : qs).split("&")) {
                int e = kv.indexOf('=');
                if (e < 0) continue;
                if ("n".equals(kv.substring(0, e))) want = Integer.parseInt(kv.substring(e + 1).trim());
            }
        } catch (Throwable ignore) { }
        if (want < 1) want = 1;
        if (want > 20) want = 20;

        java.util.List<String> days = new java.util.ArrayList<String>();
        java.util.TreeMap<String, java.io.File> fm = new java.util.TreeMap<String, java.io.File>();
        try {
            java.io.File d = dataDir.resolve("boardhist").toFile();
            java.io.File[] fs = d.listFiles();
            for (int i = 0; fs != null && i < fs.length; i++) {
                String n = fs[i].getName();
                if (!n.endsWith(".json") || n.length() != 13) continue;   // yyyymmdd.json
                fm.put(n.substring(0, 8), fs[i]);
            }
        } catch (Throwable ignore) { }

        // 最近 want 天：从新到旧取，再按时间正序回给前端（画图要从左到右）
        java.util.List<String> keep = new java.util.ArrayList<String>();
        for (String k : fm.descendingKeySet()) {
            if (keep.size() >= want) break;
            keep.add(k);
        }
        java.util.Collections.sort(keep);

        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("v", V);
        org.json.JSONArray ds = new org.json.JSONArray();
        for (int i = 0; i < keep.size(); i++) ds.put(keep.get(i));
        o.put("days", ds);
        o.put("n", keep.size());
        o.put("files", fm.size());
        if (keep.isEmpty()) {
            o.put("rows", new org.json.JSONArray());
            o.put("err", "还没有板块历史快照：第一份要等这一轮板面跑完落盘");
            return new String[]{"200 OK", o.toString()};
        }

        // 同一板块在不同日期的行合并成一条序列：{名:[ [热度,涨幅,5日,上涨,额环比,涨停,在榜,净额] ... ]}
        // 序列里某天缺了就放 null，长度与 days 对齐——前端不用自己补位
        java.util.LinkedHashMap<String, org.json.JSONArray> ser =
                new java.util.LinkedHashMap<String, org.json.JSONArray>();
        for (int i = 0; i < keep.size(); i++) {
            org.json.JSONObject one = null;
            try {
                one = new org.json.JSONObject(new String(
                        java.nio.file.Files.readAllBytes(fm.get(keep.get(i)).toPath()), StandardCharsets.UTF_8));
            } catch (Throwable e) { one = null; }
            org.json.JSONArray rows = one == null ? null : one.optJSONArray("b");
            if (rows == null) continue;
            for (int j = 0; j < rows.length(); j++) {
                org.json.JSONArray r = rows.optJSONArray(j);
                if (r == null || r.length() < 9) continue;
                String nm = r.optString(0, "");
                if (nm.isEmpty()) continue;
                org.json.JSONArray s = ser.get(nm);
                if (s == null) {
                    s = new org.json.JSONArray();
                    for (int k = 0; k < keep.size(); k++) s.put(org.json.JSONObject.NULL);
                    ser.put(nm, s);
                }
                // r[0] 是名字，序列里只留数值：热度/当日/5日/上涨/额环比/涨停/在榜/净额
                org.json.JSONArray v = new org.json.JSONArray();
                for (int k = 1; k < 9; k++) v.put(r.isNull(k) ? org.json.JSONObject.NULL : r.opt(k));
                s.put(i, v);
            }
        }
        org.json.JSONObject mo = new org.json.JSONObject();
        int cnt = 0;
        for (java.util.Map.Entry<String, org.json.JSONArray> e : ser.entrySet()) {
            mo.put(e.getKey(), e.getValue());
            cnt++;
        }
        o.put("b", mo);
        o.put("nb", cnt);
        return new String[]{"200 OK", o.toString()};
    }

    static String[] boardJson(String qs) {
        org.json.JSONObject v = viewOrJournal();
        if (v == null) return new String[]{"503 Service Unavailable", "{\"err\":\"还没跑完第一轮\"}"};
        org.json.JSONObject bd = v.optJSONObject("board");
        // 12.71：评分构成 comp 每个板块 4 组三元组，189 个板块合计 13.8KB，而它只在"展开某个板块"
        // 时才画成热度四条。默认不带、?comp=<板块名> 单取一份，接口体积从 74.9KB 降到 57.7KB。
        String compOf = qp(qs, "comp").trim();
        if (!compOf.isEmpty()) {
            org.json.JSONObject co = new org.json.JSONObject();
            co.put("schema", 1);
            co.put("v", V);
            org.json.JSONArray hit = null;
            org.json.JSONArray bs0 = bd == null ? null : bd.optJSONArray("boards");
            for (int i = 0; bs0 != null && i < bs0.length(); i++) {
                org.json.JSONObject x = bs0.optJSONObject(i);
                if (x != null && compOf.equals(x.optString("n"))) { hit = new org.json.JSONArray(); hit.put(x.opt("comp")); co.put("s", x.opt("s")); break; }
            }
            if (hit == null) return new String[]{"404 Not Found", "{\"err\":\"没有这个板块的评分构成\"}"};
            co.put("n", compOf);
            co.put("comp", hit.optJSONArray(0) == null ? new org.json.JSONArray() : hit.optJSONArray(0));
            return new String[]{"200 OK", co.toString()};
        }
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("v", V);
        if (bd == null || v.optBoolean("_degraded", false)) {
            o.put("degraded", true);
            o.put("themes", new org.json.JSONArray());
            o.put("boards", new org.json.JSONArray());
            o.put("err", "板块数据来自 view.json 的 board 段，降级（只有 journal）时没有这份数据");
            return new String[]{"200 OK", o.toString()};
        }
        o.put("day", bd.optString("day", ""));
        o.put("date", bd.optString("date", ""));
        // 12.75：head 里那句"截至 12-07"与右边新加的"热度表 12-07"重复，同一句写两遍日期更容易误读。
        // 去掉日期前缀，日期一律由专门的徽标给（它还能标落后天数、还能上色）。
        String hd = bd.optString("head", "");
        hd = hd.replaceFirst("^截至 [0-9]{2}-[0-9]{2} ｜ ", "");
        o.put("head", hd);
        o.put("flowDay", bd.optString("flowDay", ""));
        // 12.75：热度表是产线出的，资金是本机算的，两者本来就可能差一天。
        // 页面上必须各带一个日期标签，否则"截至 12-07"与顶栏"12-08"并排出现就是自相矛盾。
        o.put("hotGap", busGap(norm8(bd.optString("date", "")), wantBus()));
        o.put("want", wantBus());
        // T-76 的配套：形态码只在"板块快照日 = 资金扫描日"时才出（价和钱不同天拼出来的码不算结论）。
        // 不同日本人没有码，但门禁和页面都得能区分"今天不该有"与"字段丢了"，所以这里把原因写出来。
        String bday = bd.optString("day", ""), fday = bd.optString("flowDay", "");
        if (!bday.isEmpty() && !fday.isEmpty() && !bday.equals(fday))
            o.put("shapeNote", "板块快照 " + bday + " 与资金扫描 " + fday + " 不是同一天：形态码不出（价和钱不同天拼出来的码不算结论）");
        org.json.JSONArray ts = bd.optJSONArray("themes");
        org.json.JSONArray bs = bd.optJSONArray("boards");
        o.put("themes", flowName(ts));
        org.json.JSONArray bjn = flowName(bs);
        boardRhy(bjn, o);
        attachBoardCounts(bjn);   // P2-B：板块行成分/强榜/妖股只数计数
        // 12.71：seq（热度序列，189 个板块合计 3.5KB）前端从未读过，属于纯体积；comp 同上走单取。
        slim(bjn);
        slim(o.optJSONArray("themes"));
        o.put("boards", bjn);
        o.put("n_theme", ts == null ? 0 : ts.length());
        o.put("n_board", bs == null ? 0 : bs.length());
        // T-73：今日扫描的元信息跟着一起出去。少了它，前端没法说清"今日"这一列是几点几分
        // 的价，也没法区分"这一列本来就没有"和"取数失败了"——两种空长得一样，用户会当成 0。
        o.put("lok", bd.optBoolean("lok", false));
        String lqt = bd.optString("lqt", "");
        if (!lqt.isEmpty()) o.put("lqt", lqt);
        o.put("ln", bd.optInt("ln", 0));
        if (bd.has("lfail")) o.put("lfail", bd.optInt("lfail", 0));
        return new String[]{"200 OK", o.toString()};
    }

    /* ---------------- 板块资金「节奏」：连几天在进 / 单日冲一下 ---------------- */

    /**
     * 本机有多少**真正不同**的板块资金快照，就有多少天的序列。两个来源合并：
     *   ① data/boardhist/YYYYMMDD.json —— Runner 每轮落的收盘快照（全字段）；
     *   ② data/flow/YYYYMMDD.json —— boardflow 当日快照（只有净额与 top1）。
     * flow 从更早就在落，boardhist 是 12.7 才加的，只用 boardhist 会少掉历史那几天。
     *
     * **必须去重**：产线没刷新时，新一天的文件名里装的是上一天的数——
     * 12-04 与 12-07 的净额序列逐项完全相同（41.11 / 41.1142 只差浮点尾巴）。
     * 不识别这种情况，"连 2 天在进"就是拿同一份数据当两天数出来的假结论。
     * 判据：与上一个保留日相比，重合板块里 ≥95% 的净额相同（容差 0.1%，两边精度不同）→ 视为同一份，
     * 丢弃较晚的那天并记进 snap_dup，页面如实说明"这份快照与哪天内容一致"。
     */
    static java.util.LinkedHashMap<String, java.util.ArrayList<Double>> BOARD_SER = null;
    static java.util.HashMap<String, Double> BOARD_TOP1 = new java.util.HashMap<String, Double>();
    /** 板块名 → {同向最大票 代码,名,净额, 反向最大票 代码,名,净额}（与成分表同源）。 */
    static java.util.HashMap<String, Object[]> BOARD_LEAD = new java.util.HashMap<String, Object[]>();
    static String BOARD_LEAD_KEY = "";
    static java.util.ArrayList<String> BOARD_SER_DAYS = new java.util.ArrayList<String>();
    static org.json.JSONArray BOARD_DUP = new org.json.JSONArray();
    static String BOARD_SER_KEY = "";

    static java.util.LinkedHashMap<String, java.util.ArrayList<Double>> boardMfSeries() {
        java.io.File bh = dataDir.resolve("boardhist").toFile();
        java.io.File fl = dataDir.resolve("flow").toFile();
        java.util.TreeMap<String, java.io.File> pick = new java.util.TreeMap<String, java.io.File>();
        java.io.File[][] dirs = new java.io.File[][]{{bh}, {fl}};   // 12.76 起：flow 覆盖 boardhist（原始值优先，boardhist 只补 flow 缺的日子）
        StringBuilder key = new StringBuilder();
        for (java.io.File[] dp : dirs) {
            java.io.File[] fs = dp[0].listFiles();
            for (int i = 0; fs != null && i < fs.length; i++) {
                String n = fs[i].getName();
                if (!n.endsWith(".json") || n.length() != 13) continue;
                String d8 = n.substring(0, 8);
                if (!d8.matches("[0-9]{8}")) continue;
                pick.put(d8, fs[i]);
                key.append(d8).append(':').append(fs[i].length()).append(':')
                   .append(fs[i].lastModified()).append(';');
            }
        }
        if (BOARD_SER != null && key.toString().equals(BOARD_SER_KEY)) return BOARD_SER;

        java.util.ArrayList<String> all = new java.util.ArrayList<String>(pick.keySet());
        java.util.ArrayList<String> days = new java.util.ArrayList<String>();
        java.util.ArrayList<java.util.LinkedHashMap<String, Double>> maps =
                new java.util.ArrayList<java.util.LinkedHashMap<String, Double>>();
        // 12.76：每档记来源（flow / boardhist）。
        // 历史上 boardhist 用"热度表日期"命名、装的却是"资金那天"的净额，导致内容比档名晚一天
        // （实测 boardhist/20261204 的内容 = flow/20261207）。Runner 已改为档名跟净额走，
        // 但旧档仍可能是错位的，所以两条防线都留着：
        //   ① 同名时 flow 覆盖 boardhist（原始值精度更高，且 flow 是当日扫描直出）；
        //   ② 只在同来源之间做内容去重，跨来源一律当独立一天（跨来源比内容会误伤真新数据）。
        java.util.ArrayList<String> srcs = new java.util.ArrayList<String>();
        java.util.HashMap<String, Double> t1All = new java.util.HashMap<String, Double>();
        org.json.JSONArray dup = new org.json.JSONArray();
        for (String d8 : all) {
            java.io.File f = pick.get(d8);
            org.json.JSONObject o = null;
            try {
                o = new org.json.JSONObject(new String(
                        java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            } catch (Throwable t) { o = null; }
            if (o == null) continue;
            java.util.LinkedHashMap<String, Double> one = new java.util.LinkedHashMap<String, Double>();
            java.util.HashMap<String, Double> t1 = new java.util.HashMap<String, Double>();
            org.json.JSONArray rows = o.optJSONArray("b");          // boardhist：数组行，净额第 9 列
            if (rows != null) {
                for (int i = 0; i < rows.length(); i++) {
                    org.json.JSONArray r = rows.optJSONArray(i);
                    if (r == null || r.length() < 9) continue;
                    String nm = r.optString(0, "");
                    if (nm.isEmpty() || r.isNull(8)) continue;
                    one.put(nm, r.optDouble(8));
                }
            }
            org.json.JSONObject bd = o.optJSONObject("boards");      // flow：对象 {名:{mf, top1}}
            if (bd != null) {
                java.util.Iterator<String> it = bd.keys();
                while (it.hasNext()) {
                    String nm = it.next();
                    org.json.JSONObject x = bd.optJSONObject(nm);
                    if (x == null || !x.has("mf") || x.isNull("mf")) continue;
                    if (!one.containsKey(nm)) one.put(nm, x.optDouble("mf"));
                    if (x.has("top1") && !x.isNull("top1")) t1.put(nm, x.optDouble("top1"));
                }
            }
            if (one.isEmpty()) continue;
            String src = rows != null ? "boardhist" : "flow";
            t1All.putAll(t1);        // top1 与"算不算新的一天"无关，重复快照的也要留（集中度照算）
            // 与上一个保留日比对：只有同来源才比内容，跨来源不判重（口径见上）
            int idx = days.size() - 1;
            if (idx >= 0 && srcs.get(idx).equals(src)) {
                java.util.LinkedHashMap<String, Double> prev = maps.get(idx);
                int ov = 0, same = 0;
                for (java.util.Map.Entry<String, Double> e : one.entrySet()) {
                    Double b = prev.get(e.getKey());
                    if (b == null) continue;
                    ov++;
                    double a0 = e.getValue();
                    // 容差取 0.1%：boardhist 存的是产线四舍五入到分位的值（41.11），
                    // flow 存原始值（41.1142），同一份数据在两边精度不同，不能因此当成两天。
                    // boardhist 是四舍五入到 0.01 亿的，绝对差可以到 0.005；再给 0.1% 兜住大数。
                    if (Math.abs(a0 - b) <= Math.max(0.0051, Math.abs(b) * 0.001)) same++;
                }
                if (ov > 0 && same * 100 >= ov * 95) {
                    org.json.JSONObject x = new org.json.JSONObject();
                    x.put("d", d8);
                    x.put("same", days.get(idx));
                    x.put("pct", Math.round(same * 100.0 / ov));
                    dup.put(x);
                    continue;
                }
            }
            days.add(d8);
            maps.add(one);
            srcs.add(src);
        }
        java.util.LinkedHashMap<String, java.util.ArrayList<Double>> ser =
                new java.util.LinkedHashMap<String, java.util.ArrayList<Double>>();
        java.util.HashMap<String, Double> top1 = new java.util.HashMap<String, Double>();
        for (int i = 0; i < days.size(); i++) {
            for (java.util.Map.Entry<String, Double> e : maps.get(i).entrySet()) {
                java.util.ArrayList<Double> seq = ser.get(e.getKey());
                if (seq == null) {
                    seq = new java.util.ArrayList<Double>();
                    for (int k = 0; k < days.size(); k++) seq.add(null);
                    ser.put(e.getKey(), seq);
                }
                seq.set(i, e.getValue());
            }
            // top1 已在解析时统一累积（t1All），这里不再按天覆盖
        }
        BOARD_SER = ser;
        BOARD_SER_KEY = key.toString();
        BOARD_SER_DAYS = days;
        BOARD_DUP = dup;
        BOARD_TOP1 = t1All;
        return ser;
    }

    /**
     * 每个板块当日净额绝对值最大的那只票 —— 与「展开成分股」那张表**同一个来源**（StockFlow）。
     *
     * 为什么不用 flow 里的 top1：那是另一套口径。零食板块 flow 给 top1=1 亿，
     * 而成分表里最大的盐津铺子只有 0.77 亿。页面说"最大那只超过板块合计"，
     * 用户点开成分表却找不到那只 1 亿的票——这种自相矛盾比不给这个字段更糟。
     * 集中度只有和成分表对得上，才是一句能让人去核实的话。
     */
    static java.util.HashMap<String, Object[]> boardLead() {
        String key = StockFlow.date() + ":" + StockFlow.n();
        if (!BOARD_LEAD_KEY.equals(key) || BOARD_LEAD.isEmpty()) {
            java.util.HashMap<String, Object[]> m = new java.util.HashMap<String, Object[]>();
            try {
                StockFlow.load(octx());
                Map<String, java.util.List<String>> ix = bkIndex();
                for (Map.Entry<String, java.util.List<String>> e : ix.entrySet()) {
                    // 板块净额直接对成分求和（不读 flow 的 mf）：这样"同向/反向"与成分表
                    // 是同一个加法算出来的，不会出现"表里最大票是正的、板块却被判成负的"。
                    double sum = 0;
                    String pc = null, pn = "", nc = null, nn = "";
                    double pv = 0, nv = 0;                       // 最大正、最负（nv 保留负号）
                    for (String code : e.getValue()) {
                        Double v = StockFlow.of(code);
                        if (v == null) continue;
                        sum += v;
                        if (v == 0) continue;
                        String nm = (NAMES == null ? "" : NAMES.optString(code, ""));
                        if (v > 0) {
                            if (v > pv) { pv = v; pc = code; pn = nm; }
                        } else {
                            if (v < nv) { nv = v; nc = code; nn = nm; }
                        }
                    }
                    if (pc == null && nc == null) continue;
                    // 领头票 = 与板块净额同向的那一头里绝对值最大的；另一头就是"在抵消的那只"。
                    // 板块净额恰好为 0（进出一模一样）时不分领头，只留两边，页面不报集中度。
                    Object[] o;
                    if (sum > 0 || (sum == 0 && pc != null))
                        o = new Object[]{pc, pn, pv, nc, nn, nv};
                    else
                        o = new Object[]{nc, nn, nv, pc, pn, pv};
                    if (sum == 0) { o[2] = null; o[5] = null; }    // 净额为 0 没有"占比"可算
                    m.put(e.getKey(), o);
                }
            } catch (Throwable t) { m.clear(); }
            BOARD_LEAD = m;
            BOARD_LEAD_KEY = key;
        }
        return BOARD_LEAD;
    }

    /**
     * 给板块行挂「资金节奏」：st=从最近一天往回数连续同向几天，sd=方向，sn=本机样本天数。
     *
     * 三条口径：
     *   ① 中间缺一天就停——不缺位插值。缺一天说明那天没快照，不是"当天净额为 0"；
     *   ② 净额恰好 0 也停：既不算进也不算流出；
     *   ③ 样本不足 3 天时只给"单日"的判断，不硬说"连续"，页面另有样本天数可查。
     */
    static void boardRhy(org.json.JSONArray bs, org.json.JSONObject o) {
        java.util.LinkedHashMap<String, java.util.ArrayList<Double>> ser = null;
        try { ser = boardMfSeries(); } catch (Throwable t) { ser = null; }
        int nd = BOARD_SER_DAYS.size();
        o.put("snap_n", nd);
        org.json.JSONArray sd = new org.json.JSONArray();
        for (int i = 0; i < nd; i++) sd.put(BOARD_SER_DAYS.get(i));
        o.put("snap_days", sd);
        if (!BOARD_DUP.isEmpty()) o.put("snap_dup", BOARD_DUP);   // 被丢掉的"同内容新日期"，页面要如实说
        if (ser == null || nd == 0 || bs == null) return;
        int tail = Math.min(8, nd);
        // T8/G12：每日净额名次（净额降序）。缺档板块当日不参与排名；名次只在同一份快照内比，
        // 不跨日插值。今=最后一日、昨=倒数第二日，只有 ≥2 份快照才算名次 Δ。
        java.util.ArrayList<java.util.HashMap<String, Integer>> rankByDay =
                new java.util.ArrayList<java.util.HashMap<String, Integer>>();
        for (int k = 0; k < nd; k++) {
            final int kk = k;
            java.util.ArrayList<java.util.Map.Entry<String, java.util.ArrayList<Double>>> pk =
                    new java.util.ArrayList<java.util.Map.Entry<String, java.util.ArrayList<Double>>>();
            for (java.util.Map.Entry<String, java.util.ArrayList<Double>> e : ser.entrySet()) {
                if (e.getValue().get(kk) != null) pk.add(e);
            }
            java.util.Collections.sort(pk, new java.util.Comparator<java.util.Map.Entry<String, java.util.ArrayList<Double>>>() {
                @Override public int compare(java.util.Map.Entry<String, java.util.ArrayList<Double>> a,
                                            java.util.Map.Entry<String, java.util.ArrayList<Double>> b) {
                    return Double.compare(b.getValue().get(kk), a.getValue().get(kk));
                }
            });
            java.util.HashMap<String, Integer> rk = new java.util.HashMap<String, Integer>();
            for (int i = 0; i < pk.size(); i++) rk.put(pk.get(i).getKey(), i + 1);
            rankByDay.add(rk);
        }
        java.util.HashMap<String, Integer> rkCur = rankByDay.get(nd - 1);
        java.util.HashMap<String, Integer> rkPrev = nd >= 2 ? rankByDay.get(nd - 2) : null;
        o.put("rankPool", rkCur == null ? 0 : rkCur.size());   // 名次基准：资金快照当日池（与净额同源），非热度榜行数
        for (int i = 0; i < bs.length(); i++) {
            org.json.JSONObject r = bs.optJSONObject(i);
            if (r == null) continue;
            String nm0 = r.optString("n", "");
            java.util.ArrayList<Double> seq = ser.get(nm0);
            r.put("sn", nd);
            if (seq == null) { r.put("st", 0); r.put("sd", 0); continue; }
            org.json.JSONArray tailArr = new org.json.JSONArray();
            for (int k = nd - tail; k < nd; k++) {
                Double v = seq.get(k);
                tailArr.put(v == null ? org.json.JSONObject.NULL : (Object) v);
            }
            r.put("seq", tailArr);
            int st = 0, dir = 0;
            for (int k = nd - 1; k >= 0; k--) {
                Double v = seq.get(k);
                if (v == null || v == 0) break;                    // 缺档 / 平盘：连续性到此为止
                int s1 = v > 0 ? 1 : -1;
                if (dir == 0) { dir = s1; st = 1; }
                else if (s1 == dir) st++;
                else break;
            }
            r.put("st", st);
            r.put("sd", dir);
            // T8/G12：名次 Δ（昨名次−今名次，正=上升、负=下滑）；缺一日则不挂，前端显 —。
            // 行级只挂 Δ；背离由前端用既有 m1（涨幅中位）× mf（净额）符号对照现算，不下发以控体积。
            Integer rc = rkCur == null ? null : rkCur.get(nm0);
            Integer rp = rkPrev == null ? null : rkPrev.get(nm0);
            if (rc != null && rp != null) r.put("dk", rp - rc);
            // 集中度：当日净额里最大那只票占多少。板块净流入 5 亿、最大的票 4.5 亿，
            // 那是"一只票在扛"，不是"这个行当在吸钱"——跟"连几天"是两个维度的问题。
            // 口径：取 StockFlow 里这个板块绝对值最大、且与板块净额**同向**的那只票。
            // 反向的票不算"在扛"——它是把板块净额往回拽的那一份，说成集中度会读反。
            java.util.HashMap<String, Object[]> lead = null;
            try { lead = boardLead(); } catch (Throwable t) { lead = null; }
            Object[] ld = (lead == null) ? null : lead.get(nm0);
            double mf = r.optDouble("mf", 0);
            if (ld != null && mf != 0 && ld[0] != null) {
                double t1v = ((Double) ld[2]).doubleValue();
                r.put("top1", Math.round(t1v * 10000.0) / 10000.0);
                r.put("t1c", String.valueOf(ld[0]));
                r.put("t1n", String.valueOf(ld[1]));
                r.put("conc", Math.round(Math.abs(t1v) / Math.abs(mf) * 100));
                // 反向最大的那只票：一定要给。零食就是"净流入 0.47 亿，黑芝麻一家流出 0.94 亿"，
                // 只说集中度会让人以为这个行当在吸钱，其实是一进一出互相抵出来的小净数。
                if (ld[3] != null) {
                    double ov2 = ((Double) ld[5]).doubleValue();
                    r.put("r1c", String.valueOf(ld[3]));
                    r.put("r1n", String.valueOf(ld[4]));
                    r.put("r1", Math.round(ov2 * 10000.0) / 10000.0);
                }
            }
        }
    }

    /* ---------------- /api/money（资金观测，契约 6l） ---------------- */

    /**
     * 三段一接口：seg=today|seat|board。
     *
     * 为什么要新开一个接口，而不是塞进 shell：
     *   lhb.json 76 只 × 买卖五档约 30KB、lhb5.json 410 只 × 10 日明细约 80KB、
     *   seats.json 142 个席位约 20KB。全部塞进 60 秒一轮的 shell 里，等于每轮多传 130KB
     *   换一个"大多数人一天只看一次"的页。按段取，谁点谁付这份流量。
     *
     * 三份表都是产线产物（tools/gen_lhb.py / gen_lhb5.py / gen_seat.py），只读包内文件、不联网；
     * 按 mtime 缓存，产线换表后下一次请求就能读到新的，不必重启服务。
     *
     * 口径三条必须跟着数据一起给出去，页面照抄，不许前端自己重写：
     *   ① 上榜口径：只有进买卖前五的席位才看得见，net 是**下限**，不是全市场主力净额；
     *   ② 净买不是建仓：同时给 din（净买天数）与 dout（净卖天数）；
     *   ③ 席位不是人：机构专用 / 沪股通 / 深股通 / 总部 是通道，不给手法标签。
     */
    static final java.util.HashMap<String, Object[]> ASSET_CACHE = new java.util.HashMap<String, Object[]>();

    /**
     * T-77：龙虎榜当日表——先看当日扫描（data/lhb/YYYYMMDD.json），没有才退回包内 lhb.json。
     * 与 StockFlow/BoardFlow 同一条规则：产线发版那天的那份，只能当兜底，不能当今天。
     * 按 mtime 缓存，扫完一轮不重启就能看见新日期。
     */
    static org.json.JSONObject lhbDoc() {
        Path f = LhbScan.latest();
        if (f != null) {
            try {
                long m = f.toFile().lastModified();
                Object[] c = ASSET_CACHE.get("lhb.scan");
                if (c != null && ((Long) c[1]).longValue() == m) return (org.json.JSONObject) c[0];
                org.json.JSONObject d = new org.json.JSONObject(
                        new String(Files.readAllBytes(f), StandardCharsets.UTF_8));
                ASSET_CACHE.put("lhb.scan", new Object[]{d, Long.valueOf(m)});
                return d;
            } catch (Throwable ignore) {
            }
        }
        return assetDoc("lhb.json");
    }

    static org.json.JSONObject assetDoc(String name) {
        try {
            Path p = assets.resolve(name);
            if (!Files.isRegularFile(p)) return null;
            long m = p.toFile().lastModified();
            Object[] c = ASSET_CACHE.get(name);
            if (c != null && ((Long) c[1]).longValue() == m) return (org.json.JSONObject) c[0];
            org.json.JSONObject d = new org.json.JSONObject(
                    new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
            ASSET_CACHE.put(name, new Object[]{d, Long.valueOf(m)});
            return d;
        } catch (Throwable t) {
            System.out.println(name + " 读不了（资金段降级为空）：" + t.getMessage());
            return null;
        }
    }

    /** 通道席位：不是一个交易者，是一堆人共用的出入口。与手机 Seat.channel 同一份口径。 */
    static boolean seatChannel(String nm) {
        if (nm == null || nm.isEmpty()) return true;
        return nm.contains("机构专用") || nm.contains("沪股通")
                || nm.contains("深股通") || nm.contains("总部");
    }

    /**
     * 手法标签。五档，只有「快出」是有证据的（two = 两日内现身卖五），其余都不下断言：
     *   打板·快出 board>=70 且 two>=55 ／ 打板 只说明以打板为主 ／
     *   高频·小额 board<55 且 amt<2000 万 且 n>=200 ／ 短线·快出 two>=55 ／ 混合 其余。
     * 通道一律 "--"：没判据不等于判成混合。
     */
    static String seatLabel(String nm, org.json.JSONObject f) {
        if (f == null || seatChannel(nm)) return "--";
        int board = f.optInt("board", 0), two = f.optInt("two", -1);
        int n = f.optInt("n", 0), amt = f.optInt("amt", 0);
        if (board >= 70) return two >= 55 ? "打板·快出" : "打板";
        if (board < 55 && amt < 2000 && n >= 200) return "高频·小额";
        if (two >= 55) return "短线·快出";
        return "混合";
    }

    /**
     * #742 名号旁注（本机私有对照，非官方、可能错配漂移）。通道席位 / 缺映射返回空串，不补猜。
     * 与手机 Seat.alias 同一口径：先直取，再按去括号分店回退。
     */
    static String seatAlias(String nm) {
        if (nm == null || nm.isEmpty() || seatChannel(nm)) return "";
        if (ALIAS == null) return "";
        org.json.JSONArray a = ALIAS.optJSONArray(nm);
        if (a == null) {
            int i = nm.indexOf('(');
            if (i > 0) a = ALIAS.optJSONArray(nm.substring(0, i).trim());
        }
        if (a == null || a.length() == 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < a.length(); i++) {
            String x = a.optString(i, "").trim();
            if (x.isEmpty()) continue;
            if (sb.length() > 0) sb.append('、');
            sb.append(x);
        }
        return sb.toString();
    }

    /** 名号反查：该席位名号是否含关键字（忽略大小写）；通道席位不参与 */
    static boolean seatAliasHit(String nm, String q) {
        if (nm == null || seatChannel(nm) || q == null || q.isEmpty()) return false;
        if (ALIAS == null) return false;
        org.json.JSONArray a = ALIAS.optJSONArray(nm);
        if (a == null) {
            int i = nm.indexOf('(');
            if (i > 0) a = ALIAS.optJSONArray(nm.substring(0, i).trim());
        }
        if (a == null || a.length() == 0) return false;
        String ql = q.toLowerCase();
        for (int i = 0; i < a.length(); i++) {
            if (a.optString(i, "").toLowerCase().contains(ql)) return true;
        }
        return false;
    }

    /**
     * 强势观察榜：pullback（断板承接/高标回踩）+ shouyin（首阴回调）。
     * 两张表原样透传，缺表给空壳；只做形态观察，不进首选、不出买卖点。
     */
    // seg=light 仅返回盘中轻量段（pullback/shouyin/demon/cyb/low/overlay/intraday/events），不含 track/daily 台账重段；
    // seg=heavy 仅返回 track/daily 台账段；空/其他值返回全量，兼容旧调用。台账 T+4 离线回溯、盘中不变，静默节拍只拉 light。
    static String[] strongJson(String seg) {
        boolean wantLight = "light".equals(seg);
        boolean wantHeavy = "heavy".equals(seg);
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        if (!wantHeavy) {
        org.json.JSONObject pb = assetDoc("pullback.json");
        org.json.JSONObject sy = assetDoc("shouyin.json");
        org.json.JSONArray pbRows = pb != null && pb.optJSONArray("rows") != null
                ? pb.optJSONArray("rows") : new org.json.JSONArray();
        org.json.JSONArray syRows = sy != null && sy.optJSONArray("rows") != null
                ? sy.optJSONArray("rows") : new org.json.JSONArray();
        // T6/G4：按 code 对齐资金口径——当日净额 + 近 3/5 日主力方向；复用 StockFlow/FlowArch 既有口径，缺数留空不补 0。
        attachStrongFund(pbRows);
        attachStrongFund(syRows);
        // P2-A：强榜行跨榜归属角标（剔除自身 strong 自指，其余四榜回显）
        attachTags(pbRows, "code", "strong");
        attachTags(syRows, "code", "strong");
        String day = pb != null && !pb.optString("day", "").isEmpty()
                ? pb.optString("day", "") : (sy != null ? sy.optString("day", "") : "");
        o.put("pullback", pb != null ? pb : new org.json.JSONObject().put("rows", pbRows));
        o.put("shouyin", sy != null ? sy : new org.json.JSONObject().put("rows", syRows));
        o.put("day", day);
        o.put("n", pbRows.length() + syRows.length());
        // 妖股池独立观察台账（分层/连续在册/四态轨迹，只读陈列，与强榜三池物理隔离）；缺表给空壳，前端按空渲染。
        org.json.JSONObject dm = assetDoc("demon_pool.json");
        attachBoardInd(dm);   // T11：妖股池行同口径反查板块
        if (dm != null) attachTags(dm.optJSONArray("items"), "c", "demon");
        o.put("demon", dm != null ? dm : new org.json.JSONObject());
        // 创业板次日观察（低位未连板 + 资金/公告/题材事实标注，独立观察池）；缺表给空壳，纯陈列不出买卖点。
        org.json.JSONObject cy = assetDoc("cyb_next.json");
        if (cy != null) attachTags(cy.optJSONArray("rows"), "code", "cyb");
        o.put("cyb", cy != null ? cy : new org.json.JSONObject());
        // 2~4 元低价专项观察（价格区间圈定 + 严格风险剔除，独立观察池）；缺表给空壳，纯陈列不出买卖点。
        org.json.JSONObject lw = assetDoc("low_next.json");
        if (lw != null) attachTags(lw.optJSONArray("rows"), "code", "low");
        o.put("low", lw != null ? lw : new org.json.JSONObject());
        // T+1 三档对照快照（早盘/午盘/收盘）；缺文件时为空壳，前端按 pending 渲染。
        try {
            o.put("overlay", StrongOverlay.read());
        } catch (Throwable ignore) {
            o.put("overlay", new org.json.JSONObject());
        }
        // P2-a 盘中派生：在册票当日轨迹（intraday.watch）与异动事件流（events）；只读快照，分层/成妖仍离线台账 T+4 回溯。
        try {
            o.put("intraday", IntradayScan.read());
            o.put("events", IntradayScan.eventsJson());
        } catch (Throwable ignore) {
            o.put("intraday", new org.json.JSONObject());
            o.put("events", new org.json.JSONArray());
        }
        }
        // 跨批跟踪台账（streak 连续在榜 / 已结算 T+1/T+4 / 承接档）与逐日对比表；缺表给空壳，前端按空渲染，不补 0、不编造。
        // 台账重段仅全量 / seg=heavy 组装；seg=light 跳过，静默节拍不传输这 156KB+ 台账。
        if (!wantLight) {
        org.json.JSONObject tr = assetDoc("strong_track.json");
        org.json.JSONObject dl = assetDoc("strong_daily.json");
        attachBoardInd(tr);   // T11：在榜台账行按 code 反查所属板块，供前端板块回链
        if (tr != null) {
            org.json.JSONArray td = tr.optJSONArray("days");
            if (td != null) for (int di = 0; di < td.length(); di++) {
                org.json.JSONObject dd = td.optJSONObject(di);
                if (dd != null) attachTags(dd.optJSONArray("rows"), "c", "strong");
            }
        }
        o.put("track", tr != null ? tr : new org.json.JSONObject());
        o.put("daily", dl != null ? dl : new org.json.JSONObject());
        }
        return new String[]{"200 OK", o.toString()};
    }

    /**
     * T11：台账行 / 妖股池行按 code 反查所属板块注入 `ind`，供前端板块回链。
     * 覆盖顶层 `items[]` 与 `watch.items[]`；取不到板块留空串，不编"其他"，不补 0。
     */
    static void attachBoardInd(org.json.JSONObject o) {
        if (o == null) return;
        java.util.List<org.json.JSONArray> arrs = new java.util.ArrayList<org.json.JSONArray>();
        arrs.add(o.optJSONArray("items"));
        org.json.JSONObject w = o.optJSONObject("watch");
        if (w != null) arrs.add(w.optJSONArray("items"));
        for (org.json.JSONArray a : arrs) {
            if (a == null) continue;
            for (int i = 0; i < a.length(); i++) {
                org.json.JSONObject r = a.optJSONObject(i);
                if (r == null) continue;
                String c = r.optString("c", "");
                if (c.length() == 6) r.put("ind", indOf(c));
            }
        }
    }

    /* ---------------- P2-A 归属标签贯通（只读事实回显，#674） ----------------
     * code → 归属标签数组；标签键：pool 自选池 / strong 强榜 / demon 妖股池 / cyb 创次日 / low 低价观察。
     * 口径：当日/最近一交易日在册；archived 归档、回避不入 demon 标签；台账历史在册不重复累计。
     * volatile 缓存，按各表 mtime 重读；标签只回显"当前在册/观察位"事实，不代表看多、不代表成妖。 */
    static final HashMap<String, String[]> OWNER = new HashMap<String, String[]>();
    static volatile long OWNER_MT = 0;

    static void ownAdd(String c, String tag) {
        if (c == null || c.length() != 6) return;
        String[] old = OWNER.get(c);
        if (old == null) { OWNER.put(c, new String[]{tag}); return; }
        for (String t : old) if (tag.equals(t)) return;
        String[] n = Arrays.copyOf(old, old.length + 1);
        n[old.length] = tag;
        OWNER.put(c, n);
    }

    static void reloadOwnership() {
        long mt = 0;
        String[] files = {"strong_track.json", "demon_pool.json", "cyb_next.json", "low_next.json"};
        for (String n : files) {
            Path p = assets.resolve(n);
            if (Files.isRegularFile(p)) mt = Math.max(mt, p.toFile().lastModified());
        }
        if (mt == OWNER_MT && !OWNER.isEmpty()) return;
        OWNER.clear();
        // ① 自选池（pool.txt 每行 code:status:qty:group）
        for (String ln : poolLines()) ownAdd(ln.split(":")[0].trim(), "pool");
        // ② 强榜：最近一交易日 days[].rows[]；settled 为已结算历史，不入在榜标签
        org.json.JSONObject tr = assetDoc("strong_track.json");
        if (tr != null) {
            org.json.JSONArray days = tr.optJSONArray("days");
            if (days != null && days.length() > 0) {
                org.json.JSONObject last = days.optJSONObject(days.length() - 1);
                org.json.JSONArray rows = last == null ? null : last.optJSONArray("rows");
                if (rows != null) for (int i = 0; i < rows.length(); i++)
                    ownAdd(rows.optJSONObject(i) == null ? "" : rows.optJSONObject(i).optString("c", ""), "strong");
            }
        }
        // ③ 妖股池：items[]，stage 取 active/strong/warn；archived 归档不入标签
        org.json.JSONObject dm = assetDoc("demon_pool.json");
        if (dm != null) {
            org.json.JSONArray items = dm.optJSONArray("items");
            if (items != null) for (int i = 0; i < items.length(); i++) {
                org.json.JSONObject x = items.optJSONObject(i);
                if (x == null) continue;
                String st = x.optString("stage", "");
                if ("active".equals(st) || "strong".equals(st) || "warn".equals(st))
                    ownAdd(x.optString("c", ""), "demon");
            }
        }
        // ④ 创业板次日观察
        org.json.JSONObject cy = assetDoc("cyb_next.json");
        if (cy != null) {
            org.json.JSONArray rows = cy.optJSONArray("rows");
            if (rows != null) for (int i = 0; i < rows.length(); i++)
                ownAdd(rows.optJSONObject(i) == null ? "" : rows.optJSONObject(i).optString("code", ""), "cyb");
        }
        // ⑤ 低价观察
        org.json.JSONObject lw = assetDoc("low_next.json");
        if (lw != null) {
            org.json.JSONArray rows = lw.optJSONArray("rows");
            if (rows != null) for (int i = 0; i < rows.length(); i++)
                ownAdd(rows.optJSONObject(i) == null ? "" : rows.optJSONObject(i).optString("code", ""), "low");
        }
        OWNER_MT = mt;
    }

    /**
     * 给行数组挂归属标签 `tags`。codeKey 为行内代码字段键（c / code）；selfTag 为当前榜单自身标签，
     * 台账段自身行剔除自指标签，跨榜归属仍回显；资金榜/成分表传 null 全量挂。取不到映射不写键，前端不显空角标。
     */
    static void attachTags(org.json.JSONArray rows, String codeKey, String selfTag) {
        if (rows == null || rows.length() == 0) return;
        reloadOwnership();
        for (int i = 0; i < rows.length(); i++) {
            org.json.JSONObject r = rows.optJSONObject(i);
            if (r == null) continue;
            String code = r.optString(codeKey, "");
            if (code.length() != 6) continue;
            String[] tags = OWNER.get(code);
            if (tags == null || tags.length == 0) continue;
            org.json.JSONArray out = new org.json.JSONArray();
            for (String t : tags) {
                if (selfTag != null && selfTag.equals(t)) continue;
                out.put(t);
            }
            if (out.length() > 0) r.put("own", out);   // 独立键 own，避开强榜既有形态标签 tags
        }
    }

    /* ---------------- P2-B 板块聚合计数（#674） ----------------
     * 板块行回显成分只数 / 强榜只数 / 妖股只数；口径当日在榜，与 P2-A 同一时点。
     * 成分取不到留 NULL（前端显 —），不补 0；计数是成分归属统计，不做板块评分/排序推荐。 */
    static void attachBoardCounts(org.json.JSONArray rows) {
        if (rows == null || rows.length() == 0) return;
        reloadOwnership();
        Map<String, java.util.List<String>> ix;
        try { ix = bkIndex(); } catch (Throwable t) { return; }
        java.util.Set<String> strong = new HashSet<String>(), demon = new HashSet<String>();
        for (Map.Entry<String, String[]> e : OWNER.entrySet()) {
            for (String t : e.getValue()) {
                if ("strong".equals(t)) strong.add(e.getKey());
                else if ("demon".equals(t)) demon.add(e.getKey());
            }
        }
        for (int i = 0; i < rows.length(); i++) {
            org.json.JSONObject x = rows.optJSONObject(i);
            if (x == null) continue;
            String bk = x.optString("n", "");
            if (bk.isEmpty()) bk = x.optString("bk", "");
            java.util.List<String> codes = ix.get(bk);
            if (codes == null) continue;
            int ns = 0, nd = 0;
            for (String c : codes) {
                if (strong.contains(c)) ns++;
                if (demon.contains(c)) nd++;
            }
            if (ns > 0) x.put("ns", ns);                 // 0 值不挂字段，前端缺省显 0，压缩报文体积
            if (nd > 0) x.put("nd", nd);
        }
    }

    /**
     * T6/G4：强榜行按 code 对齐资金口径。
     *  ① sf 当日净额（亿，StockFlow，与资金视图同一明细；缺数 null，不当 0）；
     *  ② n3/d3、n5/d5 近 3/5 日主力净额与方向（本机归档 FlowArch.main 序列，复用资金节奏口径：
     *     缺档不补 0、窗口样本不足留空；方向 = 窗口累计净额符号，1 流入 / -1 流出 / 0 平）。
     */
    static void attachStrongFund(org.json.JSONArray rows) {
        if (rows == null || rows.length() == 0) return;
        try { StockFlow.load(octx()); } catch (Throwable ignore) { }
        for (int i = 0; i < rows.length(); i++) {
            org.json.JSONObject r = rows.optJSONObject(i);
            if (r == null) continue;
            String code = r.optString("code", "");
            if (code.length() != 6) continue;
            Double sf = StockFlow.of(code);
            if (sf == null) r.put("sf", org.json.JSONObject.NULL);
            else r.put("sf", r2(sf.doubleValue()));
            try {
                org.json.JSONObject fa = FlowArch.read(dataDir.toFile(), code, 5);
                org.json.JSONArray days = fa.optJSONArray("days");
                java.util.List<Double> main = new java.util.ArrayList<Double>();
                for (int j = 0; days != null && j < days.length(); j++) {
                    org.json.JSONObject x = days.optJSONObject(j);
                    if (x == null || x.isNull("main")) continue;
                    main.add(x.optDouble("main"));
                }
                putFundWindow(r, main, 3, "n3", "d3");
                putFundWindow(r, main, 5, "n5", "d5");
            } catch (Throwable ignore) { }
        }
    }

    /**
     * P2-C：资金榜行近 3/5 日主力方向（仅方向 d3/d5，不补净额 n3/n5）。
     * 行内代码键为 c（强榜为 code），此处只做 money 侧适配，不改强榜既有读取。
     * 样本不足方向 0；方向 = 窗口累计净额符号，1 流入 / -1 流出 / 0 平，只标方向不写成强弱判断。
     */
    static void attachMoneyDir(org.json.JSONArray rows) {
        if (rows == null || rows.length() == 0) return;
        try { StockFlow.load(octx()); } catch (Throwable ignore) { }
        for (int i = 0; i < rows.length(); i++) {
            org.json.JSONObject r = rows.optJSONObject(i);
            if (r == null) continue;
            String code = r.optString("c", "");
            if (code.length() != 6) continue;
            try {
                org.json.JSONObject fa = FlowArch.read(dataDir.toFile(), code, 5);
                org.json.JSONArray days = fa.optJSONArray("days");
                java.util.List<Double> main = new java.util.ArrayList<Double>();
                for (int j = 0; days != null && j < days.length(); j++) {
                    org.json.JSONObject x = days.optJSONObject(j);
                    if (x == null || x.isNull("main")) continue;
                    main.add(x.optDouble("main"));
                }
                moneyDirWindow(r, main, 3, "d3");
                moneyDirWindow(r, main, 5, "d5");
            } catch (Throwable ignore) { }
        }
    }

    /** 仅方向窗口：样本不足 w 天方向 0（不写净额数值）。 */
    static void moneyDirWindow(org.json.JSONObject r, java.util.List<Double> main, int w, String dk) {
        int n = main.size();
        if (n < w) { r.put(dk, 0); return; }
        double sum = 0;
        for (int j = n - w; j < n; j++) sum += main.get(j);
        r.put(dk, sum > 0 ? 1 : (sum < 0 ? -1 : 0));
    }

    /** 窗口累计净额与方向；样本不足 w 天留空（净额 NULL、方向 0）。 */
    static void putFundWindow(org.json.JSONObject r, java.util.List<Double> main, int w, String nk, String dk) {
        int n = main.size();
        if (n < w) {
            r.put(nk, org.json.JSONObject.NULL);
            r.put(dk, 0);
            return;
        }
        double sum = 0;
        for (int j = n - w; j < n; j++) sum += main.get(j);
        r.put(nk, r2(sum));
        r.put(dk, sum > 0 ? 1 : (sum < 0 ? -1 : 0));
    }

    // ---------------- #675 M1 研究样本对照台（只读，旁路归档口径，不回写台账主表） ----------------
    static final int RESEARCH_SMALL_N = 40;

    static Double rsNum(org.json.JSONObject r, String k) {
        if (r == null || !r.has(k) || r.isNull(k)) return null;
        try { double v = r.getDouble(k); return Double.isNaN(v) ? null : v; }
        catch (Throwable t) { return null; }
    }

    static void rsPutNum(org.json.JSONObject o, String k, Double v) {
        if (v != null) o.put(k, r2(v));
    }

    /** 价位固定档（复用 low_next price_lo=2.0 / price_hi=4.0）；缺值返回 null 不强行分档。 */
    static String rsPriceBand(Double p) {
        if (p == null) return null;
        if (p < 2.0) return "低价";
        if (p <= 4.0) return "中价";
        return "高价";
    }

    /** 连板高度固定档：首板 0–1 / 二板 2 / 三板及以上。 */
    static String rsHeightBand(Double h) {
        if (h == null) return null;
        int x = (int) Math.round(h);
        if (x <= 1) return "首板";
        if (x == 2) return "二板";
        return "三板+";
    }

    static void rsObsSample(org.json.JSONArray out, org.json.JSONObject r, String src) {
        if (r == null) return;
        String code = r.optString("code", "");
        if (code.length() != 6) return;
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("code", code);
        o.put("name", r.optString("name", ""));
        o.put("src", src);
        o.put("d", r.optString("d", ""));
        o.put("status", "active");
        org.json.JSONObject f = new org.json.JSONObject();
        rsPutNum(f, "price", rsNum(r, "price"));
        rsPutNum(f, "dd", rsNum(r, "dd"));
        rsPutNum(f, "vr", rsNum(r, "vr"));
        rsPutNum(f, "amt", rsNum(r, "amt"));
        rsPutNum(f, "ch", rsNum(r, "ch"));
        rsPutNum(f, "ma5d", rsNum(r, "ma5d"));
        rsPutNum(f, "height", rsNum(r, "prev_lu"));
        rsPutNum(f, "temp", rsNum(r, "hot_score"));
        String theme = r.optString("theme_name", "");
        if (!theme.isEmpty()) f.put("theme", theme);
        org.json.JSONObject fund = new org.json.JSONObject();
        fund.put("youzi", r.optBoolean("youzi", false));
        fund.put("main", r.optBoolean("main", false));
        fund.put("org", r.optBoolean("org", false));
        fund.put("north", r.optBoolean("north", false));
        f.put("fund", fund);
        o.put("features", f);
        org.json.JSONObject ex = new org.json.JSONObject();
        rsPutNum(ex, "f5", rsNum(r, "f5"));
        o.put("ex", ex);
        out.put(o);
    }

    static void rsStrongSample(org.json.JSONArray out, org.json.JSONObject r, String d, String status) {
        if (r == null) return;
        String code = r.optString("c", "");
        if (code.length() != 6) return;
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("code", code);
        o.put("name", r.optString("nm", ""));
        o.put("src", "strong");
        o.put("d", d == null ? "" : d);
        o.put("status", status);
        org.json.JSONObject f = new org.json.JSONObject();
        rsPutNum(f, "ch", rsNum(r, "ch"));
        rsPutNum(f, "height", rsNum(r, "prev_lu"));
        String board = r.optString("board", "");
        if (!board.isEmpty()) f.put("theme", board);
        o.put("features", f);
        org.json.JSONObject ex = new org.json.JSONObject();
        rsPutNum(ex, "f5", rsNum(r, "f5"));
        rsPutNum(ex, "nx1", rsNum(r, "nx1"));
        rsPutNum(ex, "nx4", rsNum(r, "nx4"));
        rsPutNum(ex, "y10", rsNum(r, "y10"));
        rsPutNum(ex, "y15", rsNum(r, "y15"));
        rsPutNum(ex, "y20", rsNum(r, "y20"));
        // 事后长窗口（T+20/T+60）：区间最高/收盘/最低涨幅，仅在册样本事后标注，不参与当前票打分/匹配/排名；未到期留空不补 0。
        rsPutNum(ex, "hi20", rsNum(r, "hi20"));
        rsPutNum(ex, "nx20", rsNum(r, "nx20"));
        rsPutNum(ex, "dd20", rsNum(r, "dd20"));
        rsPutNum(ex, "hi60", rsNum(r, "hi60"));
        rsPutNum(ex, "nx60", rsNum(r, "nx60"));
        rsPutNum(ex, "dd60", rsNum(r, "dd60"));
        o.put("ex", ex);
        out.put(o);
    }

    static void rsDemonSample(org.json.JSONArray out, org.json.JSONObject r) {
        if (r == null) return;
        String code = r.optString("c", "");
        if (code.length() != 6) return;
        String st = r.optString("stage", "active");
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("code", code);
        o.put("name", r.optString("nm", ""));
        o.put("src", "demon");
        o.put("d", r.optString("d0", ""));
        o.put("status", "archived".equals(st) ? "archived" : "active");
        org.json.JSONObject f = new org.json.JSONObject();
        rsPutNum(f, "height", rsNum(r, "height"));
        String netq = r.optString("netQ", "");
        if (!netq.isEmpty()) f.put("netq", netq);
        // 妖股台账无行业/主题字段（ind 已弃用），theme 留空显 —；tier/pool 为层级/来源池独立事实，不混作主题。
        String tier = r.optString("tier", "");
        if (!tier.isEmpty()) f.put("tier", tier);
        String pool = r.optString("pool", "");
        if (!pool.isEmpty()) f.put("pool", pool);
        o.put("features", f);
        org.json.JSONObject ex = new org.json.JSONObject();
        rsPutNum(ex, "nx1", rsNum(r, "nx1"));
        o.put("ex", ex);
        out.put(o);
    }

    static void rsHistSample(org.json.JSONArray out, org.json.JSONObject r) {
        if (r == null) return;
        String code = r.optString("c", "");
        if (code.length() != 6) return;
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("code", code);
        o.put("name", r.optString("nm", ""));
        o.put("src", "hist");
        o.put("d", r.optString("d", ""));
        o.put("status", "archived"); // 历史归档样本，非在册；不进在榜对照
        org.json.JSONObject f = new org.json.JSONObject();
        rsPutNum(f, "price", rsNum(r, "price"));
        rsPutNum(f, "ch", rsNum(r, "ch"));
        rsPutNum(f, "vr", rsNum(r, "vr"));
        rsPutNum(f, "dd", rsNum(r, "dd"));
        String board = r.optString("board", "");
        if (!board.isEmpty()) f.put("theme", board);
        String year = r.optString("year", "");
        if (!year.isEmpty()) f.put("year", year);
        String tier = r.optString("tier", "");
        if (!tier.isEmpty()) f.put("tier", tier);
        o.put("features", f);
        org.json.JSONObject ex = new org.json.JSONObject();
        // 事后长窗口（T+20/T+60）：区间最高/收盘/最低涨幅，仅历史归档标注，不参与当前票打分/匹配/排名
        rsPutNum(ex, "hi20", rsNum(r, "hi20"));
        rsPutNum(ex, "nx20", rsNum(r, "nx20"));
        rsPutNum(ex, "dd20", rsNum(r, "dd20"));
        rsPutNum(ex, "hi60", rsNum(r, "hi60"));
        rsPutNum(ex, "nx60", rsNum(r, "nx60"));
        rsPutNum(ex, "dd60", rsNum(r, "dd60"));
        ex.put("w20", r.optBoolean("w20", false));
        ex.put("w60", r.optBoolean("w60", false));
        o.put("ex", ex);
        out.put(o);
    }

    /** 采集四张台账样本；from/to 为 YYYYMMDD 闭区间，留空不限；status/pb/hb 为可选条件过滤（M2 回放口径）。只读，不回写主表。 */
    static org.json.JSONArray researchCollect(String src, String from, String to, String status, String pb, String hb) {
        org.json.JSONArray out = new org.json.JSONArray();
        boolean all = "".equals(src) || "all".equals(src);
        if (all || "strong".equals(src)) {
            org.json.JSONObject tr = assetDoc("strong_track.json");
            if (tr != null) {
                org.json.JSONArray days = tr.optJSONArray("days");
                if (days != null) for (int i = 0; i < days.length(); i++) {
                    org.json.JSONObject d = days.optJSONObject(i);
                    if (d == null) continue;
                    String dd = d.optString("d", "");
                    org.json.JSONArray rows = d.optJSONArray("rows");
                    if (rows != null) for (int j = 0; j < rows.length(); j++)
                        rsStrongSample(out, rows.optJSONObject(j), dd, "active");
                }
                org.json.JSONArray settled = tr.optJSONArray("settled");
                if (settled != null) for (int j = 0; j < settled.length(); j++)
                    rsStrongSample(out, settled.optJSONObject(j), null, "archived");
            }
        }
        if (all || "demon".equals(src)) {
            org.json.JSONObject dm = assetDoc("demon_pool.json");
            if (dm != null) {
                org.json.JSONArray items = dm.optJSONArray("items");
                if (items != null) for (int j = 0; j < items.length(); j++) rsDemonSample(out, items.optJSONObject(j));
            }
        }
        if (all || "cyb".equals(src)) {
            org.json.JSONObject cy = assetDoc("cyb_next.json");
            if (cy != null) {
                org.json.JSONArray rows = cy.optJSONArray("rows");
                if (rows != null) for (int j = 0; j < rows.length(); j++) rsObsSample(out, rows.optJSONObject(j), "cyb");
            }
        }
        if (all || "low".equals(src)) {
            org.json.JSONObject lw = assetDoc("low_next.json");
            if (lw != null) {
                org.json.JSONArray rows = lw.optJSONArray("rows");
                if (rows != null) for (int j = 0; j < rows.length(); j++) rsObsSample(out, rows.optJSONObject(j), "low");
            }
        }
        if (all || "hist".equals(src)) {
            org.json.JSONObject hs = assetDoc("hist_samples.json");
            if (hs != null) {
                org.json.JSONArray items = hs.optJSONArray("samples");
                if (items != null) for (int j = 0; j < items.length(); j++)
                    rsHistSample(out, items.optJSONObject(j));
            }
        }
        // 条件过滤：时点闭区间（YYYYMMDD 字符串可比；缺 d 不剔除）→ 状态 → 价位档 → 高度档。缺条件值的样本在条件命中时被筛出，不补 0。
        org.json.JSONArray kept = new org.json.JSONArray();
        for (int i = 0; i < out.length(); i++) {
            org.json.JSONObject o = out.optJSONObject(i);
            String d = o.optString("d", "");
            if (!"".equals(from) && d.compareTo(from) < 0) continue;
            if (!"".equals(to) && d.compareTo(to) > 0) continue;
            if (!"".equals(status) && !"all".equals(status) && !status.equals(o.optString("status", ""))) continue;
            org.json.JSONObject f = o.optJSONObject("features");
            if (!"".equals(pb)) {
                Double price = f != null ? rsNum(f, "price") : null;
                String band = price != null ? rsPriceBand(price) : null;
                if (!pb.equals(band)) continue;
            }
            if (!"".equals(hb)) {
                Double h = f != null ? rsNum(f, "height") : null;
                String band = h != null ? rsHeightBand(h) : null;
                if (!hb.equals(band)) continue;
            }
            kept.put(o);
        }
        return kept;
    }

    static String[] researchSamplesJson(String qs) {
        String src = qp(qs, "src").trim();
        String from = qp(qs, "from").trim();
        String to = qp(qs, "to").trim();
        String status = qp(qs, "status").trim();
        String pb = qp(qs, "priceBand").trim();
        String hb = qp(qs, "heightBand").trim();
        org.json.JSONArray samples = researchCollect(src, from, to, status, pb, hb);
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("asof", rsAsof());
        o.put("n", samples.length());
        o.put("small_n", RESEARCH_SMALL_N);
        o.put("samples", samples);
        return new String[]{"200 OK", o.toString()};
    }

    /** 四源台账日期最大值（YYYYMMDD 字典序可比）；缺省留空。 */
    static String rsAsof() {
        String mx = "";
        org.json.JSONObject tr = assetDoc("strong_track.json");
        if (tr != null) {
            org.json.JSONArray days = tr.optJSONArray("days");
            if (days != null) for (int i = 0; i < days.length(); i++) {
                org.json.JSONObject d = days.optJSONObject(i);
                if (d == null) continue;
                String v = d.optString("d", "");
                if (v.compareTo(mx) > 0) mx = v;
            }
            org.json.JSONArray sett = tr.optJSONArray("settled");
            if (sett != null) for (int i = 0; i < sett.length(); i++) {
                org.json.JSONObject x = sett.optJSONObject(i);
                if (x == null) continue;
                String v = x.optString("d", "");
                if (v.compareTo(mx) > 0) mx = v;
            }
        }
        org.json.JSONObject dm = assetDoc("demon_pool.json");
        if (dm != null) {
            org.json.JSONArray items = dm.optJSONArray("items");
            if (items != null) for (int i = 0; i < items.length(); i++) {
                org.json.JSONObject x = items.optJSONObject(i);
                if (x == null) continue;
                String v = x.optString("d0", "");
                if (v.compareTo(mx) > 0) mx = v;
            }
        }
        org.json.JSONObject cy = assetDoc("cyb_next.json");
        if (cy != null) { String v = cy.optString("day", ""); if (v.compareTo(mx) > 0) mx = v; }
        org.json.JSONObject lw = assetDoc("low_next.json");
        if (lw != null) { String v = lw.optString("day", ""); if (v.compareTo(mx) > 0) mx = v; }
        org.json.JSONObject hs = assetDoc("hist_samples.json");
        if (hs != null) { String v = hs.optString("asof", ""); if (v.compareTo(mx) > 0) mx = v; }
        return mx;
    }

    static double rsPct(java.util.List<Double> xs, double p) {
        if (xs.isEmpty()) return Double.NaN;
        java.util.ArrayList<Double> s = new java.util.ArrayList<Double>(xs);
        java.util.Collections.sort(s);
        if (s.size() == 1) return s.get(0);
        double idx = p * (s.size() - 1);
        int lo = (int) Math.floor(idx), hi = (int) Math.ceil(idx);
        if (lo == hi) return s.get(lo);
        return s.get(lo) + (s.get(hi) - s.get(lo)) * (idx - lo);
    }

    /** 档位事后 f5 统计：n 档内全部样本、nf5 有 f5 样本、small 样本不足；f5 均值/分位仅基于 nf5。 */
    static org.json.JSONObject rsBandStat(int n, java.util.List<Double> xs) {
        org.json.JSONObject b = new org.json.JSONObject();
        int nf5 = xs == null ? 0 : xs.size();
        b.put("n", n);
        b.put("nf5", nf5);
        boolean small = nf5 < RESEARCH_SMALL_N;
        b.put("small", small);
        org.json.JSONObject f5 = new org.json.JSONObject();
        if (!small && nf5 > 0) {
            double sum = 0; for (Double x : xs) sum += x;
            f5.put("avg", r2(sum / nf5));
            f5.put("p25", r2(rsPct(xs, 0.25)));
            f5.put("p50", r2(rsPct(xs, 0.5)));
            f5.put("p75", r2(rsPct(xs, 0.75)));
        } else {
            f5.put("avg", org.json.JSONObject.NULL);
            f5.put("p25", org.json.JSONObject.NULL);
            f5.put("p50", org.json.JSONObject.NULL);
            f5.put("p75", org.json.JSONObject.NULL);
        }
        b.put("f5", f5);
        return b;
    }

    static String[] researchDistJson(String qs) {
        String dim = qp(qs, "dim").trim();
        String src = qp(qs, "src").trim();
        String status = qp(qs, "status").trim();
        String pb = qp(qs, "priceBand").trim();
        String hb = qp(qs, "heightBand").trim();
        String from = qp(qs, "from").trim();
        String to = qp(qs, "to").trim();
        String[] bands;
        if ("price".equals(dim)) bands = new String[]{"低价", "中价", "高价"};
        else if ("height".equals(dim)) bands = new String[]{"首板", "二板", "三板+"};
        else {
            org.json.JSONObject empty = new org.json.JSONObject();
            empty.put("dim", dim);
            empty.put("bins", new org.json.JSONArray());
            empty.put("note", "该维度固定档待口径锁定，M1 暂不输出分档结论");
            return new String[]{"200 OK", empty.toString()};
        }
        org.json.JSONArray samples = researchCollect(src, from, to, status, pb, hb);
        java.util.LinkedHashMap<String, Integer> cnt = new java.util.LinkedHashMap<String, Integer>();
        java.util.LinkedHashMap<String, java.util.List<Double>> groups = new java.util.LinkedHashMap<String, java.util.List<Double>>();
        for (String b : bands) { cnt.put(b, 0); groups.put(b, new java.util.ArrayList<Double>()); }
        for (int i = 0; i < samples.length(); i++) {
            org.json.JSONObject s = samples.optJSONObject(i);
            org.json.JSONObject f = s.optJSONObject("features");
            Double key = "price".equals(dim) ? rsNum(f, "price") : rsNum(f, "height");
            String band = "price".equals(dim) ? rsPriceBand(key) : rsHeightBand(key);
            if (band == null) continue;
            cnt.put(band, cnt.get(band) + 1); // n：档内全部样本（含无事后 f5）
            Double f5 = rsNum(s.optJSONObject("ex"), "f5");
            if (f5 != null) groups.get(band).add(f5); // nf5：有事后 f5 的样本，分位/均值仅基于此
        }
        org.json.JSONArray bins = new org.json.JSONArray();
        for (String b : bands) {
            org.json.JSONObject stat = rsBandStat(cnt.get(b), groups.get(b));
            org.json.JSONObject bin = new org.json.JSONObject();
            bin.put("band", b);
            bin.put("n", stat.getInt("n"));
            bin.put("nf5", stat.getInt("nf5"));
            bin.put("small", stat.getBoolean("small"));
            bin.put("f5", stat.getJSONObject("f5"));
            bins.put(bin);
        }
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("dim", dim);
        o.put("bins", bins);
        o.put("note", "事后回溯；样本不足不下结论；不代表当前票预期");
        return new String[]{"200 OK", o.toString()};
    }

    /** M4 在榜对照：当前在册票客观档位 ↔ 历史样本各档样本量与事后 f5 分位；只给档位/样本量/分位事实，不算相似度分/潜力分/排名。 */
    static String[] researchNowJson(String qs) {
        org.json.JSONArray all = researchCollect("all", "", "", "", "", "");
        java.util.LinkedHashMap<String, Integer> priceCnt = new java.util.LinkedHashMap<String, Integer>();
        java.util.LinkedHashMap<String, Integer> heightCnt = new java.util.LinkedHashMap<String, Integer>();
        java.util.LinkedHashMap<String, java.util.List<Double>> priceF5 = new java.util.LinkedHashMap<String, java.util.List<Double>>();
        java.util.LinkedHashMap<String, java.util.List<Double>> heightF5 = new java.util.LinkedHashMap<String, java.util.List<Double>>();
        for (String b : new String[]{"低价", "中价", "高价"}) { priceCnt.put(b, 0); priceF5.put(b, new java.util.ArrayList<Double>()); }
        for (String b : new String[]{"首板", "二板", "三板+"}) { heightCnt.put(b, 0); heightF5.put(b, new java.util.ArrayList<Double>()); }
        org.json.JSONArray now = new org.json.JSONArray();
        for (int i = 0; i < all.length(); i++) {
            org.json.JSONObject s = all.optJSONObject(i);
            org.json.JSONObject f = s.optJSONObject("features");
            Double price = f != null ? rsNum(f, "price") : null;
            Double h = f != null ? rsNum(f, "height") : null;
            String pb = price != null ? rsPriceBand(price) : null;
            String hb = h != null ? rsHeightBand(h) : null;
            Double f5 = rsNum(s.optJSONObject("ex"), "f5");
            if (pb != null) {
                priceCnt.put(pb, priceCnt.get(pb) + 1);
                if (f5 != null) priceF5.get(pb).add(f5);
            }
            if (hb != null) {
                heightCnt.put(hb, heightCnt.get(hb) + 1);
                if (f5 != null) heightF5.get(hb).add(f5);
            }
            if (!"active".equals(s.optString("status", ""))) continue;
            org.json.JSONObject bnd = new org.json.JSONObject();
            bnd.put("price", pb == null ? org.json.JSONObject.NULL : pb);
            bnd.put("height", hb == null ? org.json.JSONObject.NULL : hb);
            org.json.JSONObject row = new org.json.JSONObject();
            row.put("code", s.optString("code", ""));
            row.put("name", s.optString("name", ""));
            row.put("src", s.optString("src", ""));
            row.put("d", s.optString("d", ""));
            row.put("features", f);
            row.put("bands", bnd);
            row.put("ex", s.optJSONObject("ex"));
            now.put(row);
        }
        org.json.JSONObject priceDist = new org.json.JSONObject();
        org.json.JSONObject heightDist = new org.json.JSONObject();
        for (String b : new String[]{"低价", "中价", "高价"}) priceDist.put(b, rsBandStat(priceCnt.get(b), priceF5.get(b)));
        for (String b : new String[]{"首板", "二板", "三板+"}) heightDist.put(b, rsBandStat(heightCnt.get(b), heightF5.get(b)));
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("asof", rsAsof());
        o.put("now", now);
        o.put("dist", new org.json.JSONObject().put("price", priceDist).put("height", heightDist));
        o.put("note", "仅陈列当前票所属档位、历史样本量与事后 f5 分位；无相似度分/潜力分/排名；历史样本档位与事后分位不代表当前票预期");
        return new String[]{"200 OK", o.toString()};
    }

    static String[] moneyJson(String qs) {
        String seg = "today", winS = "", code = "";
        for (String kv : (qs == null ? "" : qs).split("&")) {
            int e = kv.indexOf('=');
            if (e < 0) continue;
            String k = kv.substring(0, e), v = kv.substring(e + 1).trim();
            if ("seg".equals(k)) seg = v;
            else if ("win".equals(k)) winS = v;
            else if ("c".equals(k)) code = v;
        }
        int win = 1;
        try {
            if (!winS.isEmpty()) win = Integer.parseInt(winS);
        } catch (Throwable ignore) {
        }
        if (win != 1 && win != 3 && win != 5 && win != 10)
            return new String[]{"400 Bad Request", "{\"schema\":1,\"err\":\"win 只收 1/3/5/10\"}"};
        if ("one".equals(seg)) return moneyOne(code);
        if ("seat".equals(seg)) return moneySeat();
        if ("tac".equals(seg)) return moneyTactic();
        if ("board".equals(seg)) return moneyBoard(win);
        return moneyToday(win);
    }

    static double r2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    /** 净额方向：1 净买 / -1 净卖 / 0 平或无样本；只给方向，不推意图 */
    static int sgnDir(double v) { return v > 0 ? 1 : (v < 0 ? -1 : 0); }

    /** 代码 → 板块名（board.json 的反向索引，bkIndex 建的时候顺手填） */
    static Map<String, String> BKC = null;

    /** T-84：榜单每行带行业归属。取不到给空串，页面显示「—」，不编一个"其他"。 */
    static String indOf(String code) {
        if (code == null || code.length() != 6) return "";
        try { bkIndex(); } catch (Throwable t) { return ""; }
        String v = (BKC == null) ? null : BKC.get(code);
        return v == null ? "" : v;
    }

    /**
     * T-75：一只票的钱——资金三层链条的最下一层。
     *
     * 链条是：板块（/api/board 的 mf）→ 板块里的票（/api/bcomps 的 rows[].mf）→ 单只票（这里）。
     * 前两层都是别人已经算好的聚合，点到票本来就没有第四层了。往下只剩一种更细的口径——席位，
     * 而席位只有上龙虎榜的票才有，且只有买卖前五。所以这里把两种口径**并排**给，并明说哪一段是断的：
     *
     *   ① 全市场大单净额（stockflow.json，亿）：和板块净额同源，Σ成分 == 板块 mf 是恒等式；
     *      5194 只全都有，但它是"大单净额"，不是主力持仓、不是北向、不是龙虎榜。
     *   ② 龙虎榜席位（lhb.json，万元）：只有上榜票有，只有买卖前五，net 是**下限**。
     *
     * 未上榜就只给 ① 并把 onb=false：页面写"看不到席位"，不写 0，不写"无资金"。
     */
    static String[] moneyOne(String code) {
        code = (code == null ? "" : code.trim());
        if (code.length() != 6 || !code.matches("[0-9]{6}"))
            return new String[]{"400 Bad Request", "{\"schema\":1,\"err\":\"c 要 6 位代码\"}"};
        org.json.JSONObject o = new org.json.JSONObject();
        StockFlow.load(octx());     // 与板块页同一份明细：同一只票在两页上的净额必须一模一样
        o.put("schema", 1);
        o.put("seg", "one");
        o.put("c", code);
        String nm = (NAMES == null ? "" : NAMES.optString(code, ""));
        o.put("nm", nm);

        // ① 全市场净额（亿）。没有就是 null —— 0 会被读成"资金持平"，那是另一回事。
        Double sf = StockFlow.of(code);
        o.put("fo", StockFlow.date());
        if (sf == null) o.put("sf", org.json.JSONObject.NULL);
        else o.put("sf", r2(sf.doubleValue()));

        // 它属于哪个板块、这个板块里排第几大流入
        String ind = null;
        try {
            bkIndex();
            if (BKC != null) ind = BKC.get(code);
        } catch (Throwable ignore) {
        }
        if (ind != null && !ind.isEmpty()) {
            org.json.JSONObject bd = new org.json.JSONObject();
            bd.put("n", ind);
            org.json.JSONObject bf = StockFlow.board(ind);
            if (bf != null) {
                bd.put("mf", r2(bf.optDouble("mf", 0)));
                bd.put("in", bf.optInt("in", 0));
                bd.put("c", bf.optInt("n", 0));
                bd.put("tot", bf.optInt("tot", 0));
                int rank = 0;
                org.json.JSONArray top = bf.optJSONArray("top");
                for (int i = 0; top != null && i < top.length(); i++) {
                    org.json.JSONArray a = top.optJSONArray(i);
                    if (a != null && code.equals(a.optString(0, ""))) { rank = i + 1; break; }
                }
                if (rank > 0) bd.put("rank", rank);
            }
            o.put("bd", bd);
        }

        // ② 席位：只有上榜票有
        org.json.JSONObject lh = lhbDoc();
        org.json.JSONObject st = (lh == null) ? null : lh.optJSONObject("stocks");
        org.json.JSONObject x = (st == null) ? null : st.optJSONObject(code);
        o.put("d", lh == null ? "" : lh.optString("date", ""));
        o.put("onb", x != null);
        if (x != null) {
            if (nm.isEmpty()) o.put("nm", x.optString("nm", ""));
            o.put("chg", x.optDouble("chg", 0));
            o.put("net", r2(x.optDouble("net", 0)));
            o.put("amt", r2(x.optDouble("amt", 0)));
            o.put("why", x.optString("why", ""));
            o.put("org", r2(x.optDouble("org", 0)));
            o.put("north", r2(x.optDouble("north", 0)));
            o.put("brk", r2(x.optDouble("brk", 0)));
            o.put("orgs", r2(x.optDouble("orgs", Math.abs(x.optDouble("org", 0)))));
            o.put("norths", r2(x.optDouble("norths", Math.abs(x.optDouble("north", 0)))));
            o.put("brks", r2(x.optDouble("brks", x.optDouble("brk", 0))));
            o.put("lb", x.optInt("lb", -1));
            o.put("m20", x.has("m20") && !x.isNull("m20")
                    ? x.optDouble("m20", 0) : org.json.JSONObject.NULL);
            o.put("b", x.optJSONArray("b") == null ? new org.json.JSONArray() : x.optJSONArray("b"));
            o.put("s", x.optJSONArray("s") == null ? new org.json.JSONArray() : x.optJSONArray("s"));
        }
        // 10 日上榜史：只给「几天 + 每天的净额」，够画一根迷你柱，不搬整份明细
        org.json.JSONArray hist = hist10(code);
        o.put("n5", hist.length());
        o.put("d5", hist);
        // T7/G10：个股上榜净额节奏（3/5/10 日累计方向）+ 脉冲标。口径为龙虎榜席位净额，非主力净额。
        org.json.JSONObject g3 = stockWin(hist, 3), g5 = stockWin(hist, 5), g10 = stockWin(hist, 10);
        o.put("g3", g3);
        o.put("g5", g5);
        o.put("g10", g10);
        int g1dir = hist.length() > 0 ? sgnDir(hist.optJSONArray(hist.length() - 1).optDouble(1, 0)) : 0;
        int g5dir = g5.optInt("dir", 0);
        o.put("gpulse", g5.optInt("n", 0) > 0 && g1dir != 0 && g5dir != 0 && g1dir != g5dir);
        return new String[]{"200 OK", o.toString()};
    }

    /**
     * T-77：10 日上榜史 = lhb5（产线那份，截至它自己那天）+ 当日扫描（若 lhb5 还没有今天）。
     *
     * 为什么必须补这一天：lhb5 是产线发版那天的快照，今天上了榜的票在它里面没有今天这一条，
     * 于是"近 10 日上榜 N 次"会少算今天——一只刚上榜的票会显示成 0 次。
     * 两段日期不重叠时才补（同一个日期只算一次），按日期升序，取最近 10 条。
     */
    static org.json.JSONArray hist10(String code) {
        java.util.TreeMap<String, Double> m = new java.util.TreeMap<String, Double>();
        org.json.JSONObject l5 = assetDoc("lhb5.json");
        org.json.JSONObject st5 = (l5 == null) ? null : l5.optJSONObject("st");
        org.json.JSONObject x5 = (st5 == null) ? null : st5.optJSONObject(code);
        org.json.JSONArray dd = (x5 == null) ? null : x5.optJSONArray("d");
        for (int i = 0; dd != null && i < dd.length(); i++) {
            org.json.JSONArray a2 = dd.optJSONArray(i);
            if (a2 == null || a2.length() < 2) continue;
            m.put(a2.optString(0, ""), Double.valueOf(a2.optDouble(1, 0)));
        }
        org.json.JSONObject day = lhbDoc();
        String d8 = (day == null ? "" : day.optString("date", "")).replace("-", "");
        org.json.JSONObject ds = (day == null) ? null : day.optJSONObject("stocks");
        org.json.JSONObject one = (ds == null || d8.isEmpty()) ? null : ds.optJSONObject(code);
        if (one != null && !d8.isEmpty() && !m.containsKey(d8))
            m.put(d8, Double.valueOf(one.optDouble("net", 0)));
        while (m.size() > 10) m.remove(m.firstKey());
        org.json.JSONArray out = new org.json.JSONArray();
        for (java.util.Map.Entry<String, Double> e : m.entrySet()) {
            org.json.JSONArray a = new org.json.JSONArray();
            a.put(e.getKey());
            a.put(r2(e.getValue().doubleValue()));
            out.put(a);
        }
        return out;
    }

    /**
     * T7/G10：个股上榜净额节奏。hist 为升序 [date, net(万元)] 序列，取末尾 W 条累计净额与方向。
     * 口径=龙虎榜席位净额（上榜买卖前五合计，非全市场主力净额）；窗口无样本则净额留 NULL、方向 0。
     */
    static org.json.JSONObject stockWin(org.json.JSONArray hist, int w) {
        org.json.JSONObject j = new org.json.JSONObject();
        int n = hist == null ? 0 : hist.length();
        if (n == 0) { j.put("n", 0); j.put("net", org.json.JSONObject.NULL); j.put("dir", 0); return j; }
        int from = Math.max(0, n - w);
        double sum = 0; int cnt = 0;
        for (int i = from; i < n; i++) {
            org.json.JSONArray a = hist.optJSONArray(i);
            if (a == null) continue;
            sum += a.optDouble(1, 0); cnt++;
        }
        j.put("n", cnt);
        j.put("net", cnt > 0 ? r2(sum) : org.json.JSONObject.NULL);
        j.put("dir", cnt > 0 ? sgnDir(sum) : 0);
        return j;
    }

    /** 单日榜：lhb.json 原样（含买卖五档，E6 的买卖对照表就吃这份） */
    /**
     * 资金榜补现价：按 code 批量取一次行情快照，给各行注入 px（现价，round2）。
     * 只补客观行情价，不取/不改涨幅口径；取不到价留空，不编 0、不猜。
     */
    static void attachPx(java.util.List<org.json.JSONObject> list) {
        if (list == null || list.isEmpty()) return;
        java.util.List<String> codes = new java.util.ArrayList<String>();
        for (org.json.JSONObject y : list) {
            String c = y.optString("c", "");
            if (c.length() == 6) codes.add(c);
        }
        if (codes.isEmpty()) return;
        Map<String, String[]> qt = qtRaw(codes);
        for (org.json.JSONObject y : list) {
            String c = y.optString("c", "");
            String[] ff = qt.get(Data.mkt(c) + c);
            if (ff == null) continue;
            double px = Fmt.num(ff[3]);
            if (px > 0) y.put("px", round2(px));
        }
    }

    static String[] moneyToday(int win) {
        if (win > 1) return moneyMulti(win);
        org.json.JSONObject d = lhbDoc();
        if (d == null)
            return new String[]{"404 Not Found",
                "{\"schema\":1,\"err\":\"没有 assets/lhb.json，先跑 tools/gen_lhb.py\"}"};
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("seg", "today");
        o.put("win", 1);
        o.put("date", d.optString("date", ""));
        o.put("src", d.optString("src", ""));
        org.json.JSONObject st = d.optJSONObject("stocks");
        // 12.7：当日榜也要"过去 10 天长什么样"，所以顺手读一次 lhb5（按 mtime 缓存，不多付 IO）。
        // 只取净额序列与上榜天数，不把整份 10 日明细塞进当日榜——那会让 76 行的响应胖 10 倍。
        org.json.JSONObject l5 = assetDoc("lhb5.json");
        org.json.JSONObject st5 = (l5 == null) ? null : l5.optJSONObject("st");
        ArrayList<org.json.JSONObject> tmp = new ArrayList<org.json.JSONObject>();
        if (st != null) {
            java.util.Iterator<String> it = st.keys();
            while (it.hasNext()) {
                String code = it.next();
                org.json.JSONObject x = st.optJSONObject(code);
                if (x == null) continue;
                org.json.JSONObject y = new org.json.JSONObject();
                y.put("c", code);
                y.put("nm", x.optString("nm", ""));
                y.put("ind", indOf(code));
                y.put("chg", x.optDouble("chg", 0));
                y.put("net", x.optDouble("net", 0));
                y.put("amt", x.optDouble("amt", 0));
                y.put("why", x.optString("why", ""));
                y.put("org", x.optDouble("org", 0));
                y.put("north", x.optDouble("north", 0));
                y.put("brk", x.optDouble("brk", 0));
                y.put("orgs", x.optDouble("orgs", 0));
                y.put("norths", x.optDouble("norths", 0));
                y.put("brks", x.optDouble("brks", 0));
                y.put("orgn", x.optInt("orgn", 0));
                y.put("northn", x.optInt("northn", 0));
                y.put("brkn", x.optInt("brkn", 0));
                y.put("top1", x.has("top1") ? x.optDouble("top1", -1) : -1);
                // prob(3日胜率概率) 已按合规口径下线，后端不再透传；台账原值保留不动
                y.put("lb", x.optInt("lb", -1));
                y.put("m20", x.has("m20") && !x.isNull("m20")
                        ? x.optDouble("m20", 0) : org.json.JSONObject.NULL);
                y.put("b", x.optJSONArray("b") == null ? new org.json.JSONArray() : x.optJSONArray("b"));
                y.put("s", x.optJSONArray("s") == null ? new org.json.JSONArray() : x.optJSONArray("s"));
                org.json.JSONArray h10 = hist10(code);
                y.put("n5", h10.length());
                org.json.JSONArray sp = new org.json.JSONArray();
                for (int i = 0; i < h10.length(); i++) {
                    org.json.JSONArray a2 = h10.optJSONArray(i);
                    if (a2 == null || a2.length() < 2) continue;
                    sp.put(r2(a2.optDouble(1, 0)));
                }
                y.put("sp", sp);
                tmp.add(y);
            }
        }
        // 净额降序：净买入在前，净卖出在尾。前端另有排序按钮，这里只保证首屏顺序稳定。
        java.util.Collections.sort(tmp, new java.util.Comparator<org.json.JSONObject>() {
            @Override
            public int compare(org.json.JSONObject a, org.json.JSONObject b) {
                return Double.compare(b.optDouble("net", 0), a.optDouble("net", 0));
            }
        });
        attachPx(tmp);
        org.json.JSONArray rows = new org.json.JSONArray();
        for (org.json.JSONObject y : tmp) rows.put(y);
        attachTags(rows, "c", null);   // P2-A：资金当日榜跨榜归属角标（全量五榜）
        attachMoneyDir(rows);          // P2-C：近 3/5 日主力方向 d3/d5（仅方向，不补净额）
        o.put("rows", rows);
        o.put("n", rows.length());
        return new String[]{"200 OK", o.toString()};
    }

    /** 多日榜：lhb5.json 按最后 win 个交易日重算（窗口外的日明细一律不计入） */
    static String[] moneyMulti(int win) {
        org.json.JSONObject d = assetDoc("lhb5.json");
        if (d == null)
            return new String[]{"404 Not Found",
                "{\"schema\":1,\"err\":\"没有 assets/lhb5.json，先跑 tools/gen_lhb5.py\"}"};
        org.json.JSONArray days = d.optJSONArray("days");
        int total = days == null ? 0 : days.length();
        int from = Math.max(0, total - win);
        HashMap<String, Integer> di = new HashMap<String, Integer>();
        for (int i = 0; i < total; i++) di.put(days.optString(i), Integer.valueOf(i));

        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("seg", "today");
        o.put("win", win);
        o.put("date", d.optString("date", ""));
        o.put("days", days == null ? new org.json.JSONArray() : days);
        o.put("note", d.optString("note", ""));
        o.put("src", "eastmoney-lhb");

        org.json.JSONObject st = d.optJSONObject("st");
        ArrayList<org.json.JSONObject> tmp = new ArrayList<org.json.JSONObject>();
        if (st != null) {
            java.util.Iterator<String> it = st.keys();
            while (it.hasNext()) {
                String code = it.next();
                org.json.JSONObject x = st.optJSONObject(code);
                if (x == null) continue;
                org.json.JSONArray dd = x.optJSONArray("d");
                int n = 0, din = 0, dout = 0, lb = -1;
                double net = 0, or = 0, yo = 0, br = 0, chg = 0;
                org.json.JSONArray keep = new org.json.JSONArray();
                for (int i = 0; dd != null && i < dd.length(); i++) {
                    org.json.JSONArray a = dd.optJSONArray(i);
                    if (a == null || a.length() < 7) continue;
                    Integer k = di.get(a.optString(0, ""));
                    if (k == null || k.intValue() < from) continue;
                    n++;
                    net += a.optDouble(1, 0);
                    or += a.optDouble(2, 0);
                    br += a.optDouble(3, 0);
                    yo += a.optDouble(4, 0);
                    if (a.optInt(5, -1) > lb) lb = a.optInt(5, -1);
                    chg = a.optDouble(6, 0);
                    if (a.optDouble(1, 0) > 0) din++;
                    else if (a.optDouble(1, 0) < 0) dout++;
                    keep.put(a);
                }
                if (n == 0) continue;
                org.json.JSONObject y = new org.json.JSONObject();
                y.put("c", code);
                y.put("nm", x.optString("nm", ""));
                y.put("bk", x.optString("bk", ""));
                y.put("ind", indOf(code));
                y.put("n", n);
                y.put("net", r2(net));
                // 字段语义必须钉住：lhb5 的 d 是 [日期, 净额, 机构, 股通, 游资(营业部), 连板, 涨幅]。
                // 第一版把股通写成 brk（营业部），前端"营业部"列显示的是北向的数——这类错不会崩，
                // 但会让人拿着北向的钱当成游资在做的证据。名字分开，别合并。
                y.put("org", r2(or));
                y.put("north", r2(br));
                y.put("you", r2(yo));
                y.put("din", din);
                y.put("dout", dout);
                y.put("lb", lb);
                y.put("chg", chg);
                y.put("d", keep);
                tmp.add(y);
            }
        }
        java.util.Collections.sort(tmp, new java.util.Comparator<org.json.JSONObject>() {
            @Override
            public int compare(org.json.JSONObject a, org.json.JSONObject b) {
                int r = Double.compare(b.optDouble("net", 0), a.optDouble("net", 0));
                return r != 0 ? r : Integer.compare(b.optInt("n", 0), a.optInt("n", 0));
            }
        });
        attachPx(tmp);
        org.json.JSONArray rows = new org.json.JSONArray();
        for (org.json.JSONObject y : tmp) rows.put(y);
        attachTags(rows, "c", null);   // P2-A：资金榜跨榜归属角标（全量五榜，资金榜自身不属任一台账）
        attachMoneyDir(rows);          // P2-C：近 3/5 日主力方向 d3/d5（仅方向，不补净额）
        o.put("rows", rows);
        o.put("n", rows.length());
        return new String[]{"200 OK", o.toString()};
    }

    /** 席位画像：样本量降序（与手机端 Seat.names() 同序），label/通道判在服务端，前端不重算口径 */
    static String[] moneySeat() {
        org.json.JSONObject d = assetDoc("seats.json");
        if (d == null)
            return new String[]{"404 Not Found",
                "{\"schema\":1,\"err\":\"没有 assets/seats.json，先跑 tools/gen_seat.py\"}"};
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("seg", "seat");
        o.put("date", d.optString("date", ""));
        o.put("src", d.optString("src", ""));
        o.put("from", d.optString("from", ""));
        o.put("to", d.optString("to", ""));
        o.put("min_n", d.optInt("min_n", 20));
        org.json.JSONObject base = d.optJSONObject("base");
        o.put("base", base == null ? new org.json.JSONObject() : base);
        org.json.JSONObject sm = d.optJSONObject("s");
        ArrayList<org.json.JSONObject> tmp = new ArrayList<org.json.JSONObject>();
        if (sm != null) {
            java.util.Iterator<String> it = sm.keys();
            while (it.hasNext()) {
                String nm = it.next();
                org.json.JSONObject x = sm.optJSONObject(nm);
                if (x == null) continue;
                org.json.JSONObject y = new org.json.JSONObject();
                y.put("s", nm);
                y.put("n", x.optInt("n", 0));
                y.put("seg", x.optInt("seg", 0));
                y.put("nxt", x.optInt("nxt", -1));
                y.put("two", x.optInt("two", -1));
                y.put("board", x.optInt("board", 0));
                y.put("amt", x.optInt("amt", 0));
                y.put("op", x.optDouble("op", 0));
                y.put("cl", x.optDouble("cl", 0));
                y.put("ex", x.optDouble("ex", 0));
                y.put("hi", x.optDouble("hi", 0));
                y.put("lo", x.optDouble("lo", 0));
                y.put("io", x.optInt("io", -1));
                y.put("up", x.optInt("up", -1));
                y.put("chan", seatChannel(nm));
                y.put("label", seatLabel(nm, x));
                y.put("alias", seatAlias(nm));
                tmp.add(y);
            }
        }
        java.util.Collections.sort(tmp, new java.util.Comparator<org.json.JSONObject>() {
            @Override
            public int compare(org.json.JSONObject a, org.json.JSONObject b) {
                int r = Integer.compare(b.optInt("n", 0), a.optInt("n", 0));
                return r != 0 ? r : a.optString("s").compareTo(b.optString("s"));
            }
        });
        org.json.JSONArray rows = new org.json.JSONArray();
        for (org.json.JSONObject y : tmp) rows.put(y);
        o.put("rows", rows);
        o.put("n", rows.length());
        // T-85：席位反查用的「近 N 日实际上榜次数」——seats.json 是产线 90 日统计、只到发版那天，
        // 这里补一个「最近这些天他又露过几次面」，两者口径不同，页面必须分开标。
        // 4.5.19：再补 hn / hnet / h5net —— 画像回答「他历来怎么样」，这三列回答「他今天在不在、买了多少」。
        // 画像里没有任何「今天」的数，用户点开席位画像第一眼问的就是「那他今天买了没」，这一列必须补。
        java.util.Map<String, java.util.List<org.json.JSONObject>> ix = seatIndex();
        String asof = "";
        if (SEAT_DAYS != null && !SEAT_DAYS.isEmpty()) asof = SEAT_DAYS.get(SEAT_DAYS.size() - 1);
        o.put("asof", asof);        // 榜是哪天的：龙虎榜是盘后数据，页面不写这一天就等于骗人
        o.put("ix_days", SEAT_IX_N);
        if (ix != null) {
            int lastIx = SEAT_IX_N - 1;
            for (int i = 0; i < rows.length(); i++) {
                org.json.JSONObject y = rows.optJSONObject(i);
                if (y == null) continue;
                java.util.List<org.json.JSONObject> l = ix.get(y.optString("s"));
                if (l == null || l.isEmpty()) continue;
                String last = "";
                int hn = 0, h3n = 0, h5n = 0, h10n = 0;
                double hnet = 0, hbuy = 0, hsell = 0, h3net = 0, h5net = 0, h10net = 0;
                java.util.LinkedHashSet<String> h5co = new java.util.LinkedHashSet<String>();
                for (org.json.JSONObject r : l) {
                    String dd = r.optString("d");
                    if (dd.compareTo(last) > 0) last = dd;
                    Integer di = SEAT_DAYIX.get(dd);
                    if (di == null) continue;
                    double v = r.optDouble("amt", 0);
                    if (di.intValue() == lastIx) {
                        hn++;
                        hnet += v;
                        if (v > 0) hbuy += v; else hsell += v;
                    }
                    if (di.intValue() >= lastIx - 2) { h3n++; h3net += v; }
                    if (di.intValue() > lastIx - 5) {
                        h5n++;
                        h5net += v;
                        h5co.add(r.optString("c"));
                    }
                    if (di.intValue() > lastIx - 10) { h10n++; h10net += v; }
                }
                // T7/G10：3/5/10 日连续性方向。窗口内无样本则净额留空、方向记 0；
                // 脉冲 = 当日与近 5 日累计都有样本、方向都非 0 且异号（累计买、当日卖，或反之）。
                int d1 = hn > 0 ? sgnDir(hnet) : 0;
                int d3 = h3n > 0 ? sgnDir(h3net) : 0;
                int d5 = h5n > 0 ? sgnDir(h5net) : 0;
                int d10 = h10n > 0 ? sgnDir(h10net) : 0;
                boolean pulse = hn > 0 && h5n > 0 && d1 != 0 && d5 != 0 && d1 != d5;
                y.put("h20", l.size());
                y.put("hlast", last);
                y.put("hn", hn);
                y.put("hnet", r2(hnet));
                y.put("hbuy", r2(hbuy));
                y.put("hsell", r2(hsell));
                y.put("h3n", h3n);
                y.put("h3net", r2(h3net));
                y.put("h3dir", d3);
                y.put("h5n", h5n);
                y.put("h5net", r2(h5net));
                y.put("h5dir", d5);
                y.put("h10n", h10n);
                y.put("h10net", r2(h10net));
                y.put("h10dir", d10);
                y.put("pulse", pulse);
            }
        }
        return new String[]{"200 OK", o.toString()};
    }

    /**
     * 4.5.19：手法四类——把当日上榜的票按「位置 + 营业部方向」分成几类，回答「今天哪类打法在做、谁在做」。
     *
     * 为什么只算营业部（tag=游）：机构专用 / 沪深股通是**通道**，同一天买卖来自很多客户，
     * 给它贴「打板」或「出货」是把一群人的动作说成一个人的意图。通道的资金只能看方向，不能看手法。
     *
     * 四类的判定顺序（先位置、再看方向，互斥）：
     *   位置高 = 涨停(按板性) 或 连板≥2 或 20 日涨幅≥20%
     *   位置高 + 营业部净卖            → 高位出货
     *   位置高 + 净买 + 连板≥2         → 连板接力
     *   位置高 + 净买 + 首板           → 打板追高
     *   位置不高 + 当日跌 + 净买        → 逆势接货
     *   其余                          → 其他上榜
     * 阈值和判定都写在服务端并把 rule 带出去，页面不重算——两处各写一套，迟早说的不是一件事。
     */
    static double limitOf(String c) {
        if (c == null || c.length() != 6) return 10.0;
        if (c.startsWith("30") || c.startsWith("68")) return 20.0;
        if (c.startsWith("8") || c.startsWith("4") || c.startsWith("920")) return 30.0;
        return 10.0;
    }

    /* ---------------- /api/emotion（12.71）：情绪三步 · 第 3 步炸板率 ---------------- */

    /**
     * 三步是「先看多热 → 再看多高 → 最后看接力」：
     *   ① 温度（涨停/跌停/涨跌家数）②最高连板 —— 产线已经在 /api/shell 的 market 里算了，这里不重算；
     *   ③ 炸板率 —— 本机没有现成数，必须自己扫一遍全市场。
     *
     * 炸板率的定义只该有一个：今天最高价摸到过涨停价、收盘却没封住的票，占「摸过板」的全部票。
     * 分子是「炸」，分母是「炸 + 封」。不把「从没摸过板」的票放进分母——那样任何一天的炸板率
     * 都会掉到个位数，看着舒服但没有判断力。
     *
     * 口径是**快照近似**，不追交易所的正式统计：涨停价按代码段推 10/20/30%，名字带 ST 的按 5%，
     * 四舍五入到分，再给 0.011 元容差（A 股报价精度是分，浮点尾巴不能当「差一分」）。
     * 新股首日不设限、退市整理、个别科创定价差异都可能判错几只——所以这个数在页面上带「近似」，
     * 并且给出扫描时刻，不假装它是收盘的正式数。
     *
     * 一次扫 5194 只（board.json 的代码全集），60 只一组、8 路并发，实测 5 秒上下；结果缓存 5 分钟。
     */
    static org.json.JSONObject EMO = null;
    static long EMO_T = 0;
    // P2-A：情绪扫描结果缓存分档——盘中 2 分钟（情绪/涨跌家数近实时），盘后 5 分钟（价已不动，省一次全市场扫描）。
    // 一次扫约 5194 只、60 只一组、8 路并发，实测 5 秒上下；缩短 TTL 后频次受上游限流约束，失败保留旧缓存不造数。
    static final long EMO_TTL_MKT = 120000L;
    static final long EMO_TTL_OFF = 300000L;
    static long emoTtl(){ return Data.isTradingSession() ? EMO_TTL_MKT : EMO_TTL_OFF; }

    static double dbl(String s) {
        try { return Double.parseDouble(s.trim()); } catch (Throwable t) { return 0; }
    }

    static String[] emotionJson(String qs) {
        boolean force = "1".equals(qp(qs, "force").trim());
        if (!force && EMO != null && System.currentTimeMillis() - EMO_T < emoTtl())
            return new String[]{"200 OK", EMO.toString()};
        try {
            EMO = emoScan();
            EMO_T = System.currentTimeMillis();
            return new String[]{"200 OK", EMO.toString()};
        } catch (Throwable t) {
            return new String[]{"503 Service Unavailable",
                "{\"schema\":1,\"err\":\"全市场扫描没跑起来：" + (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage()) + "\"}"};
        }
    }

    static org.json.JSONObject emoScan() throws Exception {
        Map<String, java.util.List<String>> ix = bkIndex();
        java.util.Set<String> all = new java.util.HashSet<String>();
        for (java.util.List<String> v : ix.values()) all.addAll(v);
        final java.util.List<String> codes = new java.util.ArrayList<String>(all);
        final Map<String, String[]> got = java.util.Collections.synchronizedMap(new HashMap<String, String[]>());
        java.util.concurrent.ExecutorService ex = java.util.concurrent.Executors.newFixedThreadPool(8);
        java.util.List<java.util.concurrent.Future<?>> fs = new java.util.ArrayList<java.util.concurrent.Future<?>>();
        for (int s0 = 0; s0 < codes.size(); s0 += 60) {
            final int from = s0, to = Math.min(s0 + 60, codes.size());
            fs.add(ex.submit(new Runnable() { public void run() {
                StringBuilder u = new StringBuilder("https://qt.gtimg.cn/q=");
                for (int i = from; i < to; i++) {
                    if (i > from) u.append(",");
                    u.append(Data.mkt(codes.get(i))).append(codes.get(i));
                }
                try {
                    String t = Data.http(u.toString(), null, "GBK", 3000, 5000);
                    for (String line : t.split(";")) {
                        line = line.trim();
                        if (!line.startsWith("v_")) continue;
                        int eq = line.indexOf('=');
                        if (eq < 0) continue;
                        String[] f = line.substring(eq + 1).replace("\"", "").split("~");
                        if (f.length > 49) got.put(f[2], f);
                    }
                } catch (Throwable ignore) { }
            }}));
        }
        for (java.util.concurrent.Future<?> f : fs) {
            try { f.get(8, java.util.concurrent.TimeUnit.SECONDS); } catch (Throwable ignore) { }
        }
        ex.shutdownNow();
        int zt = 0, br = 0, dead = 0;
        org.json.JSONArray blown = new org.json.JSONArray();
        for (String c : codes) {
            String[] f = got.get(c);
            if (f == null) continue;
            double px = dbl(f[3]), pc = dbl(f[4]), hi = dbl(f[33]);
            if (px <= 0 || pc <= 0) { dead++; continue; }   // 停牌：不给价，也不算板
            String nm = f[1];
            double lim = nm.contains("ST") ? 5.0 : limitOf(c);
            double ztp = Math.round(pc * (1 + lim / 100.0) * 100.0) / 100.0;
            if (px >= ztp - 0.011) zt++;
            else if (hi >= ztp - 0.011) {
                br++;
                if (blown.length() < 12) {
                    org.json.JSONObject b = new org.json.JSONObject();
                    b.put("c", c); b.put("nm", nm);
                    b.put("px", r2(px)); b.put("hi", r2(hi)); b.put("ztp", ztp);
                    b.put("chg", r2((px / pc - 1) * 100));
                    blown.put(b);
                }
            }
        }
        int touch = zt + br;
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("v", V);
        o.put("n", codes.size());
        o.put("got", got.size());
        o.put("dead", dead);
        o.put("zt", zt);
        o.put("broken", br);
        o.put("touch", touch);
        o.put("br", touch == 0 ? -1 : r2(br * 100.0 / touch));
        o.put("blown", blown);
        o.put("t", new java.text.SimpleDateFormat("HH:mm:ss").format(new java.util.Date()));
        return o;
    }

    static String[] moneyTactic() {
        seatIndex();
        String asof = (SEAT_DAYS == null || SEAT_DAYS.isEmpty()) ? "" : SEAT_DAYS.get(SEAT_DAYS.size() - 1);
        if (asof.isEmpty())
            return new String[]{"404 Not Found",
                "{\"schema\":1,\"err\":\"没有 data/lhb/ 明细，先 /api/lhbscan?d=YYYY-MM-DD 补扫\"}"};
        Path dir = LhbScan.lhbDir();
        if (dir == null)
            return new String[]{"404 Not Found", "{\"schema\":1,\"err\":\"没有 data/lhb/ 目录\"}"};
        org.json.JSONObject day;
        try {
            day = new org.json.JSONObject(new String(
                    Files.readAllBytes(dir.resolve(asof + ".json")), StandardCharsets.UTF_8));
        } catch (Throwable t) {
            return new String[]{"404 Not Found", "{\"schema\":1,\"err\":\"读不到 " + asof + " 的明细\"}"};
        }
        org.json.JSONObject st = day.optJSONObject("stocks");
        String[] KS = new String[]{"chase", "relay", "highbuy", "dip", "dist", "other"};
        String[] NMS = new String[]{"打板追高", "连板接力", "高位接货", "逆势接货", "高位出货", "其他上榜"};
        LinkedHashMap<String, org.json.JSONObject> agg = new LinkedHashMap<String, org.json.JSONObject>();
        HashMap<String, java.util.LinkedHashSet<String>> seatOf = new HashMap<String, java.util.LinkedHashSet<String>>();
        HashMap<String, java.util.LinkedHashMap<String, Double>> seatAmt = new HashMap<String, java.util.LinkedHashMap<String, Double>>();
        for (int q = 0; q < KS.length; q++) {
            org.json.JSONObject b0 = new org.json.JSONObject();
            b0.put("k", KS[q]);
            b0.put("nm", NMS[q]);
            b0.put("n", 0);
            b0.put("nseat", 0);
            b0.put("net", 0.0);
            b0.put("codes", new org.json.JSONArray());
            b0.put("top", new org.json.JSONArray());
            agg.put(KS[q], b0);
            seatOf.put(KS[q], new java.util.LinkedHashSet<String>());
            seatAmt.put(KS[q], new java.util.LinkedHashMap<String, Double>());
        }
        if (st != null) {
            java.util.Iterator<String> it = st.keys();
            while (it.hasNext()) {
                String code = it.next();
                org.json.JSONObject x = st.optJSONObject(code);
                if (x == null) continue;
                double you = 0;
                java.util.LinkedHashSet<String> sn = new java.util.LinkedHashSet<String>();
                // 本票内每个营业部的**真实上榜金额**。不能用「票净额 ÷ 席位数」平摊 —— 那是把一笔钱
                // 拆成几份编出来的数，页面上的席位金额必须能在 data/lhb 的原文里对上。
                java.util.LinkedHashMap<String, Double> cur = new java.util.LinkedHashMap<String, Double>();
                org.json.JSONArray[] arrs = new org.json.JSONArray[]{x.optJSONArray("b"), x.optJSONArray("s")};
                for (org.json.JSONArray arr : arrs) {
                    for (int i = 0; arr != null && i < arr.length(); i++) {
                        org.json.JSONArray a = arr.optJSONArray(i);
                        if (a == null || a.length() < 3) continue;
                        if (!"游".equals(a.optString(1, ""))) continue;   // 通道不贴手法
                        String sn2 = a.optString(0, "").trim();
                        if (sn2.isEmpty()) continue;
                        double v = a.optDouble(2, 0);
                        you += v;
                        sn.add(sn2);
                        Double cv = cur.get(sn2);
                        cur.put(sn2, (cv == null ? 0.0 : cv) + v);
                    }
                }
                double chg = x.optDouble("chg", 0);
                int lb = x.optInt("lb", 0);
                double m20 = x.optDouble("m20", 0);
                boolean zt = chg >= limitOf(code) - 0.5;
                boolean hiPos = zt || lb >= 2 || m20 >= 20;
                // 类名必须和规则对得上：第一版把「20 日高位净买但今天没涨停」也算进「打板追高」，
                // 结果明细里跳出 -0.57% 的票挂在「打板」下面，一眼就是错的。位置高只用来判「出货」，
                // 「追买」的四类按当日形态分，互斥。
                String cls;
                if (you < 0 && hiPos) cls = "dist";
                else if (you > 0 && lb >= 2) cls = "relay";
                else if (you > 0 && zt) cls = "chase";
                else if (you > 0 && m20 >= 20) cls = "highbuy";
                else if (you > 0 && chg < 0) cls = "dip";
                else cls = "other";
                org.json.JSONObject b = agg.get(cls);
                b.put("n", b.optInt("n") + 1);
                b.put("net", r2(b.optDouble("net") + you));
                seatOf.get(cls).addAll(sn);
                java.util.LinkedHashMap<String, Double> sa = seatAmt.get(cls);
                for (String sn3 : cur.keySet()) {
                    Double old = sa.get(sn3);
                    sa.put(sn3, (old == null ? 0.0 : old) + cur.get(sn3));
                }
                org.json.JSONArray cs = b.optJSONArray("codes");
                if (cs != null && cs.length() < 8) {
                    org.json.JSONObject c1 = new org.json.JSONObject();
                    c1.put("c", code);
                    c1.put("nm", x.optString("nm", ""));
                    c1.put("chg", r2(chg));
                    c1.put("lb", lb);
                    c1.put("you", r2(you));
                    c1.put("zt", zt);
                    cs.put(c1);
                }
            }
        }
        org.json.JSONArray tac = new org.json.JSONArray();
        for (int q = 0; q < KS.length; q++) {
            String k = KS[q];
            org.json.JSONObject b = agg.get(k);
            b.put("nseat", seatOf.get(k).size());
            final java.util.LinkedHashMap<String, Double> tp = seatAmt.get(k);
            ArrayList<String> tk = new ArrayList<String>(tp.keySet());
            java.util.Collections.sort(tk, new java.util.Comparator<String>() {
                @Override public int compare(String a, String c) {
                    return Double.compare(Math.abs(tp.get(c)), Math.abs(tp.get(a)));
                }
            });
            org.json.JSONArray ta = new org.json.JSONArray();
            for (int i = 0; i < tk.size() && i < 3; i++) {
                org.json.JSONObject t1 = new org.json.JSONObject();
                t1.put("s", tk.get(i));
                t1.put("net", r2(tp.get(tk.get(i))));
                ta.put(t1);
            }
            b.put("top", ta);
            tac.put(b);
        }
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("seg", "tac");
        o.put("asof", asof);
        o.put("n", st == null ? 0 : st.length());
        o.put("days", SEAT_IX_N);
        o.put("rule", "打板追高 = 今日涨停且净买；连板接力 = 连板≥2 且净买；高位接货 = 没涨停但 20 日涨幅≥20% 且净买；"
                + "逆势接货 = 当日下跌且净买；高位出货 = (涨停或连板≥2 或 20 日涨幅≥20%) 且净卖；其余归其他上榜。"
                + "涨停按板性判（主板 10% / 创业科创 20% / 北交所 30%，容差 0.5pp）。"
                + "只统计上榜买卖前五里带「游」标签的营业部，机构专用 / 沪深股通 / 总部是通道，不贴手法。"
                + "净额是上榜金额，不是这个席位当天的全部成交 —— 是下限。");
        o.put("tac", tac);
        return new String[]{"200 OK", o.toString()};
    }

    /* ---------------- T-85：席位反查 ---------------- */

    /**
     * 席位反查：把 data/lhb/*.json 的买卖五档逐笔摊平，按席位名建索引。
     *
     * 为什么要摊平而不是直接用 assets/seats.json：
     *   seats.json 是产线 gen_seat.py 的**聚合统计**（每个席位净买/次日/两日/量价的中位），
     *   能回答「这个席位长期手法如何」，回答不了「他最近到底买了哪几只」。
     *   反查要的是后者，只能回到逐笔明细。
     *
     * 口径三条：
     *   ① 只有进买卖前五才看得见，金额是**该笔**上榜金额，不是这个席位当天的全部成交；
     *   ② 金额保留东财原符号（买五里也可能出现负数，说明他是净卖），所以「买/卖」按正负分，
     *      不按他在 b 里还是 s 里分；
     *   ③ 不推「跟着席位买」——席位上榜是结果，不是信号。
     *
     * 按「文件名 + 大小 + mtime」缓存：补扫一天，索引自动重建，不用重启。
     */
    static java.util.Map<String, java.util.List<org.json.JSONObject>> SEAT_IX = null;
    /** "code|YYYYMMDD" → 当天同一只票上榜的**营业部**名单（通道席位不入），只用来算「常同场」 */
    static java.util.Map<String, java.util.LinkedHashSet<String>> SEAT_CO = null;
    static String SEAT_IX_KEY = "";
    static int SEAT_IX_N = 0;
    /** 本机明细里一共多少「票×日」——算同场期望值（随机情况下该碰几次）的分母 */
    static int SEAT_IX_DAYS = 0;
    /** 本机明细覆盖的交易日，**升序**（文件名就是交易日）。算「连续几天」必须靠它：日期差 1 天不等于相邻交易日 */
    static java.util.List<String> SEAT_DAYS = new java.util.ArrayList<String>();
    static java.util.HashMap<String, Integer> SEAT_DAYIX = new java.util.HashMap<String, Integer>();

    static synchronized java.util.Map<String, java.util.List<org.json.JSONObject>> seatIndex() {
        Path dir = LhbScan.lhbDir();
        if (dir == null || !Files.isDirectory(dir)) return SEAT_IX;
        java.util.List<Path> fs = new java.util.ArrayList<Path>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.json")) {
            for (Path p : ds) if (p.getFileName().toString().matches("[0-9]{8}\\.json")) fs.add(p);
        } catch (Throwable t) {
            return SEAT_IX;
        }
        java.util.Collections.sort(fs, new java.util.Comparator<Path>() {
            @Override
            public int compare(Path a, Path b) {
                return a.getFileName().toString().compareTo(b.getFileName().toString());
            }
        });
        StringBuilder key = new StringBuilder();
        for (Path p : fs) {
            try {
                key.append(p.getFileName()).append('|').append(Files.size(p))
                        .append('|').append(p.toFile().lastModified()).append(';');
            } catch (Throwable ignore) {
            }
        }
        if (SEAT_IX != null && key.toString().equals(SEAT_IX_KEY)) return SEAT_IX;
        java.util.ArrayList<String> days = new java.util.ArrayList<String>();
        java.util.HashMap<String, Integer> dayix = new java.util.HashMap<String, Integer>();
        for (Path p : fs) {
            String d8 = p.getFileName().toString().substring(0, 8);
            dayix.put(d8, days.size());
            days.add(d8);
        }
        SEAT_DAYS = days;
        SEAT_DAYIX = dayix;
        HashMap<String, java.util.List<org.json.JSONObject>> ix =
                new HashMap<String, java.util.List<org.json.JSONObject>>();
        HashMap<String, java.util.LinkedHashSet<String>> co =
                new HashMap<String, java.util.LinkedHashSet<String>>();
        SEAT_CO = co;      // 边扫边填：seatCo 读的是这个静态引用，别等扫完才挂上
        for (Path p : fs) {
            String d8 = p.getFileName().toString().substring(0, 8);
            try {
                org.json.JSONObject d = new org.json.JSONObject(
                        new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
                org.json.JSONObject st = d.optJSONObject("stocks");
                if (st == null) continue;
                SEAT_IX_DAYS += st.length();
                java.util.Iterator<String> it = st.keys();
                while (it.hasNext()) {
                    String code = it.next();
                    org.json.JSONObject x = st.optJSONObject(code);
                    if (x == null) continue;
                    seatRec(ix, code, x, d8, "buy", x.optJSONArray("b"));
                    seatRec(ix, code, x, d8, "sell", x.optJSONArray("s"));
                    seatCo(code, d8, x.optJSONArray("b"), x.optJSONArray("s"));
                }
            } catch (Throwable ignore) {
            }
        }
        SEAT_CO = co;
        SEAT_IX = ix;
        SEAT_IX_KEY = key.toString();
        SEAT_IX_N = fs.size();
        return ix;
    }

    /**
     * 同场记录：一只票、一天，同时上榜的营业部有哪些。
     * 只收营业部（tag=游）：机构专用 / 沪深股通 / 总部 跟谁都同场，算进来会把名单冲淡成"人人都是搭档"。
     * 这是"同一只票同一天两个营业部都进了前五"，不证明是同一伙钱——页面必须这么写。
     */
    static void seatCo(String code, String d8, org.json.JSONArray b, org.json.JSONArray s) {
        if (SEAT_CO == null) return;
        java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<String>();
        org.json.JSONArray[] arrs = new org.json.JSONArray[]{b, s};
        for (org.json.JSONArray arr : arrs) {
            if (arr == null) continue;
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONArray a = arr.optJSONArray(i);
                if (a == null || a.length() < 2) continue;
                if (!"游".equals(a.optString(1, ""))) continue;
                String nm = a.optString(0, "").trim();
                if (!nm.isEmpty()) set.add(nm);
            }
        }
        if (set.size() < 2) return;
        SEAT_CO.put(code + "|" + d8, set);
    }

    static void seatRec(java.util.Map<String, java.util.List<org.json.JSONObject>> ix,
                        String code, org.json.JSONObject x, String d8, String side,
                        org.json.JSONArray arr) {
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            org.json.JSONArray a = arr.optJSONArray(i);
            if (a == null || a.length() < 3) continue;
            String sn = a.optString(0, "").trim();
            if (sn.isEmpty()) continue;
            org.json.JSONObject r = new org.json.JSONObject();
            r.put("d", d8);
            r.put("c", code);
            r.put("nm", x.optString("nm", ""));
            r.put("side", side);
            r.put("amt", Math.round(a.optDouble(2, 0) * 10.0) / 10.0);
            r.put("chg", r2(x.optDouble("chg", 0)));
            r.put("lb", x.optInt("lb", 0));
            r.put("tag", a.optString(1, ""));
            r.put("ind", indOf(code));
            java.util.List<org.json.JSONObject> l = ix.get(sn);
            if (l == null) {
                l = new java.util.ArrayList<org.json.JSONObject>();
                ix.put(sn, l);
            }
            l.add(r);
        }
    }

    /**
     * 板块分布：把席位买过的票按行业汇总，再挂上当日这个板块的**全市场**主力净额做对照。
     *
     * 两个数不是一回事，页面必须分开写：
     *   ① 席位净额 = 这个席位在这些票上进买卖前五的金额合计（万元，只看得见前五）；
     *   ② 板块主力净额 = 全市场所有票在这个板块的净额（亿元，来自 /api/board 的 mf）。
     *
     * 时间口径必须对齐：①是整段 20 天的合计，所以另给 net1 = **最新一天**这个席位在该板块的净额，
     * 只有 net1 才能跟 ②（当日）比方向。用 20 天的累计去比今天，看着像结论，其实是两个时段。
     * 同号也只能说「方向上没打架」，不能推成「他在跟着板块买」——席位几十万、板块几十亿。
     */
    static org.json.JSONObject seatIndRows(java.util.List<org.json.JSONObject> al, java.util.List<org.json.JSONObject> l, String d1) {
        HashMap<String, Double> day1 = new HashMap<String, Double>();
        for (org.json.JSONObject r : l) {
            if (!d1.equals(r.optString("d"))) continue;
            String ind = r.optString("ind", "");
            if (ind.isEmpty()) ind = "未归类";
            Double v0 = day1.get(ind);
            day1.put(ind, (v0 == null ? 0.0 : v0) + r.optDouble("amt", 0));
        }
        LinkedHashMap<String, org.json.JSONObject> by = new LinkedHashMap<String, org.json.JSONObject>();
        for (org.json.JSONObject a : al) {
            String ind = a.optString("ind", "");
            if (ind.isEmpty()) ind = "未归类";
            org.json.JSONObject x = by.get(ind);
            if (x == null) {
                x = new org.json.JSONObject();
                x.put("ind", ind);
                x.put("n", 0);
                x.put("buy", 0.0);
                x.put("sell", 0.0);
                x.put("net", 0.0);
                by.put(ind, x);
            }
            x.put("n", x.optInt("n") + 1);
            x.put("buy", r2(x.optDouble("buy") + a.optDouble("buy")));
            x.put("sell", r2(x.optDouble("sell") + a.optDouble("sell")));
            x.put("net", r2(x.optDouble("buy") + x.optDouble("sell")));
        }
        for (String k3 : by.keySet()) {
            Double v1 = day1.get(k3);
            by.get(k3).put("net1", r2(v1 == null ? 0.0 : v1));
            by.get(k3).put("has1", v1 != null);
        }
        java.util.Map<String, double[]> mf = boardMfMap();
        ArrayList<org.json.JSONObject> out = new ArrayList<org.json.JSONObject>(by.values());
        java.util.Collections.sort(out, new java.util.Comparator<org.json.JSONObject>() {
            @Override
            public int compare(org.json.JSONObject a, org.json.JSONObject b) {
                // 「未归类」放最后：它是一堆没对上行业名的票，金额再大也不说明他是哪个行当的人
                boolean ua = "未归类".equals(a.optString("ind")), ub = "未归类".equals(b.optString("ind"));
                if (ua != ub) return ua ? 1 : -1;
                return Double.compare(Math.abs(b.optDouble("net")), Math.abs(a.optDouble("net")));
            }
        });
        org.json.JSONArray arr = new org.json.JSONArray();
        for (int i = 0; i < out.size() && i < 8; i++) {
            org.json.JSONObject x = out.get(i);
            double[] v = mf == null ? null : mf.get(x.optString("ind"));
            if (v != null) {
                x.put("bmf", v[0]);      // 板块当日主力净额（亿）
                x.put("bu", v[1]);       // 板块上涨家数占比（%）
            }
            arr.put(x);
        }
        // 覆盖率：前 8 个行当占总净额的几成。不给这个数，看 8 行会把"零头"当成"全景"
        double tot = 0, top = 0;
        for (org.json.JSONObject x : out) tot += Math.abs(x.optDouble("net"));
        for (int i = 0; i < out.size() && i < 8; i++) top += Math.abs(out.get(i).optDouble("net"));
        org.json.JSONObject r3 = new org.json.JSONObject();
        r3.put("cov", tot > 0 ? Math.round(top / tot * 100) : 0);
        r3.put("n", by.size());
        r3.put("rows", arr);
        return r3;
    }

    /** 板块名 → [主力净额(亿), 上涨占比(%)]，取自 /api/board 同一份 view.json，按 V 缓存 */
    static java.util.Map<String, double[]> BOARD_MF = null;
    static String BOARD_MF_V = "";

    static java.util.Map<String, double[]> boardMfMap() {
        if (BOARD_MF != null && BOARD_MF_V.equals(String.valueOf(V))) return BOARD_MF;
        try {
            String[] r = boardJson("");
            if (!"200 OK".equals(r[0])) return BOARD_MF;
            org.json.JSONArray bs = new org.json.JSONObject(r[1]).optJSONArray("boards");
            HashMap<String, double[]> m = new HashMap<String, double[]>();
            for (int i = 0; bs != null && i < bs.length(); i++) {
                org.json.JSONObject b = bs.optJSONObject(i);
                if (b == null) continue;
                m.put(b.optString("n"), new double[]{b.optDouble("mf", 0), b.optDouble("u", -1)});
            }
            BOARD_MF = m;
            BOARD_MF_V = String.valueOf(V);
            return m;
        } catch (Throwable t) {
            return BOARD_MF;
        }
    }

    /** 一个席位在明细里出现过多少个「票×日」（不是笔数：同一票同日买卖两边各列一条，只算一天） */
    static int seatDayCount(java.util.List<org.json.JSONObject> l) {
        if (l == null) return 0;
        java.util.HashSet<String> st = new java.util.HashSet<String>();
        for (org.json.JSONObject r : l) st.add(r.optString("c") + "|" + r.optString("d"));
        return st.size();
    }

    static volatile String SEATS_RAW = null;

    /**
     * T-104：席位手法画像。直接读 assets/seats.json（gen_seat.py 产物），
     * 不去调 Seat.load —— 那条路径依赖 WrSync 的资产同步，在 Serve 里未必就绪，
     * 结果就是"有数据但画像永远不出来"。口径与 Seat.java 的五档标签保持一致。
     */
    static org.json.JSONObject seatProf(String name) {
        try {
            if (SEATS_RAW == null) {
                Path f = assets.resolve("seats.json");
                if (!Files.isRegularFile(f)) return null;
                SEATS_RAW = new String(Files.readAllBytes(f), StandardCharsets.UTF_8);
            }
            org.json.JSONObject o = new org.json.JSONObject(SEATS_RAW);
            org.json.JSONObject t = o.optJSONObject("s");
            if (t == null) return null;
            org.json.JSONObject v = t.optJSONObject(name);
            if (v == null) {
                int i = name.indexOf('(');
                if (i > 0) v = t.optJSONObject(name.substring(0, i).trim());
            }
            if (v == null) return null;
            int n = v.optInt("n", 0), seg = v.optInt("seg", 0), board = v.optInt("board", 0);
            int amt = v.optInt("amt", 0), nxt = v.optInt("nxt", -1), two = v.optInt("two", -1);
            int io = v.optInt("io", -1), up = v.optInt("up", -1);
            boolean chan = name.contains("机构专用") || name.contains("沪股通") || name.contains("深股通")
                    || name.contains("总部");
            String lbl;
            if (chan) lbl = "--";
            else if (board >= 70) lbl = (two >= 55 ? "打板·快出" : "打板");
            else if (board < 55 && amt < 2000 && n >= 200) lbl = "高频·小额";
            else if (two >= 55) lbl = "短线·快出";
            else lbl = "混合";
            org.json.JSONObject pf = new org.json.JSONObject();
            pf.put("lbl", lbl);
            pf.put("n", n);
            pf.put("seg", seg);
            pf.put("board", board);
            pf.put("amt", amt);
            pf.put("nxt", nxt);
            pf.put("two", two);
            pf.put("op", r2(v.optDouble("op", 0)));
            pf.put("cl", r2(v.optDouble("cl", 0)));
            pf.put("ex", r2(v.optDouble("ex", 0)));
            pf.put("hi", r2(v.optDouble("hi", 0)));
            pf.put("lo", r2(v.optDouble("lo", 0)));
            pf.put("io", io);
            pf.put("up", up);
            org.json.JSONObject b = o.optJSONObject("base");
            if (b != null) pf.put("base", r2(b.optDouble("med", 0)));
            pf.put("minN", o.optInt("min_n", 20));
            pf.put("sd", o.optString("date", ""));
            pf.put("l1", "上榜 " + n + " 次 · 操作 " + seg + " 段 · 次日现身 "
                    + (nxt < 0 ? "--" : nxt + "%") + " · 两日现身 " + (two < 0 ? "--" : two + "%")
                    + " · 打板 " + board + "% · 均额 " + amt + " 万");
            pf.put("l2", "次日 开 " + fmtPct(v.optDouble("op", 0)) + " · 收 " + fmtPct(v.optDouble("cl", 0))
                    + " · 超额 " + fmtPp(v.optDouble("ex", 0)) + "pp · 最高 " + fmtPct(v.optDouble("hi", 0))
                    + " · 最低 " + fmtPct(v.optDouble("lo", 0)));
            pf.put("l3", "收盘高于开盘 " + (io < 0 ? "--" : io + "%") + " · 次日收涨 "
                    + (up < 0 ? "--" : up + "%"));
            return pf;
        } catch (Throwable t) {
            return null;
        }
    }

    static String fmtPct(double v) { return (v > 0 ? "+" : "") + String.format(java.util.Locale.US, "%.1f%%", v); }
    static String fmtPp(double v) { return (v > 0 ? "+" : "") + String.format(java.util.Locale.US, "%.2f", v); }

    static String[] seatJson(String qs) {
        String name = qp(qs, "name").trim();
        if (name.isEmpty())
            return new String[]{"400 Bad Request", "{\"schema\":1,\"err\":\"要给 name（席位名）\"}"};
        java.util.Map<String, java.util.List<org.json.JSONObject>> ix = seatIndex();
        if (ix == null || ix.isEmpty())
            return new String[]{"404 Not Found",
                "{\"schema\":1,\"err\":\"没有 data/lhb/ 逐笔明细，先 /api/lhbscan?d=YYYY-MM-DD 补扫几天\"}"};
        java.util.List<org.json.JSONObject> l = ix.get(name);
        if (l == null) {
            // 名字可能被页面截断或手输少字：给 5 个「包含 name」的候选，让前端点一下再查
            org.json.JSONArray cand = new org.json.JSONArray();
            for (String k : ix.keySet())
                if (cand.length() < 5 && k.contains(name)) cand.put(k);
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("schema", 1);
            o.put("err", "没有这个席位名");
            o.put("seat", name);
            o.put("cand", cand);
            return new String[]{"404 Not Found", o.toString()};
        }
        java.util.Collections.sort(l, new java.util.Comparator<org.json.JSONObject>() {
            @Override
            public int compare(org.json.JSONObject a, org.json.JSONObject b) {
                int r = b.optString("d").compareTo(a.optString("d"));
                if (r != 0) return r;
                return Double.compare(Math.abs(b.optDouble("amt", 0)), Math.abs(a.optDouble("amt", 0)));
            }
        });
        // 窗口：默认给全部（本机明细有多少天就多少天）。要「近 N 日」时只留索引里最近 N 个交易日，
        // 后面的统计全走这份过滤后的 l——不然 meta 说"近5日"、表里却还是 20 天的数，最容易被当成同一件事。
        // 近 5 日「买过哪些票」：不占窗口，单独算一份塞进 w5。
        // 面板默认还是全部明细（"他一贯怎么做"），这一句只是先把最近的动作提到眼前。
        org.json.JSONArray w5 = new org.json.JSONArray();
        if (SEAT_IX_N > 5) {
            int cut5 = SEAT_IX_N - 5;
            LinkedHashMap<String, double[]> a5 = new LinkedHashMap<String, double[]>();
            java.util.HashMap<String, String> n5 = new java.util.HashMap<String, String>();
            for (org.json.JSONObject r : l) {
                Integer di5 = SEAT_DAYIX.get(r.optString("d"));
                if (di5 == null || di5 <= cut5) continue;
                double v5 = r.optDouble("amt", 0);
                if (v5 < 0) continue;                 // 只收"买"，卖过的不算买过
                String c5 = r.optString("c");
                double[] g5 = a5.get(c5);
                if (g5 == null) { g5 = new double[]{0, 0}; a5.put(c5, g5); n5.put(c5, r.optString("nm")); }
                g5[0] += v5; g5[1] += 1;
            }
            java.util.List<String> ks5 = new java.util.ArrayList<String>(a5.keySet());
            java.util.Collections.sort(ks5, new java.util.Comparator<String>() {
                @Override public int compare(String x, String y){ return Double.compare(a5.get(y)[0], a5.get(x)[0]); }
            });
            for (String c5 : ks5) {
                org.json.JSONObject x5 = new org.json.JSONObject();
                x5.put("c", c5);
                x5.put("nm", n5.get(c5));
                x5.put("buy", r2(a5.get(c5)[0]));
                x5.put("n", (int) a5.get(c5)[1]);
                w5.put(x5);
            }
        }
        int win = 0;
        try { win = Integer.parseInt(qp(qs, "win").trim()); } catch (Exception e0) { win = 0; }
        if (win > 0 && win < SEAT_IX_N) {
            int cut = SEAT_IX_N - win;
            java.util.List<org.json.JSONObject> l2 = new java.util.ArrayList<org.json.JSONObject>();
            for (org.json.JSONObject r : l) {
                Integer di2 = SEAT_DAYIX.get(r.optString("d"));
                if (di2 != null && di2 > cut) l2.add(r);
            }
            l = l2;
        } else win = 0;
        double buy = 0, sell = 0;
        int bn = 0, sn2 = 0;
        String d0 = "", d1 = "";
        LinkedHashMap<String, org.json.JSONObject> agg = new LinkedHashMap<String, org.json.JSONObject>();
        // 每只票各自上过哪几天：节奏（连续/隔多久）只能按票看，不能按席位合计
        HashMap<String, java.util.TreeSet<Integer>> codeDays = new HashMap<String, java.util.TreeSet<Integer>>();
        for (org.json.JSONObject r : l) {
            Integer di = SEAT_DAYIX.get(r.optString("d"));
            if (di == null) continue;
            java.util.TreeSet<Integer> st0 = codeDays.get(r.optString("c"));
            if (st0 == null) { st0 = new java.util.TreeSet<Integer>(); codeDays.put(r.optString("c"), st0); }
            st0.add(di);
        }
        for (org.json.JSONObject r : l) {
            double v = r.optDouble("amt", 0);
            if (v >= 0) { buy += v; bn++; } else { sell += v; sn2++; }
            String d = r.optString("d");
            if (d0.isEmpty() || d.compareTo(d0) < 0) d0 = d;
            if (d.compareTo(d1) > 0) d1 = d;
            String code = r.optString("c");
            org.json.JSONObject a = agg.get(code);
            if (a == null) {
                a = new org.json.JSONObject();
                a.put("c", code);
                a.put("nm", r.optString("nm"));
                a.put("ind", r.optString("ind"));
                a.put("n", 0);
                a.put("buy", 0.0);
                a.put("sell", 0.0);
                a.put("net", 0.0);
                a.put("last", "");
                a.put("chg_last", 0.0);
                agg.put(code, a);
            }
            a.put("n", a.optInt("n") + 1);
            if (v >= 0) a.put("buy", r2(a.optDouble("buy") + v));
            else a.put("sell", r2(a.optDouble("sell") + v));
            a.put("net", r2(a.optDouble("buy") + a.optDouble("sell")));
            if (d.compareTo(a.optString("last")) > 0) {
                a.put("last", d);
                a.put("chg_last", r.optDouble("chg", 0));
            }
        }
        // 节奏：nd=上过几天，run=最长连着几天，span=首末跨几个交易日。
        // 「8 次上榜」既可能是连着做 8 天，也可能是 8 个月里零星 8 次——只看次数会把这两件事说成一件。
        for (String c2 : agg.keySet()) {
            java.util.TreeSet<Integer> ds2 = codeDays.get(c2);
            org.json.JSONObject a = agg.get(c2);
            if (ds2 == null || ds2.isEmpty()) continue;
            int runMax = 1, cur = 1, prev = -9;
            for (Integer k4 : ds2) {
                cur = (k4 == prev + 1) ? cur + 1 : 1;
                if (cur > runMax) runMax = cur;
                prev = k4;
            }
            a.put("nd", ds2.size());
            a.put("run", runMax);
            a.put("span", ds2.last() - ds2.first() + 1);
        }
        ArrayList<org.json.JSONObject> al = new ArrayList<org.json.JSONObject>(agg.values());
        // 时间线优先：最近上榜日 last 新→旧（缺日期沉底）；同日再按上榜次数 n、|净额| 降序。
        java.util.Collections.sort(al, new java.util.Comparator<org.json.JSONObject>() {
            @Override
            public int compare(org.json.JSONObject a, org.json.JSONObject b) {
                int r = b.optString("last").compareTo(a.optString("last"));
                if (r != 0) return r;
                r = Integer.compare(b.optInt("n"), a.optInt("n"));
                if (r != 0) return r;
                return Double.compare(Math.abs(b.optDouble("net")), Math.abs(a.optDouble("net")));
            }
        });
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("seat", name);
        // T-104：把「这个席位一贯怎么做」的画像一起带出去。数据早就在 assets/seats.json 里
        // （gen_seat.py 产的 label/line1-3），但反查浮层一直没显示——用户只能看到一堆逐笔明细，
        // 自己猜他是打板还是做波段。这里补一份结构化 prof，前端直接摆成一张手法卡。
        org.json.JSONObject pf = seatProf(name);
        if (pf != null) o.put("prof", pf);
        // 通道席位（机构专用 / 沪深股通 / 总部）同一天买卖来自很多客户，反查只能看资金动向，
        // 不能读成"某个主体在买"——这个判断跟席位段用同一个函数，两边不许各说各话。
        o.put("chan", seatChannel(name));
        o.put("alias", seatAlias(name));
        o.put("d0", d0);
        o.put("d1", d1);
        o.put("days", SEAT_IX_N);
        o.put("win", win);
        o.put("w5", w5);
        o.put("hits", l.size());
        o.put("buy_n", bn);
        o.put("sell_n", sn2);
        o.put("buy_amt", r2(buy));
        o.put("sell_amt", r2(sell));
        o.put("net", r2(buy + sell));
        o.put("codes", al.size());
        // 常同场：把这个席位每一条上榜记录所在的 (票,日) 摊开，数一数还有谁在
        java.util.LinkedHashMap<String, int[]> coN = new java.util.LinkedHashMap<String, int[]>();
        java.util.HashMap<String, String> coLast = new java.util.HashMap<String, String>();
        if (SEAT_CO != null) {
            java.util.HashSet<String> seenKey = new java.util.HashSet<String>();
            for (org.json.JSONObject r : l) {
                String key = r.optString("c") + "|" + r.optString("d");
                if (!seenKey.add(key)) continue;
                java.util.LinkedHashSet<String> set = SEAT_CO.get(key);
                if (set == null) continue;
                for (String nm2 : set) {
                    if (nm2.equals(name)) continue;
                    int[] c0 = coN.get(nm2);
                    if (c0 == null) { c0 = new int[1]; coN.put(nm2, c0); }
                    c0[0]++;
                    String ld = coLast.get(nm2);
                    if (ld == null || r.optString("d").compareTo(ld) > 0) coLast.put(nm2, r.optString("d"));
                }
            }
        }
        ArrayList<String> coKeys = new ArrayList<String>(coN.keySet());
        java.util.Collections.sort(coKeys, new java.util.Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                return Integer.compare(coN.get(b)[0], coN.get(a)[0]);
            }
        });
        int aDay = seatDayCount(l);
        org.json.JSONArray coArr = new org.json.JSONArray();
        for (int i = 0; i < coKeys.size() && i < 10; i++) {
            String k2 = coKeys.get(i);
            org.json.JSONObject c1 = new org.json.JSONObject();
            c1.put("s", k2);
            c1.put("n", coN.get(k2)[0]);
            c1.put("last", coLast.get(k2));
            java.util.List<org.json.JSONObject> hl = SEAT_IX.get(k2);
            c1.put("hits", hl == null ? 0 : hl.size());
            int bDay = seatDayCount(hl);
            c1.put("days2", bDay);
            // 随机情况下两个人该碰几次 = A × B ÷ 总票日数。只报倍数，不报"必然结伙"：
            // 高频席位本来就到处出现，不给这个分母，10 次同场听起来比 1 次可怕得多。
            double exp = (SEAT_IX_DAYS > 0 && aDay > 0 && bDay > 0)
                    ? (double) aDay * bDay / SEAT_IX_DAYS : 0;
            c1.put("exp", Math.round(exp * 10.0) / 10.0);
            c1.put("lift", exp > 0 ? Math.round(coN.get(k2)[0] / exp * 10.0) / 10.0 : 0);
            coArr.put(c1);
        }
        o.put("co", coArr);
        o.put("co_n", coN.size());
        org.json.JSONObject ir0 = seatIndRows(al, l, d1);
        o.put("ind_n", ir0.optInt("n"));
        o.put("ind_cov", ir0.optInt("cov"));
        o.put("ind_rows", ir0.optJSONArray("rows"));
        o.put("all_days", SEAT_IX_DAYS);
        o.put("my_days", aDay);
        org.json.JSONArray ag = new org.json.JSONArray();
        for (org.json.JSONObject a : al) ag.put(a);
        o.put("agg", ag);
        org.json.JSONArray rows = new org.json.JSONArray();
        for (int i = 0; i < l.size() && i < 200; i++) rows.put(l.get(i));
        o.put("rows", rows);
        o.put("n", rows.length());
        // T-104b：画像表（assets/seats.json，产线只收 141 个样本够的席位）里没有他，
        // 就用本机这段龙虎榜明细现算一份"本机口径"——样本少，所以只给计数和均额，
        // 手法标签写"样本不足"，绝不按少样本硬贴"打板/快出"。
        if (!o.has("prof")) {
            org.json.JSONObject pf2 = new org.json.JSONObject();
            boolean chan = name.contains("机构专用") || name.contains("沪股通") || name.contains("深股通")
                    || name.contains("总部");
            pf2.put("lbl", chan ? "--" : "样本不足");
            pf2.put("local", 1);
            pf2.put("n", bn);
            pf2.put("seg", 0);
            pf2.put("amt", bn > 0 ? (int) Math.round(buy / bn) : 0);
            pf2.put("board", -1);
            pf2.put("nxt", -1);
            pf2.put("two", -1);
            pf2.put("op", 0); pf2.put("cl", 0); pf2.put("ex", 0);
            pf2.put("hi", 0); pf2.put("lo", 0);
            pf2.put("io", -1); pf2.put("up", -1);
            pf2.put("base", 0);
            pf2.put("minN", 20);
            pf2.put("sd", "");
            pf2.put("days", SEAT_IX_N);
            pf2.put("l1", "本机龙虎榜明细 " + SEAT_IX_N + " 天里上榜 " + l.size() + " 次（买 " + bn
                    + " / 卖 " + sn2 + "）· 涉及 " + al.size() + " 只票");
            pf2.put("l2", "");
            pf2.put("l3", "");
            o.put("prof", pf2);
        }
        return new String[]{"200 OK", o.toString()};
    }

    /** 按板块：把多日榜按 bk 聚合。板块名来自 lhb5.st[code].bk（产线按申万口径贴的） */
    static String[] moneyBoard(int win) {
        String[] r = moneyMulti(win);
        if (!r[0].startsWith("200")) return r;
        org.json.JSONObject src;
        try {
            src = new org.json.JSONObject(r[1]);
        } catch (Throwable t) {
            return new String[]{"500 Internal Server Error", "{\"err\":\"聚合失败\"}"};
        }
        org.json.JSONArray rows = src.optJSONArray("rows");
        LinkedHashMap<String, org.json.JSONObject> acc = new LinkedHashMap<String, org.json.JSONObject>();
        HashMap<String, String> topNm = new HashMap<String, String>();
        for (int i = 0; rows != null && i < rows.length(); i++) {
            org.json.JSONObject x = rows.optJSONObject(i);
            if (x == null) continue;
            String bk = x.optString("bk", "");
            if (bk.isEmpty() || "null".equals(bk)) bk = "未归类";
            org.json.JSONObject a = acc.get(bk);
            if (a == null) {
                a = new org.json.JSONObject();
                a.put("bk", bk);
                a.put("n", 0);
                a.put("net", 0.0);
                a.put("org", 0.0);
                a.put("north", 0.0);
                a.put("you", 0.0);
                a.put("top", "");
                a.put("top_net", 0.0);
                a.put("lb", -1);
                acc.put(bk, a);
            }
            a.put("n", a.optInt("n", 0) + 1);
            a.put("net", r2(a.optDouble("net", 0) + x.optDouble("net", 0)));
            a.put("org", r2(a.optDouble("org", 0) + x.optDouble("org", 0)));
            a.put("north", r2(a.optDouble("north", 0) + x.optDouble("north", 0)));
            a.put("you", r2(a.optDouble("you", 0) + x.optDouble("you", 0)));
            if (x.optInt("lb", -1) > a.optInt("lb", -1)) a.put("lb", x.optInt("lb", -1));
            // 板块里净买最大的那只：给个"谁在撑这个板块"的抓手，不是推荐
            if (x.optDouble("net", 0) > a.optDouble("top_net", 0)) {
                a.put("top_net", x.optDouble("net", 0));
                a.put("top", x.optString("c", "") + " " + x.optString("nm", ""));
            }
        }
        ArrayList<org.json.JSONObject> tmp = new ArrayList<org.json.JSONObject>(acc.values());
        java.util.Collections.sort(tmp, new java.util.Comparator<org.json.JSONObject>() {
            @Override
            public int compare(org.json.JSONObject a, org.json.JSONObject b) {
                return Double.compare(b.optDouble("net", 0), a.optDouble("net", 0));
            }
        });
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("seg", "board");
        o.put("win", win);
        o.put("date", src.optString("date", ""));
        o.put("days", src.optJSONArray("days"));
        o.put("note", src.optString("note", ""));
        org.json.JSONArray out = new org.json.JSONArray();
        for (org.json.JSONObject y : tmp) out.put(y);
        attachBoardCounts(out);   // P2-B：资金按板块段成分/强榜/妖股只数计数
        o.put("rows", out);
        o.put("n", out.length());
        return new String[]{"200 OK", o.toString()};
    }

    /* ---------------- /api/journal（复盘/台账，契约 6） ---------------- */

    /**
     * 区间内的每日判定快照。一天一个文件、一文件多轮，只回最后一轮（或指定 cycle）。
     *
     * 为什么不做分页：一天 31 轮里只有末轮有意义的场景是"今天收在哪"，
     * 90 天 × 1 轮 × 3 只票也就十几 KB，分页反而让前端多写一层状态机。
     */
    static String[] journalJson(String qs) {
        String from = null, to = null, code = null;
        int wantCyc = -1;
        for (String kv : (qs == null ? "" : qs).split("&")) {
            int e = kv.indexOf('=');
            if (e < 0) continue;
            String k = kv.substring(0, e), v = kv.substring(e + 1).trim();
            if ("from".equals(k)) from = v;
            else if ("to".equals(k)) to = v;
            else if ("code".equals(k)) code = v;
            else if ("cycle".equals(k)) { try { wantCyc = Integer.parseInt(v); } catch (Throwable ignore) { } }
        }
        if (from == null || to == null)
            return new String[]{"400 Bad Request", "{\"err\":\"from 与 to 必填，YYYY-MM-DD\"}"};
        String f8 = from.replace("-", ""), t8 = to.replace("-", "");
        if (!f8.matches("\\d{8}") || !t8.matches("\\d{8}"))
            return new String[]{"400 Bad Request", "{\"err\":\"日期格式要 YYYY-MM-DD\"}"};
        if (f8.compareTo(t8) > 0)
            return new String[]{"400 Bad Request", "{\"err\":\"from 晚于 to\"}"};
        long span = 0;
        try {
            span = java.time.temporal.ChronoUnit.DAYS.between(
                    java.time.LocalDate.parse(from), java.time.LocalDate.parse(to));
        } catch (Throwable t) {
            return new String[]{"400 Bad Request", "{\"err\":\"日期解析失败\"}"};
        }
        if (span > 90)
            return new String[]{"400 Bad Request", "{\"err\":\"区间最大 90 天，超过请分段\"}"};

        java.io.File dir = Journal.dirOf(dataDir.toFile());
        java.io.File[] fs = dir.listFiles();
        java.util.TreeMap<String, java.io.File> pick = new java.util.TreeMap<String, java.io.File>();
        if (fs != null) {
            for (java.io.File f : fs) {
                String nm = f.getName();
                if (!nm.matches("\\d{8}\\.jsonl")) continue;
                String ymd = nm.substring(0, 8);
                if (ymd.compareTo(f8) >= 0 && ymd.compareTo(t8) <= 0) pick.put(ymd, f);
            }
        }

        org.json.JSONArray days = new org.json.JSONArray();
        for (java.util.Map.Entry<String, java.io.File> en : pick.entrySet()) {
            try {
                java.util.List<String> lines = java.nio.file.Files.readAllLines(
                        en.getValue().toPath(), StandardCharsets.UTF_8);
                java.util.ArrayList<org.json.JSONObject> os = new java.util.ArrayList<org.json.JSONObject>();
                for (String ln : lines) {
                    ln = ln.trim();
                    if (ln.isEmpty()) continue;
                    try { os.add(new org.json.JSONObject(ln)); } catch (Throwable ignore) { }
                }
                if (os.isEmpty()) continue;
                org.json.JSONObject j = null;
                if (wantCyc > 0) {
                    for (org.json.JSONObject o : os) if (o.optInt("cycle", -1) == wantCyc) j = o;
                }
                if (j == null) j = os.get(os.size() - 1);

                String ymd = en.getKey();
                org.json.JSONObject d = new org.json.JSONObject();
                d.put("date", ymd.substring(0, 4) + "-" + ymd.substring(4, 6) + "-" + ymd.substring(6, 8));
                d.put("cycles", os.size());
                d.put("cycle", j.optInt("cycle", 0));
                d.put("ts", j.optLong("ts", 0));
                d.put("fp", j.optString("fp", ""));
                // 0 = 这条记录写在指纹换代之前（没有 fpv 字段），前端据此标"旧"
                d.put("fpv", j.optInt("fpv", 0));
                d.put("param_ver", j.optString("param_ver", Journal.PARAM_VER));
                d.put("env", j.optJSONObject("env") != null ? j.optJSONObject("env") : new org.json.JSONObject());
                d.put("market", j.optJSONObject("market") != null ? j.optJSONObject("market") : new org.json.JSONObject());
                d.put("cost", j.optJSONObject("cost") != null ? j.optJSONObject("cost") : new org.json.JSONObject());
                org.json.JSONArray rows = j.optJSONArray("rows");
                if (code != null && !code.isEmpty() && rows != null) {
                    org.json.JSONArray fl = new org.json.JSONArray();
                    for (int i = 0; i < rows.length(); i++) {
                        org.json.JSONObject r = rows.optJSONObject(i);
                        if (r != null && code.equals(r.optString("code", ""))) fl.put(r);
                    }
                    rows = fl;
                }
                d.put("rows", rows != null ? rows : new org.json.JSONArray());
                days.put(d);
            } catch (Throwable ignore) { }
        }

        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("from", from);
        o.put("to", to);
        o.put("n", days.length());
        o.put("days", days);
        return new String[]{"200 OK", o.toString()};
    }

    /* ---------------- /api/bcomps（板块成分，契约 4e） ---------------- */

    /**
     * 板块 → 成分股。T-19 剩的最后一段。
     *
     * 数据从哪来：assets/board.json 是"代码 → 行业名"的静态表（5194 只 / 397 个行业），
     * 反向就是"行业 → 代码"。189 个板块名与这张表逐个对得上，成分数与 view.json 的 c 一致
     * （食品饮料 43=43、零食 8=8），所以不需要新的数据源。
     *
     * 行情从哪来：view.json 只有池子里那几只，覆盖不了成分股。这里现取腾讯批量
     * （qt.gtimg.cn，60 只一组，和 Universe 同一口径），**点开才取**，缓存 60 秒。
     * 为什么不在 PC 端预取全市场：5194 只 = 87 批，纯浪费；用户一天点不了几个板块。
     *
     * 取不到价不算错：rows 里只有代码，got=0，页面显示"行情未取到"。
     * 别把没价格写成 0——那会让"停牌"和"跌停"看起来一样。
     */
    static Map<String, java.util.List<String>> BKIX = null;      // 板块名 → codes（升序）
    static final java.util.concurrent.ConcurrentHashMap<String, Object[]> BCCACHE =
            new java.util.concurrent.ConcurrentHashMap<String, Object[]>();
    static final long BCC_TTL = 60_000L;

    /**
     * 同一个板块的取数锁：双击、开着两个标签页、或者前端重连补一次，都会同一瞬间打进来。
     * 没这道锁，三个请求各自发现缓存是空的，就各自回源拉一遍——白等三份，还对腾讯多发两倍。
     * 拿到锁之后先复查缓存（双检），先到的那一个取完，后面的直接读它的结果。
     */
    static final java.util.concurrent.ConcurrentHashMap<String, Object> BCLOCK =
            new java.util.concurrent.ConcurrentHashMap<String, Object>();
    /** 缓存条数上限。397 个板块全点一遍约 10MB，没必要一直留着；超了丢最旧的一批。 */
    static final int BCC_MAX = 48;

    /**
     * 缓存多久算过期。
     *
     * 原来一律 60 秒。但收盘价是不动的——周六点开一个板块，等 900 毫秒只为了拿回
     * 一个和五分钟前一模一样的数，这 60 秒纯属自找。分两档：
     *   交易时段 60 秒（价格在变，宁可多回一次源）
     *   其它时间 30 分钟（价是死的，够长到不烦人，又短到能自愈）
     */
    static long bcTtl() {
        return Data.isTradingSession() ? BCC_TTL : 30 * 60_000L;
    }

    static void bcTrim() {
        if (BCCACHE.size() <= BCC_MAX) return;
        // 找最旧的那条丢，循环到回到上限以内（一次只清一批，够用且便宜）
        while (BCCACHE.size() > BCC_MAX) {
            String oldest = null;
            long ot = Long.MAX_VALUE;
            for (Map.Entry<String, Object[]> e : BCCACHE.entrySet()) {
                long t = (Long) e.getValue()[0];
                if (t < ot) { ot = t; oldest = e.getKey(); }
            }
            if (oldest == null) break;
            BCCACHE.remove(oldest);
        }
    }

    static synchronized Map<String, java.util.List<String>> bkIndex() throws Exception {
        if (BKIX != null) return BKIX;
        Map<String, java.util.List<String>> rev = new HashMap<String, java.util.List<String>>();
        File f = assets.resolve("board.json").toFile();
        if (f.isFile()) {
            String raw = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            org.json.JSONObject o = new org.json.JSONObject(raw);
            java.util.Iterator<?> it = o.keys();
            while (it.hasNext()) {
                String code = String.valueOf(it.next()).trim();
                String ind = o.optString(code, "").trim();
                if (code.length() != 6 || ind.isEmpty()) continue;
                java.util.List<String> a = rev.get(ind);
                if (a == null) { a = new java.util.ArrayList<String>(); rev.put(ind, a); }
                a.add(code);
            }
            for (java.util.List<String> a : rev.values()) java.util.Collections.sort(a);
            // 反向索引顺手一起建：查「这只票属于哪个板块」不必再扫 5194 条
            Map<String, String> revc = new HashMap<String, String>();
            for (Map.Entry<String, java.util.List<String>> e : rev.entrySet())
                for (String c : e.getValue()) revc.put(c, e.getKey());
            BKC = revc;
        }
        BKIX = rev;
        return BKIX;
    }

    /* ---------------- /api/export（契约 6m）：把"能看的"变成"能贴的" ---------------- */

    /**
     * 为什么单开这个接口：页面上的东西都看得见，但用户真正要干的事是"贴进 Excel 跟人对一遍"。
     * 之前只有局部出口（多选 Ctrl+C 复制 TSV、失败清单复制文本），整页级的没有。
     *
     * 列一律白名单：panel/view 的一行有上百个字段，全导出去在 Excel 里没法看，
     * 而且那些字段名是内部代号（vwdev/bflow/higr…），给谁都得再解释一遍。
     *
     * 四个口径：
     *   pick   当天选股结果（data/view.json 的 rows，判定口径）
     *   snap   当天行情快照（data/panel.json 的 rows，量价口径）
     *   bt     回测逐日（assets/track_bt.json 的 days，一天一行）
     *   ledger 逐笔台账（把 days[].rows 摊平，每笔带日期）
     *
     * BOM 必须写：没有 BOM 的 UTF-8 CSV 在中文 Windows 的 Excel 里双击是乱码，
     * 而"乱码"会让人直接怀疑数据本身是错的——这比少一列严重得多。
     */
    static final String[][] EXP_PICK = {
            {"code", "代码"}, {"name", "名称"}, {"con", "概念"}, {"price", "现价"},
            {"chgp", "涨幅%"}, {"score", "评分"}, {"reg", "结构"}, {"dir30", "30分方向"},
            {"dir60", "60分方向"},
            {"sup30", "30分支撑"}, {"resist", "阻力"}, {"atr", "ATR"}, {"turn", "换手%"},
            {"amt", "成交额"}, {"mcap", "市值"}, {"status", "状态"}, {"ncWhy", "未成原因"}};

    static final String[][] EXP_SNAP = {
            {"code", "代码"}, {"name", "名称"}, {"price", "现价"}, {"prev", "昨收"},
            {"chgp", "涨幅%"}, {"hi", "最高"}, {"low", "最低"}, {"vwap", "均价"},
            {"volr", "量比"}, {"turn", "换手%"}, {"amt", "成交额"}, {"amtp", "额比"},
            {"bflow", "资金流"}, {"main", "主力"}, {"mcap", "市值"}, {"pe", "PE"},
            {"pb", "PB"}, {"lb", "连板"}, {"con", "概念"}, {"ind", "行业"}};

    static final String[][] EXP_BT = {
            {"d", "日期"}, {"mkt", "市场态"}, {"pool", "池子"}, {"qual", "达标"},
            {"pick", "选股"}, {"do.n", "do笔数"}, {"do.t2", "do次日均"},
            {"do.w", "do胜率"}, {"b.n", "b笔数"}, {"b.t2", "b次日均"}, {"b.w", "b胜率"},
            {"q.n", "q笔数"}, {"q.t2", "q次日均"}, {"q.w", "q胜率"},
            {"dip.n", "dip笔数"}, {"dip.t2", "dip次日均"}, {"dip.w", "dip胜率"}};

    static final String[][] EXP_LEDGER = {
            {"d", "日期"}, {"c", "代码"}, {"n", "名称"}, {"t", "分组"},
            {"p", "买入价"}, {"t1", "次日%"}, {"t2", "二日%"}, {"s", "结算"}, {"y", "备注"}};

    /** 文件名上的日期：拿不到数据日期时退回今天（东八区），别用机器本地时区 */
    static String today8() {
        return java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd"));
    }

    /** CSV 一格的转义：逗号/引号/换行都得包起来，不然 Excel 会把一行拆成两行 */
    static String csvCell(Object v) {
        if (v == null || v == org.json.JSONObject.NULL) return "";
        String s = String.valueOf(v);
        if (s.isEmpty()) return "";
        boolean q = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ',' || c == '"' || c == '\n' || c == '\r') { q = true; break; }
        }
        if (!q) return s;
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    /** 取一列的值：支持 "do.t2" 这种一层嵌套，回测的汇总字段是嵌在子对象里的 */
    static String expVal(org.json.JSONObject r, String path) {
        int dot = path.indexOf('.');
        if (dot < 0) return csvCell(r.opt(path) == null ? "" : r.opt(path));
        org.json.JSONObject sub = r.optJSONObject(path.substring(0, dot));
        if (sub == null) return "";
        return csvCell(sub.opt(path.substring(dot + 1)) == null ? "" : sub.opt(path.substring(dot + 1)));
    }

    static org.json.JSONObject readJson(Path f) throws Exception {
        if (f == null || !Files.isRegularFile(f)) return null;
        return new org.json.JSONObject(new String(Files.readAllBytes(f), StandardCharsets.UTF_8));
    }

    /**
     * 返回 {status, body, filename}。body 已经是完整 CSV（含 BOM）。
     * 未知 what 回 400 并把可用值写在 err 里——猜错名字时能立刻知道该叫什么。
     */
    static String[] exportCsv(String qs) {
        String what = "pick";
        for (String kv : (qs == null ? "" : qs).split("&")) {
            int e = kv.indexOf('=');
            if (e > 0 && "what".equals(kv.substring(0, e))) what = kv.substring(e + 1).trim();
        }
        try {
            String[][] cols;
            org.json.JSONArray rows;
            String day = today8();
            if ("pick".equals(what) || "snap".equals(what)) {
                boolean pick = "pick".equals(what);
                org.json.JSONObject d = readJson(dataDir.resolve(pick ? "view.json" : "panel.json"));
                if (d == null)
                    return new String[]{"404 Not Found",
                            "{\"err\":\"还没有 " + (pick ? "data/view.json" : "data/panel.json") + "，先跑一轮\"}", ""};
                cols = pick ? EXP_PICK : EXP_SNAP;
                rows = d.optJSONArray("rows");
                String dd = d.optString("date", "");
                if (!dd.isEmpty()) day = dd.replace("-", "");
                if (rows == null) rows = new org.json.JSONArray();
            } else if ("bt".equals(what) || "ledger".equals(what)) {
                org.json.JSONObject d = btDoc();
                if (d == null)
                    return new String[]{"404 Not Found",
                            "{\"err\":\"没有 assets/track_bt.json，先跑 tools/gen_bt.py\"}", ""};
                if (!d.optString("to", "").isEmpty()) day = d.optString("to", "");
                cols = "bt".equals(what) ? EXP_BT : EXP_LEDGER;
                rows = new org.json.JSONArray();
                org.json.JSONArray days = d.optJSONArray("days");
                for (int i = 0; i < (days == null ? 0 : days.length()); i++) {
                    org.json.JSONObject x = days.optJSONObject(i);
                    if (x == null) continue;
                    if ("bt".equals(what)) { rows.put(x); continue; }
                    // 台账：把每天的 rows 摊平，日期从父节点带下来（每笔都必须知道自己哪天进的）
                    org.json.JSONArray rs = x.optJSONArray("rows");
                    for (int j = 0; j < (rs == null ? 0 : rs.length()); j++) {
                        org.json.JSONObject r = rs.optJSONObject(j);
                        if (r == null) continue;
                        org.json.JSONObject y = new org.json.JSONObject(r.toString());
                        y.put("d", x.optString("d", ""));
                        rows.put(y);
                    }
                }
            } else {
                return new String[]{"400 Bad Request",
                        "{\"err\":\"what 只认 pick / snap / bt / ledger\"}", ""};
            }

            StringBuilder b = new StringBuilder();
            b.append('\uFEFF');
            for (int i = 0; i < cols.length; i++) {
                if (i > 0) b.append(',');
                b.append(cols[i][1]);
            }
            b.append("\r\n");
            for (int i = 0; i < rows.length(); i++) {
                org.json.JSONObject r = rows.optJSONObject(i);
                if (r == null) continue;
                for (int j = 0; j < cols.length; j++) {
                    if (j > 0) b.append(',');
                    b.append(expVal(r, cols[j][0]));
                }
                b.append("\r\n");
            }
            return new String[]{"200 OK", b.toString(), "chanlun-" + what + "-" + day + ".csv"};
        } catch (Throwable t) {
            return new String[]{"500 Internal Server Error",
                    "{\"err\":\"" + String.valueOf(t).replace("\"", "'") + "\"}", ""};
        }
    }

    static String[] bcompsJson(String qs) {
        String b = null;
        for (String kv : (qs == null ? "" : qs).split("&")) {
            int e = kv.indexOf('=');
            if (e < 0) continue;
            if ("b".equals(kv.substring(0, e))) {
                try { b = java.net.URLDecoder.decode(kv.substring(e + 1), "UTF-8").trim(); }
                catch (Throwable t) { b = kv.substring(e + 1).trim(); }
            }
        }
        if (b == null || b.isEmpty())
            return new String[]{"400 Bad Request", "{\"schema\":1,\"err\":\"缺 b 参数（板块名）\"}"};
        try {
            Map<String, java.util.List<String>> ix = bkIndex();
            java.util.List<String> codes = ix.get(b);
            if (codes == null || codes.isEmpty())
                // 引号一律用全角「」：这里原先是半角 "，直接嵌进 JSON 字符串里，
                // 前端 JSON.parse 在第一个引号处就断了——404 变成"看不懂的错误"
                return new String[]{"404 Not Found", "{\"schema\":1,\"err\":\"没有这个板块：「"
                        + b.replace("\"", "'") + "」（board.json 里共 " + ix.size() + " 个）\"}"};


            // 命中直接返回；没命中先抢这个板块的锁，抢到后复查一次——
            // 排在前面的那个可能刚把缓存填上，后面这些不该再回源。
            Object lk = BCLOCK.get(b);
            if (lk == null) { BCLOCK.putIfAbsent(b, new Object()); lk = BCLOCK.get(b); }
            synchronized (lk) {
                Object[] hit = BCCACHE.get(b);
                if (hit != null && System.currentTimeMillis() - ((Long) hit[0]) < bcTtl()) {
                    org.json.JSONObject old = new org.json.JSONObject((String) hit[1]);
                    old.put("cached", true);
                    return new String[]{"200 OK", old.toString()};
                }
                String[] res = bcFetch(b, codes);
                if (res[0].startsWith("200")) {
                    BCCACHE.put(b, new Object[]{System.currentTimeMillis(), res[1]});
                    bcTrim();
                }
                return res;
            }
        } catch (Throwable t) {
            return new String[]{"500 Internal Server Error", "{\"schema\":1,\"err\":\""
                    + String.valueOf(t).replace("\"", "'") + "\"}"};
        }
    }

    /**
     * 真正取一次板块成分行情。调用方必须已经持有这个板块的锁——
     * 这里不做任何并发保护，它只负责"把一个板块的价钱取回来并拼成响应"。
     */
    static String[] bcFetch(String b, java.util.List<String> codes) {
            // T-74：个股净额全量只读一次（129KB），之后走内存
            StockFlow.load(octx());
            // 腾讯批量，60 只一组
            Map<String, String[]> q = new HashMap<String, String[]>();
            int netErr = 0;
            for (int s0 = 0; s0 < codes.size(); s0 += 60) {
                StringBuilder u = new StringBuilder("https://qt.gtimg.cn/q=");
                int e = Math.min(s0 + 60, codes.size());
                for (int i = s0; i < e; i++) {
                    if (i > s0) u.append(",");
                    u.append(Data.mkt(codes.get(i))).append(codes.get(i));
                }
                try {
                    String t = Data.http(u.toString(), null, "GBK", 3000, 5000);
                    for (String line : t.split(";")) {
                        line = line.trim();
                        if (!line.startsWith("v_")) continue;
                        int eq = line.indexOf('=');
                        if (eq < 0) continue;
                        String[] f = line.substring(eq + 1).replace("\"", "").split("~");
                        if (f.length > 49) q.put(line.substring(2, eq), f);
                    }
                } catch (Throwable te) {
                    netErr++;
                }
            }

            org.json.JSONArray rows = new org.json.JSONArray();
            String qtTime = null;      // 腾讯的行情时点 f[30]，如 20261204161448；收盘后就是最后一笔
            for (String c : codes) {
                String[] f = q.get(Data.mkt(c) + c);
                org.json.JSONObject r = new org.json.JSONObject();
                r.put("c", c);
                if (f == null) {
                    r.put("n", "");
                } else {
                    String nm = f[1] == null ? "" : f[1].trim();
                    r.put("n", nm);
                    if (qtTime == null && f[30] != null && f[30].trim().length() >= 14) qtTime = f[30].trim();
                    double px = Fmt.num(f[3]);
                    // 停牌时腾讯给 0，别当成"跌到 0"：价 0 就整行不给价
                    if (px > 0) {
                        r.put("p", round2(px));
                        r.put("chgp", round2(Fmt.num(f[32])));
                        r.put("turn", round2(Fmt.num(f[38])));
                        r.put("vr", round2(Fmt.num(f[49])));
                        r.put("amt", round2(Fmt.num(f[37]) / 1e4));   // 万元 → 亿
                        // T-74：这只票当日主力净额（亿）。停牌/取不到就不给，不补 0。
                        Double nf = StockFlow.of(c);
                        if (nf != null) r.put("mf", round2(nf.doubleValue()));
                    }
                }
                rows.put(r);
            }
            // 有涨幅的排前面、降序；没价的沉底但保留（停牌也是信息）
            java.util.List<org.json.JSONObject> list = new java.util.ArrayList<org.json.JSONObject>();
            for (int i = 0; i < rows.length(); i++) list.add(rows.optJSONObject(i));
            java.util.Collections.sort(list, new java.util.Comparator<org.json.JSONObject>() {
                public int compare(org.json.JSONObject a, org.json.JSONObject b2) {
                    boolean ha = a.has("chgp"), hb = b2.has("chgp");
                    if (ha != hb) return ha ? -1 : 1;
                    if (!ha) return a.optString("c").compareTo(b2.optString("c"));
                    return Double.compare(b2.optDouble("chgp"), a.optDouble("chgp"));
                }
            });
            org.json.JSONArray outRows = new org.json.JSONArray();
            for (org.json.JSONObject x : list) outRows.put(x);
            attachTags(outRows, "c", null);   // P2-D：板块成分表逐票跨榜归属角标，排序不改

            int got = 0;
            for (int i = 0; i < outRows.length(); i++)
                if (outRows.optJSONObject(i).has("p")) got++;

            org.json.JSONObject o = new org.json.JSONObject();
            o.put("schema", 1);
            o.put("b", b);
            o.put("n", codes.size());
            o.put("got", got);
            o.put("ts", System.currentTimeMillis() / 1000);
            // ts 是"什么时候取的"，qt 是"这笔价是什么时候的"。周末点开两者能差两天，
            // 页面必须显示 qt，否则用户会把周五收盘价当成现在的。
            if (qtTime != null) o.put("qt", qtTime);
            o.put("cached", false);
            if (netErr > 0) o.put("err", "有 " + netErr + " 批行情没取到，缺价的显示为—");
            // T-74：净额明细的日期与板块汇总（top3 票 / 流入家数）。日期来自文件，不跟本地时钟——
            // 隔天打开页面，这些净额仍然是那一天收盘的数，必须照实说，不能让人当今天。
            StockFlow.putMeta(o);
            org.json.JSONObject bf = StockFlow.board(b);
            if (bf != null) o.put("bf", bf);
            o.put("rows", outRows);
            return new String[]{"200 OK", o.toString()};
    }

    /**
     * 12.73：结构分析要的历史长度，同花顺 last.js 只给 140 根（约 7 个月），样本太少；
     * 改用新浪日线取 600 根（约 2.4 年）。**这份是不复权**的——除权日那根会有一次跳变，
     * 6% 摆动可能因此在除权日附近多切/少切一笔，样本里会混进一两个失真点，页面要写明。
     * 取不到就退回同花顺那份（140 根），并把 bars 如实报出去。
     */
    /** 新浪 OHLC（sinaDays 只抓 day/close/volume，结构分析要 high/low，所以单开一条） */
    static java.util.HashMap<String, Object[]> SINA_OHLC = new java.util.HashMap<String, Object[]>();

    static Object[] sinaOhlc(String code, int n) throws Exception {
        String key = code + ":" + n;
        Object[] cc = SINA_OHLC.get(key);
        if (cc != null && System.currentTimeMillis() - (Long) cc[0] < 300000L) return (Object[]) cc[1];
        String u = "https://money.finance.sina.com.cn/quotes_service/api/json_v2.php/CN_MarketData.getKLineData?symbol="
                 + sinaSym(code) + "&scale=240&ma=no&datalen=" + n;
        java.net.HttpURLConnection hc = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
        hc.setConnectTimeout(5000);
        hc.setReadTimeout(5000);
        hc.setRequestProperty("User-Agent", "Mozilla/5.0");
        java.io.InputStream is = hc.getInputStream();
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int rd;
        while ((rd = is.read(buf)) > 0) bo.write(buf, 0, rd);
        is.close();
        String txt = new String(bo.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        java.util.regex.Matcher mt = java.util.regex.Pattern.compile(
                "\"day\":\"(\\d{4})-(\\d{2})-(\\d{2})\"[^}]*?\"open\":\"([0-9.]+)\"[^}]*?\"high\":\"([0-9.]+)\""
                + "[^}]*?\"low\":\"([0-9.]+)\"[^}]*?\"close\":\"([0-9.]+)\"[^}]*?\"volume\":\"([0-9.]+)\"").matcher(txt);
        int m = 0, cap = 0;
        double[] h0 = new double[1024], l0 = new double[1024], c0 = new double[1024], v0 = new double[1024];
        String[] d0 = new String[1024];
        while (mt.find()) {
            if (m >= cap) {
                cap = Math.max(64, m * 2);
                h0 = java.util.Arrays.copyOf(h0, cap); l0 = java.util.Arrays.copyOf(l0, cap);
                c0 = java.util.Arrays.copyOf(c0, cap); v0 = java.util.Arrays.copyOf(v0, cap);
                d0 = java.util.Arrays.copyOf(d0, cap);
            }
            // 捕获组顺序：4=open 5=high 6=low 7=close 8=volume。第一版这里整体左移了一位，
            // 结果 h=开盘、l=最高、c=最低、v=收盘——px 报出当天最低价，VWAP 全是错的（已修）
            h0[m] = dbl(mt.group(5)); l0[m] = dbl(mt.group(6));
            c0[m] = dbl(mt.group(7)); v0[m] = dbl(mt.group(8));
            d0[m] = mt.group(1) + mt.group(2) + mt.group(3);
            m++;
        }
        if (m < 60) return null;
        Object[] out = new Object[]{java.util.Arrays.copyOf(h0, m), java.util.Arrays.copyOf(l0, m),
                java.util.Arrays.copyOf(c0, m), java.util.Arrays.copyOf(v0, m), java.util.Arrays.copyOf(d0, m)};
        SINA_OHLC.put(key, new Object[]{System.currentTimeMillis(), out});
        return out;
    }

    static Object[] dayBars(String code, int n) {
        try {
            Object[] a = sinaOhlc(code, n);
            if (a != null) {
                return new Object[]{a[0], a[1], a[2], a[3], a[4], "sina", false};
            }
        } catch (Throwable ignore) { }
        try {
            Object[] ck = Data.klineRaw(code);
            if (ck == null) return null;
            double[] v = (ck.length > 7) ? (double[]) ck[7] : new double[((double[]) ck[3]).length];
            return new Object[]{ck[1], ck[2], ck[3], v, ck[5], "10jqka", false};
        } catch (Throwable t) {
            return null;
        }
    }

    /* ---------------- /api/analog（12.73）：本票历史同类结构 ---------------- */

    /**
     * 问题只有一个：这只票现在这个位置（这个级别的中枢 + 现价在中枢的哪一档），
     * 它自己历史上出现过几次，之后 5/10/20 日怎么走。
     *
     * 口径必须写清楚，否则就成了"玄学相似"：
     *   ① "结构"= 用 6% 摆动（zigzag）切笔，连续四个笔点取价格重叠区 [zd, zg]，
     *      宽度 (zg-zd)/收盘 >= 1.5% 才算中枢；
     *   ② "同类"= 两件事同时相近：中枢宽度档（相对差 <= 25%）+ 现价在中枢的位置档
     *      （上沿上方 / 中枢内 / 下沿下方）；
     *   ③ 命中点取该中枢确认后那根 K 线的收盘，往后数 5/10/20 个交易日；
     *   ④ 两次命中之间至少隔 20 根，否则同一段行情会被切成好几个"样本"。
     *
     * 不给"胜率"以外的暗示：样本常在 8~30 次，只当分布看。样本 < 5 次直接不给统计。
     */
    static String[] analogJson(String code, String qs) {
        if (!code.matches("\\d{6}")) return new String[]{"400 Bad Request", "{\"err\":\"code 需要 6 位数字\"}"};
        Object[] ck = dayBars(code, 1023);
        if (ck == null) return new String[]{"404 Not Found", "{\"err\":\"没有这只票的K线\"}"};
        double[] h = (double[]) ck[0], l = (double[]) ck[1], c = (double[]) ck[2];
        String[] ds = (String[]) ck[4];
        int bars = c.length;
        final double PCT = 0.06, WMIN = 0.015, GAPBARS = 20;
        // 用**收盘价**切笔：传 high/low 的话，低价高波动票日内振幅一超 6% 就记一笔，
        // 002131 在 600 根里能切出 417 个点（几乎每根一笔），样本全是噪声。收盘序列 600 根约 70 笔，干净可比。
        java.util.List<double[]> pts = Tech.zigzag(c, c, PCT);
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1); o.put("v", V); o.put("c", code);
        o.put("bars", bars); o.put("pct", PCT * 100); o.put("wmin", WMIN * 100);
        o.put("src", ck[5]); o.put("qfq", ck[6]);
        String nm = "";
        try { nm = nameOf(code); } catch (Throwable ignore) { }
        o.put("nm", nm);

        // 当前结构：尾部四个笔点
        if (pts == null || pts.size() < 5) {
            o.put("err", "笔点太少（<5），这只票的历史不够切结构");
            return new String[]{"200 OK", o.toString()};
        }
        int N = pts.size();
        // 最近中枢：从尾部往前滑四点窗口，取最近一个"重叠区够宽"的组合。
        // 只看最后一组的话，尾四笔常常完全错开（量价背离段），会算出 zg<zd 的空中枢。
        double zd = 0, zg = 0;
        int kEnd = -1;
        for (int j = N - 1; j >= 3; j--) {
            double[] q0 = pts.get(j - 3), q1 = pts.get(j - 2), q2 = pts.get(j - 1), q3 = pts.get(j);
            double a = Math.max(Math.min(q0[2], q1[2]), Math.max(Math.min(q1[2], q2[2]), Math.min(q2[2], q3[2])));
            double b = Math.min(Math.max(q0[2], q1[2]), Math.min(Math.max(q1[2], q2[2]), Math.max(q2[2], q3[2])));
            if (b > a * (1 + WMIN)) { zd = a; zg = b; kEnd = j; break; }
        }
        if (kEnd < 0) {
            o.put("err", "最近八笔点凑不出中枢（走势太散），这只票不给同类结构统计");
            return new String[]{"200 OK", o.toString()};
        }
        double px = c[bars - 1];
        double wNow = (zg > zd) ? (zg - zd) / px : 0;
        String posNow = posOf(px, zg, zd);
        org.json.JSONObject now = new org.json.JSONObject();
        now.put("zg", r2(zg)); now.put("zd", r2(zd)); now.put("w", r2(wNow * 100));
        now.put("pos", posNow); now.put("px", r2(px));
        now.put("px_vs_zg", r2((px / zg - 1) * 100));
        o.put("now", now);

        // 历史窗口
        org.json.JSONArray list = new org.json.JSONArray();
        int hit = 0, lastEnd = -999;
        double s5 = 0, s10 = 0, s20 = 0, w5 = 0, w10 = 0, w20 = 0;
        double mn5 = 1e9, mx5 = -1e9, mn10 = 1e9, mx10 = -1e9, mn20 = 1e9, mx20 = -1e9;
        java.util.List<Double> a5 = new java.util.ArrayList<Double>(), a10 = new java.util.ArrayList<Double>(), a20 = new java.util.ArrayList<Double>();
        for (int i = 0; i + 3 < pts.size() - 1; i++) {
            double[] p0 = pts.get(i), p1 = pts.get(i + 1), p2 = pts.get(i + 2), p3 = pts.get(i + 3);
            int e = (int) p3[0];
            if (e < 30 || e >= bars - 1) continue;
            double zdd = Math.max(Math.min(p0[2], p1[2]), Math.max(Math.min(p1[2], p2[2]), Math.min(p2[2], p3[2])));
            double zgg = Math.min(Math.max(p0[2], p1[2]), Math.min(Math.max(p1[2], p2[2]), Math.max(p2[2], p3[2])));
            if (zgg <= zdd) continue;
            double base = c[e];
            if (base <= 0) continue;
            double w = (zgg - zdd) / base;
            if (w < WMIN) continue;
            // 只要求"位置档相同"，不卡中枢宽度。卡宽度（曾用 ±25%）是对的直觉，
            // 但 4 年日线里四点窗口只有 30~60 个，再卡宽度样本就掉到 1~3 个，统计失去意义。
            if (posOf(base, zgg, zdd) != posNow) continue;
            if (e - lastEnd < GAPBARS) continue;
            lastEnd = e;
            hit++;
            double r5 = (e + 5 < bars) ? (c[e + 5] / base - 1) * 100 : Double.NaN;
            double r10 = (e + 10 < bars) ? (c[e + 10] / base - 1) * 100 : Double.NaN;
            double r20 = (e + 20 < bars) ? (c[e + 20] / base - 1) * 100 : Double.NaN;
            if (!Double.isNaN(r5)) { a5.add(r5); s5 += r5; w5 += (r5 > 0) ? 1 : 0; mn5 = Math.min(mn5, r5); mx5 = Math.max(mx5, r5); }
            if (!Double.isNaN(r10)) { a10.add(r10); s10 += r10; w10 += (r10 > 0) ? 1 : 0; mn10 = Math.min(mn10, r10); mx10 = Math.max(mx10, r10); }
            if (!Double.isNaN(r20)) { a20.add(r20); s20 += r20; w20 += (r20 > 0) ? 1 : 0; mn20 = Math.min(mn20, r20); mx20 = Math.max(mx20, r20); }
            if (list.length() < 6) {
                org.json.JSONObject x = new org.json.JSONObject();
                x.put("d", ds[e]);
                x.put("px", r2(base));
                x.put("w", r2(w * 100));
                x.put("r5", Double.isNaN(r5) ? null : r2(r5));
                x.put("r10", Double.isNaN(r10) ? null : r2(r10));
                x.put("r20", Double.isNaN(r20) ? null : r2(r20));
                list.put(x);
            }
        }
        o.put("n", hit);
        o.put("list", list);
        o.put("h5", stat(a5, s5, w5, mn5, mx5));
        o.put("h10", stat(a10, s10, w10, mn10, mx10));
        o.put("h20", stat(a20, s20, w20, mn20, mx20));
        if (hit < 4) o.put("thin", true);
        o.put("note", "样本＝历史上「尾四笔重叠出的中枢、与当前位置档相同（上沿上方／中枢内／下沿下方）」的时点，"
                + "收盘价 6% 摆动切笔，两次命中至少隔 20 根，不卡中枢宽度。"
                + "4 年日线里大盘票常在 3~8 次、高波动小票 10~20 次，是分布不是概率，别当胜率用。");
        return new String[]{"200 OK", o.toString()};
    }

    /** 代码 → 名称：先查当前池子行，查不到给空串（页面显示代码即可，不编名字） */
    static String nameOf(String code) {
        org.json.JSONObject v = viewOrJournal();
        org.json.JSONArray rows = (v == null) ? null : v.optJSONArray("rows");
        for (int i = 0; rows != null && i < rows.length(); i++) {
            org.json.JSONObject r = rows.optJSONObject(i);
            if (r != null && code.equals(r.optString("code"))) return r.optString("name", "");
        }
        return "";
    }

    /** 现价在中枢哪一档：上沿上方 / 中枢内 / 下沿下方 */
    static String posOf(double px, double zg, double zd) {
        if (zg <= zd) return "无中枢";
        if (px > zg) return "上沿上方";
        if (px < zd) return "下沿下方";
        return "中枢内";
    }

    static org.json.JSONObject stat(java.util.List<Double> a, double sum, double win, double mn, double mx) {
        org.json.JSONObject s = new org.json.JSONObject();
        int n = a.size();
        s.put("n", n);
        if (n == 0) return s;
        s.put("mean", r2(sum / n));
        s.put("win", r2(win * 100.0 / n));
        s.put("min", r2(mn));
        s.put("max", r2(mx));
        java.util.Collections.sort(a);
        double med = (n % 2 == 1) ? a.get(n / 2) : (a.get(n / 2 - 1) + a.get(n / 2)) / 2.0;
        s.put("med", r2(med));
        return s;
    }

    /* ---------------- /api/cost（12.73）：成本带（不是筹码分布） ---------------- */

    /**
     * 把"上面套牢多少"这个说不清的问题，换成"现价相对近期成本贵不贵"这个说得清的问题。
     *
     * 三个数都是可复核的算术：
     *   ① 20 日 / 60 日 VWAP —— 典型价 (H+L+C)/3 按成交量加权，等同"这批成交的平均成本"；
     *   ② 60 日价格 30 / 70 分位 —— 成交最集中的那一段区间的上下界；
     *   ③ 现价在这条 30-70 带里的位置（%）。
     *
     * **它不是筹码分布**：不含历史套牢盘、不含换手衰减、不知道谁在谁的成本之上。
     * 页面上必须这么写。
     */
    static String[] costJson(String code) {
        if (!code.matches("\\d{6}")) return new String[]{"400 Bad Request", "{\"err\":\"code 需要 6 位数字\"}"};
        Object[] ck = dayBars(code, 1023);
        if (ck == null) return new String[]{"404 Not Found", "{\"err\":\"没有这只票的K线\"}"};
        double[] h = (double[]) ck[0], l = (double[]) ck[1], c = (double[]) ck[2];
        double[] v = (double[]) ck[3];
        String[] ds = (String[]) ck[4];
        int bars = c.length;
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1); o.put("v", V); o.put("c", code); o.put("bars", bars);
        o.put("src", ck[5]);
        double px = c[bars - 1];
        o.put("px", r2(px));
        o.put("vw20", vwap(h, l, c, v, 20));
        o.put("vw60", vwap(h, l, c, v, 60));
        double[] p30 = new double[]{0}, p70 = new double[]{0};
        double lo60 = 0, hi60 = 0;
        int from = Math.max(0, bars - 60);
        java.util.List<Double> cs = new java.util.ArrayList<Double>();
        for (int i = from; i < bars; i++) cs.add(c[i]);
        java.util.Collections.sort(cs);
        int n = cs.size();
        if (n >= 20) {
            lo60 = cs.get((int) Math.floor(n * 0.30));
            hi60 = cs.get((int) Math.floor(n * 0.70));
        }
        o.put("p30", r2(lo60)); o.put("p70", r2(hi60));
        o.put("band", r2((hi60 - lo60) / (px <= 0 ? 1 : px) * 100));
        o.put("pos", (hi60 > lo60) ? r2((px - lo60) / (hi60 - lo60) * 100) : -1);
        o.put("d0", ds[from]); o.put("d1", ds[bars - 1]);
        double v20 = round2num(vwapVal(h, l, c, v, 20));
        o.put("vs20", (v20 > 0) ? r2((px / v20 - 1) * 100) : null);
        return new String[]{"200 OK", o.toString()};
    }

    static Double vwap(double[] h, double[] l, double[] c, double[] v, int n) {
        double x = vwapVal(h, l, c, v, n);
        return x <= 0 ? null : r2(x);
    }

    static double vwapVal(double[] h, double[] l, double[] c, double[] v, int n) {
        int bars = c.length, from = Math.max(0, bars - n);
        double sv = 0, sx = 0;
        for (int i = from; i < bars; i++) {
            double tp = (h[i] + l[i] + c[i]) / 3.0;
            double vv = (v[i] > 0) ? v[i] : 0;
            sv += vv; sx += tp * vv;
        }
        return sv <= 0 ? 0 : sx / sv;
    }

    static double round2num(double x) { return Math.round(x * 100.0) / 100.0; }

    /* ---------------- /api/quote（T-64）：盯盘台的"只刷价" ---------------- */

    /**
     * 为什么单开这一条。
     *
     * 一轮结构重算（取 K 线 → 分型/笔/中枢 → 买卖点判定）要好十几秒，8 只票一轮
     * 实测 7~9 秒；再排上 run.ps1 的 60 秒间隔，页面上那个价最坏能滞后一分多钟。
     * 但"价格"本身是全网最便宜的东西：一次批量 HTTP，8 只票 200ms 内回来。
     * 两件事本来就不该绑在一个节拍上，所以拆开：价格 5 秒一跳，结构仍 60 秒一轮。
     *
     * 三条边界，缺一条就会骗人：
     *   ① 只给价格四件套（现价/涨幅/成交额/量比），判定类字段一个都不返回——
     *      判定是结构的产物，结构没重算，页面上那个"买点/中枢"就还是上一轮的。
     *      返回了就等于让页面拿新价套旧判定。
     *   ② 缓存 3 秒：两个标签页、Ctrl+R 连点、SSE 重连补一次，都不会把腾讯打成筛子。
     *   ③ 停牌不给价：腾讯停牌时 f[3]=0，别当成"跌到 0"，那和跌停长得一样。
     */
    static final java.util.concurrent.ConcurrentHashMap<String, Object[]> QCACHE =
            new java.util.concurrent.ConcurrentHashMap<String, Object[]>();
    static final long Q_TTL = 2000L;
    /** 一次最多问 60 只：腾讯单请求的实际上限，池子上限 20，留足余量给板块页复用。 */
    static final int Q_MAX = 60;

    /** 取一批原始 f[]。key 是"市场前缀+代码"，和腾讯回包的 v_sh600519 对齐。 */
    static Map<String, String[]> qtRaw(java.util.List<String> codes) {
        Map<String, String[]> q = new HashMap<String, String[]>();
        for (int s0 = 0; s0 < codes.size(); s0 += 60) {
            StringBuilder u = new StringBuilder("https://qt.gtimg.cn/q=");
            int e = Math.min(s0 + 60, codes.size());
            for (int i = s0; i < e; i++) {
                if (i > s0) u.append(",");
                u.append(Data.mkt(codes.get(i))).append(codes.get(i));
            }
            try {
                String t = Data.http(u.toString(), null, "GBK", 3000, 5000);
                for (String line : t.split(";")) {
                    line = line.trim();
                    if (!line.startsWith("v_")) continue;
                    int eq = line.indexOf('=');
                    if (eq < 0) continue;
                    String[] f = line.substring(eq + 1).replace("\"", "").split("~");
                    if (f.length > 49) q.put(line.substring(2, eq), f);
                }
            } catch (Throwable ignore) {
                // 这一批没取到就是没取到：调用方按"缺价"处理，不编数
            }
        }
        return q;
    }

    /**
     * 全市场批量并发拉取：8 路线程池并行分批，Future 8s 超时；返回 key=市场前缀+代码，口径同 qtRaw。
     * 串行一轮全市场约 30s，并发约 4s；供板块实时聚合用，在册小批量仍走 qtRaw 串行即可。
     */
    static Map<String, String[]> qtRawParallel(java.util.List<String> codes) {
        final Map<String, String[]> q = java.util.Collections.synchronizedMap(new HashMap<String, String[]>());
        if (codes == null || codes.isEmpty()) return q;
        final int n = codes.size();
        java.util.concurrent.ExecutorService ex = java.util.concurrent.Executors.newFixedThreadPool(8);
        java.util.List<java.util.concurrent.Future<?>> fs = new java.util.ArrayList<java.util.concurrent.Future<?>>();
        for (int s0 = 0; s0 < n; s0 += 60) {
            final int from = s0, to = Math.min(s0 + 60, n);
            fs.add(ex.submit(new Runnable() { public void run() {
                StringBuilder u = new StringBuilder("https://qt.gtimg.cn/q=");
                for (int i = from; i < to; i++) {
                    if (i > from) u.append(",");
                    u.append(Data.mkt(codes.get(i))).append(codes.get(i));
                }
                try {
                    String t = Data.http(u.toString(), null, "GBK", 3000, 5000);
                    for (String line : t.split(";")) {
                        line = line.trim();
                        if (!line.startsWith("v_")) continue;
                        int eq = line.indexOf('=');
                        if (eq < 0) continue;
                        String[] f = line.substring(eq + 1).replace("\"", "").split("~");
                        if (f.length > 49) q.put(line.substring(2, eq), f);
                    }
                } catch (Throwable ignore) { }
            }}));
        }
        for (java.util.concurrent.Future<?> f : fs) {
            try { f.get(8, TimeUnit.SECONDS); } catch (Throwable ignore) { }
        }
        ex.shutdownNow();
        return q;
    }

    static String[] quoteJson(String qs) {
        String cs = qp(qs, "codes");
        java.util.List<String> codes = new java.util.ArrayList<String>();
        if (cs != null) {
            for (String x : cs.split(",")) {
                x = x.trim();
                if (x.length() == 6) codes.add(x);
                if (codes.size() >= Q_MAX) break;
            }
        }
        if (codes.isEmpty()) return new String[]{"400 Bad Request",
                "{\"ok\":false,\"err\":\"codes 为空，用 ?codes=600519,000001\"}"};

        java.util.List<String> sorted = new java.util.ArrayList<String>(codes);
        java.util.Collections.sort(sorted);
        StringBuilder keyb = new StringBuilder();
        for (String c : sorted) keyb.append(c).append(',');
        String key = keyb.toString();

        long now = System.currentTimeMillis();
        Object[] hit = QCACHE.get(key);
        if (hit != null && now - (Long) hit[0] < Q_TTL) {
            String body = (String) hit[1];
            // 命中缓存只改 cached/ts 两个标记，不重算 rows——省一次序列化
            return new String[]{"200 OK", body.replaceFirst("\\\"cached\\\":false",
                    "\"cached\":true")};
        }

        Map<String, String[]> q = qtRaw(codes);
        org.json.JSONArray rows = new org.json.JSONArray();
        String qt = null;
        for (String c : codes) {
            String[] f = q.get(Data.mkt(c) + c);
            if (f == null) continue;
            double px = Fmt.num(f[3]);
            if (px <= 0) continue;                      // 停牌不给价
            org.json.JSONObject r = new org.json.JSONObject();
            r.put("c", c);
            r.put("p", round2(px));
            r.put("chgp", round2(Fmt.num(f[32])));
            r.put("amt", round2(Fmt.num(f[37]) / 1e4)); // 万元 → 亿
            r.put("vr", round2(Fmt.num(f[49])));
            r.put("turn", round2(Fmt.num(f[38])));
            // T-78：日线源（同花顺 last.js）收盘后不立刻补当天，傍晚点开详情页，
            // K 线末根还是上一交易日，而"右上那个价"是末根收盘——两处一起错。
            // 这里把快照的今开/最高/最低/量一并给出，页面才好用快照补一根当天的 bar。
            r.put("o", round2(Fmt.num(f[5])));
            r.put("h", round2(Fmt.num(f[33])));
            r.put("lo", round2(Fmt.num(f[34])));
            r.put("v", round2(Fmt.num(f[36])));
            // 这笔快照属于哪个交易日（f30 的 yyyyMMdd）。没有它页面不知道"今天"是哪天，
            // 就只能拿本机日期猜，节假日一猜就错。
            if (f[30] != null && f[30].trim().length() >= 8)
                r.put("qd", f[30].trim().replace("-", "").substring(0, 8));
            if (qt == null && f[30] != null && f[30].trim().length() >= 14) qt = f[30].trim();
            rows.put(r);
        }

        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("n", codes.size());
        o.put("got", rows.length());
        o.put("ts", now / 1000);
        // ts 是"什么时候取的"，qt 是"这笔价属于哪一刻"。两者都要给，页面才说得清
        if (qt != null) o.put("qt", qt);
        o.put("live", Data.isTradingSession());
        o.put("cached", false);
        o.put("rows", rows);
        String body = o.toString();
        QCACHE.put(key, new Object[]{now, body});
        // 池子换过一轮就会留下旧 key：只清过期的，别让这个 map 无限长
        if (QCACHE.size() > 24) {
            for (Map.Entry<String, Object[]> en : QCACHE.entrySet())
                if (now - (Long) en.getValue()[0] > 60_000L) QCACHE.remove(en.getKey());
        }
        return new String[]{"200 OK", body};
    }

    /* ---------------- /api/flowrank（T-79）：全市场主力净额榜 ---------------- */

    /**
     * 为什么单开一段。
     *
     * 资金页的"资金榜"来自龙虎榜，一天只有 70 多只**异动**票。用户最初的问题是
     * "资金到底在哪些票里面"——答案在 5000 多只的全市场逐股净额里，而那份数据
     * T-76 起就已经每天收盘后落盘（data/flow/YYYYMMDD.json，5194/5194）。
     * 数据在手上，不摆出来等于白扫。
     *
     * 口径必须说清：这里是新浪 flzjtj 的"主力净额"（超大单+大单），与龙虎榜席位
     * 买卖差（net）**不是同一个东西**，两者不能相加、不能互相校验。所以单开一个
     * 分段，不往资金榜里混列。
     *
     * 不做净额÷成交额：那个比值分母是全市场成交、分子是主力净额，虽然同一个体量级，
     * 但除出来的"强度"会让小盘票天然占优（成交小、一笔大单就翻倍），它更像换手率
     * 的变体而不是资金强度。榜单只给绝对值，配合涨幅看就够了。
     */
    static String FR_CACHE = null, FR_KEY = null;
    static final int FR_N = 30;

    static String[] flowRankJson(String qs) throws Exception {
        int win = 1;
        String ws = qp(qs, "win").trim();
        if (!ws.isEmpty()) { try { win = Integer.parseInt(ws); } catch (Throwable ignore) { } }
        if (win != 1 && win != 5 && win != 10) win = 1;

        org.json.JSONObject doc = null;
        String day = "", src = "";
        java.util.List<Object[]> list = new java.util.ArrayList<Object[]>();
        double sum = 0; int inN = 0, outN = 0;
        String fromDay = "", toDay = "";
        String cacheKey = "";

        if (win == 1) {
            // 单日榜：FlowScan 收盘落盘的逐股净额快照（现有口径）
            java.nio.file.Path f = FlowScan.latest();
            if (f == null)
                return new String[]{"200 OK", "{\"ok\":false,\"err\":\"当日全市场资金还没落盘\"}"};
            cacheKey = "w1|" + f.toString() + "|" + java.nio.file.Files.getLastModifiedTime(f).toMillis();
            if (FR_CACHE != null && cacheKey.equals(FR_KEY)) return new String[]{"200 OK", FR_CACHE};

            doc = new org.json.JSONObject(new String(
                    java.nio.file.Files.readAllBytes(f), StandardCharsets.UTF_8));
            org.json.JSONObject st = doc.optJSONObject("s");
            if (st == null)
                return new String[]{"200 OK", "{\"ok\":false,\"err\":\"资金文件里没有逐股数据\"}"};
            day = doc.optString("d", "");
            src = doc.optString("src", "");
            java.util.Iterator<String> it = st.keys();
            while (it.hasNext()) {
                String c = it.next();
                if (!c.matches("\\d{6}")) continue;
                Object ov = st.opt(c);
                if (ov == null || ov == org.json.JSONObject.NULL) continue;
                double v;
                try { v = ((Number) ov).doubleValue(); } catch (Throwable e) { continue; }
                sum += v;
                if (v > 0) inN++; else if (v < 0) outN++;
                list.add(new Object[]{c, Double.valueOf(v)});
            }
        } else {
            // 近 5/10 日榜：FlowArch 逐票本机归档序列，尾部 win 日主力净额累计。
            // 样本不足 win 天（含 main 缺数）的票剔除，不入榜、不补 0；归档是本机口径，非外部接口。
            java.io.File dir = dataDir.resolve("flow").toFile();
            java.io.File[] fs = dir.isDirectory() ? dir.listFiles() : null;
            if (fs != null) {
                for (java.io.File fx : fs) {
                    String fn = fx.getName();
                    if (!fn.matches("\\d{6}\\.json")) continue;
                    String code = fn.substring(0, 6);
                    org.json.JSONObject fa = com.doubao.chanlun.FlowArch.read(dataDir.toFile(), code, win);
                    org.json.JSONArray days = fa.optJSONArray("days");
                    java.util.List<Double> main = new java.util.ArrayList<Double>();
                    String lastD = "";
                    for (int j = 0; days != null && j < days.length(); j++) {
                        org.json.JSONObject x = days.optJSONObject(j);
                        if (x == null || x.isNull("main")) continue;
                        main.add(Double.valueOf(x.optDouble("main")));
                        lastD = x.optString("d", "");
                    }
                    if (main.size() < win) continue;
                    double net = 0;
                    for (int j = main.size() - win; j < main.size(); j++) net += main.get(j).doubleValue();
                    if (net > 0) inN++; else if (net < 0) outN++;
                    sum += net;
                    list.add(new Object[]{code, Double.valueOf(net)});
                    String fd = fa.optString("from", "");
                    if (!fd.isEmpty() && fromDay.isEmpty()) fromDay = fd;
                    toDay = lastD;
                }
            }
        }

        java.util.Collections.sort(list, new java.util.Comparator<Object[]>() {
            public int compare(Object[] a, Object[] b) {
                return Double.compare(((Double) b[1]).doubleValue(), ((Double) a[1]).doubleValue());
            }
        });

        int n = Math.min(FR_N, list.size());
        java.util.List<String> codes = new java.util.ArrayList<String>();
        for (int i = 0; i < n && i < list.size(); i++) codes.add((String) list.get(i)[0]);
        for (int i = Math.max(0, list.size() - n); i < list.size(); i++) codes.add((String) list.get(i)[0]);

        // 名称来自包内 names.json（全市场一张表），涨幅/成交额来自实时快照：
        // 全市场资金文件只有净额，没有价，价必须另取，取不到就空着，不编。
        org.json.JSONObject nm = null;
        try {
            org.json.JSONObject nd = assetDoc("names.json");
            if (nd != null) nm = nd.optJSONObject("n");
        } catch (Throwable ignore) { }
        Map<String, String[]> qt = qtRaw(codes);

        org.json.JSONArray top = new org.json.JSONArray(), bot = new org.json.JSONArray();
        // bot 要"最流出在前"：list 是降序，所以从尾部往前遍历
        int[] idx = new int[n * 2];
        int ix = 0;
        for (int i = 0; i < n; i++) idx[ix++] = i;
        for (int i = 0; i < n; i++) idx[ix++] = list.size() - 1 - i;
        for (int z = 0; z < idx.length; z++) {
            int i = idx[z];
            boolean isTop = z < n;
            String c = (String) list.get(i)[0];
            double v = ((Double) list.get(i)[1]).doubleValue();
            org.json.JSONObject r = new org.json.JSONObject();
            r.put("c", c);
            String name = nm == null ? null : nm.optString(c, null);
            if (name != null && !name.isEmpty()) r.put("nm", name.replace(" ", ""));
            r.put("ind", indOf(c));
            r.put("net", round2(v));
            String[] ff = qt.get(Data.mkt(c) + c);
            if (ff != null && ff.length > 40) {
                double px = Fmt.num(ff[3]);
                if (px > 0) {
                    r.put("px", round2(px));
                    r.put("chg", round2(Fmt.num(ff[32])));
                    r.put("amt", round2(Fmt.num(ff[37]) / 1e4));
                    r.put("turn", round2(Fmt.num(ff[38])));
                }
                // T-111：量比 / 总市值 / 振幅 / 净额占市值比。
                // 排行榜最会骗人的地方是"小票大单"：净额一样、盘子差五倍，含金量完全不同。
                // 所以价必须跟这三个一起出来，光看涨跌和净额看不出量级。
                // 为什么用 net/mcap 而不是 net/amt：后者分母是全市场成交，小盘天然占优
                // （T-79 已经否过那个口径）；占盘子比例跨市值可比，是"买了它多大一块"。
                if (ff.length > 49) {
                    double vr = Fmt.num(ff[49]);
                    if (vr > 0) r.put("vr", round2(vr));
                }
                if (ff.length > 45) {
                    double mc = Fmt.num(ff[45]);
                    if (mc > 0) {
                        r.put("mcap", round2(mc));
                        r.put("np", round2(v / mc * 100));
                    }
                }
                double hi = Fmt.num(ff[33]), lo = Fmt.num(ff[34]), pv = Fmt.num(ff[4]);
                if (hi > 0 && lo > 0 && pv > 0) r.put("amp", round2((hi - lo) / pv * 100));
            }
            if (isTop) top.put(r); else bot.put(r);
        }

        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("seg", "all");
        o.put("win", win);
        o.put("d", day);
        o.put("src", src);
        o.put("live", Data.isTradingSession());
        // P2-D：单日净额是 FlowScan 盘后落盘快照；盘中最新文件是上一交易日的，标 stale 让前端写清「上一交易日快照」，
        // 不拿盘后台账冒充盘中实时净额。归档累计段（win>1）日期由 from/to 表达，不置 stale。
        o.put("stale", win == 1 && !day.isEmpty() && !day.equals(today8()));
        o.put("from", fromDay);
        o.put("to", toDay);
        o.put("total", list.size());
        o.put("sum", round2(sum));
        o.put("in_n", inN);
        o.put("out_n", outN);
        attachTags(top, "c", null);   // P2-A：全市场主力净额榜跨榜归属角标
        attachTags(bot, "c", null);
        attachMoneyDir(top);          // P2-C：近 3/5 日主力方向 d3/d5（仅方向，不补净额）
        attachMoneyDir(bot);
        o.put("top", top);
        o.put("bot", bot);
        String body = o.toString();
        // 只有单日榜随 FlowScan 文件落盘变化可缓存；归档累计每轮都可能追加，win>1 不缓存避免陈旧。
        if (win == 1) { FR_CACHE = body; FR_KEY = cacheKey; }
        else { FR_CACHE = null; FR_KEY = ""; }
        return new String[]{"200 OK", body};
    }

    /* ---------------- /api/bt + /api/ledger（复盘：回测与台账，契约 6b） ---------------- */

    /**
     * 回测数据来自 assets/track_bt.json——手机端产线一路跑出来的 561 天逐日结果，
     * 经 tools/gen_bt.py 压过（观察区每天几百行、对结论没增量，已丢掉，所以这里只有 do 的细账）。
     *
     * 为什么不从 journal 现算：journal 是 PC 端自己的记录，只有几天；
     * 回测要看两年多的完整历史，那是产线一直攒下来的东西。两边口径不同，不能混，所以拆成两个接口：
     *   /api/bt      逐日汇总（每天一行，年/月聚合让前端做，接口不做二次口径）
     *   /api/ledger  逐笔明细（do 的每一笔，带结算状态）
     *
     * track_bt.json 是产线产物、不会天天变，按 mtime 缓存在内存里，别每次请求都读盘。
     */
    static String BT_CACHE = null;
    static long BT_MTIME = -1;

    static org.json.JSONObject btDoc() throws Exception {
        File f = assets.resolve("track_bt.json").toFile();
        if (!f.isFile()) return null;
        long m = f.lastModified();
        if (BT_CACHE == null || m != BT_MTIME) {
            String raw = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            BT_CACHE = raw;
            BT_MTIME = m;
        }
        return new org.json.JSONObject(BT_CACHE);
    }

    static String[] btJson(String qs) {
        try {
            org.json.JSONObject d = btDoc();
            if (d == null)
                return new String[]{"404 Not Found", "{\"err\":\"没有 assets/track_bt.json，先跑 tools/gen_bt.py\"}"};
            org.json.JSONArray src = d.optJSONArray("days");
            org.json.JSONArray days = new org.json.JSONArray();
            if (src != null) {
                for (int i = 0; i < src.length(); i++) {
                    org.json.JSONObject x = src.optJSONObject(i);
                    if (x == null) continue;
                    org.json.JSONObject y = new org.json.JSONObject();
                    y.put("d", x.optString("d", ""));
                    y.put("mkt", x.optString("mkt", ""));
                    y.put("pick", x.optInt("pick", 0));
                    y.put("pool", x.optInt("pool", 0));
                    y.put("qual", x.optInt("qual", 0));

                    // 分组口径必须分清，这里踩过一次坑：
                    //   b2/q2/dp.t2 是产线每天给的**日级均数**（当天该组所有票平均），不是逐笔；
                    //   all.do_t2 才是 do 组的**笔级平均**，而 do 没有日级字段，只能从 rows 现算。
                    // 曾经把 b2 当 do 用，结果 do 组算出 +0.00（其实是基准 −0.15 的日内平均），全错。
                    org.json.JSONArray rs = x.optJSONArray("rows");
                    int dn = 0, dn2 = 0, dw = 0;
                    double dt2 = 0;
                    int bn = 0, bn2 = 0, bw = 0;
                    double bt2 = 0;
                    if (rs != null) {
                        for (int k = 0; k < rs.length(); k++) {
                            org.json.JSONObject r = rs.optJSONObject(k);
                            if (r == null) continue;
                            String tg = r.optString("t", "");
                            if ("do".equals(tg)) {
                                dn++;
                                if (r.has("t2") && !r.isNull("t2")) {
                                    double v = r.optDouble("t2");
                                    dn2++; dt2 += v;
                                    if (v > 0) dw++;
                                }
                            } else if ("backup".equals(tg)) {
                                bn++;
                                if (r.has("t2") && !r.isNull("t2")) {
                                    double v = r.optDouble("t2");
                                    bn2++; bt2 += v;
                                    if (v > 0) bw++;
                                }
                            }
                        }
                    }
                    org.json.JSONObject doG = new org.json.JSONObject();
                    doG.put("n", dn);
                    doG.put("n2", dn2);
                    if (dn2 > 0) {
                        doG.put("t2", round2(dt2 / dn2));
                        doG.put("w", round2(dw * 100.0 / dn2));
                    }
                    // do 组产线没跟踪 T+4，不给假数
                    y.put("do", doG);
                    org.json.JSONObject backupG = new org.json.JSONObject();
                    backupG.put("n", bn);
                    backupG.put("n2", bn2);
                    if (bn2 > 0) {
                        backupG.put("t2", round2(bt2 / bn2));
                        backupG.put("w", round2(bw * 100.0 / bn2));
                    }
                    y.put("backup", backupG);

                    y.put("b", grp(x, "b"));
                    y.put("q", grp(x, "q"));
                    org.json.JSONObject dp = x.optJSONObject("dp");
                    org.json.JSONObject dg = new org.json.JSONObject();
                    if (dp != null) {
                        dg.put("n", dp.optInt("n", 0));
                        if (dp.has("t2") && !dp.isNull("t2")) dg.put("t2", round2(dp.optDouble("t2")));
                        if (dp.has("w") && !dp.isNull("w")) dg.put("w", round2(dp.optDouble("w")));
                    }
                    y.put("dip", dg);
                    days.put(y);
                }
            }
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("schema", 1);
            o.put("ts", d.optString("ts", ""));
            o.put("n_days", d.optInt("n_days", days.length()));
            o.put("bi", d.optString("bi", ""));
            o.put("caliber", d.optString("caliber", ""));
            o.put("from", d.optString("from", ""));
            o.put("to", d.optString("to", ""));
            o.put("all", d.optJSONObject("all"));
            o.put("days", days);
            return new String[]{"200 OK", o.toString()};
        } catch (Throwable t) {
            return new String[]{"500 Internal Server Error", "{\"err\":\"" + String.valueOf(t).replace("\"", "'") + "\"}"};
        }
    }

    /**
     * 逐笔台账。默认回全部（561 天也就 352 笔），from/to 可选。
     * 结算状态原样透传：产线写的是"已过持有期"或"追踪中 2/4"，
     * 页面据此显示"待验证"——不要在服务端翻译成布尔，那样就丢了追踪到第几天这个信息。
     */
    static String[] ledgerJson(String qs) {
        String from = null, to = null;
        for (String kv : (qs == null ? "" : qs).split("&")) {
            int e = kv.indexOf('=');
            if (e < 0) continue;
            String k = kv.substring(0, e), v = kv.substring(e + 1).trim();
            if ("from".equals(k)) from = v.replace("-", "");
            else if ("to".equals(k)) to = v.replace("-", "");
        }
        try {
            org.json.JSONObject d = btDoc();
            if (d == null)
                return new String[]{"404 Not Found", "{\"err\":\"没有 assets/track_bt.json，先跑 tools/gen_bt.py\"}"};
            org.json.JSONArray src = d.optJSONArray("days");
            org.json.JSONArray out = new org.json.JSONArray();
            int settled = 0, pending = 0, win = 0, n2 = 0;
            double sum2 = 0;
            int bwin = 0, bn2 = 0;
            double bsum2 = 0;
            if (src != null) {
                // 新的在上：台账是"最近发生了什么"，翻历史才往下看
                for (int i = src.length() - 1; i >= 0; i--) {
                    org.json.JSONObject x = src.optJSONObject(i);
                    if (x == null) continue;
                    String day = x.optString("d", "");
                    if (!day.matches("\\d{8}")) continue;
                    if (from != null && day.compareTo(from) < 0) continue;
                    if (to != null && day.compareTo(to) > 0) continue;
                    org.json.JSONArray rs = x.optJSONArray("rows");
                    if (rs == null) continue;
                    for (int j = 0; j < rs.length(); j++) {
                        org.json.JSONObject r = rs.optJSONObject(j);
                        if (r == null) continue;
                        org.json.JSONObject y = new org.json.JSONObject();
                        y.put("d", day);
                        y.put("c", r.optString("c", ""));
                        y.put("n", r.optString("n", ""));
                        y.put("t", r.optString("t", ""));
                        if (r.has("p") && !r.isNull("p")) y.put("p", r.optDouble("p"));
                        if (r.has("t1") && !r.isNull("t1")) y.put("t1", r.optDouble("t1"));
                        if (r.has("t2") && !r.isNull("t2")) y.put("t2", r.optDouble("t2"));
                        y.put("s", r.optString("s", ""));
                        String note = r.optString("y", "");
                        if (!note.isEmpty()) y.put("y", note);
                        if (r.has("w") && !r.isNull("w")) y.put("w", r.optJSONObject("w"));
                        out.put(y);
                        String st = y.optString("s", "");
                        if (st.startsWith("已过")) settled++; else pending++;
                        if (y.has("t2")) {
                            double v2 = y.optDouble("t2");
                            if ("backup".equals(y.optString("t", ""))) {
                                bn2++; bsum2 += v2;
                                if (v2 > 0) bwin++;
                            } else {
                                n2++; sum2 += v2;
                                if (v2 > 0) win++;
                            }
                        }
                    }
                }
            }
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("schema", 1);
            o.put("caliber", d.optString("caliber", ""));
            o.put("from", from == null ? d.optString("from", "") : from);
            o.put("to", to == null ? d.optString("to", "") : to);
            o.put("n", out.length());
            o.put("settled", settled);
            o.put("pending", pending);
            o.put("n_t2", n2);
            o.put("avg2", n2 == 0 ? null : round2(sum2 / n2));
            o.put("win2", n2 == 0 ? null : round2(win * 100.0 / n2));
            o.put("backup_n2", bn2);
            o.put("backup_avg2", bn2 == 0 ? null : round2(bsum2 / bn2));
            o.put("backup_win2", bn2 == 0 ? null : round2(bwin * 100.0 / bn2));
            o.put("rows", out);
            return new String[]{"200 OK", o.toString()};
        } catch (Throwable t) {
            return new String[]{"500 Internal Server Error", "{\"err\":\"" + String.valueOf(t).replace("\"", "'") + "\"}"};
        }
    }

    static double round2(double v) { return Math.round(v * 100.0) / 100.0; }

    /**
     * 日级分组：传 "b" 读 b2/b4/bw，"q" 读 q2/q4/qw。
     * 缺的那天就不放这个键——注意 org.json 的 put(k, null) 是"删键"不是"存 null"，
     * 所以别写 put(k, cond ? v : null)，那样缺值的天会静默少键，前端还得区分"没有键"和"键=null"。
     */
    static org.json.JSONObject grp(org.json.JSONObject x, String p) throws Exception {
        org.json.JSONObject g = new org.json.JSONObject();
        if (x.has(p + "2") && !x.isNull(p + "2")) g.put("t2", round2(x.optDouble(p + "2")));
        if (x.has(p + "4") && !x.isNull(p + "4")) g.put("t4", round2(x.optDouble(p + "4")));
        if (x.has(p + "w") && !x.isNull(p + "w")) g.put("w", round2(x.optDouble(p + "w")));
        return g;
    }

    /* ---------------- /api/detail/{code}（个股工作区，契约 3b） ---------------- */

    /**
     * 单票全量详情：五个周期 K 线 + 六档净期望 + 判定 + 五价位 + 公告 + 读法。
     *
     * 为什么不塞进 /api/rows：一只票的完整行约 15KB，五个周期各 60 根就占 12KB，
     * 60 只一起给就是 900KB。表格要的是 33 个轻字段，详情要的是这几坨重数据，
     * 两个接口分开，谁也不用迁就谁。
     */
    static String[] detailJson(String code) {
        code = code == null ? "" : code.replace("/", "").trim();
        if (!code.matches("\\d{6}"))
            return new String[]{"400 Bad Request", "{\"err\":\"code 需要 6 位数字\"}"};
        org.json.JSONObject v = viewOrJournal();
        if (v == null) return new String[]{"503 Service Unavailable", "{\"err\":\"还没跑完第一轮\"}"};
        org.json.JSONArray rows = v.optJSONArray("rows");
        org.json.JSONObject hit = null;
        if (rows != null) {
            for (int i = 0; i < rows.length(); i++) {
                org.json.JSONObject r = rows.optJSONObject(i);
                if (r != null && code.equals(r.optString("code", ""))) { hit = r; break; }
            }
        }
        if (hit == null) return new String[]{"404 Not Found", "{\"err\":\"该票不在当前池子里\"}"};
        // 降级态（只读到 journal 的窄行）里没有 ind，详情页的「所属板块」就整条没了。
        // 这个字段本机算得出来（assets/board.json 反查），缺了就补上，别让入口凭空白掉。
        if (hit.optString("ind", "").isEmpty()) {
            String ii = indOf(code);
            if (!ii.isEmpty()) hit.put("ind", ii);
        }
        // 原样返回，不裁字段：详情页要的就是完整那一份，裁了反而要再开接口
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("v", V);
        if (v.optBoolean("_degraded", false)) o.put("degraded", true);
        o.put("row", hit);
        return new String[]{"200 OK", o.toString()};
    }

    /* 轻取数：新浪日线（scale=240 = 日线）。只服务预览与门禁，不参与任何判定。 */
    static java.util.HashMap<String, Object[]> SINA_DAY = new java.util.HashMap<String, Object[]>();

    static String sinaSym(String code) {
        if (code.startsWith("6")) return "sh" + code;
        if (code.startsWith("4") || code.startsWith("8") || code.startsWith("92")) return "bj" + code;
        return "sz" + code;
    }

    /* 腾讯单票快照：只要换手率、流通市值、PE 三个字段。
       行情页本来就用腾讯源，预览跟着用同一个源，不引入第四家口径。 */
    static java.util.HashMap<String, Object[]> TXSNAP = new java.util.HashMap<String, Object[]>();

    static double[] txSnap(String code) {
        Object[] c = TXSNAP.get(code);
        if (c != null && System.currentTimeMillis() - (Long) c[0] < 30000L)
            return (double[]) c[1];
        try {
            String u = "https://qt.gtimg.cn/q=" + sinaSym(code);
            java.net.HttpURLConnection hc = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
            hc.setConnectTimeout(5000);
            hc.setReadTimeout(5000);
            hc.setRequestProperty("User-Agent", "Mozilla/5.0");
            java.io.InputStream is = hc.getInputStream();
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int rd;
            while ((rd = is.read(buf)) > 0) bo.write(buf, 0, rd);
            is.close();
            String txt = new String(bo.toByteArray(), "GBK");
            int a = txt.indexOf('"'), b = txt.lastIndexOf('"');
            if (a < 0 || b <= a) return null;
            String[] f = txt.substring(a + 1, b).split("~");
            if (f.length < 45) return null;
            double turn = 0, mcap = 0, pe = 0;
            try { turn = Double.parseDouble(f[38]); } catch (Throwable ignore) { }
            try { mcap = Double.parseDouble(f[44]); } catch (Throwable ignore) { }
            try { pe = Double.parseDouble(f[39]); } catch (Throwable ignore) { }
            double[] out = new double[]{turn, mcap, pe};
            if (turn > 0 || mcap > 0 || pe > 0)
                TXSNAP.put(code, new Object[]{System.currentTimeMillis(), out});
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    static org.json.JSONArray sinaDays(String code, int n) throws Exception {
        String key = code + ":" + n;
        Object[] c = SINA_DAY.get(key);
        if (c != null && System.currentTimeMillis() - (Long) c[0] < 300000L)
            return (org.json.JSONArray) c[1];
        String u = "https://money.finance.sina.com.cn/quotes_service/api/json_v2.php/CN_MarketData.getKLineData?symbol="
                 + sinaSym(code) + "&scale=240&ma=no&datalen=" + n;
        java.net.HttpURLConnection hc = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
        hc.setConnectTimeout(5000);
        hc.setReadTimeout(5000);
        hc.setRequestProperty("User-Agent", "Mozilla/5.0");
        java.io.InputStream is = hc.getInputStream();
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int rd;
        while ((rd = is.read(buf)) > 0) bo.write(buf, 0, rd);
        is.close();
        String txt = new String(bo.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        java.util.regex.Matcher mt = java.util.regex.Pattern.compile(
                "\"day\":\"(\\d{4})-(\\d{2})-(\\d{2})\"[^}]*?\"close\":\"([0-9.]+)\""
                + "(?:[^}]*?\"volume\":\"([0-9.]+)\")?").matcher(txt);
        org.json.JSONArray out = new org.json.JSONArray();
        while (mt.find()) {
            org.json.JSONObject x = new org.json.JSONObject();
            x.put("d", mt.group(1) + mt.group(2) + mt.group(3));
            x.put("c", Double.parseDouble(mt.group(4)));
            if (mt.group(5) != null) x.put("v", Double.parseDouble(mt.group(5)));
            out.put(x);
        }
        if (out.length() > 0) {
            Object[] cc = new Object[]{System.currentTimeMillis(), out};
            SINA_DAY.put(key, cc);
        }
        return out;
    }

    /* ---------------- /api/brief/{code}（候选票轻预览，T-95） ---------------- */

    /**
     * 候选表里点一下就能看到的"轻预览"：只回答"这票值不值得再看"。
     *
     * 与 /api/detail 的分工：detail 要跑完整缠论与资金，只对池内票；brief 不跑任何分析，
     * 只做三件事——把手上已有的报价字段挑出来、给最近 20 根日线、把已缓存的分时原样带上。
     * 所以它必须快（几十毫秒），也不能因为"这票还没进池"就 404——候选表里 60 只正是没进池的。
     */
    static String[] briefJson(String code) {
        code = code == null ? "" : code.replace("/", "").trim();
        if (!code.matches("\\d{6}"))
            return new String[]{"400 Bad Request", "{\"err\":\"code 需要 6 位数字\"}"};

        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("v", V);
        o.put("code", code);
        o.put("inPool", inPool(code));

        // 报价字段：池内行最全（有 vr/turn/amt/mcap/pe），候选行只有价、涨幅和一句说明
        String name = NAMES == null ? "" : NAMES.optString(code, "");
        String ind = indOf(code), desc = "";
        double price = 0, chgp = 0, amt = 0, vr = 0, turn = 0, mcap = 0, pe = Double.NaN;
        org.json.JSONObject src = null;
        org.json.JSONObject v = viewOrJournal();
        if (v != null) {
            org.json.JSONArray rows = v.optJSONArray("rows");
            if (rows != null) {
                for (int i = 0; i < rows.length(); i++) {
                    org.json.JSONObject r = rows.optJSONObject(i);
                    if (r != null && code.equals(r.optString("code", ""))) { src = r; break; }
                }
            }
            if (src == null) {
                org.json.JSONObject cd = v.optJSONObject("cand");
                org.json.JSONArray d = cd == null ? null : cd.optJSONArray("d");
                if (d != null) {
                    for (int i = 0; i < d.length(); i++) {
                        org.json.JSONArray a = d.optJSONArray(i);
                        if (a == null || !code.equals(a.optString(0))) continue;
                        src = new org.json.JSONObject();
                        src.put("code", a.optString(0));
                        src.put("name", a.optString(1));
                        src.put("price", a.optDouble(2, 0));
                        src.put("chgp", a.optDouble(3, 0));
                        src.put("ind", a.optString(7, ""));
                        src.put("desc", a.optString(6, ""));
                        // 候选行的量比/成交额只存在于那句说明里，照原话透传，不另算一份
                        desc = a.optString(6, "");
                        break;
                    }
                }
            }
        }
        if (src != null) {
            if (!src.optString("name", "").isEmpty()) name = src.optString("name");
            if (!src.optString("ind", "").isEmpty()) ind = src.optString("ind");
            desc = desc.isEmpty() ? src.optString("desc", "") : desc;
            price = src.optDouble("price", 0);
            chgp = src.optDouble("chgp", 0);
            amt = src.optDouble("amt", 0);
            vr = src.optDouble("vr", 0);
            turn = src.optDouble("turn", 0);
            mcap = src.optDouble("mcap", 0);
            if (src.has("pe")) pe = src.optDouble("pe", 0);
        }
        // 说明串里解析成交额与量比：候选票没进池，这些数只有这一处有
        if (desc != null && !desc.isEmpty()) {
            java.util.regex.Matcher m1 = java.util.regex.Pattern
                    .compile("\u6210\u4ea4\\s*([0-9.]+)\\s*\u4ebf").matcher(desc);
            if (amt <= 0 && m1.find()) { try { amt = Double.parseDouble(m1.group(1)); } catch (Throwable ignore) { } }
            java.util.regex.Matcher m2 = java.util.regex.Pattern
                    .compile("\u91cf\u6bd4\\s*([0-9.]+)").matcher(desc);
            if (vr <= 0 && m2.find()) { try { vr = Double.parseDouble(m2.group(1)); } catch (Throwable ignore) { } }
        }

        // 候选行的说明串里只有量比和成交额，换手率/流通市值/PE 不在里面。
        // 与其留两个"—"，就再打一次腾讯单票快照（qt.gtimg.cn，30 秒缓存），
        // 池内已有值不覆盖——候选表和详情页的口径必须一致。
        try {
            double[] tx = txSnap(code);
            if (tx != null) {
                if (turn <= 0 && tx[0] > 0) turn = tx[0];
                if (mcap <= 0 && tx[1] > 0) mcap = tx[1];
                if ((Double.isNaN(pe) || pe <= 0) && tx[2] > 0) pe = tx[2];
            }
        } catch (Throwable ignore) { }

        o.put("name", name);
        o.put("ind", ind);
        o.put("desc", desc == null ? "" : desc);
        o.put("price", price);
        o.put("chgp", chgp);
        o.put("amt", amt);
        o.put("vr", vr);
        o.put("turn", turn);
        o.put("mcap", mcap);
        if (!Double.isNaN(pe)) o.put("pe", pe);

        // 最近 20 根日线：走新浪日线接口（scale=240），**不**调 Data.klineRaw。
        // 原来借 klineRaw，但非池票 KCACHE 必然不命中，会现场跑一遍完整缠论（1.5~4 秒），
        // 抽屉就永远停在"取数中"——真机第一次点正是这么卡的。这里换轻取数 + 5 分钟缓存。
        try {
            org.json.JSONArray raw = sinaDays(code, 30);
            int m = raw == null ? 0 : raw.length();
            if (m > 0) {
                int from = Math.max(0, m - 20);
                org.json.JSONArray days = new org.json.JSONArray();
                double sum = 0, hi20 = -1e9, lo20 = 1e9;
                for (int i = from; i < m; i++) {
                    org.json.JSONObject x = raw.optJSONObject(i);
                    double c0 = x.optDouble("c", 0);
                    days.put(x);
                    sum += c0;
                    if (c0 > hi20) hi20 = c0;
                    if (c0 < lo20) lo20 = c0;
                }
                o.put("days", days);
                org.json.JSONObject st = new org.json.JSONObject();
                int mn = m - from;
                st.put("n", mn);
                double last = raw.optJSONObject(m - 1).optDouble("c", 0);
                if (last > 0) {
                    if (m - 6 >= 0) {
                        double b5 = raw.optJSONObject(m - 6).optDouble("c", 0);
                        if (b5 > 0) st.put("chg5", (last / b5 - 1) * 100);
                    }
                    if (m - 11 >= 0) {
                        double b10 = raw.optJSONObject(m - 11).optDouble("c", 0);
                        if (b10 > 0) st.put("chg10", (last / b10 - 1) * 100);
                    }
                    if (m - 21 >= 0) {
                        double b20 = raw.optJSONObject(m - 21).optDouble("c", 0);
                        if (b20 > 0) st.put("chg20", (last / b20 - 1) * 100);
                    }
                }
                if (mn > 0) {
                    double ma = sum / mn;
                    st.put("ma20", ma);
                    if (price > 0 && ma > 0) st.put("pos20", (price / ma - 1) * 100);
                }
                st.put("hi20", hi20);
                st.put("lo20", lo20);
                o.put("st", st);
            } else {
                o.put("kerr", "日线取不到（接口回空）");
            }
        } catch (Throwable t) {
            o.put("kerr", "日线取不到：" + t.getMessage());
        }

        // 分时：只白拿缓存（池内票跑过一轮就有），没有就空着——预览不为了画一条线去等网络
        try {
            java.nio.file.Path mf = dataDir.resolve("minute").resolve(code + ".json");
            if (java.nio.file.Files.isRegularFile(mf)) {
                org.json.JSONObject mk = new org.json.JSONObject(new String(
                        java.nio.file.Files.readAllBytes(mf), java.nio.charset.StandardCharsets.UTF_8));
                String today = new java.text.SimpleDateFormat("yyyy-MM-dd").format(new java.util.Date());
                if (today.equals(mk.optString("day", "")) || today.equals(mk.optString("d", ""))) {
                    org.json.JSONArray pp = mk.optJSONArray("p"), tt = mk.optJSONArray("t");
                    if (pp != null && pp.length() > 1) {
                        org.json.JSONArray ps = new org.json.JSONArray(), ts = new org.json.JSONArray();
                        int step = Math.max(1, pp.length() / 120);
                        for (int i = 0; i < pp.length(); i += step) {
                            ps.put(pp.optDouble(i, 0));
                            ts.put(tt != null && i < tt.length() ? tt.optString(i) : "");
                        }
                        org.json.JSONObject km = new org.json.JSONObject();
                        km.put("p", ps);
                        km.put("t", ts);
                        if (mk.has("prev")) km.put("prev", mk.optDouble("prev", 0));
                        o.put("kmin", km);
                    }
                }
            }
        } catch (Throwable ignore) { }

        return new String[]{"200 OK", o.toString()};
    }

    /* ---------------- /api/cand（选股工作区，契约 4b） ---------------- */

    /**
     * 今日候选池（观察区）+ 漏斗四级。
     *
     * 漏斗不是画出来好看的，每一级都是 Universe.pool 里真实的一步：
     * base（内置 π 候选 800）→ live（腾讯批量实时价后硬过滤）→ deep（取头部进深度分析）
     * → pick（过闸门真正入选）。四个数都取自 cand/pick 自己算完写下的值，
     * 页面不许自己再估一遍——估出来的漏斗第一轮就对不上。
     */
    static String[] candJson() {
        org.json.JSONObject v = viewOrJournal();
        if (v == null) return new String[]{"503 Service Unavailable", "{\"err\":\"还没跑完第一轮\"}"};

        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("v", V);
        if (v.optBoolean("_degraded", false)) o.put("degraded", true);

        org.json.JSONObject cd = v.optJSONObject("cand");
        org.json.JSONObject pk = v.optJSONObject("pick");
        org.json.JSONArray rows = new org.json.JSONArray();
        if (cd != null) {
            org.json.JSONArray d = cd.optJSONArray("d");
            if (d != null) {
                for (int i = 0; i < d.length(); i++) {
                    org.json.JSONArray a = d.optJSONArray(i);
                    if (a == null || a.length() < 3) continue;
                    org.json.JSONObject r = new org.json.JSONObject();
                    r.put("code", a.optString(0));
                    r.put("name", a.optString(1));
                    r.put("price", a.optDouble(2, 0));
                    r.put("chgp", a.optDouble(3, 0));
                    // 第 5、6 位在原管线里是"换手/成交额"的中间量，语义不稳定，
                    // 页面能用的都在第 7 位的说明串里，所以只透传说明串本身。
                    r.put("desc", a.optString(6));
                    r.put("ind", a.optString(7));
                    rows.put(r);
                }
            }
        }
        o.put("rows", rows);
        o.put("base", cd == null ? 0 : cd.optInt("base", 0));
        o.put("live", cd == null ? 0 : cd.optInt("live", 0));
        // B5：白名单要给到，否则前端永远读不到——和 T-115 漏 trace 是同一类坑
        o.put("drop", cd == null ? new org.json.JSONArray() : cd.optJSONArray("drop"));
        o.put("cut", cd == null ? 0 : cd.optInt("cut", 0));
        o.put("cutList", cd == null ? new org.json.JSONArray() : cd.optJSONArray("cutList"));
        o.put("n", cd == null ? 0 : cd.optInt("n", rows.length()));
        o.put("day", cd == null ? v.optString("date", "") : cd.optString("day", ""));

        if (pk != null) {
            org.json.JSONObject p = new org.json.JSONObject();
            String[] keep = {"state", "pos_cap", "act_on", "n_cand", "n_pick", "n_skip", "n_broke",
                    "freeze", "zt", "maxlb", "banner", "note", "concl", "only_sig", "tac_ver", "ver"};
            for (String k : keep) if (pk.has(k) && !pk.isNull(k)) p.put(k, pk.get(k));
            p.put("skip_stat", pk.optJSONObject("skip_stat"));
            // T-115：逐只的去向（code,name,段,原因），漏斗点开就读这一份，不在前端重算
            p.put("trace", pk.optJSONArray("trace") != null ? pk.optJSONArray("trace") : new org.json.JSONArray());
            p.put("tactics", pk.optJSONArray("tactics") != null ? pk.optJSONArray("tactics") : new org.json.JSONArray());
            p.put("picks", pk.optJSONArray("picks") != null ? pk.optJSONArray("picks") : new org.json.JSONArray());
            o.put("pick", p);
        }
        return new String[]{"200 OK", o.toString()};
    }

    /* ---------------- /api/kline/{code}（契约 4） ---------------- */

    /**
     * 按需给一只票的 K 线，不再让前端去整包 panel 里翻。
     *
     * 体积对照：整包 panel 3 只票 8KB、60 只 60KB+；这个接口 250 根约 12KB，
     * 而且切换票时只重拉一份。渲染层不用等一轮刷新就能出图。
     *
     * 304 的判据是「内容指纹」而不是时间：同一只票同一根末 K，二次请求必然命中。
     * 指纹里带 n，因为请求 60 根和 250 根返回的不是同一份东西。
     */
    /**
     * /api/sflow?c=CODE —— 这只票逐日的主力净额序列。
     *
     * 为什么要这个接口：页面上「今日资金」只有一格数字，"今天是流入"回答不了
     * "它已经连着进了几天"。这个信息本来就在盘里——每天收盘后 data/flow/YYYYMMDD.json
     * 会落一份全市场 5194 只的 code→净额快照，只是从来没人把这些快照串起来。
     * 这里按天扫目录，把同一只票从各天快照里挑出来排成序列；缺哪一天就如实缺，
     * 不拿 0 补（补 0 会把"那天没数据"说成"那天没进钱"）。
     */
    static java.util.HashMap<String, Object[]> SFLOW_SER = new java.util.HashMap<String, Object[]>();
    static String SFLOW_KEY = "";

    static String[] sflowJson(String qs) {
        java.util.Map<String, String> qm = new java.util.HashMap<String, String>();
        if (qs != null && !qs.isEmpty()) {
            for (String kv : qs.split("&")) {
                int e = kv.indexOf('=');
                if (e > 0) qm.put(kv.substring(0, e), kv.substring(e + 1));
            }
        }
        String code = qm.containsKey("c") ? qm.get("c").trim() : "";
        if (!code.matches("\\d{6}"))
            return new String[]{"400 Bad Request", "{\"err\":\"c 需要 6 位数字\"}"};

        java.io.File dir = dataDir.resolve("flow").toFile();
        java.io.File[] fs = dir.listFiles();
        java.util.TreeMap<String, java.io.File> pick = new java.util.TreeMap<String, java.io.File>();
        StringBuilder key = new StringBuilder();
        for (int i = 0; fs != null && i < fs.length; i++) {
            String n = fs[i].getName();
            if (!n.endsWith(".json") || n.length() != 13) continue;
            String d8 = n.substring(0, 8);
            if (!d8.matches("[0-9]{8}")) continue;
            pick.put(d8, fs[i]);
            key.append(d8).append('|').append(fs[i].lastModified()).append(';');
        }
        if (!key.toString().equals(SFLOW_KEY)) {
            SFLOW_SER.clear();
            SFLOW_KEY = key.toString();
            for (java.util.Map.Entry<String, java.io.File> e : pick.entrySet()) {
                org.json.JSONObject o = null;
                try {
                    o = new org.json.JSONObject(new String(
                            java.nio.file.Files.readAllBytes(e.getValue().toPath()), StandardCharsets.UTF_8));
                } catch (Throwable t) { o = null; }
                if (o == null) continue;
                org.json.JSONObject sm = o.optJSONObject("s");
                if (sm == null) continue;
                java.util.Iterator<?> it = sm.keys();
                while (it.hasNext()) {
                    String c = String.valueOf(it.next());
                    if (!sm.has(c)) continue;
                    Object[] row = SFLOW_SER.get(c);
                    if (row == null) {
                        row = new Object[]{new java.util.ArrayList<String>(), new java.util.ArrayList<Double>()};
                        SFLOW_SER.put(c, row);
                    }
                    @SuppressWarnings("unchecked")
                    java.util.ArrayList<String> ds = (java.util.ArrayList<String>) row[0];
                    @SuppressWarnings("unchecked")
                    java.util.ArrayList<Double> vs = (java.util.ArrayList<Double>) row[1];
                    ds.add(e.getKey());
                    vs.add(sm.optDouble(c, Double.NaN));
                }
            }
        }

        Object[] row = SFLOW_SER.get(code);
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("c", code);
        o.put("n", pick.size());
        o.put("daysAll", new org.json.JSONArray(pick.keySet()));
        if (row == null) {
            o.put("days", new org.json.JSONArray());
            o.put("mf", new org.json.JSONArray());
            o.put("err", "这个代码不在任何一天的 flow 快照里");
            return new String[]{"200 OK", o.toString()};
        }
        @SuppressWarnings("unchecked")
        java.util.ArrayList<String> ds = (java.util.ArrayList<String>) row[0];
        @SuppressWarnings("unchecked")
        java.util.ArrayList<Double> vs = (java.util.ArrayList<Double>) row[1];
        org.json.JSONArray da = new org.json.JSONArray(), ma = new org.json.JSONArray();
        double sum5 = 0, sumAll = 0;
        int in = 0, out = 0;
        for (int i = 0; i < ds.size(); i++) {
            da.put(ds.get(i));
            double v = vs.get(i);
            ma.put(Double.isNaN(v) ? org.json.JSONObject.NULL : (Object) Double.valueOf(v));
            if (!Double.isNaN(v)) {
                sumAll += v;
                if (i >= ds.size() - 5) sum5 += v;
                if (v > 0) in++; else if (v < 0) out++;
            }
        }
        o.put("days", da);
        o.put("mf", ma);
        o.put("snap", ds.size());
        o.put("sum5", sum5);
        o.put("sumAll", sumAll);
        o.put("in", in);
        o.put("out", out);
        return new String[]{"200 OK", o.toString()};
    }

    /* ---------------- /api/q1（4.11.1） ----------------
     * 卡里的价是"本轮快照"，最多差一分钟。鼠标停住 800ms 时补一次单只最新价，
     * 语义是"确认这个价现在还成立吗"，不是把表格里的数字再抄一遍。
     * 前端 3 秒不重复 + 这里 3 秒缓存，两层挡：一层挡同一行反复进出，一层挡多窗口一起刷。
     */
    static final java.util.Map<String, Object[]> Q1C = new java.util.HashMap<String, Object[]>();
    static final long Q1_TTL = 3000L;

    static String q1Json(String code) {
        code = code == null ? "" : code.trim().toLowerCase();
        if (code.length() > 8) return poolErr("代码太长");
        if (code.startsWith("sh") || code.startsWith("sz") || code.startsWith("bj")) code = code.substring(2);
        if (!code.matches("[0-9]{6}")) return poolErr("代码不对：" + code);
        long now = System.currentTimeMillis();
        Object[] hit;
        synchronized (Q1C) { hit = Q1C.get(code); }
        if (hit != null && now - ((Long) hit[1]) < Q1_TTL) return (String) hit[0];
        String qt;
        try {
            qt = Data.qtGet(java.util.Collections.singletonList(Data.mkt(code) + code));
        } catch (Throwable t) {
            return poolErr("取价失败：" + t.getClass().getSimpleName());
        }
        if (qt == null || qt.length() < 10) return poolErr("行情口没回话");
        String[] f = null;
        for (String line : qt.split(";")) {
            line = line.trim();
            if (!line.startsWith("v_")) continue;
            int eq = line.indexOf('=');
            if (eq < 0) continue;
            String[] p = line.substring(eq + 1).replace("\"", "").split("~");
            if (p.length > 40) { f = p; break; }
        }
        if (f == null) return poolErr("没解析出行情");
        double px = Fmt.s2d(f[3]), prev = Fmt.s2d(f[4]);
        if (px <= 0) return poolErr("这只票现在没有有效价（停牌或代码不对）");
        String tr = f[30];
        String t = (tr != null && tr.length() >= 14)
                ? tr.substring(0, 4) + "-" + tr.substring(4, 6) + "-" + tr.substring(6, 8)
                  + " " + tr.substring(8, 10) + ":" + tr.substring(10, 12) + ":" + tr.substring(12, 14)
                : (tr == null ? "" : tr);
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("ok", true);
        o.put("code", code);
        o.put("name", f[1]);
        o.put("price", px);
        o.put("prev", prev);
        o.put("chg", Fmt.s2d(f[31]));
        o.put("chgp", Fmt.s2d(f[32]));
        o.put("time", t);
        o.put("hi", Fmt.s2d(f[33]));
        o.put("lo", Fmt.s2d(f[34]));
        o.put("amt", Fmt.s2d(f[37]) / 10000.0);   // 接口给"万"，统一成亿
        o.put("turn", Fmt.s2d(f[38]));
        o.put("src", "tencent");
        String js = o.toString();
        synchronized (Q1C) {
            if (Q1C.size() > 512) Q1C.clear();
            Q1C.put(code, new Object[]{js, (Long) now});
        }
        return js;
    }

    static String[] klineJson(String code, String qs, String inm) {
        code = code == null ? "" : code.replace("/", "").trim();
        if (!code.matches("\\d{6}"))
            return new String[]{"400 Bad Request", "{\"err\":\"code 需要 6 位数字\"}"};
        Map<String, String> qm = new HashMap<String, String>();
        if (qs != null && !qs.isEmpty()) {
            for (String kv : qs.split("&")) {
                int e = kv.indexOf('=');
                if (e > 0) qm.put(kv.substring(0, e), kv.substring(e + 1));
            }
        }
        String p = qm.containsKey("p") ? qm.get("p").trim() : "day";
        String adj = qm.containsKey("adj") ? qm.get("adj").trim() : "qfq";
        int n = 250;
        try { if (qm.containsKey("n")) n = Integer.parseInt(qm.get("n").trim()); } catch (Throwable ignore) { }
        if (n < 1) n = 1;
        if (n > 500) n = 500;
        // 第一版只做日线前复权。同花顺 last.js 本身就是前复权，
        // 「adj=none」拿不到独立口径——与其返回一份标着 none 其实还是 qfq 的数据，不如拒掉。
        if (!"day".equals(p))
            return new String[]{"400 Bad Request", "{\"err\":\"p 暂只支持 day\"}"};
        if (!"qfq".equals(adj))
            return new String[]{"400 Bad Request", "{\"err\":\"adj 暂只支持 qfq\"}"};

        Object[] ck;
        try {
            ck = Data.klineRaw(code);
        } catch (Throwable t) {
            return new String[]{"503 Service Unavailable", "{\"err\":" + J("K线取数失败: " + t) + "}"};
        }
        if (ck == null) return new String[]{"404 Not Found", "{\"err\":\"没有这只票的K线\"}"};

        double[] hh = (double[]) ck[1], ll = (double[]) ck[2], cc = (double[]) ck[3];
        String[] dd = (String[]) ck[5];
        double[] oo = ck.length > 6 ? (double[]) ck[6] : null;
        double[] vv = ck.length > 7 ? (double[]) ck[7] : null;
        int m = hh.length;
        if (m <= 0) return new String[]{"404 Not Found", "{\"err\":\"K线为空\"}"};
        int from = Math.max(0, m - n);

        // 指纹：代码+周期+复权+根数+总长+末根日期+末根收盘+首根日期。
        // 末根收盘用了 4 位小数，避免盘中一分钟内两次请求被判成同版本。
        String sig = code + "|" + p + "|" + adj + "|" + n + "|" + m + "|"
                + (dd[m - 1] == null ? "" : dd[m - 1].trim()) + "|"
                + String.format("%.4f", cc[m - 1]) + "|"
                + (dd[from] == null ? "" : dd[from].trim());
        String etag = md5s(sig);
        String inmClean = inm == null ? "" : inm.replace("\"", "").trim();
        if (!inmClean.isEmpty() && inmClean.equals(etag))
            return new String[]{"304 Not Modified", ""};

        org.json.JSONArray bars = new org.json.JSONArray();
        for (int i = from; i < m; i++) {
            org.json.JSONObject b = new org.json.JSONObject();
            b.put("d", dd[i] == null ? "" : dd[i].trim());
            b.put("o", Tech.round2(oo == null ? 0 : oo[i]));
            b.put("h", Tech.round2(hh[i]));
            b.put("l", Tech.round2(ll[i]));
            b.put("c", Tech.round2(cc[i]));
            b.put("v", vv == null ? 0 : (long) vv[i]);
            bars.put(b);
        }

        // 笔：全序列切，但只回最后 60 段。250 根日线切出来本来就不到 40 段，
        // 上限只是防止有人要 n=500 时把整张图塞满。
        java.util.List<double[]> pts = Data.biPts(hh, ll);
        org.json.JSONArray bi = new org.json.JSONArray();
        int pn = pts == null ? 0 : pts.size();
        int bFrom = Math.max(0, pn - 61);
        for (int i = bFrom; i + 1 < pn; i++) {
            double[] a0 = pts.get(i), a1 = pts.get(i + 1);
            // 整段都在可视窗口之前就丢掉；跨界的保留，让前端自己裁——
            // 否则请求 n=1 时也会带出一堆窗口外的笔，白白多几 KB。
            if ((int) a1[0] < from) continue;
            org.json.JSONObject b = new org.json.JSONObject();
            b.put("s", (int) a0[0]);
            b.put("e", (int) a1[0]);
            b.put("dir", a0[1] == 1 ? -1 : 1);      // 顶→底为向下，底→顶为向上
            b.put("sx", Tech.round2(a0[2]));
            b.put("ex", Tech.round2(a1[2]));
            bi.put(b);
        }

        org.json.JSONArray zsArr = new org.json.JSONArray();
        double[] z = Data.zsOf(pts);
        if (z != null) {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("zg", Tech.round2(z[0]));
            o.put("zd", Tech.round2(z[1]));
            o.put("n", (int) z[2]);
            o.put("s", (int) z[3]);
            o.put("e", (int) z[4]);
            zsArr.put(o);
        }

        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("code", code);
        o.put("p", p);
        o.put("adj", adj);
        o.put("etag", etag);
        o.put("from", from);          // bars[0] 在整条序列里的下标，前端对齐笔/中枢要用
        o.put("n", m - from);
        o.put("bars", bars);
        o.put("bi", bi);
        o.put("zs", zsArr);
        return new String[]{"200 OK", o.toString()};
    }

    /** 8 位十六进制内容指纹。只用来判「变没变」，不做安全用途。 */
    private static String md5s(String s) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 4; i++) sb.append(String.format("%02x", d[i]));
            return sb.toString();
        } catch (Throwable t) {
            return Integer.toHexString(s.hashCode());
        }
    }

    /* ---------------- /api/shell 与 /api/rows（契约 2、3） ---------------- */

    /**
     * view.json 解析结果按版本号缓存：一轮跑完 V 才变，同一版本下反复请求不必重复解析。
     * 解析 400KB 约 2ms，但首屏会连着打 shell + rows，能省就省。
     */
    private static volatile org.json.JSONObject VIEW = null;
    private static volatile int VIEW_V = -1;

    private static org.json.JSONObject viewObj() {
        byte[] d = DATA;
        if (d == null) return null;
        if (VIEW_V == V && VIEW != null) return VIEW;
        try {
            org.json.JSONObject o = new org.json.JSONObject(new String(d, StandardCharsets.UTF_8));
            VIEW = o;
            VIEW_V = V;
            return o;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 视图源：有缓存用缓存，缓存没了就从 journal 末行拼一份。
     *
     * 这是"journal 是唯一事实源、view 是可重建缓存"的实际落地：
     * 删掉 view.json、甚至换台机器只带 journal，页面仍然能出一张带判定的表，
     * 只是没有 K 线/板块/指数——那些本来就是另取的，不属于事实。
     */
    static org.json.JSONObject viewOrJournal() {
        org.json.JSONObject v = viewObj();
        if (v != null) return v;
        org.json.JSONObject j = lastJournal();
        if (j == null) return null;
        try {
            org.json.JSONObject f = new org.json.JSONObject();
            String d = j.optString("date", "");
            f.put("date", d.length() == 8 ? d.substring(0, 4) + "-" + d.substring(4, 6) + "-" + d.substring(6, 8) : d);
            f.put("quote_time", "");
            org.json.JSONObject env = j.optJSONObject("env");
            f.put("temp", env == null ? "" : env.optString("temp", ""));
            f.put("rows", j.optJSONArray("rows") != null ? j.optJSONArray("rows") : new org.json.JSONArray());
            org.json.JSONObject pk = new org.json.JSONObject();
            if (env != null) {
                pk.put("env_sc", env.has("score") ? env.get("score") : org.json.JSONObject.NULL);
                pk.put("pos_cap", env.optInt("pos_cap", 0));
                pk.put("state", env.optString("state", ""));
            }
            f.put("pick", pk);
            // journal 的 market 用的是 up_limit 这个名字，view 里叫 zt，这里对齐，下游不用分叉
            org.json.JSONObject mkj = j.optJSONObject("market");
            org.json.JSONObject mk = new org.json.JSONObject();
            if (mkj != null) {
                mk.put("up", mkj.optInt("up", 0));
                mk.put("down", mkj.optInt("down", 0));
                mk.put("flat", mkj.optInt("flat", 0));
                mk.put("dt", mkj.optInt("dt", 0));
                mk.put("zt", mkj.optInt("up_limit", 0));
            }
            f.put("market", mk);
            f.put("idx", new org.json.JSONArray());
            org.json.JSONObject fd = new org.json.JSONObject();
            fd.put("msg", "缓存丢失，本页由 journal 重建（无 K 线 / 板块 / 指数）");
            fd.put("age", 0);
            f.put("feed", fd);
            f.put("_degraded", true);
            return f;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 骨架：一次请求画完整个框架。字段口径见 docs/开发/接口契约.md 第 2 节。 */
    // ===== 12.75 数据时效：/api/health 与 /api/shell.asof 共用同一份事实 =====

    static String d8Of(java.util.Date t) {
        return new java.text.SimpleDateFormat("yyyyMMdd").format(t);
    }

    /** 2026-12-08 / 20261208 / 2026/12/08 统一成 8 位；认不出返回空串（宁可说"不知道"，不猜） */
    static String norm8(String s) {
        if (s == null) return "";
        String x = s.trim().replace("-", "").replace("/", "");
        if (x.length() >= 8 && x.substring(0, 8).matches("[0-9]{8}")) return x.substring(0, 8);
        return "";
    }

    /** 只按周一到周五算，法定节假日不特殊处理（宁可多算一天，也不假装精确） */
    static boolean busDay(String ymd) {
        try {
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.setTime(new java.text.SimpleDateFormat("yyyyMMdd").parse(ymd));
            int wd = c.get(java.util.Calendar.DAY_OF_WEEK);
            return wd != java.util.Calendar.SUNDAY && wd != java.util.Calendar.SATURDAY;
        } catch (Throwable t) {
            return false;
        }
    }

    static String shiftDay(String ymd, int n) {
        try {
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.setTime(new java.text.SimpleDateFormat("yyyyMMdd").parse(ymd));
            c.add(java.util.Calendar.DAY_OF_MONTH, n);
            return d8Of(c.getTime());
        } catch (Throwable t) {
            return ymd;
        }
    }

    static String prevBus(String ymd) {
        String x = ymd;
        for (int i = 0; i < 30; i++) {
            x = shiftDay(x, -1);
            if (busDay(x)) return x;
        }
        return x;
    }

    /** b 比 a 落后几个工作日（含 b、不含 a）。a 比 b 新返回 0；a 认不出返回 -1（缺失） */
    static int busGap(String a, String b) {
        if (a == null || !a.matches("[0-9]{8}")) return -1;
        if (a.compareTo(b) >= 0) return 0;
        int n = 0;
        String x = a;
        for (int i = 0; i < 400 && x.compareTo(b) < 0; i++) {
            x = shiftDay(x, 1);
            if (busDay(x)) n++;
        }
        return n;
    }

    /** 最近一个"已收盘"的交易日。盘前（<15:05）仍是上一个交易日 ——
     *  否则 09:15 一开机，全部表都会因为"今天还没收盘"被判落后，等于每天早上一片红。 */
    static String wantBus() {
        String t = d8Of(new java.util.Date());
        java.util.Calendar c = java.util.Calendar.getInstance();
        int hm = c.get(java.util.Calendar.HOUR_OF_DAY) * 100 + c.get(java.util.Calendar.MINUTE);
        if (busDay(t) && hm >= 1505) return t;
        return prevBus(t);
    }

    static org.json.JSONObject hItem(String k, String nm, String have, String want,
                                     String sla, String src, String file) {
        org.json.JSONObject it = new org.json.JSONObject();
        int gap = busGap(have, want);
        it.put("k", k);
        it.put("nm", nm);
        it.put("have", have == null ? "" : have);
        it.put("want", want);
        it.put("gap", gap);
        it.put("sla", sla);
        it.put("src", src);
        if (file != null && !file.isEmpty()) it.put("file", file);
        int tol = "S4".equals(sla) ? 5 : 0;
        boolean ok = gap >= 0 && gap <= tol;
        String st;
        if (gap < 0) st = "miss";
        else if (gap == 0) st = "ok";
        else if (ok) st = "slow";
        else if (gap <= 2) st = "warn";
        else st = "bad";
        it.put("st", st);
        it.put("ok", ok);
        return it;
    }

    static String dayOfDoc(org.json.JSONObject d, String... keys) {
        if (d == null) return "";
        for (String k : keys) {
            Object o = d.opt(k);
            if (o == null || o == org.json.JSONObject.NULL) continue;
            String x = norm8(String.valueOf(o));
            if (!x.isEmpty()) return x;
        }
        return "";
    }

    static String healthJson() {
        String want = wantBus();
        org.json.JSONObject out = new org.json.JSONObject();
        out.put("schema", 1);
        out.put("trade", want);
        out.put("today", new java.text.SimpleDateFormat("yyyy-MM-dd").format(new java.util.Date()));
        out.put("at", Fmt.now());

        org.json.JSONObject v = viewOrJournal();
        String qd = v == null ? "" : norm8(v.optString("date", ""));
        // 结构的"数据日"就是行情日（它算的是同一根日线）；STRUCT_AT 是"算完的时刻"，
        // 凌晨重跑会变成第二天，拿它当数据日会把 12-08 的结论标成 12-09。
        String sd = STRUCT_AT > 0 ? qd : "";
        Path fl = FlowScan.latest();
        Path lb = LhbScan.latest();
        String fday = fl == null ? "" : norm8(fl.getFileName().toString());
        String lday = lb == null ? "" : norm8(lb.getFileName().toString());

        org.json.JSONObject bh = assetDoc("boardhot.json");
        org.json.JSONObject l5 = assetDoc("lhb5.json");
        org.json.JSONObject se = assetDoc("seats.json");
        org.json.JSONObject pk = assetDoc("pick.json");
        org.json.JSONObject rg = assetDoc("regime.json");
        org.json.JSONObject me = assetDoc("maxexp.json");
        org.json.JSONObject lc = assetDoc("lcb.json");

        // 台账：track_bt.json 最新一条 days[].d（它就是"这套回测跑到哪天"）
        String tday = "";
        try {
            org.json.JSONObject bt = btDoc();
            org.json.JSONArray days = bt == null ? null : bt.optJSONArray("days");
            for (int i = 0; days != null && i < days.length(); i++) {
                String d = norm8(days.optJSONObject(i) == null ? "" : days.optJSONObject(i).optString("d", ""));
                if (!d.isEmpty() && d.compareTo(tday) > 0) tday = d;
            }
        } catch (Throwable ignore) { }

        org.json.JSONArray items = new org.json.JSONArray();
        items.put(hItem("quote", "行情", qd, want, "S0", "公网", ""));
        items.put(hItem("struct", "笔/中枢", sd, want, "S1", "本机重算", "data/view.json"));
        items.put(hItem("flow", "资金流扫描", fday, want, "S2", "本机扫描", fl == null ? "" : fl.toString()));
        items.put(hItem("lhb", "当日龙虎榜", lday, want, "S2", "本机扫描", lb == null ? "" : lb.toString()));
        items.put(hItem("boardHot", "板块热度", dayOfDoc(bh, "date"), want, "S3", "产线表", "assets/boardhot.json"));
        items.put(hItem("lhb5", "5日龙虎榜", dayOfDoc(l5, "date"), want, "S3", "产线表", "assets/lhb5.json"));
        items.put(hItem("seat", "席位画像", dayOfDoc(se, "date", "to"), want, "S3", "产线表", "assets/seats.json"));
        items.put(hItem("pick", "名单", dayOfDoc(pk, "day", "date"), want, "S3", "产线表", "assets/pick.json"));
        items.put(hItem("regime", "闸门", dayOfDoc(rg, "date"), want, "S3", "产线表", "assets/regime.json"));
        items.put(hItem("ledger", "台账/回测", tday, want, "S4", "产线表", "assets/track_bt.json"));
        items.put(hItem("maxexp", "闸门上限", dayOfDoc(me, "asof", "date"), want, "S4", "产线表", "assets/maxexp.json"));
        items.put(hItem("lcb", "闸门落库", dayOfDoc(lc, "date"), want, "S4", "产线表", "assets/lcb.json"));
        out.put("items", items);

        // 台账/闸门上限这类慢变量（S4）单独计，不混进"当日数据落后"——
        // 它们是周更/月更，报成 bad 会天天挂红条，红条一多就没人看了
        int bad = 0, warn = 0, miss = 0, slow = 0, slowBad = 0;
        for (int i = 0; i < items.length(); i++) {
            org.json.JSONObject it = items.optJSONObject(i);
            String st = it.optString("st", "");
            if ("miss".equals(st)) { miss++; continue; }
            if ("S4".equals(it.optString("sla", ""))) {
                if (it.optBoolean("ok", false)) slow++; else slowBad++;
                continue;
            }
            if ("bad".equals(st)) bad++;
            else if ("warn".equals(st)) warn++;
        }
        out.put("bad", bad);
        out.put("warn", warn);
        out.put("miss", miss);
        out.put("slow", slow);
        out.put("slowBad", slowBad);
        // 一句话结论：只报最要紧的那件事，不堆形容词
        String ymd = want.length() == 8 ? want.substring(0, 4) + "-" + want.substring(4, 6) + "-" + want.substring(6, 8) : want;
        String head;
        if (miss > 0) head = "有 " + miss + " 项没载入";
        else if (bad > 0) head = "有 " + bad + " 项落后 3 个交易日以上";
        else if (warn > 0) head = "有 " + warn + " 项落后 1~2 个交易日（多为产线未出表）";
        else if (slowBad > 0) head = "当日数据齐（" + ymd + "）｜" + slowBad + " 项慢变量落后（台账/闸门类，非当日数据）";
        else head = "全部数据都在 " + ymd;
        out.put("head", head);
        return out.toString();
    }

    /** 顶栏三枚胶囊与页签徽标都吃这一份，避免两处各算一遍日期 */
    static org.json.JSONObject asofBlock() {
        org.json.JSONObject o = new org.json.JSONObject();
        String want = wantBus();
        org.json.JSONObject v = viewOrJournal();
        String qd = v == null ? "" : norm8(v.optString("date", ""));
        // 结构的"数据日"就是行情日（它算的是同一根日线）；STRUCT_AT 是"算完的时刻"，
        // 凌晨重跑会变成第二天，拿它当数据日会把 12-08 的结论标成 12-09。
        String sd = STRUCT_AT > 0 ? qd : "";
        Path fl = FlowScan.latest();
        Path lb = LhbScan.latest();
        String fday = fl == null ? "" : norm8(fl.getFileName().toString());
        String lday = lb == null ? "" : norm8(lb.getFileName().toString());
        String bd = dayOfDoc(assetDoc("boardhot.json"), "date");
        String a5 = dayOfDoc(assetDoc("lhb5.json"), "date");
        String se = dayOfDoc(assetDoc("seats.json"), "date", "to");

        o.put("trade", want);
        o.put("quote", qd);
        o.put("struct", sd);
        o.put("board", bd);
        o.put("flow", fday);
        o.put("lhb", lday);
        o.put("lhb5", a5);
        o.put("seat", se);
        // 资产日 = 这批产线表里最新的那天，顶栏"资产"那枚胶囊用它
        String ast = "";
        for (String d : new String[]{bd, a5, se}) if (!d.isEmpty() && d.compareTo(ast) > 0) ast = d;
        o.put("asset", ast);
        org.json.JSONObject gp = new org.json.JSONObject();
        gp.put("quote", busGap(qd, want));
        gp.put("struct", busGap(sd, want));
        gp.put("board", busGap(bd, want));
        gp.put("flow", busGap(fday, want));
        gp.put("lhb", busGap(lday, want));
        gp.put("asset", busGap(ast, want));
        o.put("gap", gp);
        return o;
    }

    static String shellJson() {
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("app", APP);          // 产品版本（E11），与 v（数据版本）分开
        o.put("build", BUILD);
        o.put("sat", STRUCT_AT);   // 结构重算完成时刻（T-97），0 = 还没跑过
        o.put("v", V);
        o.put("cycle", CYCLE);
        org.json.JSONObject v = viewOrJournal();
        if (v == null) {
            o.put("err", "还没跑完第一轮，journal 里也没有今天的记录");
            return o.toString();
        }
        if (v.optBoolean("_degraded", false)) o.put("degraded", true);
        o.put("date", v.optString("date", ""));
        // 12.75：一处交代所有日期。前端不再自己拼"数据 xxxx"，也不会两处打架
        o.put("asof", asofBlock());
        // 4.5.24：产线表追平的现状。没配指针 = 只有本机能算的在更新，产线表随包走。
        // 这句话必须能被前端看到，否则"热度表停在昨天"永远像是个 bug。
        org.json.JSONObject ptr = new org.json.JSONObject();
        String ptrLoc = PtrPull.urlOf(dataDir.toFile(), assets.toFile());
        ptr.put("on", !ptrLoc.isEmpty());
        // 4.5.25：界面要能说出"靠本地目录还是网络地址"在更新，不能只说"已配置"
        ptr.put("mode", ptrLoc.isEmpty() ? "" : (PtrPull.isHttp(ptrLoc) ? "http" : "local"));
        ptr.put("day", PtrPull.DAY == null ? "" : PtrPull.DAY);
        ptr.put("failn", PtrPull.FAILN);
        ptr.put("last", PtrPull.LAST == null ? "" : PtrPull.LAST);
        // 4.5.26：手机取表要连得进来，界面得先知道这台机器到底开没开局域网
        ptr.put("lan", LAN_ON);
        try {
            Path lf = dataDir.resolve("lan.txt");
            ptr.put("lanWant", Files.isRegularFile(lf)
                    && new String(Files.readAllBytes(lf), StandardCharsets.UTF_8).trim().startsWith("1"));
        } catch (Throwable ignore) { ptr.put("lanWant", false); }
        o.put("ptr", ptr);

        // 新鲜度整份现算一次，quote 和 feed 共用同一个结论，免得两处口径打架
        org.json.JSONObject lvNow = Runner.buildFeed(v.optString("quote_time", ""), v.optString("date", ""));
        int ageMin = lvNow.optInt("age", -1);
        org.json.JSONObject quote = new org.json.JSONObject();
        quote.put("time", v.optString("quote_time", ""));
        // 原来这个字段叫 age_sec，装的却是分钟（从 view.json 的 feed.age 直接搬的），
        // 谁按秒用都会差 60 倍。现在真换算成秒；取不到时间戳给 null，不给 0。
        quote.put("age_sec", ageMin < 0 ? org.json.JSONObject.NULL : ageMin * 60);
        // 盘中 2 分钟内算新鲜；周末/收盘后 age 会很大，前端据此标"显示的是收盘数据"
        quote.put("stale", ageMin < 0 || ageMin * 60 > 120);
        o.put("quote", quote);

        org.json.JSONObject pk = v.optJSONObject("pick");
        org.json.JSONObject env = new org.json.JSONObject();
        env.put("temp", v.optString("temp", ""));
        // env_sc 与 journal 里那个 score 是同一个数，不允许这里再算一遍
        env.put("score", pk == null || !pk.has("env_sc") ? org.json.JSONObject.NULL : pk.get("env_sc"));
        env.put("pos_cap", pk == null ? 0 : pk.optInt("pos_cap", 0));
        env.put("state", pk == null ? "" : pk.optString("state", ""));
        env.put("concl", pk == null ? "" : pk.optString("concl", ""));
        o.put("env", env);

        org.json.JSONObject mk = v.optJSONObject("market");
        org.json.JSONObject m = new org.json.JSONObject();
        m.put("up", mk == null ? 0 : mk.optInt("up", 0));
        m.put("down", mk == null ? 0 : mk.optInt("down", 0));
        m.put("flat", mk == null ? 0 : mk.optInt("flat", 0));
        m.put("dt", mk == null ? 0 : mk.optInt("dt", 0));
        m.put("up_limit", mk == null ? 0 : mk.optInt("zt", 0));
        m.put("max_lb", mk == null ? 0 : mk.optInt("maxlb", 0));
        org.json.JSONArray idxOut = new org.json.JSONArray();
        org.json.JSONArray idx = v.optJSONArray("idx");
        if (idx != null) {
            for (int i = 0; i < idx.length(); i++) {
                org.json.JSONObject x = idx.optJSONObject(i);
                if (x == null) continue;
                org.json.JSONObject y = new org.json.JSONObject();
                y.put("name", x.optString("name", ""));
                y.put("price", x.has("price") && !x.isNull("price") ? x.get("price") : org.json.JSONObject.NULL);
                y.put("chgp", x.has("chgp") && !x.isNull("chgp") ? x.get("chgp") : org.json.JSONObject.NULL);
                idxOut.put(y);
            }
        }
        m.put("idx", idxOut);
        org.json.JSONObject fo = new org.json.JSONObject();
        for (String k : new String[]{"nas", "dji", "a50", "hsi"}) {
            fo.put(k, mk == null || !mk.has(k) || mk.isNull(k) ? org.json.JSONObject.NULL : mk.get(k));
        }
        m.put("foreign", fo);
        o.put("market", m);

        org.json.JSONArray rows = v.optJSONArray("rows");
        org.json.JSONArray pool = new org.json.JSONArray();
        int all = 0, watch = 0, main = 0;
        if (rows != null) {
            for (int i = 0; i < rows.length(); i++) {
                org.json.JSONObject r = rows.optJSONObject(i);
                if (r == null) continue;
                pool.put(r.optString("code", ""));
                all++;
                String g = r.optString("g", "");
                if ("watch".equals(g)) watch++;
                else if ("main".equals(g)) main++;
            }
        }
        o.put("pool", pool);
        o.put("poolWhy", poolWhyLoad());   // T-81：入池理由（code → {d, why}），没有就是空对象
        org.json.JSONObject gs = new org.json.JSONObject();
        gs.put("all", all);
        gs.put("watch", watch);
        gs.put("main", main);
        o.put("groups", gs);
        // 真实池子只数取自 pool.txt，不取自 view.rows：
        // 加完票那一轮还没跑，view 里还是旧的，页面上的"池子 N"会少一只
        o.put("poolN", poolLines().size());
        o.put("max", POOL_MAX);
        o.put("rev", poolRev());

        org.json.JSONObject p2 = new org.json.JSONObject();
        p2.put("n", pk == null ? 0 : pk.optInt("n_pick", 0));
        p2.put("n_cand", pk == null ? 0 : pk.optInt("n_cand", 0));
        p2.put("n_skip", pk == null ? 0 : pk.optInt("n_skip", 0));
        o.put("pick", p2);

        org.json.JSONObject bt = v.optJSONObject("bt");
        org.json.JSONObject ba = bt == null ? null : bt.optJSONObject("all");
        org.json.JSONObject b2 = new org.json.JSONObject();
        b2.put("days", ba == null ? 0 : ba.optInt("n_days", 0));
        b2.put("all_t2", ba == null || !ba.has("do_t2") ? org.json.JSONObject.NULL : ba.get("do_t2"));
        b2.put("watch_t2", ba == null || !ba.has("watch_t2") ? org.json.JSONObject.NULL : ba.get("watch_t2"));
        b2.put("bench_t2", ba == null || !ba.has("bench_t2") ? org.json.JSONObject.NULL : ba.get("bench_t2"));
        o.put("bt", b2);

        org.json.JSONObject f2 = new org.json.JSONObject();
        f2.put("kline", "10jqka");
        f2.put("quote", "tencent");
        f2.put("ann", "eastmoney");
        f2.put("seat", "lhb");
        f2.put("ts", v.optString("quote_time", ""));
        // 失败清单来自本轮 Runner 写进 view.json 的 feed.failed。
        // 以前这里直接 new 一个空数组，契约写着"失败的代码列表"却永远为空。
        org.json.JSONObject pfd = v.optJSONObject("feed");
        org.json.JSONArray pfa = pfd == null ? null : pfd.optJSONArray("failed");
        f2.put("failed", pfa == null ? new org.json.JSONArray() : pfa);
        // msg/level 必须**现在**算，不能搬 view.json 里那份。
        // 那份是"上一轮跑的时候"的判断，跑完就冻住了：周日跑的一轮写死"非交易日（周末）"，
        // 周一凌晨打开还显示这句；盘中"3 分钟未更新"也不会随时间走。
        f2.put("level", lvNow.optString("level", ""));
        f2.put("msg", lvNow.optString("msg", ""));
        f2.put("age", lvNow.opt("age"));
        o.put("feed", f2);

        return o.toString();
    }

    /** 表格行：只传当前需要的代码。算不出的不返回占位对象，顺序与请求一致。 */
    static String[] rowsJson(String qs) {
        Map<String, String> qm = new HashMap<String, String>();
        if (qs != null && !qs.isEmpty()) {
            for (String kv : qs.split("&")) {
                int e = kv.indexOf('=');
                if (e > 0) qm.put(kv.substring(0, e), kv.substring(e + 1));
            }
        }
        String codes = qm.get("codes");
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("schema", 1);
        o.put("v", V);
        if (codes == null || codes.trim().isEmpty()) {
            o.put("rows", new org.json.JSONArray());
            return new String[]{"200 OK", o.toString()};
        }
        String[] want = codes.split(",");
        if (want.length > 200) {
            return new String[]{"400 Bad Request", "{\"schema\":1,\"err\":\"codes 最多 200 个\"}"};
        }
        // 白名单：K 线、公告、六档之类的重字段不进这张表，否则 10 只就几十 KB
        // T-113：high/low/prev 也给出来——盯盘台要算"振幅 / 距今日高点"，
        // 三个数都是 4 位小数以内的小量，18 只票一共几百字节，不值当再开一个接口
        String[] keep = {"code", "name", "price", "prev", "high", "low", "chgp", "tier", "score", "bonus",
                "zg", "zd", "t1w", "t2w", "t3w", "t4w", "dpos",
                "res30", "sup30", "dir30", "ind", "amt", "turn", "vr", "mainr", "g",
                "mcap", "pe", "pb", "lb", "gap", "atr"};
        org.json.JSONArray out = new org.json.JSONArray();
        org.json.JSONObject v = viewOrJournal();
        if (v != null) {
            if (v.optBoolean("_degraded", false)) o.put("degraded", true);
            Map<String, org.json.JSONObject> by = new HashMap<String, org.json.JSONObject>();
            org.json.JSONArray rows = v.optJSONArray("rows");
            if (rows != null) {
                for (int i = 0; i < rows.length(); i++) {
                    org.json.JSONObject r = rows.optJSONObject(i);
                    if (r != null) by.put(r.optString("code", ""), r);
                }
            }
            for (String c : want) {
                org.json.JSONObject r = by.get(c == null ? "" : c.trim());
                if (r == null) continue;
                org.json.JSONObject x = new org.json.JSONObject();
                for (String k : keep) {
                    x.put(k, r.has(k) && !r.isNull(k) ? r.get(k) : org.json.JSONObject.NULL);
                }
                org.json.JSONObject src = new org.json.JSONObject();
                src.put("k", "10jqka");
                src.put("q", "tencent");
                src.put("f", "eastmoney");
                x.put("src", src);
                out.put(x);
            }
        }
        o.put("rows", out);
        return new String[]{"200 OK", o.toString()};
    }

    /**
     * 盘中派生（在册轨迹 / 异动事件 / 板块聚合）落盘后叫醒 SSE：版本号 +1 并通知等待线程。
     * 与主轮次 V++ 同源、单调递增；前端收到版本变化即重拉 /api/strong，事件不必等下一轮轮询。
     * 供 IntradayScan.write() 在落盘成功后调用；不新增事件口径、不改阈值。
     */
    static void bumpVersion() {
        V++;
        synchronized (VCHG) { VCHG.notifyAll(); }
    }

    /**
     * SSE：只推"版本变了"，不推数据本身。
     * 前端收到后自己决定拉哪些（shell 全量 / rows 指定代码），服务端不关心页面要看什么。
     * 这样一条连接可以服务任意多个视图，也不用为"谁在订阅什么"维护状态。
     */
    static void stream(Socket s) {
        SSE_CLIENTS.add(s);
        try {
            s.setSoTimeout(0);
            s.setTcpNoDelay(true);
            OutputStream o = s.getOutputStream();
            o.write(("HTTP/1.1 200 OK\r\n"
                    + "Content-Type: text/event-stream; charset=utf-8\r\n"
                    + "Cache-Control: no-cache\r\n"
                    + "Connection: keep-alive\r\n"
                    + "X-Accel-Buffering: no\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            o.flush();
            // 断线 3 秒重连；浏览器原生 EventSource 认这个字段
            o.write("retry: 3000\n\n".getBytes(StandardCharsets.UTF_8));
            // T-68：帧里带上"距下一轮还有几秒"。倒计时是用户唯一能看见的"服务还活着、
            // 正在数秒"的证据；单独开一个接口轮询它，等于为了一个装饰性数字每分钟多打 20 次请求。
            int seen = V;
            synchronized (s) {
                o.write(("data: {\"v\":" + seen + ",\"cycle\":" + CYCLE + ",\"next\":" + NEXT
                            + ",\"sat\":" + STRUCT_AT + "}\n\n").getBytes(StandardCharsets.UTF_8));
                o.flush();
            }
            long lastPing = System.currentTimeMillis();
            while (!STOP) {
                // 原来是 sleep(500) 轮询版本号：数据变了最多还要再等半秒才推出去，
                // 这半秒会算进用户感知的"更新有多快"里。改成等通知，变了立刻醒；
                // 15 秒到点没变化就醒一次发保活，既是 ping 也是唯一可靠的断线探测。
                synchronized (VCHG) {
                    if (V == seen) {
                        // 按"离保活还差多久"来等，不要固定 15 秒：
                        // 正好等满 15000ms 醒过来时差值是 14999/15000 这种边界，
                        // 一判不准就白等第二轮，保活变成 30 秒（本轮实测踩到了）
                        long remain = 15000 - (System.currentTimeMillis() - lastPing);
                        if (remain < 200) remain = 200;
                        try { VCHG.wait(remain); } catch (InterruptedException ie) { break; }
                    }
                }
                int nv = V;
                if (nv != seen) {
                    seen = nv;
                    synchronized (s) {
                        o.write(("data: {\"v\":" + nv + ",\"cycle\":" + CYCLE + ",\"next\":" + NEXT
                            + ",\"sat\":" + STRUCT_AT + "}\n\n").getBytes(StandardCharsets.UTF_8));
                        o.flush();
                    }
                    lastPing = System.currentTimeMillis();
                } else if (System.currentTimeMillis() - lastPing >= 15000) {
                    // 15 秒没话说也要写一下：既是保活，也是唯一可靠的"对面还在不在"探测。
                    // 这里必须是带 data 的事件，不能是 ": ping" 注释行——浏览器收到注释不会
                    // 触发 onmessage，前端的看门狗就永远不知道"对面还活着"，休眠唤醒后
                    // 半开连接会一直显示绿灯（T-27）。
                    // 顺带捎上当前版本号：假活期间丢掉的更新，下一次心跳就能补上。
                    synchronized (s) {
                        o.write(("data: {\"ping\":1,\"v\":" + nv + ",\"cycle\":" + CYCLE + ",\"next\":" + NEXT
                        + ",\"sat\":" + STRUCT_AT + "}\n\n")
                                .getBytes(StandardCharsets.UTF_8));
                        o.flush();
                    }
                    lastPing = System.currentTimeMillis();
                }
            }
        } catch (Throwable ignore) {
            // 客户端关页面就会走到这里，是正常路径，不记日志
        } finally {
            SSE_CLIENTS.remove(s);
        }
    }

    /**
     * B2 增量事件帧：把刚记的事件对象广播给所有在连 SSE 连接。
     * 单连接写失败只跳过该连接，不抛回采集线程；帧体只含事件字段，不含 watch/boards。
     */
    static void pushEvent(org.json.JSONObject e) {
        if (e == null || SSE_CLIENTS.isEmpty()) return;
        String body;
        try { body = "data: {\"ev\":" + e.toString() + "}\n\n"; }
        catch (Throwable ignore) { return; }
        byte[] buf = body.getBytes(StandardCharsets.UTF_8);
        for (Socket s : SSE_CLIENTS) {
            // 与 stream() 主线程的版本/ping 帧串行化，避免两条 SSE 帧字节交错
            synchronized (s) {
                try {
                    OutputStream o = s.getOutputStream();
                    o.write(buf);
                    o.flush();
                } catch (Throwable ignore) {
                    // 该连接半开/已关：交由断线重连与版本号全量兜底，不在这里清理。
                }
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

    /** 4.5.29：版本号按点分段比大小（"4.5.9" 要比 "4.5.10" 小，字符串直比会判反）。 */
    static int cmpVer(String a, String b) {
        String[] x = (a == null ? "" : a.trim()).split("\\.");
        String[] y = (b == null ? "" : b.trim()).split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int xi = 0, yi = 0;
            try { xi = i < x.length ? Integer.parseInt(x[i]) : 0; } catch (Throwable ignore) { }
            try { yi = i < y.length ? Integer.parseInt(y[i]) : 0; } catch (Throwable ignore) { }
            if (xi != yi) return xi < yi ? -1 : 1;
        }
        return 0;
    }

    /** #660：更新检测失败原因归类——把笼统异常名翻成可读类别，便于前端区分网络/超时/解析 */
    static String updErrKind(Throwable t) {
        if (t == null) return "未知错误";
        String n = t.getClass().getSimpleName();
        String m = String.valueOf(t.getMessage());
        if (n.contains("UnknownHost") || n.contains("UnknownService")) return "网络不可达";
        if (n.contains("Timeout") || m.toLowerCase().contains("timed out") || m.contains("超时")) return "连接超时";
        if (n.contains("JSON") || n.contains("Json")) return "版本文件解析失败";
        if (m.contains("内容为空") || m.contains("empty")) return "版本文件为空";
        return n;
    }

    static String latestPkgName() {
        try {
            java.io.File[] fs = assets.resolve("pkg").toFile().listFiles();
            if (fs == null) return null;
            String best = null; long mt = -1;
            for (java.io.File f : fs) {
                if (!f.isFile()) continue;
                String nm = f.getName();
                if (!nm.matches("[A-Za-z0-9_.-]{1,64}") || !(nm.endsWith(".zip") || nm.endsWith(".apk"))
                        || nm.contains("..")) continue;
                if (f.lastModified() > mt) { mt = f.lastModified(); best = nm; }
            }
            return best;
        } catch (Throwable t) { return null; }
    }

    // ---- #669 本地一键换装（P0，复用 deploy.ps1；不接公网）----

    static Path upgradeStatusFile() { return dataDir.resolve("upgrade.json"); }

    static org.json.JSONObject readUpgradeStatus() {
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("stage", "idle");
        o.put("pkg", "");
        o.put("backupDir", "");
        o.put("fromVer", APP);
        o.put("toVer", "");
        o.put("ts", "");
        o.put("exitCode", org.json.JSONObject.NULL);
        try {
            Path f = upgradeStatusFile();
            if (Files.isRegularFile(f)) {
                org.json.JSONObject j = new org.json.JSONObject(new String(Files.readAllBytes(f), StandardCharsets.UTF_8));
                for (String k : new String[]{"stage","pkg","backupDir","fromVer","toVer","ts"})
                    if (j.has(k)) o.put(k, j.get(k));
                if (j.has("exitCode")) o.put("exitCode", j.get("exitCode"));
            }
        } catch (Throwable ignore) { }
        return o;
    }

    static void writeUpgradeStatus(org.json.JSONObject o) {
        try { Files.write(upgradeStatusFile(), o.toString().getBytes(StandardCharsets.UTF_8)); }
        catch (Throwable ignore) { }
    }

    static String upgradeStatusJson() { return readUpgradeStatus().toString(); }

    static void copyDirTree(Path src, Path dst) throws IOException {
        if (!Files.isDirectory(src)) return;
        try (java.util.stream.Stream<Path> walk = Files.walk(src)) {
            for (Path p : (Iterable<Path>) walk::iterator) {
                Path rel = src.relativize(p);
                Path t = dst.resolve(rel.toString());
                if (Files.isDirectory(p)) { Files.createDirectories(t); }
                else { Files.createDirectories(t.getParent()); Files.copy(p, t, StandardCopyOption.REPLACE_EXISTING); }
            }
        }
    }

    static String upgradeDispatchJson() {
        org.json.JSONObject out = new org.json.JSONObject();
        try {
            String pkg = latestPkgName();
            if (pkg == null) { out.put("ok", false); out.put("err", "assets/pkg 下没有可用归档包"); return out.toString(); }
            java.io.File pkgFile = new java.io.File(assets.resolve("pkg").toFile(), pkg);
            if (!pkgFile.isFile()) { out.put("ok", false); out.put("err", "归档包不存在：" + pkg); return out.toString(); }

            // 目标版本：读本地快照 version.json 的 ver，缺则留空（不造数）
            String toVer = "";
            try {
                Path snap = root.resolve("pc").resolve("version.json");
                if (Files.isRegularFile(snap)) {
                    org.json.JSONObject j = new org.json.JSONObject(new String(Files.readAllBytes(snap), StandardCharsets.UTF_8));
                    toVer = j.optString("ver", "");
                }
            } catch (Throwable ignore) { }

            // 备份 core/out、web、pc/version.json 到 data/_backup/<时间戳>/（P0 先留档，自动回滚放 P1）
            String ts = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss").format(new java.util.Date());
            Path backup = dataDir.resolve("_backup").resolve(ts);
            Files.createDirectories(backup);
            copyDirTree(root.resolve("core").resolve("out"), backup.resolve("core").resolve("out"));
            copyDirTree(root.resolve("web"), backup.resolve("web"));
            Path snapDst = backup.resolve("pc").resolve("version.json");
            Files.createDirectories(snapDst.getParent());
            Path snapSrc = root.resolve("pc").resolve("version.json");
            if (Files.isRegularFile(snapSrc)) Files.copy(snapSrc, snapDst, StandardCopyOption.REPLACE_EXISTING);

            org.json.JSONObject st = new org.json.JSONObject();
            st.put("stage", "dispatched");
            st.put("pkg", pkg);
            st.put("backupDir", backup.toString());
            st.put("fromVer", APP);
            st.put("toVer", toVer);
            st.put("ts", ts);
            st.put("exitCode", org.json.JSONObject.NULL);
            writeUpgradeStatus(st);

            // 派独立部署进程：deploy.ps1 停旧→覆盖→起新→探活；本 JVM 随后退出，由它接管。
            boolean win = System.getProperty("os.name", "").toLowerCase().contains("win");
            Path deploy = root.resolve("tools").resolve("deploy.ps1");
            if (!Files.isRegularFile(deploy)) { out.put("ok", false); out.put("err", "缺部署脚本 tools/deploy.ps1"); return out.toString(); }
            java.util.List<String> cmd = new java.util.ArrayList<>();
            cmd.add(win ? "powershell.exe" : "pwsh");
            cmd.add("-NoProfile"); cmd.add("-ExecutionPolicy"); cmd.add("Bypass");
            cmd.add("-File"); cmd.add(deploy.toString());
            cmd.add("-Zip"); cmd.add(pkgFile.getAbsolutePath());
            cmd.add("-Root"); cmd.add(root.toString());
            cmd.add("-Port"); cmd.add("8898");
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.directory(root.toFile());
            pb.redirectErrorStream(true);
            pb.redirectOutput(dataDir.resolve("upgrade-deploy.log").toFile());
            pb.start();

            out.put("ok", true); out.put("accepted", true);
            out.put("pkg", pkg); out.put("backupDir", backup.toString()); out.put("toVer", toVer);
            // 回报后延迟退出，让独立部署进程接管（仿 /api/quit）
            new Thread(() -> {
                try { Thread.sleep(300); } catch (InterruptedException ignore) { }
                System.out.flush(); System.exit(0);
            }, "upgrade-quit").start();
            return out.toString();
        } catch (Throwable t) {
            out.put("ok", false); out.put("err", t.getClass().getSimpleName() + ": " + t.getMessage());
            return out.toString();
        }
    }

    static void send(Socket s, String status, String ctype, byte[] body) throws IOException {
        send(s, status, ctype, null, body);
    }

    /**
     * 带额外响应头的版本。用它的场景目前只有一个：CSV 下载要 Content-Disposition，
     * 否则浏览器会把 body 当普通文本显示出来，用户还得自己另存。
     */
    static void send(Socket s, String status, String ctype, String extra, byte[] body) throws IOException {
        OutputStream o = s.getOutputStream();
        StringBuilder h = new StringBuilder();
        h.append("HTTP/1.1 ").append(status).append("\r\n");
        if (ctype != null) h.append("Content-Type: ").append(ctype).append("\r\n");
        if (extra != null) h.append(extra);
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
