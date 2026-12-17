package com.doubao.chanlun;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;

/**
 * 4.5.24：产线表自动追平（P0-B）。
 *
 * 背景：本机能自己扫的（行情/结构/资金/龙虎榜/板块快照）由 Runner 每轮重算，本来就会新；
 * 但热度表 boardhot、5 日榜 lhb5、席位 seats、名单 pick、闸门 regime 这些**只有产线算得出**，
 * 过去唯一进机通道是"重新打包 + 部署"，产线当天出了新表也拿不到。
 *
 * 这里补一条拉取通道：配一个指针地址（一份 latest.json），每轮比对**内容指纹**，
 * 比本地新就下载覆盖 assets/。设计上刻意不做三件事：
 *   ① 不猜地址：没配指针就什么都不做，只在界面上说"未配置"，不假装在追平；
 *   ② 不按文件名/时间判断新旧：assets 的 mtime 会被打包和 robocopy 刷成同一时刻，
 *      唯一可信的是 md5（指针给了 md5 用它，没给就下回来比内容）；
 *   ③ 不写坏可以用的表：先落 .tmp、校验能解析成 JSON、再原子替换，失败保留原文件。
 *
 * 表更新后不需要在本进程里刷缓存：读这些表的都是 Runner 子 JVM（每轮新起进程），
 * 下一轮自然读到新文件；Serve 自己那几处（asof/health）本来就是每轮读文件的。
 */
public class PtrPull {

    /** 一句话回执，给 /api/shell 和设置页 */
    public static volatile String LAST = "";
    /** 上次成功拉到表的日期 yyyyMMdd */
    public static volatile String DAY = "";
    /** 4.12.1：指针里的 asof（上游数据到哪天）。DAY 是"本机哪天拉成功"，
        两者常不同——界面要回答"为什么还是昨天的"，必须知道上游停在哪。 */
    public static volatile String ASOF = "";
    /** 最近一次明细 JSON（给 /api/ptr 展开看） */
    public static volatile String DETAIL = "{}";
    /** 上次尝试的时刻（epoch ms） */
    public static volatile long AT = 0L;
    /** 连续失败次数：≥3 就在顶栏标黄，别让它静默 */
    public static volatile int FAILN = 0;
    /** 最近一次真正读通的源（多源回退后可能不是配置里的那个地址） */
    public static volatile String SRC = "";

    static final java.util.concurrent.atomic.AtomicBoolean RUNNING =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /** 元文件不进 assets 覆盖名单：映射表本身、说明文件、以及打包用的清单 */
    static boolean isMeta(String fn) {
        String n = fn == null ? "" : fn.toLowerCase();
        return n.isEmpty() || n.equals("cdn_map.json") || n.equals("ptr.txt")
                || n.startsWith("tbl_digest") || n.endsWith(".md5");
    }

    static String md5Of(File f) {
        if (f == null || !f.isFile()) return "";
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] b = Files.readAllBytes(f.toPath());
            byte[] d = md.digest(b);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < d.length; i++) sb.append(String.format("%02x", d[i]));
            return sb.toString();
        } catch (Throwable t) { return ""; }
    }

    static boolean isHttp(String s) {
        return s != null && s.trim().toLowerCase().startsWith("http");
    }

    /** 像不像一个本地路径（盘符 / UNC / 正斜杠 / ./ ../ / ~ / data/ …），排除被 # 注释掉的行 */
    static boolean isPathLike(String t) {
        if (t == null) return false;
        t = t.trim();
        if (t.isEmpty() || t.startsWith("#")) return false;
        if (t.matches("^[A-Za-z]:[\\\\/].*")) return true;
        if (t.startsWith("\\\\")) return true;
        if (t.startsWith("/") || t.startsWith("./") || t.startsWith(".\\") || t.startsWith("~")) return true;
        if (t.startsWith("data/") || t.startsWith("data\\")) return true;
        if (t.startsWith("assets/") || t.startsWith("assets\\")) return true;
        return false;
    }

    /**
     * 指针位置：data/ptr_url.txt 第一行优先，其次 assets/ptr.txt（都能改，不必重打包）。
     * 4.5.25：除了 http 地址，也认**本地路径**（盘符 / UNC 共享 / 安装目录下的相对路径），
     * 这样不依赖任何托管点，用一个"本地/同步目录"就能投递产线表。
     */
    public static String urlOf(File data, File assets) {
        String[] cand = new String[]{
                new File(data, "ptr_url.txt").getAbsolutePath(),
                new File(assets, "ptr.txt").getAbsolutePath()};
        File root = data.getAbsoluteFile().getParentFile();
        for (int i = 0; i < cand.length; i++) {
            try {
                File f = new File(cand[i]);
                if (!f.isFile()) continue;
                String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
                for (String ln : s.split("\n")) {
                    String t = ln.trim();
                    if (t.startsWith("http")) return t;
                    if (isPathLike(t)) {
                        if (t.matches("^[A-Za-z]:[\\\\/].*") || t.startsWith("\\\\")
                                || t.startsWith("/")) return t;
                        // data/… 这类相对路径按安装根解析，避免工作目录一变就找不到
                        return new File(root, t).getAbsolutePath();
                    }
                }
            } catch (Throwable ignore) { }
        }
        return "";
    }

    /**
     * 5.0：一条指针配多个源。raw.githubusercontent.com 在国内是**间歇可达**，
     * 通的时候一切正常、断的时候静默等下一个节拍——这正是"有时候能更新、忽然停在某天"的来源。
     * 这里按同一条路径派生镜像，逐个试，第一个读通的就用它的 base 换算表地址。
     */
    static java.util.List<String> cands(String url) {
        java.util.LinkedHashSet<String> s = new java.util.LinkedHashSet<>();
        String t = url == null ? "" : url.trim();
        if (t.isEmpty()) return new java.util.ArrayList<>();
        s.add(t);
        String raw = "https://raw.githubusercontent.com/";
        if (t.startsWith(raw)) {
            String[] p = t.substring(raw.length()).split("/", 4);
            if (p.length >= 3 && !p[0].isEmpty() && !p[1].isEmpty() && !p[2].isEmpty()) {
                String path = (p.length > 3) ? p[3] : "latest.json";
                s.add("https://cdn.jsdelivr.net/gh/" + p[0] + "/" + p[1] + "@" + p[2] + "/" + path);
                s.add("https://ghproxy.net/" + t);
            }
        }
        return new java.util.ArrayList<>(s);
    }

    /** 读一处"指针或表"的正文：http 走网络，其余按本地文件读 */
    static String readLoc(String loc) throws Exception {
        if (isHttp(loc)) return Data.http(loc, null, "UTF-8", 8000, 16000);
        return new String(Files.readAllBytes(java.nio.file.Paths.get(loc.trim())), StandardCharsets.UTF_8);
    }

    /**
     * 表地址解析：http 原样；绝对路径原样；相对路径按"指针所在的那一层"解析——
     * 本地指针取同目录，http 指针取同 URL 目录（4.5.27：固定托管点用相对名，以前这里直接当无地址，
     * 导致"把整目录挂到一个固定地址"这条路走不通，31 张全判无地址）。
     */
    static String resolve(String ptrLoc, String u) {
        if (u == null) return "";
        String t = u.trim();
        if (t.isEmpty()) return "";
        if (isHttp(t)) return t;
        if (t.matches("^[A-Za-z]:[\\\\/].*") || t.startsWith("\\\\") || t.startsWith("/")) return t;
        if (isHttp(ptrLoc)) {
            int q = ptrLoc.indexOf('?');
            String p = q >= 0 ? ptrLoc.substring(0, q) : ptrLoc;
            int slash = p.lastIndexOf('/');
            if (slash < 0) return "";
            return p.substring(0, slash + 1) + t;
        }
        File base = new File(ptrLoc).getParentFile();
        if (base == null) return "";
        return new File(base, t).getAbsolutePath();
    }

    /**
     * 跑一轮。成功/失败都写回执，但**失败不抛**——盘后编排还要继续跑下一环。
     * 返回一句话给日志/界面。
     */
    public static synchronized String run(File data, File assets, File journal) {
        if (!RUNNING.compareAndSet(false, true)) return "already-running";
        String url = urlOf(data, assets);
        AT = System.currentTimeMillis();
        try {
            if (url.isEmpty()) {
                LAST = "未配置指针（产线表只能随包更新）";
                return LAST;
            }
            // 4.5.26：本地指针文件还不存在 = 还没开始投放，不是"拉取失败"。
            // 不累加 FAILN，免得刚配好路径、第一张表还没落盘时界面就标黄"连续失败"。
            if (!isHttp(url) && !new File(url).isFile()) {
                LAST = "投递目录还没有 latest.json（等第一次投放）";
                return LAST;
            }
            String txt = null;
            String usePtr = url;
            java.util.List<String> cs = cands(url);
            StringBuilder why = new StringBuilder();
            String today = new java.text.SimpleDateFormat("yyyyMMdd").format(new java.util.Date());
            String bestAs = "";
            for (String c : cs) {
                long c0 = System.currentTimeMillis();
                try {
                    String got = readLoc(c);
                    long ms = System.currentTimeMillis() - c0;
                    if (got == null || got.trim().length() < 10) throw new java.io.IOException("内容为空");
                    String as = "";
                    try { as = new JSONObject(got.trim()).optString("asof", "").trim(); }
                    catch (Throwable t) { throw new java.io.IOException("指针不是 JSON"); }
                    if (why.length() > 0) why.append(" | ");
                    why.append(hostOf(c)).append(" ok ").append(ms).append("ms asof=").append(as);
                    // 镜像可能还挂着旧版指针（jsDelivr 对分支引用有缓存）。取 asof 最新的那一份，
                    // 已经拿到今天这份就不再往下试，省掉一次往返。
                    if (txt == null || as.compareTo(bestAs) > 0) {
                        txt = got;
                        usePtr = c;
                        bestAs = as;
                    }
                    if (as.equals(today)) break;
                } catch (Throwable t) {
                    long ms = System.currentTimeMillis() - c0;
                    if (why.length() > 0) why.append(" | ");
                    why.append(hostOf(c)).append(" 失败 ").append(ms).append("ms: ").append(brief(t));
                }
            }
            if (txt != null) SRC = usePtr;
            if (txt == null || txt.trim().length() < 10) {
                FAILN++;
                LAST = "指针拉取失败（第 " + FAILN + " 次"
                        + (cs.size() > 1 ? "·" + cs.size() + " 个源都不通" : "") + "）";
                // 4.5.28/5.0：失败也刷新明细，别让面板继续展示上一轮"同版 31 张"当成正常
                writeDetail(data, url, null, LAST, 0, 0, 0, why.toString());
                return LAST;
            }
            JSONObject j = new JSONObject(txt.trim());
            String topAs = j.optString("asof", "").trim();
            if (!topAs.isEmpty()) ASOF = topAs;
            JSONObject tb = j.optJSONObject("tables");
            if (tb == null) tb = j;
            int upd = 0, skip = 0, fail = 0, miss = 0;
            JSONArray det = new JSONArray();
            java.util.Iterator<String> it = tb.keys();
            while (it.hasNext()) {
                String fn = it.next();
                if (isMeta(fn)) continue;
                JSONObject v = tb.optJSONObject(fn);
                String u0 = (v == null) ? tb.optString(fn, "") : v.optString("url", "");
                String u = resolve(usePtr, u0);
                if (u.isEmpty()) { miss++; continue; }
                String want = (v == null) ? "" : v.optString("md5", "").trim();
                File dst = new File(assets, new File(fn).getName());
                String have = md5Of(dst);
                // 本地投递常常没写 md5：那就直接算源文件指纹，一样是内容比对
                if (want.isEmpty() && !isHttp(u)) {
                    File s0 = new File(u);
                    if (s0.isFile()) want = md5Of(s0);
                }
                JSONObject one = new JSONObject();
                one.put("n", fn);
                if (!want.isEmpty() && want.equalsIgnoreCase(have)) {
                    skip++;
                    one.put("st", "same");
                    det.put(one);
                    continue;
                }
                String body;
                try {
                    body = readLoc(u);
                } catch (Throwable t) {
                    fail++;
                    one.put("st", "fail").put("why", "io");
                    det.put(one);
                    continue;
                }
                // 原来这里用 "< 10" 当"空"的判据，9 字节的 snapshot_date.txt（"20261208"）
                // 就被判成 empty 记了一次失败。空就是空，短内容不等于空：
                // .json 下面还有 JSON 解析把关，.txt 只要非空即可。
                if (body == null || body.trim().isEmpty()) {
                    fail++;
                    one.put("st", "fail").put("why", "empty");
                    det.put(one);
                    continue;
                }
                String bd = body.trim();
                if (fn.toLowerCase().endsWith(".json")) {
                    // 解析不了就别写：宁可用旧表，也别让页面读到半份 JSON
                    try { new JSONObject(bd); } catch (Throwable t) {
                        fail++;
                        one.put("st", "fail").put("why", "badjson");
                        det.put(one);
                        continue;
                    }
                }
                // 写盘用原文，不能 trim：源文件末尾若带换行（snapshot_date.txt 是 9 字节、
                // chain.json 也带行尾换行），trim 后落盘只有 8 字节，md5 永远对不上源，
                // 于是每次拉表都判它"更新"——这就是长期挂在回执里的那 1~2 张假更新。
                File tmp = new File(dst.getAbsolutePath() + ".tmp");
                try {
                    FileOutputStream fo = new FileOutputStream(tmp);
                    try {
                        fo.write(body.getBytes(StandardCharsets.UTF_8));
                        fo.flush();
                        fo.getFD().sync();
                    } finally { fo.close(); }
                    Files.move(tmp.toPath(), dst.toPath(),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    upd++;
                    String as = (v == null) ? "" : v.optString("asof", "").trim();
                    one.put("st", "upd").put("bytes", bd.length());
                    if (!as.isEmpty()) one.put("asof", as);
                    det.put(one);
                } catch (Throwable t) {
                    fail++;
                    try { tmp.delete(); } catch (Throwable ignore) { }
                    one.put("st", "fail").put("why", "write");
                    det.put(one);
                }
            }
            if (fail == 0) FAILN = 0;
            else FAILN++;
            DAY = new java.text.SimpleDateFormat("yyyyMMdd").format(new java.util.Date());
            LAST = (isHttp(url) ? "指针表：" : "指针表（本地）：") + "更新 " + upd + " 张、同版 " + skip + " 张"
                    + (fail > 0 ? "、失败 " + fail + " 张" : "")
                    + (miss > 0 ? "、无地址 " + miss + " 张" : "");
            DETAIL = new JSONObject().put("at", AT).put("url", url).put("src", SRC)
                    .put("upd", upd).put("same", skip).put("fail", fail)
                    .put("items", det).toString();
            writeDetail(data, url, det, LAST, upd, skip, fail);
            return LAST;
        } catch (Throwable t) {
            FAILN++;
            LAST = "指针处理异常：" + t.getClass().getSimpleName();
            return LAST;
        } finally {
            RUNNING.set(false);
        }
    }

    /** 只留域名给回执看：raw.githubusercontent.com / cdn.jsdelivr.net / ghproxy.net */
    static String hostOf(String u) {
        try {
            String t = u.trim();
            int p = t.indexOf("://");
            if (p < 0) return "local";
            String rest = t.substring(p + 3);
            int q = rest.indexOf('/');
            return q < 0 ? rest : rest.substring(0, q);
        } catch (Throwable t) { return "?"; }
    }

    /** 落一份明细：data/ptr/last.json（覆盖）+ data/journal/ptr-<日期>.json（按天追加） */
    /** 异常压成一句话，够定位就行，不把整条栈塞进回执 */
    static String brief(Throwable t) {
        String m = t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage());
        return m.length() > 140 ? m.substring(0, 140) + "..." : m;
    }

    static void writeDetail(File data, String url, JSONArray items, String msg,
                            int upd, int skip, int fail) {
        writeDetail(data, url, items, msg, upd, skip, fail, "");
    }

    static void writeDetail(File data, String url, JSONArray items, String msg,
                            int upd, int skip, int fail, String err) {
        try {
            JSONObject o = new JSONObject();
            o.put("at", AT);
            o.put("url", url == null ? "" : url);
            o.put("msg", msg == null ? "" : msg);
            o.put("upd", upd);
            o.put("same", skip);
            o.put("fail", fail);
            if (err != null && !err.isEmpty()) o.put("err", err);
            if (items != null) o.put("items", items);
            File dir = new File(data, "ptr");
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, "last.json");
            Files.write(f.toPath(), o.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignore) { }
    }
}
